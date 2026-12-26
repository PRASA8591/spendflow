/**
 * PrasaTek SpendFlow — Shared Firebase Auth & Firestore Real-Time Sync Service
 *
 * Uses Firebase v11 ES Modules with:
 * - The exact same Firebase project (spendwise-63ade) as Android
 * - The exact named Firestore database ID (ai-studio-android-spendwis-faf74635-fc58-4c98-ab7b-446c75b101a1)
 * - Strict adherence to firestore.rules schemas, field allowlists, UID ownership, and server timestamps
 * - Real-time onSnapshot listeners across all 15 synced user collections
 * - Browser IndexedDB offline persistence where supported
 */

import { initializeApp } from 'https://www.gstatic.com/firebasejs/11.6.0/firebase-app.js';
import {
  getAuth,
  onAuthStateChanged,
  signInWithEmailAndPassword,
  createUserWithEmailAndPassword,
  updateProfile,
  sendPasswordResetEmail,
  signOut,
  GoogleAuthProvider,
  signInWithPopup,
  signInAnonymously,
  EmailAuthProvider,
  linkWithCredential,
  linkWithPopup,
  browserLocalPersistence,
  setPersistence
} from 'https://www.gstatic.com/firebasejs/11.6.0/firebase-auth.js';
import {
  initializeFirestore,
  persistentLocalCache,
  persistentMultipleTabManager,
  doc,
  collection,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
  deleteDoc,
  onSnapshot,
  serverTimestamp,
  writeBatch
} from 'https://www.gstatic.com/firebasejs/11.6.0/firebase-firestore.js';

import {
  DEFAULT_ACCOUNT_ID,
  DEFAULT_BASE_CURRENCY,
  DEFAULT_PROFILE_ID,
  FIREBASE_CONFIG,
  FIRESTORE_DATABASE_ID
} from './config.js';
import { notify, pushToast, resetUserData, state } from './state.js';
import { generateId, getExchangeQuote, normalizeCurrency, roundCurrency } from './utils.js';

const app = initializeApp(FIREBASE_CONFIG);
export const auth = getAuth(app);

// Initialize named Firestore DB with offline persistence fallback for restricted private tabs
let firestoreInstance;
try {
  firestoreInstance = initializeFirestore(app, {
    localCache: persistentLocalCache({ tabManager: persistentMultipleTabManager() })
  }, FIRESTORE_DATABASE_ID);
} catch {
  firestoreInstance = initializeFirestore(app, {}, FIRESTORE_DATABASE_ID);
}
export const db = firestoreInstance;

setPersistence(auth, browserLocalPersistence).catch(() => {});

let activeUnsubscribers = [];

function detachListeners() {
  for (const unsub of activeUnsubscribers) {
    try { unsub(); } catch {}
  }
  activeUnsubscribers = [];
}

function userCol(uid, name) {
  return collection(db, 'users', uid, name);
}

function userDoc(uid, colName, docId) {
  return doc(db, 'users', uid, colName, docId);
}

function cleanStr(val, maxLen) {
  const s = String(val ?? '').trim();
  return s ? s.slice(0, maxLen) : null;
}

function safeId(id) {
  return /^[a-zA-Z0-9_-]{1,128}$/.test(String(id || ''));
}

// ---------- Auth Operations ----------

export function startAuthListener(onReady) {
  onAuthStateChanged(auth, async (user) => {
    detachListeners();
    if (!user) {
      resetUserData();
      state.user = null;
      state.authReady = true;
      notify();
      onReady?.(null);
      return;
    }

    state.user = user;
    state.authReady = true;
    state.syncStatus = navigator.onLine ? 'connecting' : 'offline';
    notify();

    try {
      await ensureProfileDoc(user);
    } catch (err) {
      console.warn('Profile bootstrap notice:', err?.message);
    }
    attachRealtimeListeners(user.uid);
    onReady?.(user);
  });
}

export async function loginWithEmail(email, password) {
  const res = await signInWithEmailAndPassword(auth, email.trim(), password);
  return res.user;
}

export async function registerWithEmail(displayName, email, password) {
  const res = await createUserWithEmailAndPassword(auth, email.trim(), password);
  const name = cleanStr(displayName, 80) || 'PrasaTek SpendFlow User';
  await updateProfile(res.user, { displayName: name });
  await ensureProfileDoc(res.user, name);
  return res.user;
}

export async function loginWithGoogle() {
  const provider = new GoogleAuthProvider();
  provider.setCustomParameters({ prompt: 'select_account' });
  const res = await signInWithPopup(auth, provider);
  await ensureProfileDoc(res.user);
  return res.user;
}

export async function loginAsGuest() {
  const res = await signInAnonymously(auth);
  return res.user;
}

export async function upgradeGuestWithEmail(email, password, displayName) {
  const user = auth.currentUser;
  if (!user || !user.isAnonymous) throw new Error('Not currently in a guest session.');
  const cred = EmailAuthProvider.credential(email.trim(), password);
  const res = await linkWithCredential(user, cred);
  if (displayName) {
    await updateProfile(res.user, { displayName: cleanStr(displayName, 80) });
  }
  await updateUserProfile({ displayName: displayName || res.user.displayName || 'PrasaTek SpendFlow User', email: email.trim() });
  return res.user;
}

export async function upgradeGuestWithGoogle() {
  const user = auth.currentUser;
  if (!user || !user.isAnonymous) throw new Error('Not currently in a guest session.');
  const provider = new GoogleAuthProvider();
  const res = await linkWithPopup(user, provider);
  await ensureProfileDoc(res.user);
  return res.user;
}

export async function sendPasswordReset(email) {
  await sendPasswordResetEmail(auth, email.trim());
}

export async function logoutUser() {
  detachListeners();
  await signOut(auth);
  resetUserData();
  state.user = null;
  notify();
}

// ---------- Profile Bootstrap (Matches firestore.rules profile/main strictly) ----------

async function ensureProfileDoc(user, fallbackName) {
  const ref = userDoc(user.uid, 'profile', 'main');
  const snap = await getDoc(ref);
  if (snap.exists()) {
    state.profile = { id: snap.id, ...snap.data() };
    notify();
    return;
  }
  const payload = {
    userId: user.uid,
    displayName: cleanStr(fallbackName || user.displayName, 80) || 'PrasaTek SpendFlow User',
    baseCurrency: DEFAULT_BASE_CURRENCY,
    language: 'en',
    themeMode: 'system',
    budgetWarningPercent: 80,
    aiConsentGranted: false,
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  };
  const email = cleanStr(user.email, 160);
  const photo = cleanStr(user.photoURL, 500);
  if (email) payload.email = email;
  if (photo) payload.photoUrl = photo;
  await setDoc(ref, payload);
}

// ---------- Real-Time Listeners (All 15 Android-Synced Collections) ----------

function attachRealtimeListeners(uid) {
  detachListeners();
  const markSynced = () => {
    state.syncStatus = navigator.onLine ? 'synced' : 'offline';
    state.syncError = null;
    state.lastSyncedAt = Date.now();
    notify();
  };
  const onErr = (colName) => (err) => {
    console.warn(`Firestore listener error (${colName}):`, err?.code || err?.message);
    state.syncStatus = navigator.onLine ? 'error' : 'offline';
    state.syncError = err?.message || `Unable to sync ${colName}`;
    notify();
  };

  // Profile main doc
  activeUnsubscribers.push(onSnapshot(userDoc(uid, 'profile', 'main'), (snap) => {
    if (snap.exists()) state.profile = { id: snap.id, ...snap.data() };
    markSynced();
  }, onErr('profile')));

  // Notification settings main doc
  activeUnsubscribers.push(onSnapshot(userDoc(uid, 'notificationSettings', 'main'), (snap) => {
    state.notificationSettings = snap.exists() ? { id: snap.id, ...snap.data() } : null;
    markSynced();
  }, onErr('notificationSettings')));

  const collectionMap = [
    ['financeProfiles', 'financeProfiles'],
    ['accounts', 'accounts'],
    ['transactions', 'transactions'],
    ['transfers', 'transfers'],
    ['budgets', 'budgets'],
    ['goals', 'goals'],
    ['categories', 'customCategories'],
    ['recurringTransactions', 'recurringTransactions'],
    ['subscriptions', 'subscriptions'],
    ['debts', 'debts'],
    ['debtPayments', 'debtPayments'],
    ['netWorthItems', 'netWorthItems'],
    ['exchangeRates', 'exchangeRates']
  ];

  for (const [colName, stateKey] of collectionMap) {
    activeUnsubscribers.push(
      onSnapshot(userCol(uid, colName), (snap) => {
        state[stateKey] = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
        if (stateKey === 'transactions') {
          state.transactions.sort((a, b) => Number(b.transactionDateMillis || 0) - Number(a.transactionDateMillis || 0));
        } else if (stateKey === 'transfers') {
          state.transfers.sort((a, b) => Number(b.transferDateMillis || 0) - Number(a.transferDateMillis || 0));
        }
        markSynced();
      }, onErr(colName))
    );
  }
}

// ---------- Profile & Preferences ----------

export async function updateUserProfile(patch) {
  const uid = auth.currentUser?.uid;
  if (!uid) throw new Error('Please sign in first.');
  const ref = userDoc(uid, 'profile', 'main');
  const existing = await getDoc(ref);
  const current = existing.exists() ? existing.data() : {};

  const merged = {
    userId: uid,
    displayName: cleanStr(patch.displayName ?? current.displayName, 80) || 'PrasaTek SpendFlow User',
    baseCurrency: normalizeCurrency(patch.baseCurrency ?? current.baseCurrency ?? DEFAULT_BASE_CURRENCY),
    language: cleanStr(patch.language ?? current.language, 12) || 'en',
    themeMode: ['system', 'light', 'dark'].includes(patch.themeMode ?? current.themeMode) ? (patch.themeMode ?? current.themeMode) : 'system',
    budgetWarningPercent: Math.min(100, Math.max(1, Math.round(Number(patch.budgetWarningPercent ?? current.budgetWarningPercent ?? 80)))),
    aiConsentGranted: Boolean(patch.aiConsentGranted ?? current.aiConsentGranted ?? false),
    updatedAt: serverTimestamp()
  };
  const email = cleanStr(patch.email ?? current.email, 160);
  const photo = cleanStr(patch.photoUrl ?? current.photoUrl, 500);
  if (email) merged.email = email;
  if (photo) merged.photoUrl = photo;

  if (existing.exists()) {
    const updatePayload = { ...merged };
    delete updatePayload.userId;
    if (!existing.data().userId) updatePayload.userId = uid;
    if (!existing.data().createdAt) updatePayload.createdAt = serverTimestamp();
    await updateDoc(ref, updatePayload);
  } else {
    merged.createdAt = serverTimestamp();
    await setDoc(ref, merged);
  }
}

// ---------- Generic Timestamp-Safe Upsert Helper ----------

async function upsertDocStrict(colName, docId, data, allowedUpdateKeys) {
  const uid = auth.currentUser?.uid;
  if (!uid) throw new Error('Please sign in first.');
  if (!safeId(docId)) throw new Error('Invalid record identifier.');
  const ref = userDoc(uid, colName, docId);
  const snap = await getDoc(ref);
  const now = Date.now();
  if (snap.exists()) {
    const updatePayload = { clientUpdatedAtMillis: now, updatedAt: serverTimestamp() };
    for (const k of allowedUpdateKeys) {
      if (k in data && data[k] !== undefined) updatePayload[k] = data[k];
    }
    if (!snap.data().userId) updatePayload.userId = uid;
    if (!snap.data().createdAt) updatePayload.createdAt = serverTimestamp();
    await updateDoc(ref, updatePayload);
  } else {
    await setDoc(ref, {
      ...data,
      userId: uid,
      clientUpdatedAtMillis: now,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
  }
  return docId;
}

// ---------- Accounts ----------

export async function saveAccount(input, existingId = null) {
  const id = existingId || generateId('acc');
  const payload = {
    profileId: cleanStr(input.profileId || state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    name: cleanStr(input.name, 80) || 'Account',
    type: input.type || 'bank',
    initialBalance: Number(input.initialBalance) || 0,
    currency: normalizeCurrency(input.currency),
    iconKey: cleanStr(input.iconKey, 40) || 'bank',
    colorHex: cleanStr(input.colorHex, 12) || '#10B981',
    archived: Boolean(input.archived),
    deleted: Boolean(input.deleted)
  };
  const inst = cleanStr(input.institutionName, 80);
  const desc = cleanStr(input.description, 300);
  const low = input.lowBalanceThreshold !== '' && input.lowBalanceThreshold !== null && input.lowBalanceThreshold !== undefined
    ? Number(input.lowBalanceThreshold)
    : null;
  if (inst) payload.institutionName = inst;
  if (desc) payload.description = desc;
  if (low !== null && Number.isFinite(low) && low >= 0) payload.lowBalanceThreshold = low;

  return upsertDocStrict('accounts', id, payload, [
    'profileId', 'name', 'type', 'initialBalance', 'currency', 'iconKey', 'colorHex',
    'institutionName', 'description', 'lowBalanceThreshold', 'archived', 'deleted'
  ]);
}

// ---------- Transactions (Preserves historical FX snapshot) ----------

export async function saveTransaction(input, existingId = null) {
  const id = existingId || generateId('tx');
  const txCur = normalizeCurrency(input.currency);
  const baseCur = normalizeCurrency(input.baseCurrency || state.profile?.baseCurrency || DEFAULT_BASE_CURRENCY);
  const amount = Number(input.amount);
  if (!Number.isFinite(amount) || amount <= 0) throw new Error('Amount must be positive.');

  let fxRate = Number(input.exchangeRate);
  let converted = Number(input.convertedAmount);
  let fxTs = Number(input.exchangeRateTimestampMillis || 0);
  if (!existingId || !Number.isFinite(fxRate) || fxRate <= 0) {
    const q = getExchangeQuote(txCur, baseCur, state.exchangeRates);
    fxRate = q.rate;
    converted = roundCurrency(amount * fxRate, baseCur);
    fxTs = q.timestampMillis || Date.now();
  }

  const payload = {
    profileId: cleanStr(input.profileId || state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    type: input.type === 'income' ? 'income' : 'expense',
    amount,
    currency: txCur,
    accountId: cleanStr(input.accountId, 128) || DEFAULT_ACCOUNT_ID,
    exchangeRate: fxRate > 0 ? fxRate : 1.0,
    convertedAmount: converted >= 0 ? converted : 0,
    baseCurrency: baseCur,
    exchangeRateTimestampMillis: Math.max(0, Math.round(fxTs)),
    categoryId: cleanStr(input.categoryId, 128) || 'exp_other',
    categoryName: cleanStr(input.categoryName, 60) || 'Other',
    paymentMethod: cleanStr(input.paymentMethod, 40) || 'Card',
    transactionDateMillis: Math.max(1, Math.round(Number(input.transactionDateMillis || Date.now()))),
    deleted: Boolean(input.deleted)
  };
  const note = cleanStr(input.note, 500);
  const transferId = cleanStr(input.transferId, 128);
  const recurringId = cleanStr(input.recurringId, 128);
  if (note) payload.note = note;
  if (transferId) payload.transferId = transferId;
  if (recurringId) payload.recurringId = recurringId;

  return upsertDocStrict('transactions', id, payload, [
    'profileId', 'type', 'amount', 'currency', 'accountId', 'exchangeRate', 'convertedAmount',
    'baseCurrency', 'exchangeRateTimestampMillis', 'transferId', 'categoryId', 'categoryName',
    'note', 'paymentMethod', 'receiptUri', 'transactionDateMillis', 'recurringId', 'deleted'
  ]);
}

export async function softDeleteDoc(colName, item) {
  const uid = auth.currentUser?.uid;
  if (!uid || !item?.id) return;
  await updateDoc(userDoc(uid, colName, item.id), {
    deleted: true,
    clientUpdatedAtMillis: Date.now(),
    updatedAt: serverTimestamp()
  });
}

// ---------- Transfers ----------

export async function createTransfer(input) {
  const fromAcc = state.accounts.find((a) => a.id === input.fromAccountId && !a.deleted);
  const toAcc = state.accounts.find((a) => a.id === input.toAccountId && !a.deleted);
  if (!fromAcc || !toAcc) throw new Error('Select valid source and destination accounts.');
  if (fromAcc.id === toAcc.id) throw new Error('Cannot transfer to the same account.');

  const amount = Number(input.amount);
  if (!Number.isFinite(amount) || amount <= 0) throw new Error('Transfer amount must be positive.');
  const q = getExchangeQuote(fromAcc.currency, toAcc.currency, state.exchangeRates);
  const rate = Number(input.manualRate) > 0 ? Number(input.manualRate) : q.rate;
  const convertedAmount = Math.max(0.01, roundCurrency(amount * rate, toAcc.currency));

  const id = generateId('tr');
  const payload = {
    profileId: cleanStr(state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    fromAccountId: fromAcc.id,
    toAccountId: toAcc.id,
    fromAccountName: cleanStr(fromAcc.name, 80) || 'Account',
    toAccountName: cleanStr(toAcc.name, 80) || 'Account',
    amount,
    fromCurrency: normalizeCurrency(fromAcc.currency),
    toCurrency: normalizeCurrency(toAcc.currency),
    exchangeRate: rate,
    convertedAmount,
    transferDateMillis: Math.max(1, Math.round(Number(input.transferDateMillis || Date.now()))),
    deleted: false
  };
  const note = cleanStr(input.note, 300);
  if (note) payload.note = note;

  return upsertDocStrict('transfers', id, payload, [
    'profileId', 'fromAccountId', 'toAccountId', 'fromAccountName', 'toAccountName',
    'amount', 'fromCurrency', 'toCurrency', 'exchangeRate', 'convertedAmount',
    'transferDateMillis', 'note', 'deleted'
  ]);
}

// ---------- Budgets ----------

export async function saveBudget(input, existingId = null) {
  const id = existingId || generateId('bud');
  const start = Math.max(1, Math.round(Number(input.startDateMillis || Date.now())));
  const end = Math.max(start, Math.round(Number(input.endDateMillis || start + 30 * 86_400_000)));
  const payload = {
    profileId: cleanStr(state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    name: cleanStr(input.name, 80) || 'Budget',
    categoryId: cleanStr(input.categoryId, 128) || 'all',
    categoryName: cleanStr(input.categoryName, 60) || 'All Expenses',
    amount: Number(input.amount),
    currency: normalizeCurrency(input.currency),
    period: ['weekly', 'monthly', 'custom'].includes(input.period) ? input.period : 'monthly',
    alertThresholdPercent: Math.min(100, Math.max(1, Math.round(Number(input.alertThresholdPercent || 80)))),
    startDateMillis: start,
    endDateMillis: end,
    deleted: Boolean(input.deleted)
  };
  return upsertDocStrict('budgets', id, payload, [
    'profileId', 'name', 'categoryId', 'categoryName', 'amount', 'currency',
    'period', 'alertThresholdPercent', 'startDateMillis', 'endDateMillis', 'deleted'
  ]);
}

// ---------- Savings Goals ----------

export async function saveGoal(input, existingId = null) {
  const id = existingId || generateId('goal');
  const payload = {
    profileId: cleanStr(state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    name: cleanStr(input.name, 80) || 'Savings Goal',
    targetAmount: Number(input.targetAmount),
    currentAmount: Math.max(0, Number(input.currentAmount || 0)),
    currency: normalizeCurrency(input.currency),
    deadlineMillis: Math.max(1, Math.round(Number(input.deadlineMillis || Date.now() + 90 * 86_400_000))),
    deleted: Boolean(input.deleted)
  };
  return upsertDocStrict('goals', id, payload, [
    'profileId', 'name', 'targetAmount', 'currentAmount', 'currency', 'deadlineMillis', 'deleted'
  ]);
}

// ---------- Categories ----------

export async function saveCategory(input, existingId = null) {
  const id = existingId || generateId('cat');
  const payload = {
    name: cleanStr(input.name, 60) || 'Category',
    type: input.type === 'income' ? 'income' : 'expense',
    iconKey: cleanStr(input.iconKey, 40) || 'category',
    colorHex: cleanStr(input.colorHex, 12) || '#10B981',
    custom: true,
    deleted: Boolean(input.deleted)
  };
  return upsertDocStrict('categories', id, payload, ['name', 'type', 'iconKey', 'colorHex', 'custom', 'deleted']);
}

// ---------- Recurring Transactions ----------

export async function saveRecurring(input, existingId = null) {
  const id = existingId || generateId('rec');
  const payload = {
    profileId: cleanStr(state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    type: input.type === 'income' ? 'income' : 'expense',
    amount: Number(input.amount),
    currency: normalizeCurrency(input.currency),
    accountId: cleanStr(input.accountId, 128) || DEFAULT_ACCOUNT_ID,
    categoryId: cleanStr(input.categoryId, 128) || 'exp_other',
    categoryName: cleanStr(input.categoryName, 60) || 'Other',
    paymentMethod: cleanStr(input.paymentMethod, 40) || 'Card',
    frequency: ['daily', 'weekly', 'monthly', 'yearly', 'custom'].includes(input.frequency) ? input.frequency : 'monthly',
    intervalDays: Math.min(3650, Math.max(1, Math.round(Number(input.intervalDays || 30)))),
    nextDueDateMillis: Math.max(1, Math.round(Number(input.nextDueDateMillis || Date.now()))),
    active: input.active !== false,
    deleted: Boolean(input.deleted)
  };
  const note = cleanStr(input.note, 500);
  if (note) payload.note = note;
  return upsertDocStrict('recurringTransactions', id, payload, [
    'profileId', 'type', 'amount', 'currency', 'accountId', 'categoryId', 'categoryName',
    'note', 'paymentMethod', 'frequency', 'intervalDays', 'nextDueDateMillis', 'active', 'deleted'
  ]);
}

// ---------- Subscriptions ----------

export async function saveSubscription(input, existingId = null) {
  const id = existingId || generateId('sub');
  const payload = {
    profileId: cleanStr(state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    name: cleanStr(input.name, 80) || 'Subscription',
    amount: Number(input.amount),
    currency: normalizeCurrency(input.currency),
    accountId: cleanStr(input.accountId, 128) || DEFAULT_ACCOUNT_ID,
    categoryId: cleanStr(input.categoryId, 64) || 'exp_subscriptions',
    categoryName: cleanStr(input.categoryName, 60) || 'Subscriptions',
    billingFrequency: ['daily', 'weekly', 'monthly', 'yearly', 'custom'].includes(input.billingFrequency) ? input.billingFrequency : 'monthly',
    intervalDays: Math.min(3650, Math.max(1, Math.round(Number(input.intervalDays || 30)))),
    nextRenewalMillis: Math.max(1, Math.round(Number(input.nextRenewalMillis || Date.now()))),
    reminderDaysBefore: Math.min(60, Math.max(0, Math.round(Number(input.reminderDaysBefore ?? 3)))),
    status: ['active', 'paused', 'cancelled'].includes(input.status) ? input.status : 'active',
    autoLogTransaction: Boolean(input.autoLogTransaction),
    deleted: Boolean(input.deleted)
  };
  const provider = cleanStr(input.provider, 80);
  const note = cleanStr(input.note, 300);
  if (provider) payload.provider = provider;
  if (note) payload.note = note;
  return upsertDocStrict('subscriptions', id, payload, [
    'profileId', 'name', 'provider', 'amount', 'currency', 'accountId', 'categoryId', 'categoryName',
    'billingFrequency', 'intervalDays', 'nextRenewalMillis', 'reminderDaysBefore', 'status',
    'autoLogTransaction', 'note', 'deleted'
  ]);
}

// ---------- Debts & Repayments ----------

export async function saveDebt(input, existingId = null) {
  const id = existingId || generateId('debt');
  const principal = Number(input.principalAmount);
  const paid = Math.max(0, Number(input.paidAmount || 0));
  const payload = {
    profileId: cleanStr(state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    personName: cleanStr(input.personName, 80) || 'Contact',
    direction: input.direction === 'borrowed' ? 'borrowed' : 'lent',
    principalAmount: principal,
    paidAmount: paid,
    currency: normalizeCurrency(input.currency),
    createdDateMillis: Math.max(1, Math.round(Number(input.createdDateMillis || Date.now()))),
    dueDateMillis: Math.max(0, Math.round(Number(input.dueDateMillis || 0))),
    status: paid + 0.001 >= principal ? 'settled' : (input.status === 'settled' ? 'settled' : 'active'),
    deleted: Boolean(input.deleted)
  };
  const accId = cleanStr(input.accountId, 128);
  const note = cleanStr(input.note, 300);
  if (accId) payload.accountId = accId;
  if (note) payload.note = note;
  return upsertDocStrict('debts', id, payload, [
    'profileId', 'personName', 'direction', 'principalAmount', 'paidAmount', 'currency',
    'accountId', 'createdDateMillis', 'dueDateMillis', 'status', 'note', 'deleted'
  ]);
}

export async function recordDebtPayment(debt, amount, note, accountId, paymentDateMillis = Date.now()) {
  const payAmt = Number(amount);
  if (!Number.isFinite(payAmt) || payAmt <= 0) throw new Error('Payment amount must be positive.');
  const payId = generateId('dpay');
  const payPayload = {
    profileId: cleanStr(debt.profileId || state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    debtId: debt.id,
    amount: payAmt,
    currency: normalizeCurrency(debt.currency),
    paymentDateMillis: Math.max(1, Math.round(Number(paymentDateMillis || Date.now()))),
    deleted: false
  };
  const accClean = cleanStr(accountId || debt.accountId, 128);
  const noteClean = cleanStr(note, 300);
  if (accClean) payPayload.accountId = accClean;
  if (noteClean) payPayload.note = noteClean;

  await upsertDocStrict('debtPayments', payId, payPayload, [
    'profileId', 'debtId', 'amount', 'currency', 'paymentDateMillis', 'accountId', 'note', 'deleted'
  ]);
  const newPaid = roundCurrency(Number(debt.paidAmount || 0) + payAmt, debt.currency);
  await saveDebt({ ...debt, paidAmount: newPaid, status: newPaid + 0.001 >= Number(debt.principalAmount) ? 'settled' : 'active' }, debt.id);
}

// ---------- Net Worth Items ----------

export async function saveNetWorthItem(input, existingId = null) {
  const id = existingId || generateId('nw');
  const payload = {
    profileId: cleanStr(state.activeProfileId || DEFAULT_PROFILE_ID, 64) || DEFAULT_PROFILE_ID,
    name: cleanStr(input.name, 80) || 'Item',
    itemType: input.itemType === 'liability' ? 'liability' : 'asset',
    category: cleanStr(input.category, 40) || 'other_asset',
    amount: Math.max(0, Number(input.amount || 0)),
    currency: normalizeCurrency(input.currency),
    deleted: Boolean(input.deleted)
  };
  const note = cleanStr(input.note, 300);
  if (note) payload.note = note;
  return upsertDocStrict('netWorthItems', id, payload, [
    'profileId', 'name', 'itemType', 'category', 'amount', 'currency', 'note', 'deleted'
  ]);
}

// ---------- Finance Profiles ----------

export async function saveFinanceProfile(input, existingId = null) {
  const id = existingId || generateId('fp');
  const payload = {
    name: cleanStr(input.name, 60) || 'Workspace',
    profileType: ['personal', 'business', 'family', 'side_project'].includes(input.profileType) ? input.profileType : 'personal',
    defaultCurrency: normalizeCurrency(input.defaultCurrency),
    colorHex: cleanStr(input.colorHex, 12) || '#10B981',
    deleted: Boolean(input.deleted)
  };
  return upsertDocStrict('financeProfiles', id, payload, [
    'name', 'profileType', 'defaultCurrency', 'colorHex', 'deleted'
  ]);
}

// ---------- Exchange Rate Overrides ----------

export async function saveExchangeRateOverride(baseCurrency, targetCurrency, rate) {
  const base = normalizeCurrency(baseCurrency);
  const target = normalizeCurrency(targetCurrency);
  const r = Number(rate);
  if (!Number.isFinite(r) || r <= 0) throw new Error('Exchange rate must be positive.');
  const id = `${base}_${target}`;
  const now = Date.now();
  return upsertDocStrict('exchangeRates', id, {
    baseCurrency: base,
    targetCurrency: target,
    rate: r,
    manualOverride: true,
    rateTimestampMillis: now
  }, ['baseCurrency', 'targetCurrency', 'rate', 'manualOverride', 'rateTimestampMillis']);
}

export async function deleteExchangeRateOverride(rateId) {
  const uid = auth.currentUser?.uid;
  if (!uid || !safeId(rateId)) return;
  await deleteDoc(userDoc(uid, 'exchangeRates', rateId));
}

// ---------- Notification Settings ----------

export async function saveNotificationSettings(patch) {
  const uid = auth.currentUser?.uid;
  if (!uid) throw new Error('Please sign in first.');
  const ref = userDoc(uid, 'notificationSettings', 'main');
  const snap = await getDoc(ref);
  const cur = snap.exists() ? snap.data() : {};
  const merged = {
    userId: uid,
    budgetAlertsEnabled: Boolean(patch.budgetAlertsEnabled ?? cur.budgetAlertsEnabled ?? true),
    budgetThresholdPercent: Math.min(100, Math.max(1, Math.round(Number(patch.budgetThresholdPercent ?? cur.budgetThresholdPercent ?? 80)))),
    lowBalanceAlertsEnabled: Boolean(patch.lowBalanceAlertsEnabled ?? cur.lowBalanceAlertsEnabled ?? true),
    lowBalanceThreshold: Math.max(0, Number(patch.lowBalanceThreshold ?? cur.lowBalanceThreshold ?? 100)),
    dailySummaryEnabled: Boolean(patch.dailySummaryEnabled ?? cur.dailySummaryEnabled ?? true),
    dailySummaryHour: Math.min(23, Math.max(0, Math.round(Number(patch.dailySummaryHour ?? cur.dailySummaryHour ?? 20)))),
    weeklySummaryEnabled: Boolean(patch.weeklySummaryEnabled ?? cur.weeklySummaryEnabled ?? true),
    paymentRemindersEnabled: Boolean(patch.paymentRemindersEnabled ?? cur.paymentRemindersEnabled ?? true),
    goalMilestonesEnabled: Boolean(patch.goalMilestonesEnabled ?? cur.goalMilestonesEnabled ?? true),
    syncAlertsEnabled: Boolean(patch.syncAlertsEnabled ?? cur.syncAlertsEnabled ?? true),
    clientUpdatedAtMillis: Date.now(),
    updatedAt: serverTimestamp()
  };
  if (snap.exists()) {
    const upd = { ...merged };
    delete upd.userId;
    if (!snap.data().userId) upd.userId = uid;
    if (!snap.data().createdAt) upd.createdAt = serverTimestamp();
    await updateDoc(ref, upd);
  } else {
    merged.createdAt = serverTimestamp();
    await setDoc(ref, merged);
  }
}

// ---------- Safe Account Export & Deletion ----------

export async function deleteAllCloudUserData() {
  const uid = auth.currentUser?.uid;
  if (!uid) throw new Error('Please sign in first.');
  const cols = [
    'financeProfiles', 'accounts', 'transactions', 'transfers', 'budgets', 'goals',
    'categories', 'recurringTransactions', 'subscriptions', 'debts', 'debtPayments',
    'netWorthItems', 'exchangeRates', 'notificationSettings', 'profile'
  ];
  for (const col of cols) {
    const snap = await getDocs(userCol(uid, col));
    if (snap.empty) continue;
    let batch = writeBatch(db);
    let count = 0;
    for (const d of snap.docs) {
      batch.delete(d.ref);
      count++;
      if (count >= 400) {
        await batch.commit();
        batch = writeBatch(db);
        count = 0;
      }
    }
    if (count > 0) await batch.commit();
  }
  pushToast('Cloud financial records cleared for your account.');
}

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
  signInWithCustomToken,
  createUserWithEmailAndPassword,
  updateProfile,
  updatePassword,
  sendPasswordResetEmail,
  sendEmailVerification,
  applyActionCode,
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
  API_BASE_URL,
  APP_META,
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
let adminUnsubscribers = [];

function detachAdminListeners() {
  for (const unsub of adminUnsubscribers) {
    try { unsub(); } catch {}
  }
  adminUnsubscribers = [];
}

function detachListeners() {
  detachAdminListeners();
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

// ---------- Role & Custom Claim Verification ----------

const ACCEPTED_SUPER_ADMIN_ROLES = new Set(['super_admin', 'superadmin']);

export function isSuperAdminClaims(claims) {
  if (!claims || typeof claims !== 'object') return false;
  const role = typeof claims.role === 'string' ? claims.role.trim().toLowerCase() : '';
  return claims.admin === true || claims.superAdmin === true || ACCEPTED_SUPER_ADMIN_ROLES.has(role);
}

export function isAdminUserDoc(data) {
  if (!data || typeof data !== 'object') return false;
  const role = typeof data.role === 'string' ? data.role.trim().toLowerCase() : '';
  return data.admin === true && ACCEPTED_SUPER_ADMIN_ROLES.has(role);
}

function resolveRoleSource(claimAdmin, docAdmin) {
  if (claimAdmin && docAdmin) return 'both';
  if (claimAdmin) return 'custom_claim';
  if (docAdmin) return 'firestore_user_doc';
  return 'none';
}

function withTimeout(promise, ms, label = 'operation') {
  let timer;
  return Promise.race([
    promise.finally(() => clearTimeout(timer)),
    new Promise((_, reject) => {
      timer = setTimeout(() => reject(new Error(`${label} timed out`)), ms);
    })
  ]);
}

export async function verifyUserRoleClaim(user, forceRefresh = true) {
  let rawClaims = {};
  let signInProvider = 'unknown';
  let authTime = '';
  let issuedAtTime = '';
  let expirationTime = '';

  try {
    const result = await withTimeout(user.getIdTokenResult(forceRefresh), 8000, 'Token verification');
    rawClaims = result?.claims || {};
    signInProvider = result?.signInProvider || 'unknown';
    authTime = result?.authTime || '';
    issuedAtTime = result?.issuedAtTime || '';
    expirationTime = result?.expirationTime || '';
  } catch {
    if (forceRefresh) {
      try {
        const cached = await withTimeout(user.getIdTokenResult(false), 5000, 'Cached token verification');
        rawClaims = cached?.claims || {};
        signInProvider = cached?.signInProvider || 'unknown';
        authTime = cached?.authTime || '';
        issuedAtTime = cached?.issuedAtTime || '';
        expirationTime = cached?.expirationTime || '';
      } catch {
        rawClaims = {};
      }
    }
  }

  // Also check server-protected root users/{uid} Firestore document for exact authenticated UID
  let userDocMeta = { found: false, isAdmin: false, admin: false, role: '', error: null };
  try {
    const snap = await withTimeout(getDoc(doc(db, 'users', user.uid)), 8000, 'Role document lookup');
    if (snap.exists() && snap.id === user.uid) {
      const data = snap.data() || {};
      userDocMeta = {
        found: true,
        isAdmin: isAdminUserDoc(data),
        admin: data.admin === true,
        role: typeof data.role === 'string' ? data.role.trim() : '',
        error: null
      };
    }
  } catch (err) {
    userDocMeta = {
      found: false,
      isAdmin: false,
      admin: false,
      role: '',
      error: cleanStr(err?.message || 'Unable to read users/{uid}', 120)
    };
  }

  const claimAdmin = isSuperAdminClaims(rawClaims);
  const docAdmin = userDocMeta.isAdmin;
  const isAdmin = claimAdmin || docAdmin;
  const roleSource = resolveRoleSource(claimAdmin, docAdmin);
  const effectiveRole =
    (claimAdmin && typeof rawClaims.role === 'string' && rawClaims.role.trim()) ||
    (docAdmin && userDocMeta.role) ||
    (typeof rawClaims.role === 'string' && rawClaims.role.trim()) ||
    userDocMeta.role ||
    (isAdmin ? 'superadmin' : 'user');

  // Expose only safe non-sensitive claim metadata for diagnostics UI
  const safeClaims = {
    role: effectiveRole,
    admin: rawClaims.admin === true,
    superAdmin: rawClaims.superAdmin === true,
    mustChangePassword: rawClaims.mustChangePassword === true,
    emailVerified: Boolean(rawClaims.email_verified),
    signInProvider,
    authTime,
    issuedAtTime,
    expirationTime
  };
  return {
    isSuperAdmin: isAdmin,
    claimAdmin,
    userDocAdmin: docAdmin,
    roleSource,
    adminUserDoc: userDocMeta,
    role: effectiveRole,
    claims: safeClaims,
    tokenMeta: {
      verifiedAt: Date.now(),
      signInProvider,
      issuedAtTime,
      expirationTime
    }
  };
}

export async function refreshAuthClaims() {
  const user = auth.currentUser;
  if (!user) throw new Error('Not signed in.');
  const prevAdmin = state.isSuperAdmin;
  state.claimVerifying = true;
  notify();
  try {
    const info = await verifyUserRoleClaim(user, true);
    state.isSuperAdmin = info.isSuperAdmin;
    state.role = info.role;
    state.roleSource = info.roleSource;
    state.adminUserDoc = info.adminUserDoc;
    state.claims = info.claims;
    state.tokenMeta = info.tokenMeta;
    state.claimVerified = true;

    if (info.isSuperAdmin && !prevAdmin) {
      attachAdminListeners();
    } else if (!info.isSuperAdmin && prevAdmin) {
      detachAdminListeners();
      state.adminUsers = [];
      state.auditLogs = [];
    }
    return info;
  } finally {
    state.claimVerifying = false;
    notify();
  }
}

// ---------- Auth Operations ----------

let authSessionSeq = 0;

export function startAuthListener(onReady) {
  let settledOnce = false;
  const authWatchdog = setTimeout(() => {
    if (!settledOnce && !state.authReady) {
      state.startupError = 'Authentication took longer than expected to respond. Check your internet connection and try again.';
      state.authReady = true;
      notify();
    }
  }, 10000);

  onAuthStateChanged(
    auth,
    async (user) => {
      settledOnce = true;
      clearTimeout(authWatchdog);
      state.startupError = null;
      const seq = ++authSessionSeq;
      detachListeners();
      if (!user) {
        resetUserData();
        state.user = null;
        state.authReady = true;
        notify();
        onReady?.(null);
        return;
      }

    // Step 1: Firebase Auth succeeded — hold UI on role verification gate
    state.user = user;
    state.emailVerified = Boolean(user.emailVerified);
    state.emailCooldownUntil = readPersistedCooldownUntil(user.uid);
    const savedOtp = readPersistedOtpChallenge(user.uid);
    state.otpChallengeId = savedOtp.challengeId;
    state.otpExpiresAtMs = savedOtp.expiresAtMs;
    state.claimVerifying = true;
    state.claimVerified = false;
    state.authReady = true;
    state.syncStatus = navigator.onLine ? 'connecting' : 'offline';
    notify();

    // Step 2: Verify Firebase Auth Custom Claim + protected users/{uid} Firestore document
    let isAdmin = false;
    try {
      const info = await verifyUserRoleClaim(user, true);
      if (seq !== authSessionSeq) return;
      isAdmin = info.isSuperAdmin;
      state.isSuperAdmin = info.isSuperAdmin;
      state.role = info.role;
      state.roleSource = info.roleSource;
      state.adminUserDoc = info.adminUserDoc;
      state.claims = info.claims;
      state.tokenMeta = info.tokenMeta;
    } catch {
      if (seq !== authSessionSeq) return;
      // Fail-closed: never grant admin on unexpected error
      state.isSuperAdmin = false;
      state.role = 'user';
      state.roleSource = 'none';
      state.adminUserDoc = { found: false, isAdmin: false, admin: false, role: '', error: 'Verification error' };
      state.claims = { role: 'user', admin: false, superAdmin: false };
    } finally {
      if (seq === authSessionSeq) {
        state.claimVerifying = false;
        state.claimVerified = true;
        notify();
      }
    }
    if (seq !== authSessionSeq) return;

    // Step 3: Bootstrap own profile & directory metadata
    try {
      await ensureProfileDoc(user);
    } catch (err) {
      console.warn('Profile bootstrap notice:', err?.message);
    }
    if (seq !== authSessionSeq) return;
    try {
      await syncUserDirectoryEntry(user);
    } catch (err) {
      console.warn('Directory sync notice:', err?.message);
    }
    if (seq !== authSessionSeq) return;

    // Step 4: Attach real-time listeners (platform + user; admin-only ONLY when authorization verified)
    attachRealtimeListeners(user.uid);
    attachPlatformListeners(user.uid);
    if (isAdmin) {
      attachAdminListeners();
    }
      onReady?.({ user, isSuperAdmin: isAdmin });
    },
    (err) => {
      settledOnce = true;
      clearTimeout(authWatchdog);
      console.error('Firebase Auth listener error:', err);
      state.startupError = err?.message || 'Unable to connect to authentication service.';
      state.authReady = true;
      notify();
    }
  );
}

export async function loginWithEmail(email, password) {
  const res = await signInWithEmailAndPassword(auth, email.trim(), password);
  return res.user;
}

export async function loginWithTemporaryAdmin(email, password) {
  const cleanEmail = String(email || '').trim().toLowerCase();
  const cleanPassword = String(password || '');
  if (!cleanEmail || !cleanPassword) {
    throw new Error('Please enter both email and password.');
  }

  let response;
  try {
    response = await fetch(`${API_BASE_URL}/api/admin/temporary-login`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Client-Platform': 'web'
      },
      body: JSON.stringify({ email: cleanEmail, password: cleanPassword })
    });
  } catch {
    throw new Error('Could not reach the temporary admin login service. Please try again.');
  }

  let data = {};
  try {
    data = await response.json();
  } catch {
    data = {};
  }

  if (!response.ok || !data?.ok || typeof data?.customToken !== 'string' || !data.customToken.trim()) {
    const err = new Error(data?.message || 'Temporary administrator sign-in failed.');
    err.code = data?.error || `http_${response.status}`;
    throw err;
  }

  const cred = await signInWithCustomToken(auth, data.customToken);
  await cred.user.getIdToken(true);
  await refreshAuthClaims();
  return cred.user;
}

export async function registerWithEmail(displayName, email, password) {
  state.otpRedirectPending = true;
  let res;
  try {
    res = await createUserWithEmailAndPassword(auth, email.trim(), password);
  } catch (err) {
    state.otpRedirectPending = false;
    throw err;
  }
  const name = cleanStr(displayName, 80) || 'PrasaTek SpendFlow User';
  await updateProfile(res.user, { displayName: name });
  await ensureProfileDoc(res.user, name);
  const otpRes = await requestEmailOtpInternal(res.user, { silentGuard: true, allowLinkFallback: true });
  if (otpRes.ok && otpRes.mode === 'otp') {
    pushToast(`Verification code sent to ${res.user.email}. Enter the 6-digit code to verify.`);
  } else if (otpRes.ok && otpRes.mode === 'link') {
    pushToast(`Verification email requested for ${res.user.email}. Check inbox & spam.`);
  } else {
    pushToast(`Account created, but verification email was not sent: ${otpRes.message}`, 'warn');
  }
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
  const otpRes = await requestEmailOtpInternal(res.user, { silentGuard: true, allowLinkFallback: true });
  if (otpRes.ok && otpRes.mode === 'otp') {
    pushToast(`Verification code sent to ${res.user.email}. Enter the 6-digit code to verify.`);
  } else if (otpRes.ok && otpRes.mode === 'link') {
    pushToast(`Verification email requested for ${res.user.email}. Check inbox & spam.`);
  } else {
    pushToast(`Account upgraded, but verification email was not sent: ${otpRes.message}`, 'warn');
  }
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
  const cleanEmail = String(email || '').trim();
  if (!cleanEmail) throw new Error('Please enter your email address.');
  try {
    const apiRes = await callAuthApi('/api/auth/password-reset', { email: cleanEmail }, { requireAuth: false });
    if (apiRes.isJson) {
      if (apiRes.ok) return apiRes.data;
      if (apiRes.status === 429) {
        throw Object.assign(new Error(apiRes.data?.message || 'Too many requests. Please wait before trying again.'), { code: 'auth/too-many-requests' });
      }
      if (
        apiRes.status !== 404 &&
        apiRes.data?.error !== 'not_configured' &&
        apiRes.data?.error !== 'server_auth_unconfigured'
      ) {
        const msg = mapBackendAuthError(apiRes.data?.error, apiRes.data?.message, apiRes.status);
        throw Object.assign(new Error(msg), { code: apiRes.data?.error || 'reset_failed' });
      }
    }
  } catch (err) {
    if (err?.code === 'auth/too-many-requests' || err?.code === 'reset_failed' || err?.code === 'invalid_recipient') {
      throw err;
    }
  }
  await sendPasswordResetEmail(auth, cleanEmail);
}

const VERIFY_COOLDOWN_MS = 60_000;
const VERIFY_RATE_LIMIT_COOLDOWN_MS = 300_000;
const CONTINUE_URI_FALLBACK_CODES = new Set([
  'auth/unauthorized-continue-uri',
  'auth/invalid-continue-uri',
  'auth/missing-continue-uri'
]);
const verificationInFlightUids = new Set();

function cooldownStorageKey(uid) {
  return `spendflow_verify_cd_${uid}`;
}

function readPersistedCooldownUntil(uid) {
  if (!uid) return 0;
  try {
    const raw = localStorage.getItem(cooldownStorageKey(uid));
    const val = Number(raw || 0);
    return Number.isFinite(val) && val > Date.now() ? val : 0;
  } catch {
    return 0;
  }
}

function persistCooldownUntil(uid, untilMs) {
  state.emailCooldownUntil = untilMs;
  if (!uid) return;
  try {
    localStorage.setItem(cooldownStorageKey(uid), String(untilMs));
  } catch {}
}

export function formatVerificationCooldown(seconds) {
  const s = Math.max(0, Math.ceil(Number(seconds) || 0));
  if (s >= 60) {
    const m = Math.floor(s / 60);
    const rem = s % 60;
    return rem > 0 ? `${m}m ${rem}s` : `${m}m`;
  }
  return `${s}s`;
}

export function getVerificationCooldownRemaining(uidOverride = null) {
  const uid = uidOverride || auth.currentUser?.uid || state.user?.uid || '';
  const persisted = readPersistedCooldownUntil(uid);
  const until = Math.max(Number(state.emailCooldownUntil || 0), persisted);
  const rem = until - Date.now();
  return rem > 0 ? Math.ceil(rem / 1000) : 0;
}

export function isVerificationRequestInFlight() {
  const uid = auth.currentUser?.uid || state.user?.uid || '';
  return Boolean(state.emailRequestInFlight || (uid && verificationInFlightUids.has(uid)));
}

function mapVerificationEmailError(err) {
  const code = err?.code || '';
  if (code === 'auth/too-many-requests') {
    return 'Too many requests. Firebase has temporarily limited verification requests. Please wait before trying again.';
  }
  if (code === 'auth/network-request-failed') {
    return 'Network error while requesting verification email. Please check your connection and try again.';
  }
  if (code === 'auth/invalid-email') {
    return 'The email address on this account is invalid.';
  }
  if (code === 'auth/user-disabled') {
    return 'This account has been disabled.';
  }
  if (code === 'auth/user-token-expired' || code === 'auth/requires-recent-login') {
    return 'Your session expired. Please sign in again and retry.';
  }
  return err?.message || 'Unable to send verification email right now. Please try again later.';
}

const otpInFlightUids = new Set();

function otpChallengeStorageKey(uid) {
  return `spendflow_otp_ch_${uid}`;
}

function readPersistedOtpChallenge(uid) {
  if (!uid) return { challengeId: '', expiresAtMs: 0 };
  try {
    const raw = sessionStorage.getItem(otpChallengeStorageKey(uid));
    if (!raw) return { challengeId: '', expiresAtMs: 0 };
    const parsed = JSON.parse(raw);
    const challengeId = typeof parsed?.challengeId === 'string' ? parsed.challengeId : '';
    const expiresAtMs = Number(parsed?.expiresAtMs || 0);
    if (!challengeId || !Number.isFinite(expiresAtMs) || expiresAtMs <= Date.now()) {
      sessionStorage.removeItem(otpChallengeStorageKey(uid));
      return { challengeId: '', expiresAtMs: 0 };
    }
    return { challengeId, expiresAtMs };
  } catch {
    return { challengeId: '', expiresAtMs: 0 };
  }
}

function persistOtpChallenge(uid, challengeId, expiresAtMs) {
  state.otpChallengeId = challengeId || '';
  state.otpExpiresAtMs = Number(expiresAtMs || 0);
  if (!uid) return;
  try {
    if (challengeId && expiresAtMs > Date.now()) {
      sessionStorage.setItem(otpChallengeStorageKey(uid), JSON.stringify({ challengeId, expiresAtMs }));
    } else {
      sessionStorage.removeItem(otpChallengeStorageKey(uid));
    }
  } catch {}
}

export function getOtpExpiryRemaining() {
  const rem = Number(state.otpExpiresAtMs || 0) - Date.now();
  return rem > 0 ? Math.ceil(rem / 1000) : 0;
}

export function isOtpRequestInFlight() {
  const uid = auth.currentUser?.uid || state.user?.uid || '';
  return Boolean(state.otpRequestInFlight || (uid && otpInFlightUids.has(uid)));
}

export function isOtpVerifyInFlight() {
  return Boolean(state.otpVerifyInFlight);
}

const PLACEHOLDER_TOKEN_VALUES = new Set([
  'firebase id token',
  '<firebase id token>',
  '<idtoken>',
  'idtoken',
  'null',
  'undefined',
  'token'
]);

function mapBackendAuthError(errorCode, rawMessage = '', status = 0) {
  const code = String(errorCode || '').toLowerCase();
  const msg = String(rawMessage || '');
  const looksTechnical = /firebase id token|bearer|authorization|argument-error|jwt|decoding/i.test(msg);

  if (code === 'missing_auth_header' || code === 'malformed_auth_header' || code === 'unauthenticated') {
    return 'Please sign in again to request a verification code.';
  }
  if (code === 'token_expired') {
    return 'Your sign-in session expired. Please sign in again and try once more.';
  }
  if (code === 'token_revoked') {
    return 'Your sign-in session ended. Please sign in again to continue.';
  }
  if (code === 'invalid_token' || code === 'missing_token' || code === 'token_error') {
    return 'We could not confirm your sign-in session right now. Please sign in again or try in a moment.';
  }
  if (code === 'server_auth_unconfigured' || code === 'not_configured') {
    return 'The verification email service is temporarily unavailable. Please try again later.';
  }
  if (code === 'user_disabled') {
    return 'This account has been disabled.';
  }
  if (status === 429 || code === 'resend_cooldown' || code === 'rate_limited') {
    return msg && !looksTechnical ? msg : 'Too many requests. Please wait a moment before trying again.';
  }
  if (status >= 500 && looksTechnical) {
    return 'The verification email service is temporarily unavailable. Please try again later.';
  }
  if (!msg || looksTechnical) {
    return 'Unable to send verification code right now. Please try again later.';
  }
  return msg;
}

async function resolveAuthenticatedUser(preferredUser = null, timeoutMs = 4000) {
  if (preferredUser && typeof preferredUser.getIdToken === 'function') {
    return preferredUser;
  }
  if (auth.currentUser && typeof auth.currentUser.getIdToken === 'function') {
    return auth.currentUser;
  }
  if (typeof auth.authStateReady === 'function') {
    try {
      await Promise.race([
        auth.authStateReady(),
        new Promise((resolve) => setTimeout(resolve, Math.min(timeoutMs, 2500)))
      ]);
    } catch {}
    if (auth.currentUser && typeof auth.currentUser.getIdToken === 'function') {
      return auth.currentUser;
    }
  }
  return new Promise((resolve) => {
    let settled = false;
    let unsubscribe = () => {};
    const finish = (u) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      try { unsubscribe(); } catch {}
      resolve(u || auth.currentUser || null);
    };
    const timer = setTimeout(() => finish(null), timeoutMs);
    try {
      unsubscribe = onAuthStateChanged(auth, (u) => {
        if (u) finish(u);
      });
    } catch {
      finish(null);
    }
  });
}

async function getValidIdToken(user, forceRefresh = false) {
  if (!user || typeof user.getIdToken !== 'function') {
    throw Object.assign(new Error('Please sign in again to request a verification code.'), {
      code: 'unauthenticated',
      statusCode: 401
    });
  }
  let token;
  try {
    token = await user.getIdToken(forceRefresh);
  } catch (err) {
    const code = err?.code || 'token_error';
    throw Object.assign(new Error(mapBackendAuthError(code, err?.message, 401)), {
      code,
      statusCode: 401
    });
  }
  const cleanToken = typeof token === 'string' ? token.trim() : '';
  if (!cleanToken || PLACEHOLDER_TOKEN_VALUES.has(cleanToken.toLowerCase())) {
    throw Object.assign(new Error('We could not confirm your sign-in session right now. Please sign in again.'), {
      code: 'missing_token',
      statusCode: 401
    });
  }
  return cleanToken;
}

async function callAuthApi(
  path,
  body = {},
  { requireAuth = true, retryOnAuthError = true, userOverride = null } = {}
) {
  const user = requireAuth
    ? await resolveAuthenticatedUser(userOverride)
    : (userOverride || auth.currentUser || null);

  if (requireAuth && !user) {
    throw Object.assign(new Error('Please sign in again to request a verification code.'), {
      code: 'unauthenticated',
      statusCode: 401
    });
  }

  const doFetch = async (forceRefreshToken) => {
    const headers = {
      'Content-Type': 'application/json',
      'X-Client-Platform': 'web'
    };
    if (user) {
      const idToken = await getValidIdToken(user, forceRefreshToken);
      headers.Authorization = `Bearer ${idToken}`;
    }
    const url = `${API_BASE_URL}${path}`;
    const response = await fetch(url, {
      method: 'POST',
      headers,
      body: JSON.stringify(body || {})
    });
    const contentType = String(response.headers.get('content-type') || '');
    const data = contentType.includes('application/json') ? await response.json().catch(() => ({})) : {};
    return { status: response.status, ok: response.ok && data?.ok === true, data, isJson: contentType.includes('application/json') };
  };

  let res = await doFetch(false);
  const authErrCode = String(res.data?.error || '');
  if (
    retryOnAuthError &&
    user &&
    res.status === 401 &&
    (authErrCode === 'token_expired' || authErrCode === 'invalid_token')
  ) {
    res = await doFetch(true);
  }
  return res;
}

async function requestEmailOtpInternal(user, { silentGuard = false, allowLinkFallback = false } = {}) {
  const activeUser = await resolveAuthenticatedUser(user);
  if (!activeUser) {
    return { ok: false, code: 'no-user', message: 'Please sign in first to verify your email address.' };
  }
  const uid = activeUser.uid;
  if (!activeUser.email) return { ok: false, code: 'no-email', message: 'This account does not have an email address.' };
  if (activeUser.emailVerified) {
    state.emailVerified = true;
    state.otpStatusMsg = '';
    state.otpErrorMsg = '';
    persistOtpChallenge(uid, '', 0);
    notify();
    return { ok: false, code: 'already-verified', message: 'Your email address is already verified.' };
  }
  if (otpInFlightUids.has(uid) || verificationInFlightUids.has(uid)) {
    return { ok: false, code: 'in-flight', message: 'A verification request is already in progress. Please wait.' };
  }
  const wait = getVerificationCooldownRemaining(uid);
  if (wait > 0 && !silentGuard) {
    const label = formatVerificationCooldown(wait);
    return {
      ok: false,
      code: 'cooldown',
      cooldownSeconds: wait,
      message: `Please wait ${label} before requesting another verification code.`
    };
  }

  otpInFlightUids.add(uid);
  state.otpRequestInFlight = true;
  state.otpErrorMsg = '';
  state.otpStatusMsg = '';
  notify();

  try {
    const res = await callAuthApi(
      '/api/auth/register/request-otp',
      {},
      { requireAuth: true, userOverride: activeUser }
    );
    if (res.isJson && res.ok && res.data?.alreadyVerified) {
      state.emailVerified = true;
      persistOtpChallenge(uid, '', 0);
      return { ok: false, code: 'already-verified', message: 'Your email address is already verified.' };
    }
    if (res.isJson && res.ok && res.data?.emailAccepted && res.data?.challengeId) {
      const cdSec = Number(res.data.cooldownSeconds || 60);
      const expSec = Number(res.data.expiresInSeconds || 600);
      persistCooldownUntil(uid, Date.now() + cdSec * 1000);
      persistOtpChallenge(uid, res.data.challengeId, Date.now() + expSec * 1000);
      state.emailRateLimited = false;
      state.emailLastError = '';
      state.otpStatusMsg = `A 6-digit verification code was sent to ${activeUser.email}. Check your inbox and spam folder.`;
      state.otpErrorMsg = '';
      return { ok: true, mode: 'otp', email: activeUser.email, cooldownSeconds: cdSec, expiresInSeconds: expSec, data: res.data };
    }
    if (res.status === 429) {
      const waitSec = Number(res.data?.retryAfterSeconds || 60);
      const msg = mapBackendAuthError(res.data?.error, res.data?.message, 429);
      persistCooldownUntil(uid, Date.now() + waitSec * 1000);
      state.emailRateLimited = true;
      state.emailLastError = msg;
      state.otpErrorMsg = msg;
      return { ok: false, code: 'rate_limited', rateLimited: true, retryAfterSeconds: waitSec, message: msg };
    }

    const backendUnavailable =
      !res.isJson ||
      res.status === 404 ||
      res.data?.error === 'not_configured' ||
      res.data?.error === 'server_auth_unconfigured';
    if (allowLinkFallback && backendUnavailable) {
      otpInFlightUids.delete(uid);
      state.otpRequestInFlight = false;
      const linkRes = await sendVerificationInternal(activeUser, { silentGuard });
      return { ...linkRes, mode: 'link' };
    }

    const msg = backendUnavailable
      ? 'Verification code service is temporarily unavailable. Please use Send Verification Link below.'
      : mapBackendAuthError(res.data?.error, res.data?.message, res.status);
    state.otpErrorMsg = msg;
    return { ok: false, code: res.data?.error || 'request_failed', message: msg };
  } catch (err) {
    if (allowLinkFallback) {
      otpInFlightUids.delete(uid);
      state.otpRequestInFlight = false;
      const linkRes = await sendVerificationInternal(activeUser, { silentGuard });
      return { ...linkRes, mode: 'link' };
    }
    const msg = mapBackendAuthError(err?.code, err?.message, err?.statusCode || 0);
    state.otpErrorMsg = msg;
    return { ok: false, code: err?.code || 'network_error', message: msg };
  } finally {
    otpInFlightUids.delete(uid);
    state.otpRequestInFlight = false;
    notify();
  }
}

export async function requestEmailOtp() {
  const res = await requestEmailOtpInternal(auth.currentUser, { silentGuard: false, allowLinkFallback: false });
  if (!res.ok) {
    const err = new Error(res.message);
    err.code = res.code;
    err.rateLimited = Boolean(res.rateLimited);
    err.retryAfterSeconds = res.retryAfterSeconds || 0;
    throw err;
  }
  return res.data;
}

export async function verifyEmailOtp(challengeId, otpCode) {
  const user = await resolveAuthenticatedUser(auth.currentUser);
  if (!user) throw new Error('Please sign in first.');
  if (state.otpVerifyInFlight) {
    throw Object.assign(new Error('Verification is already in progress. Please wait.'), { code: 'in-flight' });
  }
  const cleanChallengeId = String(challengeId || state.otpChallengeId || '').trim();
  const cleanOtp = String(otpCode || '').trim();
  if (!cleanChallengeId) {
    const msg = 'Please request a verification code first.';
    state.otpErrorMsg = msg;
    notify();
    throw Object.assign(new Error(msg), { code: 'missing_challenge' });
  }
  if (!/^\d{6}$/.test(cleanOtp)) {
    const msg = 'Enter the exact 6-digit numeric verification code.';
    state.otpErrorMsg = msg;
    notify();
    throw Object.assign(new Error(msg), { code: 'invalid_input' });
  }

  state.otpVerifyInFlight = true;
  state.otpErrorMsg = '';
  state.otpStatusMsg = '';
  notify();

  try {
    const res = await callAuthApi(
      '/api/auth/register/verify-otp',
      { challengeId: cleanChallengeId, otp: cleanOtp },
      { requireAuth: true, userOverride: user }
    );
    if (!res.ok) {
      const errCode = res.data?.error || 'verify_failed';
      if (errCode === 'otp_expired' || errCode === 'otp_already_used' || errCode === 'too_many_attempts') {
        persistOtpChallenge(user.uid, '', 0);
      }
      const msg = mapBackendAuthError(errCode, res.data?.message, res.status);
      state.otpErrorMsg = msg;
      throw Object.assign(new Error(msg), { code: errCode });
    }

    persistOtpChallenge(user.uid, '', 0);
    state.otpVerified = true;
    state.emailRateLimited = false;
    state.emailLastError = '';
    state.otpErrorMsg = '';
    state.otpStatusMsg = res.data?.message || 'Your email address has been verified!';

    try {
      await user.reload();
      await user.getIdToken(true);
    } catch {}
    const refreshedVerified = Boolean(auth.currentUser?.emailVerified || res.data?.firebaseEmailVerified);
    state.emailVerified = refreshedVerified;
    if (state.claims) {
      state.claims = { ...state.claims, emailVerified: refreshedVerified };
    }
    try {
      await syncUserDirectoryEntry(auth.currentUser || user);
    } catch {}
    return res.data;
  } finally {
    state.otpVerifyInFlight = false;
    notify();
  }
}

export async function sendPasswordResetViaBackend(email) {
  const res = await callAuthApi('/api/auth/password-reset', { email: String(email || '').trim() }, { requireAuth: false });
  if (!res.ok) {
    throw Object.assign(new Error(res.data?.message || 'Unable to send password reset email.'), { code: res.data?.error || 'reset_failed' });
  }
  return res.data;
}

async function sendVerificationInternal(user, { silentGuard = false } = {}) {
  if (!user) return { ok: false, code: 'no-user', message: 'Please sign in first.' };
  const uid = user.uid;
  if (!user.email) return { ok: false, code: 'no-email', message: 'This account does not have an email address.' };
  if (user.emailVerified) {
    state.emailVerified = true;
    state.emailLastError = '';
    state.emailRateLimited = false;
    notify();
    return { ok: false, code: 'already-verified', message: 'Your email address is already verified.' };
  }
  if (verificationInFlightUids.has(uid)) {
    return { ok: false, code: 'in-flight', message: 'A verification email request is already in progress. Please wait.' };
  }
  const wait = getVerificationCooldownRemaining(uid);
  if (wait > 0 && !silentGuard) {
    const label = formatVerificationCooldown(wait);
    return {
      ok: false,
      code: 'cooldown',
      cooldownSeconds: wait,
      message: `Please wait ${label} before requesting another verification email.`
    };
  }

  verificationInFlightUids.add(uid);
  state.emailRequestInFlight = true;
  state.emailLastError = '';
  notify();

  const uidPrefix = String(uid).slice(0, 6);
  const actionCodeSettings = {
    url: `${window.location.origin}${window.location.pathname}#/profile`,
    handleCodeInApp: false
  };

  try {
    // 1. Prefer the secure Vercel Apps Script backend endpoint (authenticated via current user's ID Token)
    try {
      const apiRes = await callAuthApi(
        '/api/auth/send-verification',
        {},
        { requireAuth: true, userOverride: user }
      );
      if (apiRes.isJson) {
        if (apiRes.ok && apiRes.data?.alreadyVerified) {
          state.emailVerified = true;
          state.emailRateLimited = false;
          state.emailLastError = '';
          return { ok: false, code: 'already-verified', message: 'Your email address is already verified.' };
        }
        if (apiRes.ok && apiRes.data?.emailAccepted) {
          const cdSec = Number(apiRes.data.cooldownSeconds || 60);
          persistCooldownUntil(uid, Date.now() + cdSec * 1000);
          state.emailRateLimited = false;
          state.emailLastError = '';
          console.info(`[AuthEmail] Backend Apps Script verification accepted for uid=${uidPrefix}… cooldown=${cdSec}s`);
          return { ok: true, email: user.email, cooldownSeconds: cdSec, provider: 'google_apps_script' };
        }
        if (apiRes.status === 429) {
          const waitSec = Number(apiRes.data?.retryAfterSeconds || 300);
          const msg = mapBackendAuthError(apiRes.data?.error, apiRes.data?.message, 429);
          state.emailRateLimited = true;
          state.emailLastError = msg;
          persistCooldownUntil(uid, Date.now() + waitSec * 1000);
          return { ok: false, code: 'rate_limited', message: msg, rateLimited: true };
        }
        // Fall back to Firebase Auth client email when custom backend isn't deployed/configured
        if (
          apiRes.status !== 404 &&
          apiRes.data?.error !== 'not_configured' &&
          apiRes.data?.error !== 'server_auth_unconfigured'
        ) {
          const msg = mapBackendAuthError(apiRes.data?.error, apiRes.data?.message, apiRes.status);
          state.emailLastError = msg;
          return { ok: false, code: apiRes.data?.error || 'delivery_failed', message: msg };
        }
      }
    } catch {
      // Network/static-host miss — fall through to Firebase Auth standard verification below
    }

    // 2. Fallback: Firebase Auth standard client verification email (single request; continue-URI-only fallback)
    try {
      await sendEmailVerification(user, actionCodeSettings);
    } catch (firstErr) {
      const firstCode = firstErr?.code || '';
      if (CONTINUE_URI_FALLBACK_CODES.has(firstCode)) {
        console.info(`[AuthEmail] Continue URI not allowlisted (${firstCode}) for uid=${uidPrefix}…; retrying once with Firebase default URL.`);
        await sendEmailVerification(user);
      } else {
        throw firstErr;
      }
    }

    persistCooldownUntil(uid, Date.now() + VERIFY_COOLDOWN_MS);
    state.emailRateLimited = false;
    state.emailLastError = '';
    console.info(`[AuthEmail] Verification request accepted by Firebase Auth for uid=${uidPrefix}… cooldown=60s`);
    return { ok: true, email: user.email, cooldownSeconds: 60, provider: 'firebase_auth' };
  } catch (err) {
    const code = err?.code || 'unknown';
    const message = mapVerificationEmailError(err);
    state.emailLastError = message;
    if (code === 'auth/too-many-requests') {
      state.emailRateLimited = true;
      persistCooldownUntil(uid, Date.now() + VERIFY_RATE_LIMIT_COOLDOWN_MS);
      console.warn(`[AuthEmail] Firebase rate-limited verification request (${code}) for uid=${uidPrefix}… backoff=300s`);
    } else {
      state.emailRateLimited = false;
      console.warn(`[AuthEmail] Verification request rejected (${code}) for uid=${uidPrefix}…`);
    }
    return { ok: false, code, message, rateLimited: code === 'auth/too-many-requests' };
  } finally {
    verificationInFlightUids.delete(uid);
    state.emailRequestInFlight = false;
    notify();
  }
}

export async function sendVerificationEmailWithCooldown() {
  const res = await sendVerificationInternal(auth.currentUser);
  if (!res.ok) {
    const err = new Error(res.message);
    err.code = res.code;
    err.rateLimited = Boolean(res.rateLimited);
    throw err;
  }
  return res;
}

export async function refreshEmailVerificationStatus() {
  const user = auth.currentUser;
  if (!user) throw new Error('Please sign in first.');
  await user.reload();
  try {
    await user.getIdToken(true);
  } catch {}
  const verified = Boolean(auth.currentUser?.emailVerified);
  state.emailVerified = verified;
  if (state.claims) {
    state.claims = { ...state.claims, emailVerified: verified };
  }
  try {
    await syncUserDirectoryEntry(auth.currentUser || user);
  } catch {}
  notify();
  return verified;
}

export async function handleEmailVerificationActionCode(oobCode) {
  if (!oobCode || typeof oobCode !== 'string') {
    throw new Error('Missing verification code.');
  }
  try {
    await applyActionCode(auth, oobCode);
    if (auth.currentUser) {
      await refreshEmailVerificationStatus();
    }
    return { ok: true, message: 'Email verified successfully!' };
  } catch (err) {
    const code = err?.code || '';
    if (code === 'auth/expired-action-code') {
      throw new Error('This verification link has expired. Please request a new verification email.');
    }
    if (code === 'auth/invalid-action-code') {
      throw new Error('This verification link is invalid or has already been used.');
    }
    throw new Error(err?.message || 'Unable to verify email link.');
  }
}

export async function logoutUser() {
  const uid = auth.currentUser?.uid || state.user?.uid || '';
  if (uid) persistOtpChallenge(uid, '', 0);
  detachListeners();
  await signOut(auth);
  resetUserData();
  state.user = null;
  state.route = 'dashboard';
  if (window.location.hash) {
    window.history.replaceState(null, '', window.location.pathname);
  }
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

// ---------- Non-Sensitive Directory Sync (Metadata Only — Never Private Ledgers) ----------

async function syncUserDirectoryEntry(user) {
  const ref = doc(db, 'userDirectory', user.uid);
  const snap = await getDoc(ref);
  const displayName = cleanStr(state.profile?.displayName || user.displayName, 80) || 'PrasaTek SpendFlow User';
  const baseCurrency = normalizeCurrency(state.profile?.baseCurrency || DEFAULT_BASE_CURRENCY);
  const email = cleanStr(user.email, 160);

  if (snap.exists()) {
    const cur = snap.data();
    state.directoryEntry = { id: snap.id, ...cur };
    const upd = {
      displayName,
      baseCurrency,
      emailVerified: Boolean(user.emailVerified),
      platform: 'web',
      appVersion: cleanStr(APP_META.version, 24) || '2.6.0',
      syncHealth: state.syncStatus === 'error' ? 'degraded' : 'healthy',
      lastSeenAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    };
    if (email) upd.email = email;
    if (!cur.createdAt) upd.createdAt = serverTimestamp();
    if (!cur.userId) upd.userId = user.uid;
    await updateDoc(ref, upd);
  } else {
    const payload = {
      userId: user.uid,
      displayName,
      baseCurrency,
      emailVerified: Boolean(user.emailVerified),
      accountStatus: 'active',
      platform: 'web',
      appVersion: cleanStr(APP_META.version, 24) || '2.6.0',
      syncHealth: 'healthy',
      lastSeenAt: serverTimestamp(),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    };
    if (email) payload.email = email;
    await setDoc(ref, payload);
    state.directoryEntry = { id: user.uid, ...payload, accountStatus: 'active' };
  }
  notify();
}

export async function completeFirstLoginPasswordChange(newPassword) {
  const user = auth.currentUser;
  if (!user) throw new Error('Not signed in.');
  if (typeof newPassword !== 'string' || newPassword.length < 10 || !/[A-Za-z]/.test(newPassword) || !/\d/.test(newPassword)) {
    throw new Error('Use at least 10 characters including letters and numbers.');
  }
  await updatePassword(user, newPassword);
  await updateDoc(doc(db, 'userDirectory', user.uid), {
    mustChangePassword: false,
    updatedAt: serverTimestamp()
  });
  if (state.directoryEntry) {
    state.directoryEntry = { ...state.directoryEntry, mustChangePassword: false };
  }
  if (state.claims) {
    state.claims = { ...state.claims, mustChangePassword: false };
  }
  if (state.isSuperAdmin) {
    try {
      await writeAuditLog('ADMIN_PASSWORD_CHANGED', user.uid, 'Completed forced first-login password change');
    } catch {}
  }
  notify();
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

// ---------- Platform Listeners (Readable by Signed-In Users) ----------

function attachPlatformListeners(uid) {
  activeUnsubscribers.push(
    onSnapshot(doc(db, 'userDirectory', uid), (snap) => {
      state.directoryEntry = snap.exists() ? { id: snap.id, ...snap.data() } : state.directoryEntry;
      notify();
    }, () => {})
  );

  activeUnsubscribers.push(
    onSnapshot(doc(db, 'systemConfig', 'main'), (snap) => {
      state.systemConfig = snap.exists() ? { id: snap.id, ...snap.data() } : null;
      notify();
    }, () => {})
  );

  activeUnsubscribers.push(
    onSnapshot(collection(db, 'adminAnnouncements'), (snap) => {
      state.announcements = snap.docs
        .map((d) => ({ id: d.id, ...d.data() }))
        .sort((a, b) => Number(b.updatedAt?.toMillis?.() || 0) - Number(a.updatedAt?.toMillis?.() || 0));
      notify();
    }, () => {})
  );
}

// ---------- Super Admin Listeners (Attached ONLY When Custom Claim Is Verified) ----------

function attachAdminListeners() {
  detachAdminListeners();
  if (!state.isSuperAdmin) return;

  adminUnsubscribers.push(
    onSnapshot(collection(db, 'userDirectory'), (snap) => {
      state.adminUsers = snap.docs
        .map((d) => ({ id: d.id, ...d.data() }))
        .sort((a, b) => Number(b.lastSeenAt?.toMillis?.() || 0) - Number(a.lastSeenAt?.toMillis?.() || 0));
      notify();
    }, (err) => {
      console.warn('Admin userDirectory listener error:', err?.code || err?.message);
    })
  );

  adminUnsubscribers.push(
    onSnapshot(collection(db, 'auditLogs'), (snap) => {
      state.auditLogs = snap.docs
        .map((d) => ({ id: d.id, ...d.data() }))
        .sort((a, b) => Number(b.createdAt?.toMillis?.() || 0) - Number(a.createdAt?.toMillis?.() || 0));
      notify();
    }, (err) => {
      console.warn('Admin auditLogs listener error:', err?.code || err?.message);
    })
  );

  adminUnsubscribers.push(
    onSnapshot(collection(db, 'emailDeliveryLogs'), (snap) => {
      state.emailDeliveryLogs = snap.docs
        .map((d) => ({ id: d.id, ...d.data() }))
        .sort((a, b) => Number(b.createdAt?.toMillis?.() || 0) - Number(a.createdAt?.toMillis?.() || 0));
      notify();
    }, (err) => {
      console.warn('Admin emailDeliveryLogs listener error:', err?.code || err?.message);
    })
  );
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
  if (auth.currentUser) {
    try { await syncUserDirectoryEntry(auth.currentUser); } catch {}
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

// ---------- Super Admin Actions (Server-Enforced by firestore.rules Custom Claim) ----------

function requireSuperAdminClient() {
  const user = auth.currentUser;
  if (!user || !state.isSuperAdmin) {
    throw new Error('Verified administrator authorization is required for this action.');
  }
  return user;
}

export async function writeAuditLog(action, target, summary) {
  const user = requireSuperAdminClient();
  const id = generateId('log');
  const payload = {
    actorUid: user.uid,
    action: cleanStr(action, 64) || 'ADMIN_ACTION',
    target: cleanStr(target, 160) || 'system',
    summary: cleanStr(summary, 400) || 'Updated platform settings',
    createdAt: serverTimestamp()
  };
  const email = cleanStr(user.email, 160);
  if (email) payload.actorEmail = email;
  await setDoc(doc(db, 'auditLogs', id), payload);
}

export async function saveSystemConfig(input) {
  const user = requireSuperAdminClient();
  const ref = doc(db, 'systemConfig', 'main');
  const payload = {
    maintenanceMode: Boolean(input.maintenanceMode),
    maintenanceMessage: cleanStr(input.maintenanceMessage, 400) || 'System operational.',
    allowNewSignups: input.allowNewSignups !== false,
    minSupportedVersion: cleanStr(input.minSupportedVersion, 24) || '2.6.0',
    defaultCurrency: normalizeCurrency(input.defaultCurrency || DEFAULT_BASE_CURRENCY),
    featureFlags: {
      smsDetectionEnabled: input.featureFlags?.smsDetectionEnabled !== false,
      aiAssistantEnabled: input.featureFlags?.aiAssistantEnabled !== false,
      multiCurrencyEnabled: input.featureFlags?.multiCurrencyEnabled !== false
    },
    updatedByUid: user.uid,
    updatedAt: serverTimestamp()
  };
  const snap = await getDoc(ref);
  if (snap.exists()) {
    await updateDoc(ref, payload);
  } else {
    await setDoc(ref, payload);
  }
  await writeAuditLog(
    'SYSTEM_CONFIG_UPDATE',
    'systemConfig/main',
    `maintenanceMode=${payload.maintenanceMode}, allowNewSignups=${payload.allowNewSignups}, smsFlag=${payload.featureFlags.smsDetectionEnabled}, aiFlag=${payload.featureFlags.aiAssistantEnabled}`
  );
}

export async function sendAdminPasswordReset(email) {
  requireSuperAdminClient();
  const cleanEmail = cleanStr(email, 160);
  if (!cleanEmail || !cleanEmail.includes('@')) throw new Error('User has no valid email address.');
  await sendPasswordResetEmail(auth, cleanEmail);
  await writeAuditLog('PASSWORD_RESET_EMAIL', cleanEmail, `Sent password reset instructions to ${cleanEmail}`);
}

export async function saveAnnouncement(input, existingId = null) {
  const user = requireSuperAdminClient();
  const id = existingId && safeId(existingId) ? existingId : generateId('ann');
  const ref = doc(db, 'adminAnnouncements', id);
  const title = cleanStr(input.title, 100);
  const body = cleanStr(input.body, 500);
  if (!title || !body) throw new Error('Announcement title and message are required.');
  const severity = ['info', 'warn', 'success'].includes(input.severity) ? input.severity : 'info';
  const active = input.active !== false;

  const snap = await getDoc(ref);
  if (snap.exists()) {
    await updateDoc(ref, {
      title,
      body,
      severity,
      active,
      updatedAt: serverTimestamp()
    });
    await writeAuditLog('ANNOUNCEMENT_UPDATE', id, `Updated announcement: ${title} (active=${active})`);
  } else {
    await setDoc(ref, {
      title,
      body,
      severity,
      active,
      createdByUid: user.uid,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    await writeAuditLog('ANNOUNCEMENT_CREATE', id, `Created announcement: ${title}`);
  }
  return id;
}

export async function deleteAnnouncement(ann) {
  requireSuperAdminClient();
  if (!ann?.id || !safeId(ann.id)) return;
  await deleteDoc(doc(db, 'adminAnnouncements', ann.id));
  await writeAuditLog('ANNOUNCEMENT_DELETE', ann.id, `Deleted announcement: ${ann.title || ann.id}`);
}

export async function updateDirectoryUserStatus(targetUser, nextStatus, reason = '') {
  const user = requireSuperAdminClient();
  if (!targetUser?.id || !safeId(targetUser.id)) throw new Error('Invalid user record.');
  if (targetUser.id === user.uid && nextStatus === 'suspended') {
    throw new Error('You cannot suspend your own Super Admin account.');
  }
  const status = nextStatus === 'suspended' ? 'suspended' : 'active';
  const upd = {
    accountStatus: status,
    updatedAt: serverTimestamp()
  };
  const cleanReason = cleanStr(reason, 240);
  upd.suspendedReason = status === 'suspended' ? (cleanReason || 'Suspended by administrator') : '';
  await updateDoc(doc(db, 'userDirectory', targetUser.id), upd);
  await writeAuditLog(
    status === 'suspended' ? 'USER_SUSPEND' : 'USER_REACTIVATE',
    targetUser.id,
    `${status === 'suspended' ? 'Suspended' : 'Reactivated'} ${targetUser.email || targetUser.displayName || targetUser.id}`
  );
}

export async function updateDirectoryUserRoleNote(targetUser, roleNote) {
  requireSuperAdminClient();
  if (!targetUser?.id || !safeId(targetUser.id)) throw new Error('Invalid user record.');
  const note = cleanStr(roleNote, 60) || '';
  await updateDoc(doc(db, 'userDirectory', targetUser.id), {
    roleNote: note,
    updatedAt: serverTimestamp()
  });
  await writeAuditLog('USER_NOTE_UPDATE', targetUser.id, `Updated admin label for ${targetUser.email || targetUser.id}`);
}

export async function deleteDirectoryUser(targetUser) {
  const user = requireSuperAdminClient();
  if (!targetUser?.id || !safeId(targetUser.id)) return;
  if (targetUser.id === user.uid) throw new Error('You cannot remove your own directory entry.');
  await deleteDoc(doc(db, 'userDirectory', targetUser.id));
  await writeAuditLog('USER_DIRECTORY_DELETE', targetUser.id, `Removed directory metadata for ${targetUser.email || targetUser.id}`);
}

/**
 * PrasaTek SpendFlow — Main Web Application Controller
 * Connects Auth, Real-Time Sync, Hash Router, Modals, Theme, and All 22 Views.
 */

import { ACCOUNT_TYPES, APP_META, DEFAULT_ACCOUNT_ID, FREQUENCIES, NET_WORTH_CATEGORIES, PAYMENT_METHODS, PROFILE_TYPES, SUPPORTED_CURRENCIES } from './config.js';
import {
  completeFirstLoginPasswordChange,
  createTransfer,
  formatVerificationCooldown,
  getOtpExpiryRemaining,
  getVerificationCooldownRemaining,
  handleEmailVerificationActionCode,
  isOtpRequestInFlight,
  isVerificationRequestInFlight,
  loginAsGuest,
  loginWithEmail,
  loginWithGoogle,
  loginWithTemporaryAdmin,
  logoutUser,
  registerWithEmail,
  recordDebtPayment,
  saveAccount,
  saveBudget,
  saveCategory,
  saveDebt,
  saveFinanceProfile,
  saveGoal,
  saveNetWorthItem,
  saveRecurring,
  saveSubscription,
  saveTransaction,
  sendPasswordReset,
  softDeleteDoc,
  startAuthListener
} from './firebase-service.js';
import { destroyAllCharts } from './charts.js';
import { getAllCategories, getBaseCurrency, getScopedList, notify, pushToast, state, subscribe } from './state.js';
import {
  clearAndAppend,
  el,
  formatDateInput,
  formatMoney,
  parseDateInput,
  roundCurrency,
  validateNonNegativeNumber,
  validatePositiveNumber
} from './utils.js';
import { renderAccounts, renderDashboard, renderTransactions, renderTransfers } from './views-core.js';
import { renderBudgets, renderCalendar, renderCategories, renderDebts, renderGoals, renderNetWorth, renderSubscriptions } from './views-planning.js';
import { renderAiAssistant, renderAnalytics, renderCurrency, renderReports } from './views-insights.js';
import { applyTheme, renderProfile, renderReviewQueue, renderSecurity, renderSettings, renderSourceMapping } from './views-system.js';
import { renderAdminPanel } from './views-admin.js';

const root = document.getElementById('app-root');
let sidebarOpen = false;
let authMode = 'login'; // login | register | reset
let authError = '';
let authNotice = '';
let authBusy = false;

const NAV_GROUPS = [
  {
    label: 'Overview',
    items: [
      { id: 'dashboard', icon: '◈', title: 'Dashboard' },
      { id: 'accounts', icon: '▤', title: 'Accounts' },
      { id: 'transactions', icon: '≡', title: 'Transactions' },
      { id: 'transfers', icon: '⇄', title: 'Transfers' }
    ]
  },
  {
    label: 'Planning',
    items: [
      { id: 'budgets', icon: '◷', title: 'Budgets' },
      { id: 'goals', icon: '◎', title: 'Savings Goals' },
      { id: 'subscriptions', icon: '↻', title: 'Subscriptions' },
      { id: 'debts', icon: '⚖', title: 'Debts & Loans' },
      { id: 'net-worth', icon: '▲', title: 'Net Worth' },
      { id: 'categories', icon: '⊞', title: 'Categories' },
      { id: 'calendar', icon: '▦', title: 'Calendar' }
    ]
  },
  {
    label: 'Insights',
    items: [
      { id: 'analytics', icon: '◩', title: 'Analytics' },
      { id: 'reports', icon: '⎙', title: 'Reports' },
      { id: 'currency', icon: '¤', title: 'Currency & FX' },
      { id: 'assistant', icon: '✦', title: 'AI Assistant' }
    ]
  },
  {
    label: 'Android Companion',
    items: [
      { id: 'sources', icon: '⛨', title: 'Source Mapping' },
      { id: 'review', icon: '✓', title: 'Review Queue' }
    ]
  },
  {
    label: 'Account',
    items: [
      { id: 'profile', icon: '◉', title: 'Profile' },
      { id: 'settings', icon: '⚙', title: 'Settings' },
      { id: 'security', icon: '⛊', title: 'Security & Privacy' }
    ]
  }
];

const ADMIN_NAV_GROUP = {
  label: 'Administration',
  items: [
    { id: 'admin', icon: '⛨', title: 'Admin Panel' }
  ]
};

const ROUTE_TITLES = {
  ...Object.fromEntries(NAV_GROUPS.flatMap((g) => g.items.map((i) => [i.id, i.title]))),
  admin: 'Admin Panel'
};

function getVisibleNavGroups() {
  return state.isSuperAdmin ? [ADMIN_NAV_GROUP, ...NAV_GROUPS] : NAV_GROUPS;
}

function navigate(routeId) {
  if (routeId === 'admin' && !state.isSuperAdmin) {
    if (state.user && (state.claimVerifying || !state.claimVerified)) {
      state.route = 'admin';
      notify();
      return;
    }
    pushToast('Administrator authorization required to access Admin Panel.', 'warn');
    routeId = 'dashboard';
  }
  state.route = ROUTE_TITLES[routeId] ? routeId : 'dashboard';
  sidebarOpen = false;
  destroyAllCharts();
  if (window.location.hash !== `#/${state.route}`) {
    window.history.replaceState(null, '', `#/${state.route}`);
  }
  notify();
  window.scrollTo({ top: 0, behavior: 'auto' });
}

function readRouteFromHash() {
  const clean = (window.location.hash || '').replace(/^#\/?/, '').trim();
  if (clean === 'admin' && state.claimVerified && !state.isSuperAdmin) {
    state.route = 'dashboard';
    window.history.replaceState(null, '', '#/dashboard');
    pushToast('Administrator authorization required to access Admin Panel.', 'warn');
    return;
  }
  if (ROUTE_TITLES[clean]) state.route = clean;
}

window.addEventListener('hashchange', () => {
  readRouteFromHash();
  destroyAllCharts();
  notify();
});

window.addEventListener('online', () => {
  state.online = true;
  state.syncStatus = 'synced';
  pushToast('Back online — syncing changes');
});

window.addEventListener('offline', () => {
  state.online = false;
  state.syncStatus = 'offline';
  pushToast('You are offline — changes queue automatically', 'warn');
});

window.matchMedia?.('(prefers-color-scheme: dark)').addEventListener('change', () => {
  const pref = state.profile?.themeMode || state.theme || 'system';
  if (pref === 'system') applyTheme('system');
});

// ---------- Actions & Modals ----------

const actions = {
  navigate,
  async deleteRecord(colName, item, promptText) {
    if (!window.confirm(promptText)) return;
    try {
      await softDeleteDoc(colName, item);
      pushToast('Record deleted & synced');
    } catch (err) {
      pushToast(err.message, 'error');
    }
  },
  openTxModal(existing = null, defaultType = 'expense') {
    const accounts = getScopedList(state.accounts).filter((a) => !a.archived);
    const categories = getAllCategories();
    const baseCur = getBaseCurrency();
    const typeSel = el('select', { className: 'select' }, [
      el('option', { value: 'expense', selected: (existing?.type || defaultType) === 'expense', text: 'Expense' }),
      el('option', { value: 'income', selected: (existing?.type || defaultType) === 'income', text: 'Income' })
    ]);
    const catSel = el('select', { className: 'select' });
    const populateCats = () => {
      const list = categories.filter((c) => c.type === typeSel.value);
      catSel.replaceChildren(...list.map((c) => el('option', { value: c.id, selected: existing?.categoryId === c.id, text: c.name })));
    };
    typeSel.addEventListener('change', populateCats);
    populateCats();

    const amtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', min: '0.01', required: true, value: existing?.amount ?? '', placeholder: '0.00' });
    const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: (existing?.currency || baseCur) === c.code, text: `${c.code} (${c.symbol})` })));
    const accSel = el('select', { className: 'select' }, [
      ...(accounts.length ? accounts.map((a) => el('option', { value: a.id, selected: existing?.accountId === a.id, text: `${a.name} (${a.currency})` })) : [el('option', { value: DEFAULT_ACCOUNT_ID, text: 'Default Cash Account' })])
    ]);
    const dateIn = el('input', { className: 'input', type: 'date', value: formatDateInput(existing?.transactionDateMillis || Date.now()) });
    const paySel = el('select', { className: 'select' }, PAYMENT_METHODS.map((pm) => el('option', { value: pm, selected: (existing?.paymentMethod || 'Card') === pm, text: pm })));
    const noteIn = el('input', { className: 'input', maxlength: '500', value: existing?.note || '', placeholder: 'Merchant or note' });

    openFormModal(existing ? 'Edit Transaction' : `Add ${defaultType === 'income' ? 'Income' : 'Expense'}`, [
      formRow('Type', typeSel, 'Category', catSel),
      formRow('Amount', amtIn, 'Currency', curSel),
      formRow('Account', accSel, 'Date', dateIn),
      formRow('Payment Method', paySel, 'Merchant / Note', noteIn)
    ], async () => {
      const amt = validatePositiveNumber(amtIn.value);
      if (!amt) throw new Error('Enter a valid positive amount.');
      const chosenCat = categories.find((c) => c.id === catSel.value);
      await saveTransaction({
        ...existing,
        type: typeSel.value,
        amount: amt,
        currency: curSel.value,
        accountId: accSel.value,
        categoryId: chosenCat?.id || (typeSel.value === 'income' ? 'inc_other' : 'exp_other'),
        categoryName: chosenCat?.name || 'Other',
        paymentMethod: paySel.value,
        note: noteIn.value,
        transactionDateMillis: parseDateInput(dateIn.value)
      }, existing?.id || null);
      pushToast(existing ? 'Transaction updated' : 'Transaction saved & synced');
    });
  },
  openAccountModal(existing = null) {
    const baseCur = getBaseCurrency();
    const nameIn = el('input', { className: 'input', maxlength: '80', required: true, value: existing?.name || '', placeholder: 'e.g. ComBank Savings' });
    const typeSel = el('select', { className: 'select' }, ACCOUNT_TYPES.map((t) => el('option', { value: t.value, selected: (existing?.type || 'bank') === t.value, text: t.label })));
    const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: (existing?.currency || baseCur) === c.code, text: `${c.code} (${c.symbol})` })));
    const balIn = el('input', { className: 'input mono', type: 'number', step: '0.01', value: existing?.initialBalance ?? '0' });
    const instIn = el('input', { className: 'input', maxlength: '80', value: existing?.institutionName || '', placeholder: 'Bank or provider (optional)' });
    const colorIn = el('input', { className: 'input', type: 'color', value: existing?.colorHex || '#047857' });

    openFormModal(existing ? 'Edit Account' : 'Add Financial Account', [
      formRow('Account Name', nameIn, 'Account Type', typeSel),
      formRow('Currency', curSel, 'Opening Balance', balIn),
      formRow('Institution', instIn, 'Color', colorIn)
    ], async () => {
      if (!nameIn.value.trim()) throw new Error('Account name is required.');
      const bal = Number(balIn.value);
      if (!Number.isFinite(bal)) throw new Error('Enter a valid opening balance.');
      await saveAccount({
        ...existing,
        name: nameIn.value,
        type: typeSel.value,
        currency: curSel.value,
        initialBalance: bal,
        institutionName: instIn.value,
        colorHex: colorIn.value,
        iconKey: typeSel.value
      }, existing?.id || null);
      pushToast(existing ? 'Account updated' : 'Account created & synced');
    });
  },
  openReconcileModal(summary) {
    const stmtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', value: String(summary.currentBalance) });
    const diffOut = el('div', { className: 'text-sm fw-600' });
    const updateDiff = () => {
      const s = Number(stmtIn.value);
      if (!Number.isFinite(s)) { diffOut.textContent = ''; return; }
      const d = roundCurrency(s - summary.currentBalance, summary.account.currency);
      diffOut.textContent = Math.abs(d) < 0.01
        ? 'Balanced — no adjustment needed.'
        : `Difference: ${formatMoney(d, summary.account.currency, { signed: true })} (will record ${d >= 0 ? 'income' : 'expense'} adjustment)`;
    };
    stmtIn.addEventListener('input', updateDiff);
    updateDiff();
    openFormModal(`Reconcile: ${summary.account.name}`, [
      el('div', { className: 'text-sm text-muted', text: `Current Ledger Balance: ${formatMoney(summary.currentBalance, summary.account.currency)}` }),
      el('div', { className: 'field' }, [el('label', { text: `Bank Statement Balance (${summary.account.currency})` }), stmtIn]),
      diffOut
    ], async () => {
      const s = Number(stmtIn.value);
      if (!Number.isFinite(s)) throw new Error('Enter a valid statement balance.');
      const d = roundCurrency(s - summary.currentBalance, summary.account.currency);
      if (Math.abs(d) < 0.01) { pushToast('Account is already balanced'); return; }
      await saveTransaction({
        type: d >= 0 ? 'income' : 'expense',
        amount: Math.abs(d),
        currency: summary.account.currency,
        accountId: summary.account.id,
        categoryId: d >= 0 ? 'inc_other' : 'exp_other',
        categoryName: 'Reconciliation',
        note: `Statement reconciliation to ${formatMoney(s, summary.account.currency)}`,
        paymentMethod: 'Other',
        transactionDateMillis: Date.now()
      });
      pushToast('Reconciliation adjustment saved');
    });
  },
  openTransferModal() {
    const accounts = getScopedList(state.accounts).filter((a) => !a.archived);
    if (accounts.length < 2) { pushToast('Add at least two accounts first.', 'warn'); return; }
    const fromSel = el('select', { className: 'select' }, accounts.map((a) => el('option', { value: a.id, text: `${a.name} (${a.currency})` })));
    const toSel = el('select', { className: 'select' }, accounts.map((a, i) => el('option', { value: a.id, selected: i === 1, text: `${a.name} (${a.currency})` })));
    const amtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', min: '0.01', placeholder: '0.00' });
    const rateIn = el('input', { className: 'input mono', type: 'number', step: '0.0001', placeholder: 'Auto FX if blank' });
    const dateIn = el('input', { className: 'input', type: 'date', value: formatDateInput() });
    const noteIn = el('input', { className: 'input', maxlength: '300', placeholder: 'Optional transfer note' });

    openFormModal('New Account Transfer', [
      formRow('From Account', fromSel, 'To Account', toSel),
      formRow('Amount', amtIn, 'Custom FX Rate (Optional)', rateIn),
      formRow('Date', dateIn, 'Note', noteIn)
    ], async () => {
      const amt = validatePositiveNumber(amtIn.value);
      if (!amt) throw new Error('Enter a valid positive amount.');
      await createTransfer({
        fromAccountId: fromSel.value,
        toAccountId: toSel.value,
        amount: amt,
        manualRate: rateIn.value ? Number(rateIn.value) : null,
        transferDateMillis: parseDateInput(dateIn.value),
        note: noteIn.value
      });
      pushToast('Transfer completed & synced');
    });
  },
  openBudgetModal(existing = null) {
    const baseCur = getBaseCurrency();
    const expCats = [{ id: 'all', name: 'All Expenses' }, ...getAllCategories().filter((c) => c.type === 'expense')];
    const nameIn = el('input', { className: 'input', maxlength: '80', value: existing?.name || '', placeholder: 'e.g. Monthly Food' });
    const catSel = el('select', { className: 'select' }, expCats.map((c) => el('option', { value: c.id, selected: existing?.categoryId === c.id, text: c.name })));
    const amtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', min: '0.01', value: existing?.amount ?? '' });
    const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: (existing?.currency || baseCur) === c.code, text: c.code })));
    const perSel = el('select', { className: 'select' }, ['monthly', 'weekly', 'custom'].map((p) => el('option', { value: p, selected: (existing?.period || 'monthly') === p, text: p.toUpperCase() })));
    const alertIn = el('input', { className: 'input', type: 'number', min: '1', max: '100', value: existing?.alertThresholdPercent ?? 80 });
    const startIn = el('input', { className: 'input', type: 'date', value: formatDateInput(existing?.startDateMillis || new Date(new Date().getFullYear(), new Date().getMonth(), 1).getTime()) });
    const endIn = el('input', { className: 'input', type: 'date', value: formatDateInput(existing?.endDateMillis || new Date(new Date().getFullYear(), new Date().getMonth() + 1, 0).getTime()) });

    openFormModal(existing ? 'Edit Budget' : 'Add Budget', [
      formRow('Budget Name', nameIn, 'Category', catSel),
      formRow('Limit Amount', amtIn, 'Currency', curSel),
      formRow('Period', perSel, 'Alert Threshold (%)', alertIn),
      formRow('Start Date', startIn, 'End Date', endIn)
    ], async () => {
      const amt = validatePositiveNumber(amtIn.value);
      if (!amt) throw new Error('Enter a valid positive limit.');
      const cat = expCats.find((c) => c.id === catSel.value);
      await saveBudget({
        ...existing,
        name: nameIn.value || cat?.name || 'Budget',
        categoryId: cat?.id || 'all',
        categoryName: cat?.name || 'All Expenses',
        amount: amt,
        currency: curSel.value,
        period: perSel.value,
        alertThresholdPercent: Number(alertIn.value) || 80,
        startDateMillis: parseDateInput(startIn.value),
        endDateMillis: parseDateInput(endIn.value)
      }, existing?.id || null);
      pushToast(existing ? 'Budget updated' : 'Budget created');
    });
  },
  openGoalModal(existing = null) {
    const baseCur = getBaseCurrency();
    const nameIn = el('input', { className: 'input', maxlength: '80', value: existing?.name || '', placeholder: 'e.g. Emergency Fund' });
    const targetIn = el('input', { className: 'input mono', type: 'number', step: '0.01', min: '0.01', value: existing?.targetAmount ?? '' });
    const curAmtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', min: '0', value: existing?.currentAmount ?? '0' });
    const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: (existing?.currency || baseCur) === c.code, text: c.code })));
    const deadIn = el('input', { className: 'input', type: 'date', value: formatDateInput(existing?.deadlineMillis || Date.now() + 90 * 86_400_000) });

    openFormModal(existing ? 'Edit Savings Goal' : 'Add Savings Goal', [
      el('div', { className: 'field' }, [el('label', { text: 'Goal Name' }), nameIn]),
      formRow('Target Amount', targetIn, 'Current Saved', curAmtIn),
      formRow('Currency', curSel, 'Target Date', deadIn)
    ], async () => {
      const target = validatePositiveNumber(targetIn.value);
      const current = validateNonNegativeNumber(curAmtIn.value);
      if (!target || current === null) throw new Error('Enter valid positive amounts.');
      await saveGoal({
        ...existing,
        name: nameIn.value || 'Savings Goal',
        targetAmount: target,
        currentAmount: current,
        currency: curSel.value,
        deadlineMillis: parseDateInput(deadIn.value)
      }, existing?.id || null);
      pushToast('Savings goal saved');
    });
  },
  openGoalContributeModal(goal) {
    const amtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', min: '0.01', placeholder: '0.00' });
    openFormModal(`Contribute to ${goal.name}`, [
      el('div', { className: 'field' }, [el('label', { text: `Contribution Amount (${goal.currency})` }), amtIn])
    ], async () => {
      const add = validatePositiveNumber(amtIn.value);
      if (!add) throw new Error('Enter a valid amount.');
      await saveGoal({ ...goal, currentAmount: Number(goal.currentAmount || 0) + add }, goal.id);
      pushToast('Contribution added to goal');
    });
  },
  openSubscriptionModal(existing = null) {
    const baseCur = getBaseCurrency();
    const accounts = getScopedList(state.accounts);
    const nameIn = el('input', { className: 'input', maxlength: '80', value: existing?.name || '', placeholder: 'e.g. Netflix, Fiber Internet' });
    const amtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', value: existing?.amount ?? '' });
    const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: (existing?.currency || baseCur) === c.code, text: c.code })));
    const freqSel = el('select', { className: 'select' }, FREQUENCIES.map((f) => el('option', { value: f.value, selected: (existing?.billingFrequency || 'monthly') === f.value, text: f.label })));
    const statusSel = el('select', { className: 'select' }, ['active', 'paused', 'cancelled'].map((s) => el('option', { value: s, selected: (existing?.status || 'active') === s, text: s.toUpperCase() })));
    const nextIn = el('input', { className: 'input', type: 'date', value: formatDateInput(existing?.nextRenewalMillis || Date.now()) });
    const accSel = el('select', { className: 'select' }, accounts.length ? accounts.map((a) => el('option', { value: a.id, selected: existing?.accountId === a.id, text: a.name })) : [el('option', { value: DEFAULT_ACCOUNT_ID, text: 'Default Account' })]);

    openFormModal(existing ? 'Edit Subscription' : 'Add Subscription', [
      el('div', { className: 'field' }, [el('label', { text: 'Service Name' }), nameIn]),
      formRow('Amount', amtIn, 'Currency', curSel),
      formRow('Billing Cycle', freqSel, 'Status', statusSel),
      formRow('Next Renewal', nextIn, 'Account', accSel)
    ], async () => {
      const amt = validatePositiveNumber(amtIn.value);
      if (!amt) throw new Error('Enter a valid amount.');
      await saveSubscription({
        ...existing,
        name: nameIn.value,
        amount: amt,
        currency: curSel.value,
        billingFrequency: freqSel.value,
        status: statusSel.value,
        nextRenewalMillis: parseDateInput(nextIn.value),
        accountId: accSel.value,
        intervalDays: FREQUENCIES.find((f) => f.value === freqSel.value)?.days || 30
      }, existing?.id || null);
      pushToast('Subscription saved');
    });
  },
  openRecurringModal(existing = null) {
    const baseCur = getBaseCurrency();
    const accounts = getScopedList(state.accounts);
    const cats = getAllCategories();
    const typeSel = el('select', { className: 'select' }, [
      el('option', { value: 'expense', selected: (existing?.type || 'expense') === 'expense', text: 'Expense' }),
      el('option', { value: 'income', selected: existing?.type === 'income', text: 'Income' })
    ]);
    const catSel = el('select', { className: 'select' }, cats.map((c) => el('option', { value: c.id, selected: existing?.categoryId === c.id, text: `${c.name} (${c.type})` })));
    const amtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', value: existing?.amount ?? '' });
    const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: (existing?.currency || baseCur) === c.code, text: c.code })));
    const freqSel = el('select', { className: 'select' }, FREQUENCIES.map((f) => el('option', { value: f.value, selected: (existing?.frequency || 'monthly') === f.value, text: f.label })));
    const dueIn = el('input', { className: 'input', type: 'date', value: formatDateInput(existing?.nextDueDateMillis || Date.now()) });
    const accSel = el('select', { className: 'select' }, accounts.length ? accounts.map((a) => el('option', { value: a.id, selected: existing?.accountId === a.id, text: a.name })) : [el('option', { value: DEFAULT_ACCOUNT_ID, text: 'Default Account' })]);
    const noteIn = el('input', { className: 'input', maxlength: '500', value: existing?.note || '', placeholder: 'Label / description' });

    openFormModal(existing ? 'Edit Recurring Rule' : 'Add Recurring Rule', [
      formRow('Type', typeSel, 'Category', catSel),
      formRow('Amount', amtIn, 'Currency', curSel),
      formRow('Frequency', freqSel, 'Next Due Date', dueIn),
      formRow('Account', accSel, 'Note', noteIn)
    ], async () => {
      const amt = validatePositiveNumber(amtIn.value);
      if (!amt) throw new Error('Enter a valid amount.');
      const cat = cats.find((c) => c.id === catSel.value);
      await saveRecurring({
        ...existing,
        type: typeSel.value,
        amount: amt,
        currency: curSel.value,
        categoryId: cat?.id || 'exp_other',
        categoryName: cat?.name || 'Other',
        frequency: freqSel.value,
        intervalDays: FREQUENCIES.find((f) => f.value === freqSel.value)?.days || 30,
        nextDueDateMillis: parseDateInput(dueIn.value),
        accountId: accSel.value,
        note: noteIn.value
      }, existing?.id || null);
      pushToast('Recurring rule saved');
    });
  },
  openDebtModal(existing = null) {
    const baseCur = getBaseCurrency();
    const personIn = el('input', { className: 'input', maxlength: '80', value: existing?.personName || '', placeholder: 'Person or institution' });
    const dirSel = el('select', { className: 'select' }, [
      el('option', { value: 'lent', selected: (existing?.direction || 'lent') === 'lent', text: 'Money Lent (Owed to me)' }),
      el('option', { value: 'borrowed', selected: existing?.direction === 'borrowed', text: 'Money Borrowed (I owe)' })
    ]);
    const prinIn = el('input', { className: 'input mono', type: 'number', step: '0.01', value: existing?.principalAmount ?? '' });
    const paidIn = el('input', { className: 'input mono', type: 'number', step: '0.01', value: existing?.paidAmount ?? '0' });
    const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: (existing?.currency || baseCur) === c.code, text: c.code })));
    const dueIn = el('input', { className: 'input', type: 'date', value: existing?.dueDateMillis ? formatDateInput(existing.dueDateMillis) : '' });

    openFormModal(existing ? 'Edit Debt / Loan' : 'Add Debt / Loan', [
      formRow('Person / Entity', personIn, 'Direction', dirSel),
      formRow('Principal Amount', prinIn, 'Already Paid', paidIn),
      formRow('Currency', curSel, 'Due Date (Optional)', dueIn)
    ], async () => {
      const p = validatePositiveNumber(prinIn.value);
      const paid = validateNonNegativeNumber(paidIn.value);
      if (!p || paid === null) throw new Error('Enter valid amounts.');
      await saveDebt({
        ...existing,
        personName: personIn.value,
        direction: dirSel.value,
        principalAmount: p,
        paidAmount: paid,
        currency: curSel.value,
        dueDateMillis: dueIn.value ? parseDateInput(dueIn.value) : 0
      }, existing?.id || null);
      pushToast('Debt record saved');
    });
  },
  openDebtPaymentModal(debt) {
    const rem = Math.max(0, Number(debt.principalAmount) - Number(debt.paidAmount || 0));
    const amtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', value: String(rem) });
    const noteIn = el('input', { className: 'input', maxlength: '300', placeholder: 'Optional note' });
    openFormModal(`Record Payment — ${debt.personName}`, [
      formRow(`Amount (${debt.currency})`, amtIn, 'Note', noteIn)
    ], async () => {
      const amt = validatePositiveNumber(amtIn.value);
      if (!amt) throw new Error('Enter a valid positive payment.');
      await recordDebtPayment(debt, amt, noteIn.value, debt.accountId);
      pushToast('Repayment recorded');
    });
  },
  openNetWorthModal(existing = null) {
    const baseCur = getBaseCurrency();
    const nameIn = el('input', { className: 'input', maxlength: '80', value: existing?.name || '', placeholder: 'e.g. Fixed Deposit, Vehicle' });
    const catSel = el('select', { className: 'select' }, NET_WORTH_CATEGORIES.map((c) => el('option', { value: c.value, selected: existing?.category === c.value, text: `${c.label} (${c.type})` })));
    const amtIn = el('input', { className: 'input mono', type: 'number', step: '0.01', min: '0', value: existing?.amount ?? '' });
    const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: (existing?.currency || baseCur) === c.code, text: c.code })));
    const noteIn = el('input', { className: 'input', maxlength: '300', value: existing?.note || '', placeholder: 'Optional note' });

    openFormModal(existing ? 'Edit Asset / Liability' : 'Add Asset / Liability', [
      el('div', { className: 'field' }, [el('label', { text: 'Name' }), nameIn]),
      formRow('Category', catSel, 'Value', amtIn),
      formRow('Currency', curSel, 'Note', noteIn)
    ], async () => {
      const amt = validateNonNegativeNumber(amtIn.value);
      if (amt === null) throw new Error('Enter a valid non-negative value.');
      const catMeta = NET_WORTH_CATEGORIES.find((c) => c.value === catSel.value);
      await saveNetWorthItem({
        ...existing,
        name: nameIn.value,
        category: catSel.value,
        itemType: catMeta?.type || 'asset',
        amount: amt,
        currency: curSel.value,
        note: noteIn.value
      }, existing?.id || null);
      pushToast('Net worth item saved');
    });
  },
  openCategoryModal(existing = null) {
    const nameIn = el('input', { className: 'input', maxlength: '60', value: existing?.name || '', placeholder: 'e.g. Pet Care' });
    const typeSel = el('select', { className: 'select' }, [
      el('option', { value: 'expense', selected: (existing?.type || 'expense') === 'expense', text: 'Expense' }),
      el('option', { value: 'income', selected: existing?.type === 'income', text: 'Income' })
    ]);
    const colorIn = el('input', { className: 'input', type: 'color', value: existing?.colorHex || '#10B981' });

    openFormModal(existing ? 'Edit Category' : 'Add Custom Category', [
      el('div', { className: 'field' }, [el('label', { text: 'Category Name' }), nameIn]),
      formRow('Type', typeSel, 'Color', colorIn)
    ], async () => {
      if (!nameIn.value.trim()) throw new Error('Category name is required.');
      await saveCategory({ ...existing, name: nameIn.value, type: typeSel.value, colorHex: colorIn.value, iconKey: 'category' }, existing?.id || null);
      pushToast('Category saved & synced');
    });
  },
  openWorkspaceModal() {
    const baseCur = getBaseCurrency();
    const nameIn = el('input', { className: 'input', maxlength: '60', placeholder: 'e.g. Business, Family' });
    const typeSel = el('select', { className: 'select' }, PROFILE_TYPES.map((t) => el('option', { value: t.value, text: t.label })));
    const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: c.code === baseCur, text: c.code })));
    openFormModal('Add Finance Workspace', [
      el('div', { className: 'field' }, [el('label', { text: 'Workspace Name' }), nameIn]),
      formRow('Type', typeSel, 'Default Currency', curSel)
    ], async () => {
      if (!nameIn.value.trim()) throw new Error('Enter a workspace name.');
      await saveFinanceProfile({ name: nameIn.value, profileType: typeSel.value, defaultCurrency: curSel.value, colorHex: '#10B981' });
      pushToast('Workspace created');
    });
  }
};

function formRow(labelA, inputA, labelB, inputB) {
  return el('div', { className: 'form-grid' }, [
    el('div', { className: 'field' }, [el('label', { text: labelA }), inputA]),
    el('div', { className: 'field' }, [el('label', { text: labelB }), inputB])
  ]);
}

function openFormModal(title, fields, onSubmit) {
  const errEl = el('div', { className: 'form-error hidden' });
  const submitBtn = el('button', { type: 'submit', className: 'btn btn-primary', text: 'Save' });
  let closed = false;
  const closeModal = () => {
    if (closed) return;
    closed = true;
    document.removeEventListener('keydown', onKeyDown);
    backdrop.remove();
  };
  const onKeyDown = (e) => {
    if (e.key === 'Escape') closeModal();
  };
  const backdrop = el('div', { className: 'modal-backdrop', role: 'dialog', 'aria-modal': 'true', 'aria-label': title, onClick: (e) => { if (e.target === backdrop) closeModal(); } }, [
    el('div', { className: 'modal-sheet' }, [
      el('div', { className: 'modal-header' }, [
        el('h2', { text: title }),
        el('button', { type: 'button', className: 'btn-icon', 'aria-label': 'Close', text: '✕', onClick: closeModal })
      ]),
      el('form', {
        className: 'flex-col gap-3',
        onSubmit: async (e) => {
          e.preventDefault();
          errEl.classList.add('hidden');
          submitBtn.disabled = true;
          try {
            await onSubmit();
            closeModal();
          } catch (err) {
            errEl.textContent = err?.message || 'Could not save changes.';
            errEl.classList.remove('hidden');
            submitBtn.disabled = false;
          }
        }
      }, [
        ...fields,
        errEl,
        el('div', { className: 'flex gap-2 mt-2', style: { justifyContent: 'flex-end' } }, [
          el('button', { type: 'button', className: 'btn btn-outline', text: 'Cancel', onClick: closeModal }),
          submitBtn
        ])
      ])
    ])
  ]);
  document.addEventListener('keydown', onKeyDown);
  document.body.appendChild(backdrop);
}

// ---------- Auth Screen ----------

function renderAuthView() {
  const nameIn = el('input', { className: 'input', type: 'text', placeholder: 'Your full name', autocomplete: 'name' });
  const emailIn = el('input', { className: 'input', type: 'email', placeholder: 'you@example.com', required: true, autocomplete: 'email' });
  const passIn = el('input', { className: 'input', type: 'password', placeholder: 'Password', required: authMode !== 'reset', autocomplete: authMode === 'register' ? 'new-password' : 'current-password' });

  const handleSubmit = async (e) => {
    e.preventDefault();
    authError = '';
    authNotice = '';
    authBusy = true;
    notify();
    try {
      if (authMode === 'login') {
        await loginWithEmail(emailIn.value, passIn.value);
      } else if (authMode === 'temp-admin') {
        await loginWithTemporaryAdmin(emailIn.value, passIn.value);
        authMode = 'login';
      } else if (authMode === 'register') {
        if (passIn.value.length < 6) throw new Error('Password must be at least 6 characters.');
        await registerWithEmail(nameIn.value, emailIn.value, passIn.value);
      } else {
        await sendPasswordReset(emailIn.value);
        authNotice = 'Password reset email sent. Check your inbox.';
      }
    } catch (err) {
      authError = mapAuthError(err);
    } finally {
      if (authMode === 'temp-admin') passIn.value = '';
      authBusy = false;
      notify();
    }
  };

  const authHeading = authMode === 'login'
    ? 'Sign in to your account'
    : authMode === 'register'
      ? 'Create your account'
      : authMode === 'temp-admin'
        ? 'Temporary Admin Sign In'
        : 'Reset password';
  const authSubtitle = authMode === 'temp-admin'
    ? 'Server-verified temporary Super Admin access (available only when enabled).'
    : 'Access your synchronized PrasaTek SpendFlow ledger.';
  const submitLabel = authBusy
    ? 'Please wait…'
    : authMode === 'login'
      ? 'Sign In'
      : authMode === 'register'
        ? 'Create Account & Send Code'
        : authMode === 'temp-admin'
          ? 'Sign In as Temp Admin'
          : 'Send Reset Link';

  return el('div', { className: 'auth-screen' }, [
    el('div', { className: 'auth-hero' }, [
      el('div', { className: 'brand-lockup' }, [
        el('img', { className: 'brand-logo brand-logo-lg', src: 'assets/logo.jpg', alt: `${APP_META.name} Logo` }),
        el('div', {}, [
          el('div', { className: 'fw-800', style: { fontSize: '1.45rem' }, text: APP_META.name }),
          el('div', { className: 'text-sm', style: { color: '#94B5AC' }, text: APP_META.tagline })
        ])
      ]),
      el('h1', { style: { margin: '8px 0 0', fontSize: 'clamp(1.6rem, 3.2vw, 2.3rem)', lineHeight: '1.2' }, text: 'One unified platform for Android and Web.' }),
      el('p', { style: { margin: 0, color: '#A7C7BE', maxWidth: '460px' }, text: 'Sign in with the exact same Firebase account you use on Android to access live-synced balances, transactions, budgets, goals, and multi-currency reports.' }),
      el('div', { className: 'auth-hero-features' }, [
        el('div', { className: 'auth-feature-item' }, [el('span', { text: '✓' }), el('span', { text: 'Real-time two-way sync with Android Room + Firestore' })]),
        el('div', { className: 'auth-feature-item' }, [el('span', { text: '✓' }), el('span', { text: 'LKR default with 31 global currencies & preserved FX history' })]),
        el('div', { className: 'auth-feature-item' }, [el('span', { text: '✓' }), el('span', { text: 'Zero-trust UID ownership security rules' })])
      ])
    ]),
    el('div', { className: 'auth-panel' }, [
      el('div', { className: 'auth-card' }, [
        el('h2', { style: { margin: 0, fontSize: '1.35rem', fontWeight: '800' }, text: authHeading }),
        el('p', { className: 'text-sm text-muted', style: { margin: '4px 0 0' }, text: authSubtitle }),
        el('div', { className: 'auth-tabs' }, [
          el('button', { type: 'button', className: `auth-tab ${authMode === 'login' ? 'active' : ''}`, text: 'Sign In', onClick: () => { authMode = 'login'; authError = ''; authNotice = ''; notify(); } }),
          el('button', { type: 'button', className: `auth-tab ${authMode === 'register' ? 'active' : ''}`, text: 'Register', onClick: () => { authMode = 'register'; authError = ''; authNotice = ''; notify(); } })
        ]),
        authError ? el('div', { className: 'form-error mb-3', text: authError }) : null,
        authNotice ? el('div', { className: 'form-success mb-3', text: authNotice }) : null,
        el('form', { className: 'flex-col gap-3', onSubmit: handleSubmit }, [
          authMode === 'register' ? el('div', { className: 'field' }, [el('label', { text: 'Full Name' }), nameIn]) : null,
          el('div', { className: 'field' }, [el('label', { text: 'Email Address' }), emailIn]),
          authMode !== 'reset' ? el('div', { className: 'field' }, [el('label', { text: 'Password' }), passIn]) : null,
          el('button', { type: 'submit', className: 'btn btn-primary w-full', disabled: authBusy, text: submitLabel })
        ]),
        authMode === 'login' ? el('div', { className: 'mt-2', style: { textAlign: 'right' } }, [
          el('button', { type: 'button', className: 'btn btn-sm', style: { color: 'var(--primary)', background: 'transparent' }, text: 'Forgot password?', onClick: () => { authMode = 'reset'; authError = ''; notify(); } })
        ]) : el('div', { className: 'mt-2', style: { textAlign: 'center' } }, [
          el('button', { type: 'button', className: 'btn btn-sm', style: { color: 'var(--primary)', background: 'transparent' }, text: 'Back to Sign In', onClick: () => { authMode = 'login'; authError = ''; notify(); } })
        ]),
        el('div', { className: 'auth-divider', text: 'OR' }),
        el('button', {
          type: 'button',
          className: 'btn btn-outline w-full mb-2',
          disabled: authBusy,
          text: 'Continue with Google',
          onClick: async () => {
            authError = ''; authBusy = true; notify();
            try { await loginWithGoogle(); } catch (err) { authError = mapAuthError(err); } finally { authBusy = false; notify(); }
          }
        }),
        el('button', {
          type: 'button',
          className: 'btn btn-secondary w-full',
          disabled: authBusy,
          text: 'Try as Guest',
          onClick: async () => {
            authError = ''; authBusy = true; notify();
            try { await loginAsGuest(); } catch (err) { authError = mapAuthError(err); } finally { authBusy = false; notify(); }
          }
        }),
        authMode !== 'temp-admin' ? el('div', { className: 'mt-3', style: { textAlign: 'center' } }, [
          el('button', {
            type: 'button',
            className: 'btn btn-sm',
            style: { color: 'var(--text-muted)', background: 'transparent', fontSize: '0.8rem' },
            disabled: authBusy,
            text: 'Temporary Admin Sign In',
            onClick: () => { authMode = 'temp-admin'; authError = ''; authNotice = ''; notify(); }
          })
        ]) : null
      ])
    ])
  ]);
}

function mapAuthError(err) {
  const code = err?.code || '';
  if (code.includes('invalid-credential') || code.includes('wrong-password')) return 'Invalid email or password.';
  if (code.includes('email-already-in-use')) return 'An account with this email already exists.';
  if (code.includes('weak-password')) return 'Password must be at least 6 characters.';
  if (code.includes('popup-closed-by-user')) return 'Google sign-in window was closed.';
  if (code.includes('operation-not-allowed')) return 'This sign-in provider is disabled in Firebase Console.';
  return err?.message || 'Authentication failed. Please try again.';
}

// ---------- App Shell ----------

function renderCurrentPage() {
  switch (state.route) {
    case 'admin': return renderAdminPanel(actions);
    case 'accounts': return renderAccounts(actions);
    case 'transactions': return renderTransactions(actions);
    case 'transfers': return renderTransfers(actions);
    case 'budgets': return renderBudgets(actions);
    case 'goals': return renderGoals(actions);
    case 'subscriptions': return renderSubscriptions(actions);
    case 'debts': return renderDebts(actions);
    case 'net-worth': return renderNetWorth(actions);
    case 'categories': return renderCategories(actions);
    case 'calendar': return renderCalendar();
    case 'analytics': return renderAnalytics();
    case 'reports': return renderReports();
    case 'currency': return renderCurrency();
    case 'assistant': return renderAiAssistant();
    case 'sources': return renderSourceMapping();
    case 'review': return renderReviewQueue();
    case 'profile': return renderProfile(actions);
    case 'settings': return renderSettings();
    case 'security': return renderSecurity();
    default: return renderDashboard(actions);
  }
}

function renderAppShell() {
  const syncLabel = state.syncStatus === 'synced' ? 'Synced' : state.syncStatus === 'offline' ? 'Offline' : state.syncStatus === 'error' ? 'Sync Error' : 'Connecting…';
  const dotClass = state.syncStatus === 'synced' ? '' : state.syncStatus === 'offline' ? 'offline' : 'error';

  const confirmAndSignOut = async () => {
    if (!window.confirm('Sign out of PrasaTek SpendFlow? Your synchronized financial data remains safe.')) return;
    await logoutUser();
  };

  const makeLogoutIcon = (size = 16) => {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    const px = `${size}px`;
    svg.setAttribute('width', String(size));
    svg.setAttribute('height', String(size));
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2.1');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    svg.style.width = px;
    svg.style.height = px;
    svg.style.maxWidth = px;
    svg.style.maxHeight = px;
    svg.style.flex = `0 0 ${px}`;
    svg.style.display = 'block';
    const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    path.setAttribute('d', 'M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4');
    const poly = document.createElementNS('http://www.w3.org/2000/svg', 'polyline');
    poly.setAttribute('points', '16 17 21 12 16 7');
    const line = document.createElementNS('http://www.w3.org/2000/svg', 'line');
    line.setAttribute('x1', '21'); line.setAttribute('y1', '12'); line.setAttribute('x2', '9'); line.setAttribute('y2', '12');
    svg.appendChild(path); svg.appendChild(poly); svg.appendChild(line);
    return svg;
  };

  const sidebar = el('aside', { className: `sidebar ${sidebarOpen ? 'open' : ''}` }, [
    el('div', { className: 'sidebar-header' }, [
      el('div', { className: 'brand-lockup' }, [
        el('img', { className: 'brand-logo', src: 'assets/logo.jpg', alt: APP_META.name }),
        el('div', {}, [
          el('div', { className: 'fw-800 text-sm', text: APP_META.name }),
          el('div', { className: 'text-xs', style: { color: 'var(--sidebar-muted)' }, text: getBaseCurrency() })
        ])
      ]),
      el('button', { className: 'btn-icon mobile-only', style: { color: '#ECFDF5' }, 'aria-label': 'Close menu', text: '✕', onClick: () => { sidebarOpen = false; notify(); } })
    ]),
    el('nav', { className: 'sidebar-nav', 'aria-label': 'Main navigation' }, getVisibleNavGroups().flatMap((group) => [
      el('div', { className: 'nav-section-label', text: group.label }),
      ...group.items.map((item) => el('button', {
        className: `nav-item ${state.route === item.id ? 'active' : ''}`,
        onClick: () => navigate(item.id)
      }, [
        el('span', { className: 'nav-icon', text: item.icon }),
        el('span', { text: item.title })
      ]))
    ])),
    el('div', { className: 'sidebar-footer flex-col gap-2' }, [
      el('button', {
        type: 'button',
        className: 'nav-item sidebar-signout-btn',
        'aria-label': 'Sign Out',
        style: {
          height: '44px',
          minHeight: '44px',
          maxHeight: '44px'
        },
        onClick: confirmAndSignOut
      }, [
        el('span', {
          className: 'nav-icon sidebar-signout-icon',
          style: {
            width: '20px',
            height: '20px',
            flex: '0 0 20px',
            display: 'inline-flex',
            alignItems: 'center',
            justifyContent: 'center'
          }
        }, [makeLogoutIcon(16)]),
        el('span', { text: 'Sign Out' })
      ]),
      el('div', { className: 'sidebar-status-row flex items-center justify-between' }, [
        el('div', { className: 'flex items-center gap-2' }, [
          el('span', { className: `sync-dot ${dotClass}` }),
          el('span', { text: syncLabel })
        ]),
        el('span', { text: `v${APP_META.version}` })
      ])
    ])
  ]);

  const scrim = el('div', { className: `sidebar-scrim ${sidebarOpen ? 'open' : ''}`, onClick: () => { sidebarOpen = false; notify(); } });

  const isDark = document.documentElement.getAttribute('data-theme') === 'dark';
  const topbar = el('header', { className: 'topbar no-print' }, [
    el('div', { className: 'flex items-center gap-2', style: { minWidth: 0 } }, [
      el('button', { className: 'btn-icon mobile-only', 'aria-label': 'Open menu', text: '☰', onClick: () => { sidebarOpen = true; notify(); } }),
      el('h1', { className: 'topbar-title', text: ROUTE_TITLES[state.route] || 'Dashboard' })
    ]),
    el('div', { className: 'topbar-actions' }, [
      state.isSuperAdmin ? el('button', {
        type: 'button',
        className: 'pill pill-amber',
        style: { border: 'none', cursor: 'pointer' },
        title: 'Open Super Admin Panel',
        text: 'ADMIN',
        onClick: () => navigate('admin')
      }) : null,
      el('span', { className: 'pill pill-muted mono', text: getBaseCurrency() }),
      el('button', {
        className: 'btn-icon',
        'aria-label': 'Toggle theme',
        title: 'Toggle light/dark theme',
        text: isDark ? '☀' : '☾',
        onClick: () => {
          const next = isDark ? 'light' : 'dark';
          state.theme = next;
          localStorage.setItem('spendflow_theme', next);
          applyTheme(next);
          notify();
        }
      }),
      el('button', { className: 'btn btn-primary btn-sm', text: '+ Add', onClick: () => actions.openTxModal() }),
      el('button', {
        type: 'button',
        className: 'topbar-signout-btn',
        'aria-label': 'Sign Out',
        title: 'Sign Out',
        onClick: confirmAndSignOut
      }, [
        makeLogoutIcon(14),
        el('span', { className: 'topbar-signout-label', text: 'Sign Out' })
      ])
    ])
  ]);

  const bottomNav = el('nav', { className: 'bottom-nav no-print', 'aria-label': 'Quick navigation' }, [
    el('button', { className: `bottom-nav-btn ${state.route === 'dashboard' ? 'active' : ''}`, onClick: () => navigate('dashboard') }, [el('span', { text: '◈' }), el('span', { text: 'Home' })]),
    el('button', { className: `bottom-nav-btn ${state.route === 'transactions' ? 'active' : ''}`, onClick: () => navigate('transactions') }, [el('span', { text: '≡' }), el('span', { text: 'Ledger' })]),
    el('button', { className: 'bottom-nav-btn', 'aria-label': 'Add transaction', onClick: () => actions.openTxModal() }, [el('span', { className: 'bottom-nav-fab', text: '+' })]),
    el('button', { className: `bottom-nav-btn ${state.route === 'analytics' ? 'active' : ''}`, onClick: () => navigate('analytics') }, [el('span', { text: '◩' }), el('span', { text: 'Analytics' })]),
    el('button', { className: `bottom-nav-btn ${state.route === 'profile' ? 'active' : ''}`, onClick: () => navigate('profile') }, [el('span', { text: '◉' }), el('span', { text: 'Profile' })])
  ]);

  const pendingOtpBanner = state.user && !state.user.isAnonymous && state.user.email && !state.emailVerified && state.otpChallengeId && state.route !== 'profile'
    ? el('div', { className: 'banner banner-emerald mb-4', style: { alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap' } }, [
        el('div', { className: 'text-sm fw-600', text: `Verification code sent to ${state.user.email}. Enter your 6-digit code to finish verifying.` }),
        el('button', { type: 'button', className: 'btn btn-primary btn-sm', text: 'Verify Email', onClick: () => navigate('profile') })
      ])
    : null;

  return el('div', { className: 'app-shell' }, [
    scrim,
    sidebar,
    el('div', { className: 'main-column' }, [
      topbar,
      el('main', { className: 'page-content' }, [pendingOtpBanner, renderCurrentPage()])
    ]),
    bottomNav
  ]);
}

function renderToasts() {
  if (!state.toasts.length) return null;
  return el('div', { className: 'toast-stack' }, state.toasts.map((t) => el('div', {
    className: `toast ${t.type === 'error' ? 'error' : t.type === 'warn' ? 'warn' : t.type === 'info' ? 'info' : ''}`,
    role: t.type === 'error' ? 'alert' : 'status',
    text: t.message
  })));
}

function render() {
  const savedTheme = localStorage.getItem('spendflow_theme');
  applyTheme(state.profile?.themeMode || savedTheme || state.theme || 'system');

  const active = document.activeElement;
  const focusId = active?.getAttribute?.('data-focus-id') || null;
  const selStart = active && typeof active.selectionStart === 'number' ? active.selectionStart : null;
  const selEnd = active && typeof active.selectionEnd === 'number' ? active.selectionEnd : null;

  if (!state.authReady || (state.user && (state.claimVerifying || !state.claimVerified))) {
    clearAndAppend(root, el('div', { className: 'loading-screen' }, [
      el('img', { className: 'brand-logo brand-logo-lg', src: 'assets/logo.jpg', alt: APP_META.name }),
      el('div', { className: 'spinner' }),
      el('div', { className: 'text-sm text-muted', text: state.user ? 'Verifying administrator authorization…' : `Loading ${APP_META.name}…` })
    ]));
    return;
  }

  if (state.startupError && !state.user) {
    clearAndAppend(root, el('div', { className: 'loading-screen', style: { padding: '24px' } }, [
      el('div', { className: 'card flex-col gap-3', style: { maxWidth: '460px', textAlign: 'center' } }, [
        el('img', { className: 'brand-logo brand-logo-lg', src: 'assets/logo.jpg', alt: APP_META.name, style: { margin: '0 auto' } }),
        el('h2', { style: { margin: 0 }, text: 'Startup Interrupted' }),
        el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: state.startupError }),
        el('div', { className: 'flex gap-2 justify-center wrap' }, [
          el('button', { type: 'button', className: 'btn btn-primary', text: 'Retry', onClick: () => window.location.reload() }),
          el('button', {
            type: 'button',
            className: 'btn btn-outline',
            text: 'Continue to Sign In',
            onClick: () => {
              state.startupError = null;
              notify();
            }
          })
        ])
      ])
    ]), renderToasts());
    return;
  }

  // Suspended user gate (never locks out a verified Super Admin)
  if (state.user && !state.isSuperAdmin && state.directoryEntry?.accountStatus === 'suspended') {
    clearAndAppend(root, el('div', { className: 'loading-screen', style: { padding: '24px' } }, [
      el('div', { className: 'card flex-col gap-3', style: { maxWidth: '460px', textAlign: 'center' } }, [
        el('img', { className: 'brand-logo brand-logo-lg', src: 'assets/logo.jpg', alt: APP_META.name, style: { margin: '0 auto' } }),
        el('h2', { style: { margin: 0 }, text: 'Account Suspended' }),
        el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: state.directoryEntry.suspendedReason || 'Your account has been suspended by a Super Admin. Contact support for assistance.' }),
        el('div', { className: 'text-xs text-muted mono', text: `Support: ${APP_META.email}` }),
        el('button', { className: 'btn btn-danger', text: 'Sign Out', onClick: () => logoutUser() })
      ])
    ]), renderToasts());
    return;
  }

  // Forced first-login password change gate (e.g. initial admin temporary password)
  const mustChangePwd = Boolean(state.claims?.mustChangePassword || state.directoryEntry?.mustChangePassword);
  if (state.user && mustChangePwd && state.directoryEntry?.accountStatus !== 'suspended') {
    const newPwdIn = el('input', { className: 'input', type: 'password', placeholder: 'New strong password (10+ chars)', required: true, autocomplete: 'new-password' });
    const confirmPwdIn = el('input', { className: 'input', type: 'password', placeholder: 'Confirm new password', required: true, autocomplete: 'new-password' });
    const errEl = el('div', { className: 'form-error hidden' });
    clearAndAppend(root, el('div', { className: 'loading-screen', style: { padding: '24px' } }, [
      el('form', {
        className: 'card flex-col gap-3',
        style: { maxWidth: '460px', width: '100%' },
        onSubmit: async (e) => {
          e.preventDefault();
          errEl.classList.add('hidden');
          if (newPwdIn.value !== confirmPwdIn.value) {
            errEl.textContent = 'Passwords do not match.';
            errEl.classList.remove('hidden');
            return;
          }
          try {
            await completeFirstLoginPasswordChange(newPwdIn.value);
            pushToast('Password updated successfully');
          } catch (err) {
            errEl.textContent = err?.message || 'Could not update password. Sign in again and retry.';
            errEl.classList.remove('hidden');
          }
        }
      }, [
        el('img', { className: 'brand-logo brand-logo-lg', src: 'assets/logo.jpg', alt: APP_META.name, style: { margin: '0 auto' } }),
        el('h2', { style: { margin: 0, textAlign: 'center' }, text: 'Password Change Required' }),
        el('p', { className: 'text-sm text-muted', style: { margin: 0, textAlign: 'center' }, text: 'For security, replace your temporary password with a new strong password (10+ characters with letters and numbers).' }),
        errEl,
        el('div', { className: 'field' }, [el('label', { text: 'New Password' }), newPwdIn]),
        el('div', { className: 'field' }, [el('label', { text: 'Confirm New Password' }), confirmPwdIn]),
        el('button', { type: 'submit', className: 'btn btn-primary w-full', text: 'Update Password' }),
        el('button', { type: 'button', className: 'btn btn-outline w-full', text: 'Sign Out', onClick: () => logoutUser() })
      ])
    ]), renderToasts());
    return;
  }

  const content = state.user ? renderAppShell() : renderAuthView();
  clearAndAppend(root, content, renderToasts());

  if (focusId) {
    const next = root.querySelector(`[data-focus-id="${focusId}"]`);
    if (next) {
      next.focus();
      if (selStart !== null && selEnd !== null && typeof next.setSelectionRange === 'function') {
        try { next.setSelectionRange(selStart, selEnd); } catch {}
      }
    }
  }
}

// Process Firebase email verification action link (?mode=verifyEmail&oobCode=...) if present
(async function processEmailActionLink() {
  try {
    const params = new URLSearchParams(window.location.search);
    const mode = params.get('mode');
    const oobCode = params.get('oobCode');
    if (mode === 'verifyEmail' && oobCode) {
      const res = await handleEmailVerificationActionCode(oobCode);
      pushToast(res.message, 'success');
      window.history.replaceState(null, '', `${window.location.pathname}#/profile`);
    }
  } catch (err) {
    pushToast(err?.message || 'Verification link error.', 'error');
    window.history.replaceState(null, '', `${window.location.pathname}#/profile`);
  }
})();

// Lightweight 1s DOM countdown updater for email verification & OTP buttons (avoids full re-renders)
function updateVerifyButtonsCountdown() {
  const linkBusy = isVerificationRequestInFlight();
  const otpBusy = isOtpRequestInFlight();
  const anyBusy = linkBusy || otpBusy;
  const rem = getVerificationCooldownRemaining();

  const buttons = document.querySelectorAll('[data-verify-btn]');
  const linkLabel = linkBusy
    ? 'Sending…'
    : rem > 0
      ? `Resend in ${formatVerificationCooldown(rem)}`
      : 'Send Verification Link';
  for (const btn of buttons) {
    btn.disabled = anyBusy || rem > 0;
    if (btn.textContent !== linkLabel) btn.textContent = linkLabel;
  }

  const otpButtons = document.querySelectorAll('[data-otp-btn]');
  const otpLabel = otpBusy
    ? 'Sending…'
    : rem > 0
      ? `Resend Code in ${formatVerificationCooldown(rem)}`
      : state.otpChallengeId
        ? 'Resend Verification Code'
        : 'Send Verification Code';
  for (const btn of otpButtons) {
    btn.disabled = anyBusy || rem > 0;
    if (btn.textContent !== otpLabel) btn.textContent = otpLabel;
  }

  const expiryLabels = document.querySelectorAll('[data-otp-expiry]');
  if (expiryLabels.length && state.otpChallengeId) {
    const exp = getOtpExpiryRemaining();
    const expText = exp > 0 ? `Expires in ${formatVerificationCooldown(exp)}` : 'Code expired — resend';
    for (const node of expiryLabels) {
      if (node.textContent !== expText) node.textContent = expText;
    }
  }
}

setInterval(() => {
  if (!state.user || state.emailVerified) return;
  if (
    getVerificationCooldownRemaining() > 0 ||
    getOtpExpiryRemaining() > 0 ||
    document.querySelector('[data-verify-btn]:disabled') ||
    document.querySelector('[data-otp-btn]:disabled')
  ) {
    updateVerifyButtonsCountdown();
  }
}, 1000);

window.__spendflowBooted = true;
window.addEventListener('unhandledrejection', (event) => {
  if (!state.authReady) {
    console.error('Startup unhandled rejection:', event.reason);
    state.startupError = event.reason?.message || 'An unexpected error occurred while starting the application.';
    state.authReady = true;
    notify();
  }
});

readRouteFromHash();
subscribe(render);
render();
startAuthListener((authInfo) => {
  if (!authInfo) {
    state.route = 'dashboard';
    return;
  }
  const hashRoute = (window.location.hash || '').replace(/^#\/?/, '').trim();
  if (state.otpRedirectPending && !authInfo.isSuperAdmin && !state.emailVerified) {
    state.otpRedirectPending = false;
    navigate('profile');
    return;
  }
  state.otpRedirectPending = false;
  if (authInfo.isSuperAdmin) {
    // Verified Super Admin lands directly on the Admin Panel after login
    if (!hashRoute || hashRoute === 'dashboard' || hashRoute === 'admin') {
      navigate('admin');
    } else if (ROUTE_TITLES[hashRoute]) {
      navigate(hashRoute);
    } else {
      navigate('admin');
    }
  } else {
    // Normal User always routes to User Dashboard if requesting Admin Panel
    if (hashRoute === 'admin') {
      pushToast('Administrator authorization required to access Admin Panel.', 'warn');
      navigate('dashboard');
    } else if (!hashRoute || !ROUTE_TITLES[hashRoute]) {
      navigate('dashboard');
    } else {
      navigate(hashRoute);
    }
  }
});

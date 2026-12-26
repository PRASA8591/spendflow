/**
 * PrasaTek SpendFlow — Lightweight Reactive State Store
 */

import { DEFAULT_BASE_CURRENCY, DEFAULT_PROFILE_ID, DEFAULT_CATEGORIES } from './config.js';
import { normalizeCurrency } from './utils.js';

const listeners = new Set();

export const state = {
  authReady: false,
  user: null,
  profile: null,
  activeProfileId: DEFAULT_PROFILE_ID,
  theme: 'system', // system | light | dark
  online: navigator.onLine,
  syncStatus: 'connecting', // connecting | synced | offline | error
  syncError: null,
  lastSyncedAt: null,
  route: 'dashboard',
  // Filters
  txSearch: '',
  txTypeFilter: 'all',
  txAccountFilter: 'all',
  txCurrencyFilter: 'all',
  txPage: 1,
  txPageSize: 25,
  calendarMonth: new Date(),
  // Synced Firestore collections (empty until loaded from authorized UID)
  financeProfiles: [],
  accounts: [],
  transactions: [],
  transfers: [],
  budgets: [],
  goals: [],
  customCategories: [],
  recurringTransactions: [],
  subscriptions: [],
  debts: [],
  debtPayments: [],
  netWorthItems: [],
  exchangeRates: [],
  notificationSettings: null,
  // Local UI state
  toasts: [],
  modal: null
};

export function getBaseCurrency() {
  return normalizeCurrency(state.profile?.baseCurrency || DEFAULT_BASE_CURRENCY);
}

export function getAllCategories() {
  const activeCustom = state.customCategories.filter((c) => !c.deleted);
  const byId = new Map();
  for (const cat of DEFAULT_CATEGORIES) byId.set(cat.id, cat);
  for (const cat of activeCustom) byId.set(cat.id, cat);
  return Array.from(byId.values());
}

export function getScopedList(list) {
  const pid = state.activeProfileId || DEFAULT_PROFILE_ID;
  return list.filter((item) => !item.deleted && (!item.profileId || item.profileId === pid || (pid === DEFAULT_PROFILE_ID && item.profileId === '')));
}

export function subscribe(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

let scheduled = false;
export function notify() {
  if (scheduled) return;
  scheduled = true;
  requestAnimationFrame(() => {
    scheduled = false;
    for (const fn of listeners) {
      try {
        fn(state);
      } catch (err) {
        console.error('State listener error:', err);
      }
    }
  });
}

export function resetUserData() {
  state.profile = null;
  state.activeProfileId = DEFAULT_PROFILE_ID;
  state.financeProfiles = [];
  state.accounts = [];
  state.transactions = [];
  state.transfers = [];
  state.budgets = [];
  state.goals = [];
  state.customCategories = [];
  state.recurringTransactions = [];
  state.subscriptions = [];
  state.debts = [];
  state.debtPayments = [];
  state.netWorthItems = [];
  state.exchangeRates = [];
  state.notificationSettings = null;
  state.txPage = 1;
  state.syncStatus = 'connecting';
  state.syncError = null;
  state.lastSyncedAt = null;
}

export function pushToast(message, type = 'success') {
  const id = `${Date.now()}_${Math.random().toString(36).slice(2, 6)}`;
  state.toasts.push({ id, message, type });
  notify();
  setTimeout(() => {
    state.toasts = state.toasts.filter((t) => t.id !== id);
    notify();
  }, 3800);
}

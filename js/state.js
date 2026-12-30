/**
 * PrasaTek SpendFlow — Lightweight Reactive State Store
 */

import { DEFAULT_BASE_CURRENCY, DEFAULT_PROFILE_ID, DEFAULT_CATEGORIES } from './config.js';
import { normalizeCurrency } from './utils.js';

const listeners = new Set();

export const state = {
  authReady: false,
  startupError: null,
  claimVerifying: false,
  claimVerified: false,
  user: null,
  role: 'user', // 'superadmin' | 'super_admin' | 'user'
  isSuperAdmin: false,
  roleSource: 'none', // 'both' | 'custom_claim' | 'firestore_user_doc' | 'none'
  adminUserDoc: null,
  emailVerified: false,
  emailCooldownUntil: 0,
  emailRequestInFlight: false,
  emailLastError: '',
  emailRateLimited: false,
  otpChallengeId: '',
  otpExpiresAtMs: 0,
  otpRequestInFlight: false,
  otpVerifyInFlight: false,
  otpStatusMsg: '',
  otpErrorMsg: '',
  otpVerified: false,
  otpRedirectPending: false,
  claims: {},
  tokenMeta: null,
  directoryEntry: null,
  profile: null,
  activeProfileId: DEFAULT_PROFILE_ID,
  theme: 'system', // system | light | dark
  online: navigator.onLine,
  syncStatus: 'connecting', // connecting | synced | offline | error
  syncError: null,
  lastSyncedAt: null,
  route: 'dashboard',
  // Admin UI state
  adminTab: 'overview',
  adminUserSearch: '',
  adminUserPage: 0,
  adminOverview: null,
  adminUsersData: null,
  adminUserFilters: { search: '', roleFilter: 'all', statusFilter: 'all', sortBy: 'createdAt', sortDir: 'desc', page: 0, pageSize: 15 },
  adminRoles: [],
  adminRolesLoaded: false,
  adminSelectedRoleId: 'admin',
  adminSecurity: null,
  adminAuditData: null,
  adminAuditFilters: { search: '', actionFilter: 'ALL', page: 0, pageSize: 20 },
  adminLoading: { overview: false, users: false, roles: false, security: false, audit: false },
  adminError: { overview: '', users: '', roles: '', security: '', audit: '' },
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
  // Platform collections (readable by signed-in users; writable only by Super Admin)
  systemConfig: null,
  announcements: [],
  // Super Admin-only collections (empty unless authorization verified)
  adminUsers: [],
  auditLogs: [],
  emailDeliveryLogs: [],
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
  state.claimVerifying = false;
  state.claimVerified = false;
  state.role = 'user';
  state.isSuperAdmin = false;
  state.roleSource = 'none';
  state.adminUserDoc = null;
  state.emailVerified = false;
  state.emailCooldownUntil = 0;
  state.emailRequestInFlight = false;
  state.emailLastError = '';
  state.emailRateLimited = false;
  state.otpChallengeId = '';
  state.otpExpiresAtMs = 0;
  state.otpRequestInFlight = false;
  state.otpVerifyInFlight = false;
  state.otpStatusMsg = '';
  state.otpErrorMsg = '';
  state.otpVerified = false;
  state.otpRedirectPending = false;
  state.claims = {};
  state.tokenMeta = null;
  state.directoryEntry = null;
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
  state.systemConfig = null;
  state.announcements = [];
  state.adminUsers = [];
  state.auditLogs = [];
  state.emailDeliveryLogs = [];
  state.adminTab = 'overview';
  state.adminUserSearch = '';
  state.adminUserPage = 0;
  state.adminOverview = null;
  state.adminUsersData = null;
  state.adminUserFilters = { search: '', roleFilter: 'all', statusFilter: 'all', sortBy: 'createdAt', sortDir: 'desc', page: 0, pageSize: 15 };
  state.adminRoles = [];
  state.adminRolesLoaded = false;
  state.adminSelectedRoleId = 'admin';
  state.adminSecurity = null;
  state.adminAuditData = null;
  state.adminAuditFilters = { search: '', actionFilter: 'ALL', page: 0, pageSize: 20 };
  state.adminLoading = { overview: false, users: false, roles: false, security: false, audit: false };
  state.adminError = { overview: '', users: '', roles: '', security: '', audit: '' };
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

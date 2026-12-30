/**
 * PrasaTek SpendFlow — Enterprise Admin Control Center API Client
 * Calls protected backend endpoints with a live Firebase ID Token (never cached in localStorage).
 */

import { API_BASE_URL } from './config.js';
import { auth } from './firebase-service.js';

const ADMIN_API_TIMEOUT_MS = 15000;

async function adminPost(endpoint, payload = {}) {
  const user = auth.currentUser;
  if (!user) {
    throw new Error('Your session has ended. Please sign in again.');
  }
  const idToken = await user.getIdToken(false);
  if (!idToken) {
    throw new Error('Could not obtain a verified session token.');
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), ADMIN_API_TIMEOUT_MS);
  let res;
  try {
    res = await fetch(`${API_BASE_URL}${endpoint}`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${idToken}`,
        'X-Client-Platform': 'web-admin'
      },
      body: JSON.stringify(payload),
      signal: controller.signal
    });
  } catch (err) {
    const isTimeout = err?.name === 'AbortError';
    const out = new Error(
      isTimeout
        ? 'The Admin API request timed out. Please try again.'
        : 'Unable to reach the Admin API service. Check your connection or backend deployment.'
    );
    out.code = isTimeout ? 'timeout' : 'network_error';
    throw out;
  } finally {
    clearTimeout(timer);
  }

  let data = null;
  try {
    data = await res.json();
  } catch {
    const err = new Error(`Server returned an unexpected response (HTTP ${res.status}).`);
    err.code = 'invalid_response';
    err.status = res.status;
    throw err;
  }

  if (!res.ok || !data?.ok) {
    const err = new Error(data?.message || `Request failed (HTTP ${res.status}).`);
    err.code = data?.error || `http_${res.status}`;
    err.status = res.status;
    err.payload = data;
    throw err;
  }
  return data;
}

export const adminApi = {
  // Overview & Users
  getOverview: () => adminPost('/api/admin/users', { action: 'overview' }),
  listUsers: (params = {}) => adminPost('/api/admin/users', { action: 'list', ...params }),
  getUserDetail: (uid) => adminPost('/api/admin/users', { action: 'detail', uid }),
  createUser: (input) => adminPost('/api/admin/users', { action: 'create', ...input }),
  updateUser: (input) => adminPost('/api/admin/users', { action: 'update', ...input }),
  setUserRole: (uid, role) => adminPost('/api/admin/users', { action: 'setRole', uid, role }),
  setUserPermissions: (uid, customPermissions) =>
    adminPost('/api/admin/users', { action: 'setPermissions', uid, customPermissions }),
  setUserStatus: (uid, status, reason = '') =>
    adminPost('/api/admin/users', { action: 'setStatus', uid, status, reason }),
  deleteUser: (uid) => adminPost('/api/admin/users', { action: 'delete', uid }),

  // Roles & Permissions
  listRoles: () => adminPost('/api/admin/roles', { action: 'list' }),
  createRole: (input) => adminPost('/api/admin/roles', { action: 'create', ...input }),
  updateRole: (input) => adminPost('/api/admin/roles', { action: 'update', ...input }),
  assignRolePermissions: (roleId, permissions) =>
    adminPost('/api/admin/roles', { action: 'assignPermissions', roleId, permissions }),
  deleteRole: (roleId) => adminPost('/api/admin/roles', { action: 'delete', roleId }),
  getUsersByRole: (roleId) => adminPost('/api/admin/roles', { action: 'usersByRole', roleId }),

  // Security Center & Audit Logs
  getSecurityOverview: () => adminPost('/api/admin/security', { action: 'overview' }),
  listAuditLogs: (params = {}) => adminPost('/api/admin/security', { action: 'auditLogs', ...params }),
  exportAuditLogs: (params = {}) => adminPost('/api/admin/security', { action: 'exportAudit', ...params })
};

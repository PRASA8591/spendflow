/**
 * PrasaTek SpendFlow — Enterprise Super Admin Control Center
 * 8-section SaaS governance interface backed strictly by server-verified Firebase Admin RBAC APIs.
 * Zero native browser alert(), confirm(), or prompt() calls.
 */

import { adminApi } from './admin-api.js';
import { renderAdminRegistrationChart, renderAdminRoleChart } from './admin-charts.js';
import {
  openPermissionEditorModal,
  openRoleAssignModal,
  openUserCreateModal,
  openUserDetailModal,
  openUserEditModal,
  pushAdminToast,
  showConfirmModal,
  showDeleteConfirmModal,
  showErrorModal
} from './admin-modals.js';
import {
  formatAdminDate,
  renderEmptyState,
  renderErrorState,
  renderLoadingState,
  renderPagination,
  roleBadge,
  statusBadge
} from './admin-table.js';
import { sendAdminPasswordReset } from './firebase-service.js';
import { notify, state } from './state.js';
import { el } from './utils.js';
import {
  renderAuditSection,
  renderPermissionsSection,
  renderProfileSection,
  renderRolesSection,
  renderSecuritySection,
  renderSettingsSection
} from './views-admin-tabs.js';

const ADMIN_NAV = [
  { id: 'overview', label: 'Overview', icon: '◈' },
  { id: 'users', label: 'User Management', icon: '◎' },
  { id: 'roles', label: 'Role Management', icon: '⬡' },
  { id: 'permissions', label: 'Permissions', icon: '▦' },
  { id: 'security', label: 'Security Center', icon: '⛨' },
  { id: 'audit', label: 'Audit Logs', icon: '≡' },
  { id: 'config', label: 'System Settings', icon: '⚙' },
  { id: 'claims', label: 'Admin Profile', icon: '◉' }
];

// Normalize legacy tab IDs seamlessly
function normalizeAdminTab(tab) {
  if (tab === 'sync') return 'security';
  if (tab === 'announcements') return 'config';
  return ADMIN_NAV.some((n) => n.id === tab) ? tab : 'overview';
}

function makeLoaders() {
  const loadOverview = async (force = false) => {
    if (!force && (state.adminOverview || state.adminLoading.overview || state.adminError.overview)) return;
    state.adminLoading = { ...state.adminLoading, overview: true };
    state.adminError = { ...state.adminError, overview: '' };
    notify();
    try {
      const res = await adminApi.getOverview();
      state.adminOverview = res.stats;
    } catch (err) {
      state.adminError = { ...state.adminError, overview: err?.message || 'Unable to load dashboard overview.' };
    } finally {
      state.adminLoading = { ...state.adminLoading, overview: false };
      notify();
    }
  };

  const loadUsers = async (force = false) => {
    if (!force && (state.adminUsersData || state.adminLoading.users || state.adminError.users)) return;
    const f = state.adminUserFilters || {};
    state.adminLoading = { ...state.adminLoading, users: true };
    state.adminError = { ...state.adminError, users: '' };
    notify();
    try {
      const res = await adminApi.listUsers({
        search: f.search || '',
        roleFilter: f.roleFilter || 'all',
        statusFilter: f.statusFilter || 'all',
        sortBy: f.sortBy || 'createdAt',
        sortDir: f.sortDir || 'desc',
        page: f.page || 0,
        pageSize: f.pageSize || 15
      });
      state.adminUsersData = res;
      if (Array.isArray(res.roles) && !state.adminRoles?.length) {
        state.adminRoles = res.roles.map((r) => ({ ...r, permissions: {} }));
      }
    } catch (err) {
      state.adminError = { ...state.adminError, users: err?.message || 'Unable to load users.' };
    } finally {
      state.adminLoading = { ...state.adminLoading, users: false };
      notify();
    }
  };

  const loadRoles = async (force = false) => {
    if (!force && (state.adminRolesLoaded || state.adminLoading.roles || state.adminError.roles)) return;
    state.adminLoading = { ...state.adminLoading, roles: true };
    state.adminError = { ...state.adminError, roles: '' };
    notify();
    try {
      const res = await adminApi.listRoles();
      state.adminRoles = res.roles || [];
      state.adminRolesLoaded = true;
    } catch (err) {
      state.adminError = { ...state.adminError, roles: err?.message || 'Unable to load roles.' };
    } finally {
      state.adminLoading = { ...state.adminLoading, roles: false };
      notify();
    }
  };

  const loadSecurity = async (force = false) => {
    if (!force && (state.adminSecurity || state.adminLoading.security || state.adminError.security)) return;
    state.adminLoading = { ...state.adminLoading, security: true };
    state.adminError = { ...state.adminError, security: '' };
    notify();
    try {
      const res = await adminApi.getSecurityOverview();
      state.adminSecurity = res;
    } catch (err) {
      state.adminError = { ...state.adminError, security: err?.message || 'Unable to load security overview.' };
    } finally {
      state.adminLoading = { ...state.adminLoading, security: false };
      notify();
    }
  };

  const loadAuditLogs = async (force = false) => {
    if (!force && (state.adminAuditData || state.adminLoading.audit || state.adminError.audit)) return;
    const f = state.adminAuditFilters || {};
    state.adminLoading = { ...state.adminLoading, audit: true };
    state.adminError = { ...state.adminError, audit: '' };
    notify();
    try {
      const res = await adminApi.listAuditLogs({
        search: f.search || '',
        actionFilter: f.actionFilter || 'ALL',
        page: f.page || 0,
        pageSize: f.pageSize || 20
      });
      state.adminAuditData = res;
    } catch (err) {
      state.adminError = { ...state.adminError, audit: err?.message || 'Unable to load audit logs.' };
    } finally {
      state.adminLoading = { ...state.adminLoading, audit: false };
      notify();
    }
  };

  return { loadOverview, loadUsers, loadRoles, loadSecurity, loadAuditLogs };
}

function ensureTabLoaded(tab, loaders) {
  if (tab === 'overview') loaders.loadOverview(false);
  else if (tab === 'users') {
    loaders.loadUsers(false);
    loaders.loadRoles(false);
  } else if (tab === 'roles' || tab === 'permissions') loaders.loadRoles(false);
  else if (tab === 'security') loaders.loadSecurity(false);
  else if (tab === 'audit') loaders.loadAuditLogs(false);
}

// ---------- 1. Overview Dashboard ----------

function renderOverviewSection(loaders, actions) {
  if (state.adminLoading.overview) return renderLoadingState('Loading live platform metrics…');
  if (state.adminError.overview) return renderErrorState(state.adminError.overview, () => loaders.loadOverview(true));

  const s = state.adminOverview;
  if (!s) {
    return renderEmptyState('Overview ready', 'Load real user, role, and audit metrics from the server.',
      el('button', { type: 'button', className: 'btn btn-primary btn-sm mt-2', text: 'Load Dashboard', onClick: () => loaders.loadOverview(true) })
    );
  }

  setTimeout(() => {
    renderAdminRegistrationChart('adm-reg-chart', s.registrationSeries || []);
    renderAdminRoleChart('adm-role-chart', s.roleCounts || {});
  }, 40);

  const recentUsers = s.recentUsers || [];
  const recentActs = s.recentActivities || [];

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'adm-section-header' }, [
      el('div', {}, [
        el('h2', { className: 'adm-section-title', text: 'Control Center Overview' }),
        el('p', { className: 'adm-section-sub', text: 'Real-time Firebase Authentication and audit metrics. Zero synthetic statistics.' })
      ]),
      el('div', { className: 'flex gap-2 wrap' }, [
        el('button', { type: 'button', className: 'btn btn-outline btn-sm', text: 'Refresh', onClick: () => loaders.loadOverview(true) }),
        el('button', { type: 'button', className: 'btn btn-primary btn-sm', text: 'Manage Users', onClick: () => { state.adminTab = 'users'; loaders.loadUsers(true); notify(); } }),
        el('button', { type: 'button', className: 'btn btn-outline btn-sm', text: 'User Dashboard', onClick: () => actions.navigate('dashboard') })
      ])
    ]),
    el('div', { className: 'adm-kpi-grid' }, [
      el('div', { className: 'card adm-kpi-card' }, [
        el('div', { className: 'adm-kpi-label', text: 'Total Users' }),
        el('div', { className: 'adm-kpi-value', text: String(s.totalUsers ?? 0) }),
        el('span', { className: 'adm-badge adm-badge-info', text: `+${s.newLast7Days ?? 0} last 7d` })
      ]),
      el('div', { className: 'card adm-kpi-card' }, [
        el('div', { className: 'adm-kpi-label', text: 'Active Users' }),
        el('div', { className: 'adm-kpi-value', text: String(s.activeUsers ?? 0) }),
        el('span', { className: 'adm-badge adm-badge-success', text: `${s.verifiedUsers ?? 0} verified` })
      ]),
      el('div', { className: 'card adm-kpi-card' }, [
        el('div', { className: 'adm-kpi-label', text: 'Suspended / Disabled' }),
        el('div', { className: 'adm-kpi-value', text: String((s.suspendedUsers ?? 0) + (s.disabledUsers ?? 0)) }),
        el('span', { className: `adm-badge ${((s.suspendedUsers || 0) + (s.disabledUsers || 0)) > 0 ? 'adm-badge-danger' : 'adm-badge-muted'}`, text: `${s.suspendedUsers ?? 0} susp · ${s.disabledUsers ?? 0} dis` })
      ]),
      el('div', { className: 'card adm-kpi-card' }, [
        el('div', { className: 'adm-kpi-label', text: 'Admins / Super Admins' }),
        el('div', { className: 'adm-kpi-value', text: String(s.totalAdmins ?? 0) }),
        el('span', { className: 'adm-badge adm-badge-super', text: `${s.superAdmins ?? 0} Super Admin` })
      ])
    ]),
    el('div', { className: 'grid-2' }, [
      el('div', { className: 'card flex-col gap-3' }, [
        el('h3', { className: 'card-title', text: 'New Registrations (Last 14 Days)' }),
        el('div', { className: 'adm-chart-box' }, [el('canvas', { id: 'adm-reg-chart', 'aria-label': 'User registrations chart' })])
      ]),
      el('div', { className: 'card flex-col gap-3' }, [
        el('h3', { className: 'card-title', text: 'Role Distribution' }),
        el('div', { className: 'adm-chart-box' }, [el('canvas', { id: 'adm-role-chart', 'aria-label': 'User roles chart' })])
      ])
    ]),
    el('div', { className: 'grid-2' }, [
      el('div', { className: 'card flex-col gap-3' }, [
        el('h3', { className: 'card-title', text: 'Recently Registered Users' }),
        recentUsers.length
          ? el('div', { className: 'table-wrap' }, [
              el('table', { className: 'table' }, [
                el('thead', {}, [el('tr', {}, [el('th', { text: 'User' }), el('th', { text: 'Role' }), el('th', { text: 'Status' }), el('th', { text: 'Joined' })])]),
                el('tbody', {}, recentUsers.map((u) =>
                  el('tr', {}, [
                    el('td', {}, [
                      el('div', { className: 'fw-600 text-sm', text: u.displayName || 'Unnamed' }),
                      el('div', { className: 'text-xs text-muted', text: u.email || u.uid })
                    ]),
                    el('td', {}, [roleBadge(u.role)]),
                    el('td', {}, [statusBadge(u.accountStatus)]),
                    el('td', { className: 'text-xs text-muted', text: formatAdminDate(u.createdAt, false) })
                  ])
                ))
              ])
            ])
          : el('div', { className: 'adm-empty-inline', text: 'No users registered yet.' })
      ]),
      el('div', { className: 'card flex-col gap-3' }, [
        el('h3', { className: 'card-title', text: 'Recent Admin Activities' }),
        recentActs.length
          ? el('div', { className: 'adm-activity-list' }, recentActs.slice(0, 7).map((a) =>
              el('div', { className: 'adm-activity-item' }, [
                el('div', { className: 'flex justify-between items-center gap-2 wrap' }, [
                  el('span', { className: 'adm-badge adm-badge-info', text: a.action }),
                  el('span', { className: 'text-xs text-muted', text: formatAdminDate(a.createdAt) })
                ]),
                el('div', { className: 'text-sm mt-1', text: a.summary }),
                el('div', { className: 'text-xs text-muted', text: a.actorEmail || a.actorUid })
              ])
            ))
          : el('div', { className: 'adm-empty-inline', text: 'No administrative audit events recorded yet.' })
      ])
    ])
  ]);
}

// ---------- 2. Advanced User Management ----------

function renderUsersSection(loaders) {
  const f = state.adminUserFilters || { search: '', roleFilter: 'all', statusFilter: 'all', sortBy: 'createdAt', sortDir: 'desc', page: 0, pageSize: 15 };
  const data = state.adminUsersData;
  const roles = (state.adminRoles?.length ? state.adminRoles : data?.roles) || [
    { id: 'superadmin', name: 'Super Admin' },
    { id: 'admin', name: 'Admin' },
    { id: 'manager', name: 'Manager' },
    { id: 'user', name: 'Standard User' }
  ];

  const searchIn = el('input', {
    type: 'search',
    className: 'input',
    'data-focus-id': 'admin-user-search',
    placeholder: 'Search by email, name, or UID…',
    value: f.search || '',
    onInput: (e) => {
      state.adminUserFilters = { ...f, search: e.target.value, page: 0 };
    },
    onKeydown: (e) => {
      if (e.key === 'Enter') loaders.loadUsers(true);
    }
  });

  const roleSel = el('select', {
    className: 'select',
    onChange: (e) => {
      state.adminUserFilters = { ...f, roleFilter: e.target.value, page: 0 };
      loaders.loadUsers(true);
    }
  }, [
    el('option', { value: 'all', text: 'All Roles', selected: (f.roleFilter || 'all') === 'all' }),
    ...roles.map((r) => el('option', { value: r.id, text: r.name, selected: f.roleFilter === r.id }))
  ]);

  const statusSel = el('select', {
    className: 'select',
    onChange: (e) => {
      state.adminUserFilters = { ...f, statusFilter: e.target.value, page: 0 };
      loaders.loadUsers(true);
    }
  }, [
    el('option', { value: 'all', text: 'All Statuses', selected: (f.statusFilter || 'all') === 'all' }),
    el('option', { value: 'active', text: 'Active', selected: f.statusFilter === 'active' }),
    el('option', { value: 'suspended', text: 'Suspended', selected: f.statusFilter === 'suspended' }),
    el('option', { value: 'disabled', text: 'Disabled', selected: f.statusFilter === 'disabled' })
  ]);

  const sortSel = el('select', {
    className: 'select',
    onChange: (e) => {
      const [sortBy, sortDir] = e.target.value.split(':');
      state.adminUserFilters = { ...f, sortBy, sortDir, page: 0 };
      loaders.loadUsers(true);
    }
  }, [
    ['createdAt:desc', 'Newest Registered'],
    ['createdAt:asc', 'Oldest Registered'],
    ['lastSignInAt:desc', 'Most Recent Sign-In'],
    ['email:asc', 'Email (A–Z)'],
    ['displayName:asc', 'Name (A–Z)'],
    ['role:asc', 'Role']
  ].map(([val, label]) => el('option', { value: val, text: label, selected: `${f.sortBy || 'createdAt'}:${f.sortDir || 'desc'}` === val })));

  const handleStatusChange = (u, nextStatus) => showConfirmModal({
    title: `${nextStatus === 'active' ? 'Restore' : (nextStatus === 'suspended' ? 'Suspend' : 'Disable')} User?`,
    message: nextStatus === 'active'
      ? `Restore active sign-in access for ${u.email || u.uid}.`
      : `This immediately disables Firebase Auth sign-in and revokes active tokens for ${u.email || u.uid}.`,
    confirmText: nextStatus === 'active' ? 'Restore Account' : (nextStatus === 'suspended' ? 'Suspend Account' : 'Disable Account'),
    tone: nextStatus === 'active' ? 'confirm' : 'warning',
    inputLabel: nextStatus === 'active' ? '' : 'Reason (optional)',
    inputPlaceholder: 'Policy review / administrator action',
    onConfirm: async (reason) => {
      await adminApi.setUserStatus(u.uid, nextStatus, typeof reason === 'string' ? reason : '');
      pushAdminToast(`Account updated to ${nextStatus}.`, 'success');
      await Promise.all([loaders.loadUsers(true), loaders.loadOverview(true)]);
    }
  });

  const handleDeleteUser = (u) => showDeleteConfirmModal({
    title: 'Delete User Account?',
    message: `Deletes the Firebase Auth account and directory entry for ${u.email || u.uid}. Financial records and transaction history under /users/{uid} remain preserved.`,
    confirmLabel: 'Delete Account',
    requireKeyword: 'DELETE',
    onConfirm: async () => {
      await adminApi.deleteUser(u.uid);
      pushAdminToast('User account deleted. Financial records remain preserved.', 'success');
      await Promise.all([loaders.loadUsers(true), loaders.loadOverview(true)]);
    }
  });

  let body;
  if (state.adminLoading.users) {
    body = renderLoadingState('Loading user directory…');
  } else if (state.adminError.users) {
    body = renderErrorState(state.adminError.users, () => loaders.loadUsers(true));
  } else {
    const users = data?.users || [];
    body = users.length
      ? el('div', { className: 'card flex-col gap-3' }, [
          el('div', { className: 'table-wrap' }, [
            el('table', { className: 'table adm-users-table' }, [
              el('thead', {}, [
                el('tr', {}, [
                  el('th', { text: 'User' }),
                  el('th', { text: 'Role' }),
                  el('th', { text: 'Status' }),
                  el('th', { text: 'Verified' }),
                  el('th', { text: 'Registered' }),
                  el('th', { text: 'Actions' })
                ])
              ]),
              el('tbody', {}, users.map((u) => {
                const isSelf = state.user?.uid === u.uid;
                return el('tr', {}, [
                  el('td', {}, [
                    el('div', { className: 'fw-600 text-sm', text: u.displayName || 'Unnamed' }),
                    el('div', { className: 'text-xs text-muted', text: u.email || '—' }),
                    el('div', { className: 'text-xs mono text-muted adm-uid-chip', text: u.uid.slice(0, 14) + (u.uid.length > 14 ? '…' : '') })
                  ]),
                  el('td', {}, [roleBadge(u.role)]),
                  el('td', {}, [statusBadge(u.accountStatus)]),
                  el('td', {}, [el('span', { className: `adm-badge ${u.emailVerified ? 'adm-badge-success' : 'adm-badge-muted'}`, text: u.emailVerified ? 'Yes' : 'No' })]),
                  el('td', { className: 'text-xs text-muted', text: formatAdminDate(u.createdAt, false) }),
                  el('td', {}, [
                    el('div', { className: 'adm-row-actions' }, [
                      el('button', {
                        type: 'button',
                        className: 'btn btn-outline btn-sm',
                        text: 'Details',
                        onClick: async () => {
                          try {
                            const detail = await adminApi.getUserDetail(u.uid);
                            openUserDetailModal({ user: detail.user || u, activity: detail.activity || [] });
                          } catch (err) {
                            await showErrorModal('Could Not Load Details', err?.message);
                          }
                        }
                      }),
                      el('button', {
                        type: 'button',
                        className: 'btn btn-outline btn-sm',
                        text: 'Edit',
                        onClick: () => openUserEditModal({
                          user: u,
                          onSubmit: async (payload) => {
                            await adminApi.updateUser(payload);
                            pushAdminToast('User profile updated.', 'success');
                            await loaders.loadUsers(true);
                          }
                        })
                      }),
                      el('button', {
                        type: 'button',
                        className: 'btn btn-outline btn-sm',
                        text: 'Role',
                        onClick: () => openRoleAssignModal({
                          user: u,
                          roles,
                          canAssignSuperAdmin: Boolean(state.isSuperAdmin),
                          onSubmit: async (uid, role) => {
                            await adminApi.setUserRole(uid, role);
                            pushAdminToast(`Role updated to ${role}.`, 'success');
                            await Promise.all([loaders.loadUsers(true), loaders.loadRoles(true)]);
                          }
                        })
                      }),
                      el('button', {
                        type: 'button',
                        className: 'btn btn-outline btn-sm',
                        text: 'Perms',
                        onClick: () => openPermissionEditorModal({
                          title: `Custom Permissions — ${u.displayName || u.email}`,
                          subtitle: 'Extra permissions layered on top of the user role (enforced server-side).',
                          initialPermissions: u.customPermissions || {},
                          disabled: Boolean(u.isSuperAdmin && !state.isSuperAdmin),
                          onSubmit: async (perms) => {
                            await adminApi.setUserPermissions(u.uid, perms);
                            pushAdminToast('Custom permissions saved.', 'success');
                            await loaders.loadUsers(true);
                          }
                        })
                      }),
                      u.email ? el('button', {
                        type: 'button',
                        className: 'btn btn-outline btn-sm',
                        text: 'Reset Pwd',
                        onClick: () => showConfirmModal({
                          title: 'Send Password Reset Email?',
                          message: `Send a password reset link to ${u.email}?`,
                          confirmText: 'Send Reset Link',
                          onConfirm: async () => {
                            await sendAdminPasswordReset(u.email);
                            pushAdminToast(`Reset email sent to ${u.email}.`, 'success');
                          }
                        })
                      }) : null,
                      !isSelf ? (
                        u.accountStatus === 'active'
                          ? el('button', { type: 'button', className: 'btn btn-outline btn-sm', text: 'Suspend', onClick: () => handleStatusChange(u, 'suspended') })
                          : el('button', { type: 'button', className: 'btn btn-primary btn-sm', text: 'Restore', onClick: () => handleStatusChange(u, 'active') })
                      ) : null,
                      !isSelf ? el('button', { type: 'button', className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => handleDeleteUser(u) }) : null
                    ])
                  ])
                ]);
              }))
            ])
          ]),
          renderPagination({
            page: data?.page || 0,
            totalPages: data?.totalPages || 1,
            total: data?.total || 0,
            pageSize: data?.pageSize || 15,
            onPage: (nextPage) => {
              state.adminUserFilters = { ...f, page: nextPage };
              loaders.loadUsers(true);
            }
          })
        ])
      : renderEmptyState('No matching users', 'Try clearing your search or filters, or create a new user account.');
  }

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'adm-section-header' }, [
      el('div', {}, [
        el('h2', { className: 'adm-section-title', text: 'User Management' }),
        el('p', { className: 'adm-section-sub', text: 'Create, inspect, update roles, suspend, or safely delete accounts while preserving personal financial records.' })
      ]),
      el('button', {
        type: 'button',
        className: 'btn btn-primary btn-sm',
        text: '+ Create User',
        onClick: () => openUserCreateModal({
          roles,
          canAssignSuperAdmin: Boolean(state.isSuperAdmin),
          onSubmit: async (payload) => {
            await adminApi.createUser(payload);
            pushAdminToast(`Created user ${payload.email}.`, 'success');
            await Promise.all([loaders.loadUsers(true), loaders.loadOverview(true)]);
          }
        })
      })
    ]),
    el('div', { className: 'adm-toolbar' }, [
      searchIn,
      roleSel,
      statusSel,
      sortSel,
      el('button', { type: 'button', className: 'btn btn-outline btn-sm', text: 'Search', onClick: () => loaders.loadUsers(true) })
    ]),
    body
  ]);
}

// ---------- Main Control Center Shell ----------

export function renderAdminPanel(actions) {
  if (!state.isSuperAdmin) {
    return el('div', { className: 'card flex-col gap-3', style: { maxWidth: '520px', margin: '32px auto', textAlign: 'center' } }, [
      el('h2', { style: { margin: 0 }, text: 'Access Restricted' }),
      el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'This Control Center requires verified administrator privileges enforced by Firebase Authentication and backend RBAC.' }),
      el('button', { type: 'button', className: 'btn btn-primary', text: 'Return to Dashboard', onClick: () => actions.navigate('dashboard') })
    ]);
  }

  const activeTab = normalizeAdminTab(state.adminTab);
  state.adminTab = activeTab;
  const loaders = makeLoaders();
  setTimeout(() => ensureTabLoaded(activeTab, loaders), 0);

  const sidebar = el('aside', { className: 'adm-sidebar', 'aria-label': 'Admin Control Center Navigation' }, [
    el('div', { className: 'adm-brand-block' }, [
      el('div', { className: 'adm-brand-badge', text: 'SA' }),
      el('div', {}, [
        el('div', { className: 'adm-brand-title', text: 'Control Center' }),
        el('div', { className: 'adm-brand-sub', text: 'Enterprise Governance' })
      ])
    ]),
    el('nav', { className: 'adm-nav-list', role: 'tablist' }, ADMIN_NAV.map((item) =>
      el('button', {
        type: 'button',
        role: 'tab',
        'aria-selected': activeTab === item.id ? 'true' : 'false',
        className: `adm-nav-item ${activeTab === item.id ? 'active' : ''}`,
        onClick: () => {
          state.adminTab = item.id;
          notify();
        }
      }, [
        el('span', { className: 'adm-nav-icon', 'aria-hidden': 'true', text: item.icon }),
        el('span', { text: item.label })
      ])
    ))
  ]);

  let mainPanel;
  switch (activeTab) {
    case 'users':
      mainPanel = renderUsersSection(loaders);
      break;
    case 'roles':
      mainPanel = renderRolesSection(loaders);
      break;
    case 'permissions':
      mainPanel = renderPermissionsSection(loaders);
      break;
    case 'security':
      mainPanel = renderSecuritySection(loaders);
      break;
    case 'audit':
      mainPanel = renderAuditSection(loaders);
      break;
    case 'config':
      mainPanel = renderSettingsSection();
      break;
    case 'claims':
      mainPanel = renderProfileSection();
      break;
    case 'overview':
    default:
      mainPanel = renderOverviewSection(loaders, actions);
      break;
  }

  return el('div', { className: 'adm-shell' }, [
    sidebar,
    el('section', { className: 'adm-main', role: 'tabpanel' }, [mainPanel])
  ]);
}

export const renderAdminView = renderAdminPanel;

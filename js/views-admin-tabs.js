/**
 * PrasaTek SpendFlow — Enterprise Admin Control Center Section Views
 * Sections: Role Management, Permission Matrix, Security Center, Audit Logs,
 *           System Settings (incl. Announcements), and Admin Profile.
 * Zero native alert(), confirm(), or prompt() calls.
 */

import { adminApi } from './admin-api.js';
import {
  ADMIN_ACTIONS,
  ADMIN_MODULES,
  openPermissionEditorModal,
  openRoleEditorModal,
  pushAdminToast,
  showDeleteConfirmModal,
  showErrorModal,
  showInfoModal,
  showSuccessModal,
  showConfirmModal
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
import { APP_META, DEFAULT_BASE_CURRENCY, FIREBASE_CONFIG, FIRESTORE_DATABASE_ID, SUPPORTED_CURRENCIES } from './config.js';
import {
  deleteAnnouncement,
  formatVerificationCooldown,
  getVerificationCooldownRemaining,
  isVerificationRequestInFlight,
  refreshAuthClaims,
  refreshEmailVerificationStatus,
  saveAnnouncement,
  saveSystemConfig,
  sendVerificationEmailWithCooldown
} from './firebase-service.js';
import { notify, state } from './state.js';
import { downloadCsv, el } from './utils.js';

// ---------- 3. Role Management ----------

export function renderRolesSection(loaders) {
  if (state.adminLoading.roles) return renderLoadingState('Loading roles & RBAC definitions…');
  if (state.adminError.roles) return renderErrorState(state.adminError.roles, () => loaders.loadRoles(true));

  const roles = state.adminRoles || [];
  const canCreate = Boolean(state.isSuperAdmin);
  const canEdit = Boolean(state.isSuperAdmin);

  const header = el('div', { className: 'adm-section-header' }, [
    el('div', {}, [
      el('h2', { className: 'adm-section-title', text: 'Role Management (RBAC)' }),
      el('p', { className: 'adm-section-sub', text: 'Manage system and custom roles. The Super Admin role is immutable to prevent accidental lockout.' })
    ]),
    el('div', { className: 'flex gap-2 wrap' }, [
      el('button', { type: 'button', className: 'btn btn-outline btn-sm', text: 'Refresh', onClick: () => loaders.loadRoles(true) }),
      canCreate ? el('button', {
        type: 'button',
        className: 'btn btn-primary btn-sm',
        text: '+ Create Custom Role',
        onClick: () => openRoleEditorModal({
          onSubmit: async (payload) => {
            await adminApi.createRole(payload);
            pushAdminToast(`Custom role "${payload.name}" created.`, 'success');
            await loaders.loadRoles(true);
          }
        })
      }) : null
    ])
  ]);

  if (!roles.length) {
    return el('div', { className: 'flex-col gap-4' }, [
      header,
      renderEmptyState('No roles loaded', 'Click Refresh to synchronize role definitions from the server.',
        el('button', { type: 'button', className: 'btn btn-primary btn-sm mt-2', text: 'Load Roles', onClick: () => loaders.loadRoles(true) })
      )
    ]);
  }

  const cards = el('div', { className: 'adm-role-grid' }, roles.map((role) => {
    const permCount = ADMIN_MODULES.reduce((sum, m) => sum + (Array.isArray(role.permissions?.[m.id]) ? role.permissions[m.id].length : 0), 0);
    const totalPossible = ADMIN_MODULES.length * ADMIN_ACTIONS.length;

    return el('div', { className: `card adm-role-card ${role.isProtected ? 'is-protected' : ''}` }, [
      el('div', { className: 'flex justify-between items-center gap-2' }, [
        el('div', { className: 'flex items-center gap-2 wrap' }, [
          el('h3', { className: 'adm-role-name', text: role.name }),
          role.isProtected ? el('span', { className: 'adm-badge adm-badge-super', text: 'Protected' }) : null,
          role.isSystem ? el('span', { className: 'adm-badge adm-badge-muted', text: 'System' }) : el('span', { className: 'adm-badge adm-badge-info', text: 'Custom' })
        ]),
        el('span', { className: 'text-xs mono text-muted', text: `${role.userCount ?? 0} user${role.userCount === 1 ? '' : 's'}` })
      ]),
      el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: role.description || 'No description provided.' }),
      el('div', { className: 'adm-role-meta' }, [
        el('span', { className: 'text-xs text-muted mono', text: `ID: ${role.id}` }),
        el('span', { className: 'text-xs fw-600', text: `${permCount} / ${totalPossible} permissions` })
      ]),
      el('div', { className: 'flex gap-2 wrap mt-2' }, [
        el('button', {
          type: 'button',
          className: 'btn btn-outline btn-sm',
          text: 'View Users',
          onClick: async () => {
            try {
              const res = await adminApi.getUsersByRole(role.id);
              const list = res.users || [];
              const msg = list.length
                ? list.map((u) => `${u.displayName || u.email || u.uid} (${u.email || u.uid})`).join('\n')
                : `No users are currently assigned to ${role.name}.`;
              await showInfoModal(`${role.name} Members (${list.length})`, msg, 'Close');
            } catch (err) {
              await showErrorModal('Could Not Load Role Members', err?.message);
            }
          }
        }),
        el('button', {
          type: 'button',
          className: 'btn btn-outline btn-sm',
          text: role.isProtected || !canEdit ? 'View Permissions' : 'Edit Permissions',
          onClick: () => openPermissionEditorModal({
            title: `${role.name} Permissions`,
            subtitle: role.isProtected ? 'Super Admin retains all permissions permanently.' : 'Changes are enforced on all backend API routes.',
            initialPermissions: role.permissions,
            disabled: Boolean(role.isProtected || !canEdit),
            onSubmit: async (permissions) => {
              await adminApi.assignRolePermissions(role.id, permissions);
              pushAdminToast(`Permissions updated for ${role.name}.`, 'success');
              await loaders.loadRoles(true);
            }
          })
        }),
        (!role.isProtected && canEdit) ? el('button', {
          type: 'button',
          className: 'btn btn-outline btn-sm',
          text: 'Edit',
          onClick: () => openRoleEditorModal({
            role,
            onSubmit: async (payload) => {
              await adminApi.updateRole(payload);
              pushAdminToast(`Role "${payload.name}" updated.`, 'success');
              await loaders.loadRoles(true);
            }
          })
        }) : null,
        (!role.isSystem && !role.isProtected && canEdit) ? el('button', {
          type: 'button',
          className: 'btn btn-danger btn-sm',
          text: 'Delete',
          onClick: () => showDeleteConfirmModal({
            title: `Delete "${role.name}"?`,
            message: 'Only unused custom roles can be deleted.',
            confirmLabel: 'Delete Role',
            onConfirm: async () => {
              await adminApi.deleteRole(role.id);
              pushAdminToast(`Deleted role "${role.name}".`, 'success');
              await loaders.loadRoles(true);
            }
          })
        }) : null
      ])
    ]);
  }));

  return el('div', { className: 'flex-col gap-4' }, [header, cards]);
}

// ---------- 4. Permission Management (Matrix) ----------

export function renderPermissionsSection(loaders) {
  if (state.adminLoading.roles) return renderLoadingState('Loading permission matrix…');
  if (state.adminError.roles) return renderErrorState(state.adminError.roles, () => loaders.loadRoles(true));

  const roles = state.adminRoles || [];
  if (!roles.length) {
    return renderEmptyState('Permission matrix unavailable', 'Load roles to inspect and edit module permissions.',
      el('button', { type: 'button', className: 'btn btn-primary btn-sm mt-2', text: 'Load Matrix', onClick: () => loaders.loadRoles(true) })
    );
  }

  const selectedId = roles.some((r) => r.id === state.adminSelectedRoleId) ? state.adminSelectedRoleId : roles[0].id;
  const selectedRole = roles.find((r) => r.id === selectedId) || roles[0];
  const isProtected = Boolean(selectedRole.isProtected || !state.isSuperAdmin);

  const roleSelect = el('select', {
    className: 'select',
    style: { maxWidth: '280px' },
    onChange: (e) => {
      state.adminSelectedRoleId = e.target.value;
      notify();
    }
  }, roles.map((r) => el('option', { value: r.id, text: `${r.name}${r.isProtected ? ' (Protected)' : ''}`, selected: r.id === selectedRole.id })));

  const draft = {};
  for (const mod of ADMIN_MODULES) {
    draft[mod.id] = new Set(Array.isArray(selectedRole.permissions?.[mod.id]) ? selectedRole.permissions[mod.id] : []);
  }

  const saveBtn = el('button', {
    type: 'button',
    className: 'btn btn-primary btn-sm',
    disabled: isProtected,
    text: 'Save Matrix',
    onClick: async () => {
      saveBtn.disabled = true;
      saveBtn.textContent = 'Saving…';
      try {
        const permissions = {};
        for (const mod of ADMIN_MODULES) permissions[mod.id] = Array.from(draft[mod.id]);
        await adminApi.assignRolePermissions(selectedRole.id, permissions);
        pushAdminToast(`Saved permission matrix for ${selectedRole.name}.`, 'success');
        await loaders.loadRoles(true);
      } catch (err) {
        await showErrorModal('Could Not Save Matrix', err?.message);
        saveBtn.disabled = false;
        saveBtn.textContent = 'Save Matrix';
      }
    }
  });

  const matrixTable = el('div', { className: 'table-wrap' }, [
    el('table', { className: 'table adm-matrix-table' }, [
      el('thead', {}, [
        el('tr', {}, [
          el('th', { text: 'Module' }),
          ...ADMIN_ACTIONS.map((a) => el('th', { style: { textAlign: 'center', textTransform: 'capitalize' }, text: a }))
        ])
      ]),
      el('tbody', {}, ADMIN_MODULES.map((mod) =>
        el('tr', {}, [
          el('td', { className: 'fw-600 text-sm', text: mod.label }),
          ...ADMIN_ACTIONS.map((act) => {
            const cb = el('input', {
              type: 'checkbox',
              checked: draft[mod.id].has(act),
              disabled: isProtected,
              'aria-label': `${selectedRole.name} ${mod.label} ${act}`,
              onChange: () => {
                if (cb.checked) draft[mod.id].add(act);
                else draft[mod.id].delete(act);
              }
            });
            return el('td', { className: 'adm-matrix-cell' }, [cb]);
          })
        ])
      ))
    ])
  ]);

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'adm-section-header' }, [
      el('div', {}, [
        el('h2', { className: 'adm-section-title', text: 'Permission Management' }),
        el('p', { className: 'adm-section-sub', text: 'Matrix enforced server-side on every protected Admin API endpoint.' })
      ]),
      el('div', { className: 'flex gap-2 items-center wrap' }, [roleSelect, saveBtn])
    ]),
    selectedRole.isProtected ? el('div', { className: 'banner banner-info' }, [
      el('div', { className: 'text-xs', text: 'Super Admin holds all permissions across every module permanently and cannot be restricted.' })
    ]) : null,
    el('div', { className: 'card' }, [matrixTable])
  ]);
}

// ---------- 5. Security Center ----------

export function renderSecuritySection(loaders) {
  if (state.adminLoading.security) return renderLoadingState('Loading security posture & events…');
  if (state.adminError.security) return renderErrorState(state.adminError.security, () => loaders.loadSecurity(true));

  const data = state.adminSecurity;
  if (!data) {
    return renderEmptyState('Security Center ready', 'Load real security diagnostics from Firebase Authentication and Audit Logs.',
      el('button', { type: 'button', className: 'btn btn-primary btn-sm mt-2', text: 'Load Security Center', onClick: () => loaders.loadSecurity(true) })
    );
  }

  const s = data.summary || {};
  const restricted = data.restrictedAccounts || [];
  const signIns = data.recentSignIns || [];
  const events = data.securityEvents || [];

  const toggleStatus = async (u, nextStatus) => {
    const confirmed = await showConfirmModal({
      title: nextStatus === 'active' ? `Reactivate ${u.email || u.uid}?` : `Disable ${u.email || u.uid}?`,
      message: nextStatus === 'active'
        ? 'Restores sign-in access immediately.'
        : 'Disables Firebase Auth sign-in and revokes active refresh tokens immediately.',
      confirmText: nextStatus === 'active' ? 'Reactivate Account' : 'Disable Account',
      tone: nextStatus === 'active' ? 'confirm' : 'warning',
      inputLabel: nextStatus === 'active' ? '' : 'Reason (recorded in audit log)',
      inputPlaceholder: 'Security review / suspicious activity',
      onConfirm: async (reason) => {
        await adminApi.setUserStatus(u.uid, nextStatus, typeof reason === 'string' ? reason : '');
        pushAdminToast(`Account ${nextStatus === 'active' ? 'reactivated' : 'disabled'}.`, 'success');
        await Promise.all([loaders.loadSecurity(true), loaders.loadUsers(true)]);
      }
    });
    return confirmed;
  };

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'adm-section-header' }, [
      el('div', {}, [
        el('h2', { className: 'adm-section-title', text: 'Security Center' }),
        el('p', { className: 'adm-section-sub', text: 'Live account security posture. Passwords, tokens, secrets, and raw IPs are never exposed.' })
      ]),
      el('button', { type: 'button', className: 'btn btn-outline btn-sm', text: 'Refresh', onClick: () => loaders.loadSecurity(true) })
    ]),
    el('div', { className: 'adm-kpi-grid' }, [
      el('div', { className: 'card adm-kpi-card' }, [
        el('div', { className: 'adm-kpi-label', text: 'Restricted Accounts' }),
        el('div', { className: 'adm-kpi-value', text: String(s.restrictedAccountsCount ?? 0) }),
        el('span', { className: `adm-badge ${(s.restrictedAccountsCount || 0) > 0 ? 'adm-badge-danger' : 'adm-badge-success'}`, text: (s.restrictedAccountsCount || 0) > 0 ? 'Action tracked' : 'All clear' })
      ]),
      el('div', { className: 'card adm-kpi-card' }, [
        el('div', { className: 'adm-kpi-label', text: 'Failed Temp-Admin Attempts' }),
        el('div', { className: 'adm-kpi-value', text: String(s.failedTempAdminAttempts ?? 0) }),
        el('span', { className: `adm-badge ${(s.lockedTempAdminBuckets || 0) > 0 ? 'adm-badge-warning' : 'adm-badge-muted'}`, text: `${s.lockedTempAdminBuckets ?? 0} rate-limited` })
      ]),
      el('div', { className: 'card adm-kpi-card' }, [
        el('div', { className: 'adm-kpi-label', text: 'Unverified Emails' }),
        el('div', { className: 'adm-kpi-value', text: String(s.unverifiedEmailCount ?? 0) }),
        el('span', { className: 'adm-badge adm-badge-info', text: `of ${s.totalAccounts ?? 0} total` })
      ]),
      el('div', { className: 'card adm-kpi-card' }, [
        el('div', { className: 'adm-kpi-label', text: 'Email Delivery Health' }),
        el('div', { className: 'adm-kpi-value', text: `${s.emailDeliverySummary?.sent ?? 0} sent` }),
        el('span', { className: `adm-badge ${(s.emailDeliverySummary?.failed || 0) > 0 ? 'adm-badge-warning' : 'adm-badge-success'}`, text: `${s.emailDeliverySummary?.failed ?? 0} failed` })
      ])
    ]),
    el('div', { className: 'grid-2' }, [
      el('div', { className: 'card flex-col gap-3' }, [
        el('h3', { className: 'card-title', text: 'Suspended / Disabled Accounts' }),
        restricted.length
          ? el('div', { className: 'adm-activity-list' }, restricted.map((u) =>
              el('div', { className: 'adm-activity-item flex justify-between items-center gap-2 wrap' }, [
                el('div', {}, [
                  el('div', { className: 'fw-600 text-sm', text: u.email || u.uid }),
                  el('div', { className: 'text-xs text-muted', text: u.suspendedReason || 'No reason specified' })
                ]),
                el('div', { className: 'flex gap-2 items-center' }, [
                  statusBadge(u.accountStatus),
                  el('button', { type: 'button', className: 'btn btn-primary btn-sm', text: 'Reactivate', onClick: () => toggleStatus(u, 'active') })
                ])
              ])
            ))
          : el('div', { className: 'adm-empty-inline', text: 'No suspended or disabled accounts.' })
      ]),
      el('div', { className: 'card flex-col gap-3' }, [
        el('h3', { className: 'card-title', text: 'Recent Sign-In Activity' }),
        signIns.length
          ? el('div', { className: 'table-wrap' }, [
              el('table', { className: 'table' }, [
                el('thead', {}, [el('tr', {}, [el('th', { text: 'Account' }), el('th', { text: 'Role' }), el('th', { text: 'Last Sign-In' })])]),
                el('tbody', {}, signIns.slice(0, 8).map((u) =>
                  el('tr', {}, [
                    el('td', { className: 'text-sm fw-600', text: u.email || u.uid }),
                    el('td', {}, [roleBadge(u.role)]),
                    el('td', { className: 'text-xs text-muted', text: formatAdminDate(u.lastSignInAt) })
                  ])
                ))
              ])
            ])
          : el('div', { className: 'adm-empty-inline', text: 'No sign-in timestamps available.' })
      ])
    ]),
    el('div', { className: 'card flex-col gap-3' }, [
      el('h3', { className: 'card-title', text: 'Administrative Security Events' }),
      events.length
        ? el('div', { className: 'table-wrap' }, [
            el('table', { className: 'table' }, [
              el('thead', {}, [el('tr', {}, [el('th', { text: 'Timestamp' }), el('th', { text: 'Action' }), el('th', { text: 'Actor' }), el('th', { text: 'Summary' })])]),
              el('tbody', {}, events.map((ev) =>
                el('tr', {}, [
                  el('td', { className: 'text-xs text-muted', text: formatAdminDate(ev.createdAt) }),
                  el('td', {}, [el('span', { className: 'adm-badge adm-badge-info', text: ev.action })]),
                  el('td', { className: 'text-xs mono', text: ev.actorEmail || ev.actorUid }),
                  el('td', { className: 'text-sm', text: ev.summary })
                ])
              ))
            ])
          ])
        : el('div', { className: 'adm-empty-inline', text: 'No security events recorded yet.' })
    ])
  ]);
}

// ---------- 6. Audit Logs ----------

export function renderAuditSection(loaders) {
  const f = state.adminAuditFilters || { search: '', actionFilter: 'ALL', page: 0, pageSize: 20 };
  const payload = state.adminAuditData;

  const searchIn = el('input', {
    type: 'search',
    className: 'input',
    'data-focus-id': 'admin-audit-search',
    placeholder: 'Search action, actor, target, or summary…',
    value: f.search || '',
    onInput: (e) => {
      state.adminAuditFilters = { ...f, search: e.target.value, page: 0 };
    },
    onKeydown: (e) => {
      if (e.key === 'Enter') loaders.loadAuditLogs(true);
    }
  });

  const actionTypes = ['ALL', ...(payload?.actionTypes || [])];
  const actionSel = el('select', {
    className: 'select',
    onChange: (e) => {
      state.adminAuditFilters = { ...f, actionFilter: e.target.value, page: 0 };
      loaders.loadAuditLogs(true);
    }
  }, actionTypes.map((a) => el('option', { value: a, text: a === 'ALL' ? 'All Actions' : a, selected: a === (f.actionFilter || 'ALL') })));

  const toolbar = el('div', { className: 'adm-toolbar' }, [
    searchIn,
    actionSel,
    el('button', { type: 'button', className: 'btn btn-outline btn-sm', text: 'Apply', onClick: () => loaders.loadAuditLogs(true) }),
    el('button', {
      type: 'button',
      className: 'btn btn-outline btn-sm',
      text: 'Export CSV',
      onClick: async () => {
        try {
          const res = await adminApi.exportAuditLogs({ search: f.search, actionFilter: f.actionFilter });
          const rows = res.rows || [];
          downloadCsv(`spendflow-audit-logs-${new Date().toISOString().slice(0, 10)}.csv`,
            ['Timestamp', 'Action', 'Actor Email', 'Actor UID', 'Target', 'Summary', 'Previous Value', 'New Value'],
            rows.map((r) => [
              r.createdAt || '',
              r.action,
              r.actorEmail,
              r.actorUid,
              r.target,
              r.summary,
              r.previousValue ? JSON.stringify(r.previousValue) : '',
              r.newValue ? JSON.stringify(r.newValue) : ''
            ])
          );
          pushAdminToast(`Exported ${rows.length} audit log records.`, 'success');
        } catch (err) {
          await showErrorModal('Export Failed', err?.message);
        }
      }
    })
  ]);

  let content;
  if (state.adminLoading.audit) {
    content = renderLoadingState('Loading permanent audit trail…');
  } else if (state.adminError.audit) {
    content = renderErrorState(state.adminError.audit, () => loaders.loadAuditLogs(true));
  } else {
    const logs = payload?.logs || [];
    content = logs.length
      ? el('div', { className: 'card flex-col gap-3' }, [
          el('div', { className: 'table-wrap' }, [
            el('table', { className: 'table' }, [
              el('thead', {}, [
                el('tr', {}, [
                  el('th', { text: 'Timestamp' }),
                  el('th', { text: 'Action' }),
                  el('th', { text: 'Actor' }),
                  el('th', { text: 'Target' }),
                  el('th', { text: 'Summary' }),
                  el('th', { text: 'Changes' })
                ])
              ]),
              el('tbody', {}, logs.map((l) =>
                el('tr', {}, [
                  el('td', { className: 'text-xs text-muted', text: formatAdminDate(l.createdAt) }),
                  el('td', {}, [el('span', { className: 'adm-badge adm-badge-info', text: l.action })]),
                  el('td', { className: 'text-xs mono', text: l.actorEmail || l.actorUid }),
                  el('td', { className: 'text-xs mono', text: l.target }),
                  el('td', { className: 'text-sm', text: l.summary }),
                  el('td', {}, [
                    (l.previousValue || l.newValue)
                      ? el('button', {
                          type: 'button',
                          className: 'btn btn-outline btn-sm',
                          text: 'Diff',
                          onClick: () => showInfoModal(
                            `${l.action} Change Details`,
                            `Previous:\n${JSON.stringify(l.previousValue, null, 2)}\n\nNew:\n${JSON.stringify(l.newValue, null, 2)}`,
                            'Close'
                          )
                        })
                      : el('span', { className: 'text-xs text-muted', text: '—' })
                  ])
                ])
              ))
            ])
          ]),
          renderPagination({
            page: payload?.page || 0,
            totalPages: payload?.totalPages || 1,
            total: payload?.total || 0,
            pageSize: payload?.pageSize || 20,
            onPage: (nextPage) => {
              state.adminAuditFilters = { ...f, page: nextPage };
              loaders.loadAuditLogs(true);
            }
          })
        ])
      : renderEmptyState('No audit logs found', 'Administrative actions will appear here permanently as they occur.');
  }

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'adm-section-header' }, [
      el('div', {}, [
        el('h2', { className: 'adm-section-title', text: 'Audit Logs' }),
        el('p', { className: 'adm-section-sub', text: 'Permanent append-only ledger. Client updates and deletions are blocked in firestore.rules.' })
      ])
    ]),
    toolbar,
    content
  ]);
}

// ---------- 7. System Settings & Announcements ----------

export function renderSettingsSection() {
  const cfg = state.systemConfig || {
    maintenanceMode: false,
    maintenanceMessage: '',
    allowNewSignups: true,
    minSupportedVersion: APP_META.version,
    defaultCurrency: DEFAULT_BASE_CURRENCY,
    featureFlags: { smsDetectionEnabled: true, aiAssistantEnabled: false }
  };

  const maintCb = el('input', { type: 'checkbox', checked: Boolean(cfg.maintenanceMode) });
  const signupsCb = el('input', { type: 'checkbox', checked: cfg.allowNewSignups !== false });
  const smsCb = el('input', { type: 'checkbox', checked: cfg.featureFlags?.smsDetectionEnabled !== false });
  const aiCb = el('input', { type: 'checkbox', checked: Boolean(cfg.featureFlags?.aiAssistantEnabled) });
  const msgIn = el('input', { type: 'text', className: 'input', value: cfg.maintenanceMessage || '', placeholder: 'Optional maintenance banner message' });
  const verIn = el('input', { type: 'text', className: 'input mono', value: cfg.minSupportedVersion || APP_META.version });
  const currSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) =>
    el('option', { value: c, text: c, selected: c === (cfg.defaultCurrency || DEFAULT_BASE_CURRENCY) })
  ));

  const settingsCard = el('form', {
    className: 'card flex-col gap-3',
    onSubmit: async (e) => {
      e.preventDefault();
      try {
        await saveSystemConfig({
          maintenanceMode: maintCb.checked,
          maintenanceMessage: msgIn.value.trim(),
          allowNewSignups: signupsCb.checked,
          minSupportedVersion: verIn.value.trim() || APP_META.version,
          defaultCurrency: currSel.value,
          featureFlags: { smsDetectionEnabled: smsCb.checked, aiAssistantEnabled: aiCb.checked }
        });
        await showSuccessModal('Settings Saved', 'Platform configuration has been updated in Firestore (systemConfig/main).');
      } catch (err) {
        await showErrorModal('Could Not Save Settings', err?.message);
      }
    }
  }, [
    el('h3', { className: 'card-title', text: 'Platform Configuration (systemConfig/main)' }),
    el('div', { className: 'adm-form-grid' }, [
      el('label', { className: 'flex items-center gap-2 text-sm fw-600' }, [maintCb, el('span', { text: 'Maintenance Mode' })]),
      el('label', { className: 'flex items-center gap-2 text-sm fw-600' }, [signupsCb, el('span', { text: 'Allow New Sign-Ups' })]),
      el('label', { className: 'flex items-center gap-2 text-sm fw-600' }, [smsCb, el('span', { text: 'SMS Detection Feature Flag' })]),
      el('label', { className: 'flex items-center gap-2 text-sm fw-600' }, [aiCb, el('span', { text: 'AI Assistant Feature Flag' })])
    ]),
    el('div', { className: 'adm-form-grid' }, [
      el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Default Currency' }), currSel]),
      el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Min Supported Version' }), verIn])
    ]),
    el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Maintenance Message' }), msgIn]),
    el('div', { className: 'flex justify-end' }, [el('button', { type: 'submit', className: 'btn btn-primary btn-sm', text: 'Save Settings' })])
  ]);

  const titleIn = el('input', { type: 'text', className: 'input', placeholder: 'Announcement title', maxlength: 100 });
  const bodyIn = el('textarea', { className: 'textarea', rows: 2, placeholder: 'Broadcast message to all signed-in users…', maxlength: 500 });
  const sevSel = el('select', { className: 'select' }, [
    el('option', { value: 'info', text: 'Info' }),
    el('option', { value: 'warn', text: 'Warning' }),
    el('option', { value: 'success', text: 'Success' })
  ]);

  const anns = state.announcements || [];
  const annCard = el('div', { className: 'card flex-col gap-3' }, [
    el('h3', { className: 'card-title', text: 'Platform Announcements' }),
    el('form', {
      className: 'flex-col gap-2',
      onSubmit: async (e) => {
        e.preventDefault();
        try {
          await saveAnnouncement({ title: titleIn.value, body: bodyIn.value, severity: sevSel.value, active: true });
          titleIn.value = '';
          bodyIn.value = '';
          pushAdminToast('Announcement published.', 'success');
        } catch (err) {
          await showErrorModal('Announcement Error', err?.message);
        }
      }
    }, [
      el('div', { className: 'adm-form-grid' }, [titleIn, sevSel]),
      bodyIn,
      el('div', { className: 'flex justify-end' }, [el('button', { type: 'submit', className: 'btn btn-primary btn-sm', text: '+ Publish Notice' })])
    ]),
    anns.length
      ? el('div', { className: 'adm-activity-list mt-2' }, anns.map((a) =>
          el('div', { className: 'adm-activity-item flex justify-between items-center gap-2 wrap' }, [
            el('div', {}, [
              el('div', { className: 'fw-600 text-sm', text: a.title }),
              el('div', { className: 'text-xs text-muted', text: a.body })
            ]),
            el('div', { className: 'flex gap-2 items-center' }, [
              el('span', { className: `adm-badge ${a.active ? 'adm-badge-success' : 'adm-badge-muted'}`, text: a.active ? 'Active' : 'Paused' }),
              el('button', {
                type: 'button',
                className: 'btn btn-outline btn-sm',
                text: a.active ? 'Pause' : 'Activate',
                onClick: async () => {
                  try {
                    await saveAnnouncement({ ...a, active: !a.active }, a.id);
                    pushAdminToast(`Announcement ${a.active ? 'paused' : 'activated'}.`, 'info');
                  } catch (err) {
                    await showErrorModal('Update Failed', err?.message);
                  }
                }
              }),
              el('button', {
                type: 'button',
                className: 'btn btn-danger btn-sm',
                text: 'Delete',
                onClick: () => showDeleteConfirmModal({
                  title: 'Delete Announcement?',
                  message: `Remove "${a.title}" from all users?`,
                  confirmLabel: 'Delete Notice',
                  onConfirm: async () => {
                    await deleteAnnouncement(a);
                    pushAdminToast('Announcement deleted.', 'success');
                  }
                })
              })
            ])
          ])
        ))
      : el('div', { className: 'adm-empty-inline', text: 'No platform announcements created yet.' })
  ]);

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'adm-section-header' }, [
      el('div', {}, [
        el('h2', { className: 'adm-section-title', text: 'System Settings' }),
        el('p', { className: 'adm-section-sub', text: 'Control platform availability, feature flags, default currency, and live user broadcasts.' })
      ])
    ]),
    settingsCard,
    annCard
  ]);
}

// ---------- 8. Admin Profile & Live Verification ----------

export function renderProfileSection() {
  const u = state.user;
  const c = state.claims || {};
  const remainSec = getVerificationCooldownRemaining();
  const inFlight = isVerificationRequestInFlight();

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'adm-section-header' }, [
      el('div', {}, [
        el('h2', { className: 'adm-section-title', text: 'Admin Profile & Verification' }),
        el('p', { className: 'adm-section-sub', text: 'Inspect your verified JWT claims, active role source, and email verification diagnostics.' })
      ]),
      el('button', {
        type: 'button',
        className: 'btn btn-primary btn-sm',
        text: 'Refresh Claims',
        onClick: async () => {
          try {
            await refreshAuthClaims();
            pushAdminToast('ID token claims refreshed from Firebase Auth.', 'success');
          } catch (err) {
            await showErrorModal('Refresh Failed', err?.message);
          }
        }
      })
    ]),
    el('div', { className: 'grid-2' }, [
      el('div', { className: 'card flex-col gap-3' }, [
        el('h3', { className: 'card-title', text: 'Active Administrator Identity' }),
        el('div', { className: 'adm-detail-grid' }, [
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Display Name' }), el('div', { className: 'fw-600 text-sm', text: u?.displayName || '—' })]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Email' }), el('div', { className: 'fw-600 text-sm', text: u?.email || '—' })]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Firebase UID' }), el('div', { className: 'mono text-xs adm-break-all', text: u?.uid || '—' })]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Verified Role' }), el('div', {}, [roleBadge(state.role)])]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Authorization Source' }), el('div', { className: 'text-sm fw-600', text: state.roleSource || 'none' })]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Sign-In Provider' }), el('div', { className: 'text-sm mono', text: c.signInProvider || 'unknown' })]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Token Issued' }), el('div', { className: 'text-xs', text: c.issuedAtTime || '—' })]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Token Expires' }), el('div', { className: 'text-xs', text: c.expirationTime || '—' })])
        ])
      ]),
      el('div', { className: 'card flex-col gap-3' }, [
        el('h3', { className: 'card-title', text: 'Environment & Email Verification' }),
        el('div', { className: 'adm-detail-grid' }, [
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Firebase Project' }), el('div', { className: 'mono text-xs', text: FIREBASE_CONFIG.projectId })]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Firestore Database' }), el('div', { className: 'mono text-xs adm-break-all', text: FIRESTORE_DATABASE_ID })]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Email Verified' }), el('div', {}, [el('span', { className: `adm-badge ${state.emailVerified ? 'adm-badge-success' : 'adm-badge-warning'}`, text: state.emailVerified ? 'Verified' : 'Unverified' })])]),
          el('div', { className: 'adm-detail-item' }, [el('div', { className: 'text-xs text-muted', text: 'Server Claims' }), el('div', { className: 'mono text-xs', text: `admin=${Boolean(c.admin)} superAdmin=${Boolean(c.superAdmin)}` })])
        ]),
        el('div', { className: 'flex gap-2 wrap mt-2' }, [
          el('button', {
            type: 'button',
            className: 'btn btn-outline btn-sm',
            text: 'Check Verification',
            onClick: async () => {
              try {
                await refreshEmailVerificationStatus();
                pushAdminToast(state.emailVerified ? 'Email verified.' : 'Email still unverified.', state.emailVerified ? 'success' : 'info');
              } catch (err) {
                await showErrorModal('Check Failed', err?.message);
              }
            }
          }),
          (!state.emailVerified && u?.email) ? el('button', {
            type: 'button',
            className: 'btn btn-primary btn-sm',
            disabled: remainSec > 0 || inFlight,
            text: remainSec > 0 ? `Resend in ${formatVerificationCooldown(remainSec)}` : (inFlight ? 'Sending…' : 'Send Verification Link'),
            onClick: async () => {
              try {
                await sendVerificationEmailWithCooldown();
                pushAdminToast('Verification email sent.', 'success');
              } catch (err) {
                await showErrorModal('Email Error', err?.message);
              }
            }
          }) : null
        ]),
        el('div', { className: 'banner banner-info mt-1' }, [
          el('div', { className: 'text-xs', text: 'Provisioning note: Super Admin privileges are assigned server-side only via Firebase Admin SDK custom claims. Client code can never self-promote.' })
        ])
      ])
    ])
  ]);
}

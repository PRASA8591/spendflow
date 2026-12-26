/**
 * PrasaTek SpendFlow — Super Admin Panel
 * Accessible ONLY when Firebase Auth JWT custom claim (superAdmin == true || role == 'super_admin')
 * is verified on the token AND enforced server-side by firestore.rules.
 */

import { APP_META, DEFAULT_BASE_CURRENCY, FIREBASE_CONFIG, FIRESTORE_DATABASE_ID, SUPPORTED_CURRENCIES } from './config.js';
import {
  deleteAnnouncement,
  deleteDirectoryUser,
  refreshAuthClaims,
  saveAnnouncement,
  saveSystemConfig,
  updateDirectoryUserRoleNote,
  updateDirectoryUserStatus
} from './firebase-service.js';
import { notify, pushToast, state } from './state.js';
import { downloadCsv, el, formatDate } from './utils.js';

const ADMIN_TABS = [
  { id: 'overview', label: 'Overview' },
  { id: 'users', label: 'User Directory' },
  { id: 'announcements', label: 'Announcements' },
  { id: 'config', label: 'System Config' },
  { id: 'audit', label: 'Audit Logs' },
  { id: 'claims', label: 'Claim Verification' }
];

function formatTs(ts) {
  if (!ts) return '—';
  if (typeof ts.toMillis === 'function') return new Date(ts.toMillis()).toLocaleString();
  if (typeof ts === 'number') return new Date(ts).toLocaleString();
  return String(ts);
}

function renderTabBar() {
  return el('div', { className: 'admin-tabs', role: 'tablist', 'aria-label': 'Admin Panel Sections' }, ADMIN_TABS.map((t) =>
    el('button', {
      type: 'button',
      role: 'tab',
      'aria-selected': state.adminTab === t.id ? 'true' : 'false',
      className: `admin-tab ${state.adminTab === t.id ? 'active' : ''}`,
      text: t.label,
      onClick: () => {
        state.adminTab = t.id;
        notify();
      }
    })
  ));
}

function renderOverview(actions) {
  const users = state.adminUsers || [];
  const activeUsers = users.filter((u) => u.accountStatus !== 'suspended').length;
  const suspendedUsers = users.filter((u) => u.accountStatus === 'suspended').length;
  const activeAnn = (state.announcements || []).filter((a) => a.active).length;
  const cfg = state.systemConfig;

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'grid-stats' }, [
      el('div', { className: 'card stat-card' }, [
        el('div', { className: 'text-xs text-muted fw-600', text: 'Directory Users' }),
        el('div', { className: 'stat-value mt-1', text: String(users.length) }),
        el('span', { className: 'pill pill-emerald', text: `${activeUsers} active` })
      ]),
      el('div', { className: 'card stat-card' }, [
        el('div', { className: 'text-xs text-muted fw-600', text: 'Suspended Accounts' }),
        el('div', { className: 'stat-value mt-1', text: String(suspendedUsers) }),
        el('span', { className: `pill ${suspendedUsers > 0 ? 'pill-coral' : 'pill-muted'}`, text: suspendedUsers > 0 ? 'Needs review' : 'Clear' })
      ]),
      el('div', { className: 'card stat-card' }, [
        el('div', { className: 'text-xs text-muted fw-600', text: 'Active Announcements' }),
        el('div', { className: 'stat-value mt-1', text: String(activeAnn) }),
        el('span', { className: 'pill pill-muted', text: `${(state.announcements || []).length} total` })
      ]),
      el('div', { className: 'card stat-card' }, [
        el('div', { className: 'text-xs text-muted fw-600', text: 'Audit Events' }),
        el('div', { className: 'stat-value mt-1', text: String((state.auditLogs || []).length) }),
        el('span', { className: 'pill pill-emerald', text: 'Append-only' })
      ])
    ]),
    el('div', { className: 'grid-2' }, [
      el('div', { className: 'card flex-col gap-3' }, [
        el('h2', { className: 'card-title', text: 'Platform Health & Role Gate' }),
        el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Verified Role Claim' }), el('span', { className: 'pill pill-emerald', text: 'SUPER ADMIN' })]),
        el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Maintenance Mode' }), el('span', { className: `pill ${cfg?.maintenanceMode ? 'pill-amber' : 'pill-emerald'}`, text: cfg?.maintenanceMode ? 'Enabled' : 'Normal' })]),
        el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Default Currency' }), el('span', { className: 'pill pill-muted mono', text: cfg?.defaultCurrency || DEFAULT_BASE_CURRENCY })]),
        el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Min Supported Version' }), el('span', { className: 'mono text-sm', text: cfg?.minSupportedVersion || APP_META.version })]),
        el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Private Ledger Isolation' }), el('span', { className: 'pill pill-emerald', text: 'Owner UID Only' })])
      ]),
      el('div', { className: 'card flex-col gap-3' }, [
        el('h2', { className: 'card-title', text: 'Quick Admin Functions' }),
        el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'Manage platform metadata, broadcast notices to users, and inspect immutable audit logs without exposing private user bank transactions.' }),
        el('div', { className: 'flex gap-2 wrap' }, [
          el('button', { className: 'btn btn-primary btn-sm', text: '+ New Announcement', onClick: () => { state.adminTab = 'announcements'; notify(); } }),
          el('button', { className: 'btn btn-outline btn-sm', text: 'Manage Users', onClick: () => { state.adminTab = 'users'; notify(); } }),
          el('button', { className: 'btn btn-outline btn-sm', text: 'System Config', onClick: () => { state.adminTab = 'config'; notify(); } }),
          el('button', { className: 'btn btn-outline btn-sm', text: 'Open User Dashboard', onClick: () => actions.navigate('dashboard') })
        ]),
        el('div', { className: 'banner banner-info mt-2' }, [
          el('div', { className: 'text-xs', text: 'Privacy boundary: Super Admin can manage platform status, announcements, and account directory metadata. Individual user transactions, balances, and bank alerts remain strictly owner-only in firestore.rules.' })
        ])
      ])
    ])
  ]);
}

function renderUsersTab() {
  const q = (state.adminUserSearch || '').trim().toLowerCase();
  const list = (state.adminUsers || []).filter((u) => {
    if (!q) return true;
    return [u.displayName, u.email, u.userId, u.roleNote, u.accountStatus]
      .some((v) => String(v || '').toLowerCase().includes(q));
  });

  const searchIn = el('input', {
    className: 'input',
    type: 'search',
    'data-focus-id': 'admin-user-search',
    placeholder: 'Search by name, email, UID, or status…',
    value: state.adminUserSearch || '',
    onInput: (e) => {
      state.adminUserSearch = e.target.value;
      notify();
    }
  });

  return el('div', { className: 'card flex-col gap-3' }, [
    el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
      el('div', {}, [
        el('h2', { className: 'card-title', text: `User Directory (${list.length})` }),
        el('div', { className: 'text-xs text-muted', text: 'Account metadata only — private financial ledgers are never readable here.' })
      ]),
      el('div', { style: { minWidth: '240px', maxWidth: '340px', flex: '1' } }, [searchIn])
    ]),
    list.length
      ? el('div', { className: 'table-wrap' }, [
        el('table', { className: 'data-table' }, [
          el('thead', {}, [el('tr', {}, [
            el('th', { text: 'User' }),
            el('th', { text: 'UID' }),
            el('th', { text: 'Currency' }),
            el('th', { text: 'Status' }),
            el('th', { text: 'Label' }),
            el('th', { text: 'Last Seen' }),
            el('th', { text: 'Actions' })
          ])]),
          el('tbody', {}, list.map((u) => {
            const isSelf = u.id === state.user?.uid;
            const suspended = u.accountStatus === 'suspended';
            return el('tr', {}, [
              el('td', {}, [
                el('div', { className: 'fw-600', text: u.displayName || 'Unnamed User' }),
                el('div', { className: 'text-xs text-muted', text: u.email || 'Guest / No email' })
              ]),
              el('td', { className: 'mono text-xs', text: (u.id || '').slice(0, 14) + ((u.id || '').length > 14 ? '…' : '') }),
              el('td', { className: 'mono text-xs', text: u.baseCurrency || DEFAULT_BASE_CURRENCY }),
              el('td', {}, [
                el('span', { className: `pill ${suspended ? 'pill-coral' : 'pill-emerald'}`, text: suspended ? 'Suspended' : 'Active' }),
                suspended && u.suspendedReason ? el('div', { className: 'text-xs text-muted mt-1', text: u.suspendedReason }) : null
              ]),
              el('td', { className: 'text-xs', text: u.roleNote || (isSelf ? 'You (Admin)' : '—') }),
              el('td', { className: 'text-xs text-muted', text: formatTs(u.lastSeenAt) }),
              el('td', {}, [
                el('div', { className: 'flex gap-1 wrap' }, [
                  el('button', {
                    className: 'btn btn-outline btn-sm',
                    text: 'Label',
                    onClick: async () => {
                      const label = window.prompt('Admin note/label (max 60 chars):', u.roleNote || '');
                      if (label === null) return;
                      try {
                        await updateDirectoryUserRoleNote(u, label);
                        pushToast('Admin label saved & logged');
                      } catch (err) { pushToast(err.message, 'error'); }
                    }
                  }),
                  !isSelf ? el('button', {
                    className: `btn btn-sm ${suspended ? 'btn-primary' : 'btn-danger'}`,
                    text: suspended ? 'Reactivate' : 'Suspend',
                    onClick: async () => {
                      let reason = '';
                      if (!suspended) {
                        const r = window.prompt('Reason for suspension (shown to user):', 'Account under administrative review');
                        if (r === null) return;
                        reason = r;
                      }
                      try {
                        await updateDirectoryUserStatus(u, suspended ? 'active' : 'suspended', reason);
                        pushToast(suspended ? 'Account reactivated' : 'Account suspended');
                      } catch (err) { pushToast(err.message, 'error'); }
                    }
                  }) : null,
                  !isSelf ? el('button', {
                    className: 'btn btn-outline btn-sm',
                    text: 'Remove',
                    onClick: async () => {
                      if (!window.confirm(`Remove directory entry for ${u.email || u.displayName || u.id}? (Their private ledger is untouched.)`)) return;
                      try {
                        await deleteDirectoryUser(u);
                        pushToast('Directory entry removed');
                      } catch (err) { pushToast(err.message, 'error'); }
                    }
                  }) : null
                ])
              ])
            ]);
          }))
        ])
      ])
      : el('div', { className: 'empty-state' }, [
        el('h3', { text: 'No users found' }),
        el('p', { className: 'text-sm text-muted', text: 'Users appear automatically after signing in with the updated web or Android client.' })
      ])
  ]);
}

function renderAnnouncementsTab() {
  const titleIn = el('input', { className: 'input', maxlength: '100', placeholder: 'e.g. Scheduled Sync Maintenance' });
  const bodyIn = el('textarea', { className: 'input', maxlength: '500', rows: '3', placeholder: 'Message shown to signed-in users on their dashboard…' });
  const sevSel = el('select', { className: 'select' }, [
    el('option', { value: 'info', text: 'Info (Neutral)' }),
    el('option', { value: 'warn', text: 'Warning (Amber)' }),
    el('option', { value: 'success', text: 'Success (Emerald)' })
  ]);

  const list = state.announcements || [];
  return el('div', { className: 'flex-col gap-4' }, [
    el('form', {
      className: 'card flex-col gap-3',
      onSubmit: async (e) => {
        e.preventDefault();
        try {
          await saveAnnouncement({ title: titleIn.value, body: bodyIn.value, severity: sevSel.value, active: true });
          titleIn.value = '';
          bodyIn.value = '';
          pushToast('Announcement published & logged');
        } catch (err) { pushToast(err.message, 'error'); }
      }
    }, [
      el('h2', { className: 'card-title', text: 'Publish User Dashboard Announcement' }),
      el('div', { className: 'form-grid' }, [
        el('div', { className: 'field' }, [el('label', { text: 'Title' }), titleIn]),
        el('div', { className: 'field' }, [el('label', { text: 'Severity' }), sevSel])
      ]),
      el('div', { className: 'field' }, [el('label', { text: 'Message' }), bodyIn]),
      el('button', { type: 'submit', className: 'btn btn-primary', style: { alignSelf: 'flex-start' }, text: 'Publish Announcement' })
    ]),
    el('div', { className: 'card flex-col gap-2' }, [
      el('h2', { className: 'card-title mb-2', text: `All Announcements (${list.length})` }),
      list.length
        ? el('div', {}, list.map((a) => el('div', { className: 'list-row wrap gap-2' }, [
          el('div', { className: 'grow' }, [
            el('div', { className: 'flex items-center gap-2 wrap' }, [
              el('span', { className: 'fw-700 text-sm', text: a.title }),
              el('span', { className: `pill ${a.severity === 'warn' ? 'pill-amber' : a.severity === 'success' ? 'pill-emerald' : 'pill-muted'}`, text: a.severity || 'info' }),
              el('span', { className: `pill ${a.active ? 'pill-emerald' : 'pill-muted'}`, text: a.active ? 'Active' : 'Hidden' })
            ]),
            el('div', { className: 'text-sm text-muted mt-1', text: a.body }),
            el('div', { className: 'text-xs text-muted mt-1', text: `Updated ${formatTs(a.updatedAt)}` })
          ]),
          el('div', { className: 'flex gap-2' }, [
            el('button', {
              className: 'btn btn-outline btn-sm',
              text: a.active ? 'Hide' : 'Activate',
              onClick: async () => {
                try {
                  await saveAnnouncement({ ...a, active: !a.active }, a.id);
                  pushToast(a.active ? 'Announcement hidden' : 'Announcement activated');
                } catch (err) { pushToast(err.message, 'error'); }
              }
            }),
            el('button', {
              className: 'btn btn-danger btn-sm',
              text: 'Delete',
              onClick: async () => {
                if (!window.confirm(`Delete announcement "${a.title}"?`)) return;
                try {
                  await deleteAnnouncement(a);
                  pushToast('Announcement deleted');
                } catch (err) { pushToast(err.message, 'error'); }
              }
            })
          ])
        ])))
        : el('div', { className: 'text-sm text-muted', text: 'No announcements published yet.' })
    ])
  ]);
}

function renderConfigTab() {
  const cfg = state.systemConfig || {
    maintenanceMode: false,
    maintenanceMessage: 'Scheduled maintenance is in progress. Data sync resumes shortly.',
    allowNewSignups: true,
    minSupportedVersion: APP_META.version,
    defaultCurrency: DEFAULT_BASE_CURRENCY
  };

  const maintCheck = el('input', { type: 'checkbox', checked: Boolean(cfg.maintenanceMode), style: { width: '20px', height: '20px' } });
  const signupCheck = el('input', { type: 'checkbox', checked: cfg.allowNewSignups !== false, style: { width: '20px', height: '20px' } });
  const msgIn = el('textarea', { className: 'input', maxlength: '400', rows: '3', value: cfg.maintenanceMessage || '' });
  const verIn = el('input', { className: 'input mono', maxlength: '24', value: cfg.minSupportedVersion || APP_META.version });
  const curSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) =>
    el('option', { value: c.code, selected: (cfg.defaultCurrency || DEFAULT_BASE_CURRENCY) === c.code, text: `${c.code} — ${c.name}` })
  ));

  return el('form', {
    className: 'card flex-col gap-3',
    onSubmit: async (e) => {
      e.preventDefault();
      try {
        await saveSystemConfig({
          maintenanceMode: maintCheck.checked,
          maintenanceMessage: msgIn.value,
          allowNewSignups: signupCheck.checked,
          minSupportedVersion: verIn.value,
          defaultCurrency: curSel.value
        });
        pushToast('System configuration saved & audited');
      } catch (err) { pushToast(err.message, 'error'); }
    }
  }, [
    el('h2', { className: 'card-title', text: 'Platform System Configuration' }),
    el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'Stored at systemConfig/main. Signed-in users can read this notice banner; only verified Super Admin tokens can modify it.' }),
    el('div', { className: 'list-row' }, [
      el('div', { className: 'grow' }, [
        el('div', { className: 'fw-600 text-sm', text: 'Maintenance Mode Banner' }),
        el('div', { className: 'text-xs text-muted', text: 'Displays an amber maintenance notice across User Dashboards.' })
      ]),
      maintCheck
    ]),
    el('div', { className: 'list-row' }, [
      el('div', { className: 'grow' }, [
        el('div', { className: 'fw-600 text-sm', text: 'Allow New Signups (UI Flag)' }),
        el('div', { className: 'text-xs text-muted', text: 'Controls guidance state across clients (pair with Firebase Console settings for enforcement).' })
      ]),
      signupCheck
    ]),
    el('div', { className: 'field' }, [el('label', { text: 'Maintenance Message' }), msgIn]),
    el('div', { className: 'form-grid' }, [
      el('div', { className: 'field' }, [el('label', { text: 'Default Platform Currency' }), curSel]),
      el('div', { className: 'field' }, [el('label', { text: 'Minimum Supported App Version' }), verIn])
    ]),
    el('div', { className: 'flex justify-between items-center wrap gap-2 mt-2' }, [
      el('span', { className: 'text-xs text-muted', text: cfg.updatedAt ? `Last updated ${formatTs(cfg.updatedAt)}` : 'Not saved yet — using defaults' }),
      el('button', { type: 'submit', className: 'btn btn-primary', text: 'Save System Config' })
    ])
  ]);
}

function renderAuditTab() {
  const logs = state.auditLogs || [];
  return el('div', { className: 'card flex-col gap-3' }, [
    el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
      el('div', {}, [
        el('h2', { className: 'card-title', text: `Immutable Admin Audit Logs (${logs.length})` }),
        el('div', { className: 'text-xs text-muted', text: 'Append-only records — firestore.rules blocks all updates and deletions.' })
      ]),
      logs.length ? el('button', {
        className: 'btn btn-outline btn-sm',
        text: 'Export CSV',
        onClick: () => {
          downloadCsv(
            `spendflow-audit-logs-${new Date().toISOString().slice(0, 10)}.csv`,
            ['Timestamp', 'Action', 'Actor Email', 'Actor UID', 'Target', 'Summary'],
            logs.map((l) => [formatTs(l.createdAt), l.action, l.actorEmail || '', l.actorUid, l.target, l.summary])
          );
          pushToast('Audit log CSV exported');
        }
      }) : null
    ]),
    logs.length
      ? el('div', { className: 'table-wrap' }, [
        el('table', { className: 'data-table' }, [
          el('thead', {}, [el('tr', {}, [
            el('th', { text: 'Time' }),
            el('th', { text: 'Action' }),
            el('th', { text: 'Actor' }),
            el('th', { text: 'Target' }),
            el('th', { text: 'Summary' })
          ])]),
          el('tbody', {}, logs.map((l) => el('tr', {}, [
            el('td', { className: 'text-xs text-muted', text: formatTs(l.createdAt) }),
            el('td', {}, [el('span', { className: 'pill pill-muted mono', text: l.action })]),
            el('td', { className: 'text-xs', text: l.actorEmail || l.actorUid }),
            el('td', { className: 'mono text-xs', text: l.target }),
            el('td', { className: 'text-sm', text: l.summary })
          ])))
        ])
      ])
      : el('div', { className: 'empty-state' }, [
        el('h3', { text: 'No audit events yet' }),
        el('p', { className: 'text-sm text-muted', text: 'Administrative updates to users, announcements, and system config are logged here permanently.' })
      ])
  ]);
}

function renderClaimsTab() {
  const c = state.claims || {};
  const user = state.user;
  const setupCmd = 'GOOGLE_APPLICATION_CREDENTIALS=/path/to/serviceAccountKey.json node scripts/set-super-admin.mjs punsaraprasanna@gmail.com';

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card flex-col gap-2' }, [
      el('div', { className: 'flex justify-between items-center wrap gap-2 mb-2' }, [
        el('h2', { className: 'card-title', text: 'Live Firebase Auth Custom Claim Check' }),
        el('button', {
          className: 'btn btn-primary btn-sm',
          text: 'Re-verify Claim Token',
          onClick: async () => {
            try {
              const info = await refreshAuthClaims();
              pushToast(`Claim refreshed — role: ${info.isSuperAdmin ? 'SUPER ADMIN' : 'NORMAL USER'}`);
            } catch (err) { pushToast(err.message, 'error'); }
          }
        })
      ]),
      el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Authenticated UID' }), el('span', { className: 'mono text-xs', text: user?.uid || '—' })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Email' }), el('span', { className: 'text-sm', text: user?.email || '—' })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Claim: role' }), el('span', { className: 'pill pill-emerald mono', text: c.role || 'user' })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Claim: superAdmin' }), el('span', { className: `pill ${c.superAdmin ? 'pill-emerald' : 'pill-muted'} mono`, text: String(Boolean(c.superAdmin)) })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Sign-In Provider' }), el('span', { className: 'mono text-xs', text: c.signInProvider || '—' })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Token Issued At' }), el('span', { className: 'text-xs text-muted', text: c.issuedAtTime || '—' })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Token Expires At' }), el('span', { className: 'text-xs text-muted', text: c.expirationTime || '—' })]),
      el('div', { className: 'list-row' }, [el('span', { className: 'text-sm fw-600', text: 'Last Verified' }), el('span', { className: 'text-xs text-muted', text: state.tokenMeta?.verifiedAt ? formatDate(state.tokenMeta.verifiedAt) : '—' })])
    ]),
    el('div', { className: 'card flex-col gap-2' }, [
      el('h2', { className: 'card-title', text: 'Server-Side Claim Provisioning (Admin SDK Only)' }),
      el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: `Custom claims for project "${FIREBASE_CONFIG.projectId}" (DB: ${FIRESTORE_DATABASE_ID}) can only be assigned from a trusted server using the Firebase Admin SDK — never from browser code.` }),
      el('pre', { className: 'code-block mono', text: setupCmd }),
      el('div', { className: 'text-xs text-muted', text: 'Pass --revoke to remove Super Admin access. Users receive updated claims after clicking "Re-verify Claim Token" or signing in again.' })
    ])
  ]);
}

export function renderAdminPanel(actions) {
  if (!state.isSuperAdmin) {
    return el('div', { className: 'card empty-state' }, [
      el('h3', { text: 'Super Admin Claim Required' }),
      el('p', { className: 'text-sm text-muted', text: 'Your Firebase Auth token does not carry the super_admin custom claim.' }),
      el('button', { className: 'btn btn-primary mt-2', text: 'Return to User Dashboard', onClick: () => actions.navigate('dashboard') })
    ]);
  }

  let body;
  switch (state.adminTab) {
    case 'users': body = renderUsersTab(); break;
    case 'announcements': body = renderAnnouncementsTab(); break;
    case 'config': body = renderConfigTab(); break;
    case 'audit': body = renderAuditTab(); break;
    case 'claims': body = renderClaimsTab(); break;
    default: body = renderOverview(actions);
  }

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card card-admin-hero' }, [
      el('div', { className: 'flex justify-between items-center wrap gap-3' }, [
        el('div', {}, [
          el('div', { className: 'flex items-center gap-2 wrap' }, [
            el('span', { className: 'pill pill-amber', text: 'SUPER ADMIN' }),
            el('span', { className: 'text-xs', style: { color: '#A7C7BE' }, text: 'Custom Claim Verified' })
          ]),
          el('h2', { style: { margin: '6px 0 2px', fontSize: '1.35rem', fontWeight: '800' }, text: 'PrasaTek SpendFlow Control Center' }),
          el('div', { className: 'text-sm', style: { color: '#A7C7BE' }, text: `${state.user?.email || state.user?.uid} • Private user ledgers stay isolated.` })
        ]),
        el('button', { className: 'btn btn-sm', style: { background: 'rgba(255,255,255,0.14)', color: '#ECFDF5' }, text: 'View User Dashboard', onClick: () => actions.navigate('dashboard') })
      ])
    ]),
    renderTabBar(),
    body
  ]);
}

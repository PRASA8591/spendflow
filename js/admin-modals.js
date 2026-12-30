/**
 * PrasaTek SpendFlow — Enterprise Custom Modal & Notification System
 * Zero native browser alert(), confirm(), or prompt() calls anywhere in the Admin Panel.
 * Accessible (ARIA dialog, Escape to close, Tab focus retention, focus restore, loading states).
 */

import { SUPPORTED_CURRENCIES } from './config.js';
import { pushToast } from './state.js';
import { el } from './utils.js';

export const ADMIN_MODULES = [
  { id: 'dashboard', label: 'Overview Dashboard' },
  { id: 'users', label: 'User Management' },
  { id: 'roles', label: 'Role Management' },
  { id: 'permissions', label: 'Permission Management' },
  { id: 'security', label: 'Security Center' },
  { id: 'audit', label: 'Audit Logs' },
  { id: 'settings', label: 'System Settings' }
];

export const ADMIN_ACTIONS = ['view', 'create', 'edit', 'delete', 'manage', 'export'];

const ICONS = {
  success: '✓',
  error: '✕',
  warning: '!',
  info: 'i',
  delete: '⌫',
  confirm: '?'
};

export function pushAdminToast(message, type = 'info') {
  const normalized = type === 'warning' ? 'warn' : (['success', 'error', 'warn', 'info'].includes(type) ? type : 'info');
  pushToast(message, normalized);
}

let activeOverlay = null;
let previousFocus = null;

function closeActiveModal() {
  if (!activeOverlay) return;
  const overlay = activeOverlay;
  activeOverlay = null;
  document.removeEventListener('keydown', onModalKeydown);
  overlay.classList.add('is-closing');
  setTimeout(() => overlay.remove(), 140);
  if (previousFocus && typeof previousFocus.focus === 'function') {
    try { previousFocus.focus(); } catch {}
  }
  previousFocus = null;
}

function onModalKeydown(e) {
  if (!activeOverlay) return;
  if (e.key === 'Escape') {
    e.preventDefault();
    const cancelBtn = activeOverlay.querySelector('[data-modal-cancel]');
    if (cancelBtn && !cancelBtn.disabled) cancelBtn.click();
    return;
  }
  if (e.key === 'Tab') {
    const focusables = activeOverlay.querySelectorAll(
      'button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
    );
    if (!focusables.length) return;
    const first = focusables[0];
    const last = focusables[focusables.length - 1];
    if (e.shiftKey && document.activeElement === first) {
      e.preventDefault();
      last.focus();
    } else if (!e.shiftKey && document.activeElement === last) {
      e.preventDefault();
      first.focus();
    }
  }
}

function mountModal({ title, subtitle = '', tone = 'info', size = 'md', bodyNodes = [], footerNodes = [], onClose = null }) {
  if (activeOverlay) closeActiveModal();
  previousFocus = document.activeElement;

  const overlay = el('div', {
    className: 'adm-modal-backdrop',
    role: 'presentation',
    onClick: (e) => {
      if (e.target === overlay) {
        const cancelBtn = overlay.querySelector('[data-modal-cancel]');
        if (cancelBtn && !cancelBtn.disabled) {
          cancelBtn.click();
        } else {
          if (onClose) onClose();
          closeActiveModal();
        }
      }
    }
  });

  const dialog = el('div', {
    className: `adm-modal adm-modal-${size}`,
    role: tone === 'error' || tone === 'warning' || tone === 'delete' ? 'alertdialog' : 'dialog',
    'aria-modal': 'true',
    'aria-labelledby': 'adm-modal-title'
  }, [
    el('div', { className: 'adm-modal-header' }, [
      el('div', { className: 'adm-modal-head-left' }, [
        el('div', { className: `adm-modal-icon tone-${tone}`, 'aria-hidden': 'true', text: ICONS[tone] || ICONS.info }),
        el('div', { className: 'adm-modal-titles' }, [
          el('h3', { id: 'adm-modal-title', className: 'adm-modal-title', text: title }),
          subtitle ? el('p', { className: 'adm-modal-subtitle', text: subtitle }) : null
        ])
      ]),
      el('button', {
        type: 'button',
        className: 'adm-modal-close',
        'aria-label': 'Close dialog',
        'data-modal-cancel': 'true',
        text: '×',
        onClick: () => {
          if (onClose) onClose();
          closeActiveModal();
        }
      })
    ]),
    el('div', { className: 'adm-modal-body' }, bodyNodes),
    footerNodes.length ? el('div', { className: 'adm-modal-footer' }, footerNodes) : null
  ]);

  overlay.appendChild(dialog);
  document.body.appendChild(overlay);
  activeOverlay = overlay;
  document.addEventListener('keydown', onModalKeydown);

  requestAnimationFrame(() => {
    const firstInput = dialog.querySelector('input, select, textarea, .adm-btn-primary, .adm-btn-danger');
    if (firstInput) firstInput.focus();
  });

  return { overlay, dialog, close: closeActiveModal };
}

function setBusy(btn, busy, label, busyLabel = 'Working…') {
  if (!btn) return;
  btn.disabled = busy;
  btn.textContent = busy ? busyLabel : label;
}

// ---------- Standard Feedback Modals ----------

function showFeedbackModal({ title, message, tone, buttonText = 'OK' }) {
  return new Promise((resolve) => {
    const btn = el('button', {
      type: 'button',
      className: `btn ${tone === 'error' ? 'btn-danger' : 'btn-primary'} adm-btn-primary`,
      text: buttonText,
      onClick: () => {
        closeActiveModal();
        resolve(true);
      }
    });
    mountModal({
      title,
      tone,
      size: 'sm',
      bodyNodes: [el('p', { className: 'adm-modal-text', text: message })],
      footerNodes: [btn],
      onClose: () => resolve(true)
    });
  });
}

export const showSuccessModal = (title, message, buttonText = 'Done') =>
  showFeedbackModal({ title, message, tone: 'success', buttonText });

export const showErrorModal = (title, message, buttonText = 'Close') =>
  showFeedbackModal({ title, message, tone: 'error', buttonText });

export const showWarningModal = (title, message, buttonText = 'Understood') =>
  showFeedbackModal({ title, message, tone: 'warning', buttonText });

export const showInfoModal = (title, message, buttonText = 'Got it') =>
  showFeedbackModal({ title, message, tone: 'info', buttonText });

// ---------- Confirmation & Delete Confirmation Modals ----------

export function showConfirmModal({
  title,
  message,
  confirmText = 'Confirm',
  cancelText = 'Cancel',
  tone = 'confirm',
  inputLabel = '',
  inputPlaceholder = '',
  inputRequired = false,
  inputDefault = '',
  onConfirm = null
}) {
  return new Promise((resolve) => {
    let settled = false;
    const finish = (val) => {
      if (settled) return;
      settled = true;
      resolve(val);
    };

    const errBox = el('div', { className: 'form-error hidden' });
    const textInput = inputLabel
      ? el('input', {
          type: 'text',
          className: 'input',
          value: inputDefault,
          placeholder: inputPlaceholder
        })
      : null;

    const cancelBtn = el('button', {
      type: 'button',
      className: 'btn btn-outline',
      'data-modal-cancel': 'true',
      text: cancelText,
      onClick: () => {
        closeActiveModal();
        finish(null);
      }
    });

    const confirmBtn = el('button', {
      type: 'button',
      className: `btn ${tone === 'delete' || tone === 'error' ? 'btn-danger adm-btn-danger' : 'btn-primary adm-btn-primary'}`,
      text: confirmText,
      onClick: async () => {
        errBox.classList.add('hidden');
        const value = textInput ? textInput.value.trim() : true;
        if (inputRequired && !value) {
          errBox.textContent = `${inputLabel} is required.`;
          errBox.classList.remove('hidden');
          textInput?.focus();
          return;
        }
        if (onConfirm) {
          setBusy(confirmBtn, true, confirmText, 'Processing…');
          cancelBtn.disabled = true;
          try {
            await onConfirm(value);
            closeActiveModal();
            finish(value);
          } catch (err) {
            errBox.textContent = err?.message || 'Action failed. Please try again.';
            errBox.classList.remove('hidden');
            setBusy(confirmBtn, false, confirmText);
            cancelBtn.disabled = false;
          }
        } else {
          closeActiveModal();
          finish(value);
        }
      }
    });

    const bodyNodes = [el('p', { className: 'adm-modal-text', text: message })];
    if (textInput) {
      bodyNodes.push(el('div', { className: 'form-group mt-3' }, [
        el('label', { className: 'form-label', text: inputLabel }),
        textInput
      ]));
    }
    bodyNodes.push(errBox);

    mountModal({
      title,
      tone,
      size: 'sm',
      bodyNodes,
      footerNodes: [cancelBtn, confirmBtn],
      onClose: () => finish(null)
    });
  });
}

export function showDeleteConfirmModal({
  title = 'Confirm Deletion',
  message,
  confirmLabel = 'Delete Permanently',
  requireKeyword = '',
  onConfirm = null
}) {
  return showConfirmModal({
    title,
    message: requireKeyword
      ? `${message} Type "${requireKeyword}" below to confirm.`
      : message,
    confirmText: confirmLabel,
    cancelText: 'Cancel',
    tone: 'delete',
    inputLabel: requireKeyword ? `Type ${requireKeyword} to confirm` : '',
    inputPlaceholder: requireKeyword,
    inputRequired: Boolean(requireKeyword),
    onConfirm: async (val) => {
      if (requireKeyword && String(val).trim() !== requireKeyword) {
        throw new Error(`Please type "${requireKeyword}" exactly to confirm.`);
      }
      if (onConfirm) await onConfirm(val);
    }
  });
}

// ---------- User Creation Modal ----------

export function openUserCreateModal({ roles = [], canAssignSuperAdmin = false, onSubmit }) {
  return new Promise((resolve) => {
    const allowedRoles = roles.filter((r) => canAssignSuperAdmin || r.id !== 'superadmin');
    const emailIn = el('input', { type: 'email', className: 'input', placeholder: 'user@example.com', required: true });
    const nameIn = el('input', { type: 'text', className: 'input', placeholder: 'Full name', maxlength: 80 });
    const roleSel = el('select', { className: 'select' }, allowedRoles.map((r) =>
      el('option', { value: r.id, text: r.name, selected: r.id === 'user' })
    ));
    const currSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) =>
      el('option', { value: c, text: c, selected: c === 'LKR' })
    ));
    const pwdIn = el('input', { type: 'password', className: 'input', placeholder: 'Optional temporary password (8+ chars)', autocomplete: 'new-password' });
    const noteIn = el('input', { type: 'text', className: 'input', placeholder: 'Optional internal label / department', maxlength: 60 });
    const errBox = el('div', { className: 'form-error hidden' });

    const cancelBtn = el('button', { type: 'button', className: 'btn btn-outline', 'data-modal-cancel': 'true', text: 'Cancel', onClick: () => { closeActiveModal(); resolve(null); } });
    const saveBtn = el('button', { type: 'submit', className: 'btn btn-primary adm-btn-primary', text: 'Create User' });

    const form = el('form', {
      className: 'adm-modal-form',
      onSubmit: async (e) => {
        e.preventDefault();
        errBox.classList.add('hidden');
        const payload = {
          email: emailIn.value.trim(),
          displayName: nameIn.value.trim(),
          role: roleSel.value,
          baseCurrency: currSel.value,
          password: pwdIn.value,
          roleNote: noteIn.value.trim()
        };
        if (!payload.email) {
          errBox.textContent = 'Email address is required.';
          errBox.classList.remove('hidden');
          return;
        }
        setBusy(saveBtn, true, 'Create User', 'Creating…');
        cancelBtn.disabled = true;
        try {
          const result = await onSubmit(payload);
          closeActiveModal();
          resolve(result);
        } catch (err) {
          errBox.textContent = err?.message || 'Could not create user account.';
          errBox.classList.remove('hidden');
          setBusy(saveBtn, false, 'Create User');
          cancelBtn.disabled = false;
        }
      }
    }, [
      el('div', { className: 'adm-form-grid' }, [
        el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Email Address *' }), emailIn]),
        el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Display Name' }), nameIn]),
        el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Role' }), roleSel]),
        el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Base Currency' }), currSel])
      ]),
      el('div', { className: 'form-group' }, [
        el('label', { className: 'form-label', text: 'Temporary Password (Optional)' }),
        pwdIn,
        el('span', { className: 'text-xs text-muted', text: 'If set, the user is forced to change it on first login. Leave blank to send a password reset link later.' })
      ]),
      el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Admin Label / Note' }), noteIn]),
      errBox,
      el('div', { className: 'adm-modal-inline-footer' }, [cancelBtn, saveBtn])
    ]);

    mountModal({
      title: 'Create New User',
      subtitle: 'Creates a Firebase Authentication account and directory entry.',
      tone: 'info',
      size: 'md',
      bodyNodes: [form],
      onClose: () => resolve(null)
    });
  });
}

// ---------- User Editing Modal ----------

export function openUserEditModal({ user, onSubmit }) {
  return new Promise((resolve) => {
    const nameIn = el('input', { type: 'text', className: 'input', value: user.displayName || '', maxlength: 80 });
    const currSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) =>
      el('option', { value: c, text: c, selected: c === (user.baseCurrency || 'LKR') })
    ));
    const noteIn = el('input', { type: 'text', className: 'input', value: user.roleNote || '', maxlength: 60 });
    const errBox = el('div', { className: 'form-error hidden' });
    const cancelBtn = el('button', { type: 'button', className: 'btn btn-outline', 'data-modal-cancel': 'true', text: 'Cancel', onClick: () => { closeActiveModal(); resolve(null); } });
    const saveBtn = el('button', { type: 'submit', className: 'btn btn-primary adm-btn-primary', text: 'Save Changes' });

    const form = el('form', {
      className: 'adm-modal-form',
      onSubmit: async (e) => {
        e.preventDefault();
        errBox.classList.add('hidden');
        setBusy(saveBtn, true, 'Save Changes', 'Saving…');
        cancelBtn.disabled = true;
        try {
          const result = await onSubmit({
            uid: user.uid,
            displayName: nameIn.value.trim(),
            baseCurrency: currSel.value,
            roleNote: noteIn.value.trim()
          });
          closeActiveModal();
          resolve(result);
        } catch (err) {
          errBox.textContent = err?.message || 'Could not update user details.';
          errBox.classList.remove('hidden');
          setBusy(saveBtn, false, 'Save Changes');
          cancelBtn.disabled = false;
        }
      }
    }, [
      el('div', { className: 'adm-kv-box' }, [
        el('div', { className: 'text-xs text-muted', text: 'Account Email' }),
        el('div', { className: 'fw-600 mono text-sm', text: user.email || '—' })
      ]),
      el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Display Name' }), nameIn]),
      el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Base Currency' }), currSel]),
      el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Admin Label / Note' }), noteIn]),
      errBox,
      el('div', { className: 'adm-modal-inline-footer' }, [cancelBtn, saveBtn])
    ]);

    mountModal({
      title: 'Edit User Profile',
      subtitle: `UID: ${user.uid}`,
      tone: 'info',
      size: 'md',
      bodyNodes: [form],
      onClose: () => resolve(null)
    });
  });
}

// ---------- Role Assignment Modal ----------

export function openRoleAssignModal({ user, roles = [], canAssignSuperAdmin = false, onSubmit }) {
  return new Promise((resolve) => {
    const allowedRoles = roles.filter((r) => canAssignSuperAdmin || r.id !== 'superadmin');
    const roleSel = el('select', { className: 'select' }, allowedRoles.map((r) =>
      el('option', { value: r.id, text: `${r.name} (${r.id})`, selected: r.id === user.role })
    ));
    const errBox = el('div', { className: 'form-error hidden' });
    const cancelBtn = el('button', { type: 'button', className: 'btn btn-outline', 'data-modal-cancel': 'true', text: 'Cancel', onClick: () => { closeActiveModal(); resolve(null); } });
    const saveBtn = el('button', { type: 'submit', className: 'btn btn-primary adm-btn-primary', text: 'Assign Role' });

    const form = el('form', {
      className: 'adm-modal-form',
      onSubmit: async (e) => {
        e.preventDefault();
        errBox.classList.add('hidden');
        setBusy(saveBtn, true, 'Assign Role', 'Updating…');
        cancelBtn.disabled = true;
        try {
          const res = await onSubmit(user.uid, roleSel.value);
          closeActiveModal();
          resolve(res);
        } catch (err) {
          errBox.textContent = err?.message || 'Role assignment failed.';
          errBox.classList.remove('hidden');
          setBusy(saveBtn, false, 'Assign Role');
          cancelBtn.disabled = false;
        }
      }
    }, [
      el('p', { className: 'adm-modal-text', text: `Updates Firebase Auth custom claims for ${user.email || user.uid} while preserving unrelated claims. The last active Super Admin cannot be demoted.` }),
      el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Assigned Role' }), roleSel]),
      errBox,
      el('div', { className: 'adm-modal-inline-footer' }, [cancelBtn, saveBtn])
    ]);

    mountModal({
      title: 'Assign User Role',
      subtitle: `Current role: ${user.role}`,
      tone: 'warning',
      size: 'sm',
      bodyNodes: [form],
      onClose: () => resolve(null)
    });
  });
}

// ---------- Permission Matrix Editor Modal (for Role or User) ----------

export function openPermissionEditorModal({ title, subtitle = '', initialPermissions = {}, disabled = false, onSubmit }) {
  return new Promise((resolve) => {
    const draft = {};
    for (const mod of ADMIN_MODULES) {
      draft[mod.id] = new Set(Array.isArray(initialPermissions?.[mod.id]) ? initialPermissions[mod.id] : []);
    }

    const errBox = el('div', { className: 'form-error hidden' });
    const tableBody = el('tbody', {}, ADMIN_MODULES.map((mod) =>
      el('tr', {}, [
        el('td', { className: 'fw-600 text-sm', text: mod.label }),
        ...ADMIN_ACTIONS.map((act) => {
          const cb = el('input', {
            type: 'checkbox',
            checked: draft[mod.id].has(act),
            disabled,
            'aria-label': `${mod.label} ${act}`,
            onChange: () => {
              if (cb.checked) draft[mod.id].add(act);
              else draft[mod.id].delete(act);
            }
          });
          return el('td', { className: 'adm-matrix-cell' }, [cb]);
        })
      ])
    ));

    const cancelBtn = el('button', { type: 'button', className: 'btn btn-outline', 'data-modal-cancel': 'true', text: disabled ? 'Close' : 'Cancel', onClick: () => { closeActiveModal(); resolve(null); } });
    const saveBtn = disabled ? null : el('button', {
      type: 'button',
      className: 'btn btn-primary adm-btn-primary',
      text: 'Save Permissions',
      onClick: async () => {
        errBox.classList.add('hidden');
        const payload = {};
        for (const mod of ADMIN_MODULES) payload[mod.id] = Array.from(draft[mod.id]);
        setBusy(saveBtn, true, 'Save Permissions', 'Saving…');
        cancelBtn.disabled = true;
        try {
          const res = await onSubmit(payload);
          closeActiveModal();
          resolve(res);
        } catch (err) {
          errBox.textContent = err?.message || 'Failed to save permissions.';
          errBox.classList.remove('hidden');
          setBusy(saveBtn, false, 'Save Permissions');
          cancelBtn.disabled = false;
        }
      }
    });

    const matrixWrap = el('div', { className: 'table-wrap' }, [
      el('table', { className: 'table adm-matrix-table' }, [
        el('thead', {}, [
          el('tr', {}, [
            el('th', { text: 'Module' }),
            ...ADMIN_ACTIONS.map((a) => el('th', { style: { textAlign: 'center', textTransform: 'capitalize' }, text: a }))
          ])
        ]),
        tableBody
      ])
    ]);

    mountModal({
      title,
      subtitle,
      tone: 'info',
      size: 'lg',
      bodyNodes: [matrixWrap, errBox],
      footerNodes: saveBtn ? [cancelBtn, saveBtn] : [cancelBtn],
      onClose: () => resolve(null)
    });
  });
}

// ---------- User Detail Modal (includes activity log, zero financial records) ----------

export function openUserDetailModal({ user, activity = [] }) {
  const metaRows = [
    ['UID', user.uid],
    ['Email', user.email || '—'],
    ['Display Name', user.displayName || '—'],
    ['Role', user.role],
    ['Account Status', user.accountStatus],
    ['Email Verified', user.emailVerified ? 'Yes' : 'No'],
    ['Base Currency', user.baseCurrency || 'LKR'],
    ['Platform / Version', `${user.platform || 'unknown'} ${user.appVersion ? `(${user.appVersion})` : ''}`.trim()],
    ['Providers', (user.providers || []).join(', ') || '—'],
    ['Registered', user.createdAt ? new Date(user.createdAt).toLocaleString() : '—'],
    ['Last Sign-In', user.lastSignInAt ? new Date(user.lastSignInAt).toLocaleString() : '—']
  ];
  if (user.suspendedReason) metaRows.push(['Restriction Reason', user.suspendedReason]);

  const infoGrid = el('div', { className: 'adm-detail-grid' }, metaRows.map(([k, v]) =>
    el('div', { className: 'adm-detail-item' }, [
      el('div', { className: 'text-xs text-muted', text: k }),
      el('div', { className: 'text-sm fw-600 adm-break-all', text: String(v) })
    ])
  ));

  const actList = activity.length
    ? el('div', { className: 'adm-activity-list' }, activity.map((ev) =>
        el('div', { className: 'adm-activity-item' }, [
          el('div', { className: 'flex justify-between items-center gap-2 wrap' }, [
            el('span', { className: 'adm-badge adm-badge-info', text: ev.action }),
            el('span', { className: 'text-xs text-muted', text: ev.createdAt ? new Date(ev.createdAt).toLocaleString() : '—' })
          ]),
          el('div', { className: 'text-sm mt-1', text: ev.summary || ev.target }),
          el('div', { className: 'text-xs text-muted', text: `Actor: ${ev.actorEmail || ev.actorUid}` })
        ])
      ))
    : el('div', { className: 'adm-empty-inline', text: 'No administrative audit events recorded for this user.' });

  const closeBtn = el('button', { type: 'button', className: 'btn btn-primary adm-btn-primary', 'data-modal-cancel': 'true', text: 'Close', onClick: closeActiveModal });
  mountModal({
    title: user.displayName || user.email || 'User Details',
    subtitle: 'Account metadata and administrative activity (private financial records remain isolated).',
    tone: 'info',
    size: 'lg',
    bodyNodes: [
      infoGrid,
      el('h4', { className: 'adm-section-subhead mt-4 mb-2', text: 'Recent Admin Activity' }),
      actList
    ],
    footerNodes: [closeBtn]
  });
}

// ---------- Role Create / Edit Modal ----------

export function openRoleEditorModal({ role = null, onSubmit }) {
  const isEdit = Boolean(role);
  return new Promise((resolve) => {
    const nameIn = el('input', { type: 'text', className: 'input', value: role?.name || '', placeholder: 'e.g. Support Analyst', maxlength: 60, required: true });
    const descIn = el('textarea', { className: 'textarea', rows: 3, value: role?.description || '', placeholder: 'Describe what this role is allowed to manage…', maxlength: 240 });
    const errBox = el('div', { className: 'form-error hidden' });
    const cancelBtn = el('button', { type: 'button', className: 'btn btn-outline', 'data-modal-cancel': 'true', text: 'Cancel', onClick: () => { closeActiveModal(); resolve(null); } });
    const saveBtn = el('button', { type: 'submit', className: 'btn btn-primary adm-btn-primary', text: isEdit ? 'Save Role' : 'Create Role' });

    const form = el('form', {
      className: 'adm-modal-form',
      onSubmit: async (e) => {
        e.preventDefault();
        errBox.classList.add('hidden');
        const name = nameIn.value.trim();
        if (name.length < 2) {
          errBox.textContent = 'Role name must be at least 2 characters.';
          errBox.classList.remove('hidden');
          return;
        }
        setBusy(saveBtn, true, isEdit ? 'Save Role' : 'Create Role', 'Saving…');
        cancelBtn.disabled = true;
        try {
          const res = await onSubmit({
            roleId: role?.id,
            name,
            description: descIn.value.trim(),
            permissions: role?.permissions
          });
          closeActiveModal();
          resolve(res);
        } catch (err) {
          errBox.textContent = err?.message || 'Could not save role.';
          errBox.classList.remove('hidden');
          setBusy(saveBtn, false, isEdit ? 'Save Role' : 'Create Role');
          cancelBtn.disabled = false;
        }
      }
    }, [
      isEdit ? el('div', { className: 'adm-kv-box' }, [
        el('div', { className: 'text-xs text-muted', text: 'Role Identifier' }),
        el('div', { className: 'fw-600 mono text-sm', text: role.id })
      ]) : null,
      el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Role Name *' }), nameIn]),
      el('div', { className: 'form-group' }, [el('label', { className: 'form-label', text: 'Description' }), descIn]),
      errBox,
      el('div', { className: 'adm-modal-inline-footer' }, [cancelBtn, saveBtn])
    ]);

    mountModal({
      title: isEdit ? `Edit Role: ${role.name}` : 'Create Custom Role',
      subtitle: isEdit ? 'Update role display name and description.' : 'Configure permissions right after creating the role.',
      tone: 'info',
      size: 'sm',
      bodyNodes: [form],
      onClose: () => resolve(null)
    });
  });
}

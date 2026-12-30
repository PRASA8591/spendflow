/**
 * PrasaTek SpendFlow — Enterprise Admin Reusable Data Table Helpers
 */

import { el } from './utils.js';

export function statusBadge(status) {
  const s = String(status || 'active').toLowerCase();
  if (s === 'suspended') return el('span', { className: 'adm-badge adm-badge-danger', text: 'Suspended' });
  if (s === 'disabled') return el('span', { className: 'adm-badge adm-badge-warning', text: 'Disabled' });
  if (s === 'active') return el('span', { className: 'adm-badge adm-badge-success', text: 'Active' });
  return el('span', { className: 'adm-badge adm-badge-muted', text: s });
}

export function roleBadge(role) {
  const r = String(role || 'user').toLowerCase();
  if (r === 'superadmin' || r === 'super_admin') {
    return el('span', { className: 'adm-badge adm-badge-super', text: 'Super Admin' });
  }
  if (r === 'admin') return el('span', { className: 'adm-badge adm-badge-info', text: 'Admin' });
  if (r === 'manager') return el('span', { className: 'adm-badge adm-badge-warning', text: 'Manager' });
  if (r === 'user') return el('span', { className: 'adm-badge adm-badge-muted', text: 'Standard User' });
  return el('span', { className: 'adm-badge adm-badge-info', text: r });
}

export function formatAdminDate(val, withTime = true) {
  if (!val) return '—';
  const d = typeof val?.toMillis === 'function' ? new Date(val.toMillis()) : new Date(val);
  if (Number.isNaN(d.getTime())) return String(val);
  return withTime ? d.toLocaleString() : d.toLocaleDateString();
}

export function renderEmptyState(title, message, actionBtn = null) {
  return el('div', { className: 'adm-state-box' }, [
    el('div', { className: 'adm-state-title', text: title }),
    el('p', { className: 'adm-state-desc', text: message }),
    actionBtn
  ]);
}

export function renderLoadingState(label = 'Loading enterprise data…') {
  return el('div', { className: 'adm-state-box', role: 'status' }, [
    el('div', { className: 'spinner' }),
    el('div', { className: 'adm-state-desc', text: label })
  ]);
}

export function renderErrorState(message, onRetry = null) {
  return el('div', { className: 'adm-state-box adm-state-error', role: 'alert' }, [
    el('div', { className: 'adm-state-title', text: 'Unable to load data' }),
    el('p', { className: 'adm-state-desc', text: message || 'Verify your backend deployment and administrator permissions.' }),
    onRetry ? el('button', { type: 'button', className: 'btn btn-outline btn-sm mt-2', text: 'Retry', onClick: onRetry }) : null
  ]);
}

export function renderPagination({ page, totalPages, total, pageSize, onPage }) {
  const safeTotalPages = Math.max(1, totalPages || 1);
  const start = total ? page * pageSize + 1 : 0;
  const end = Math.min(total || 0, (page + 1) * pageSize);

  return el('div', { className: 'adm-pagination' }, [
    el('div', { className: 'text-xs text-muted', text: total ? `Showing ${start}–${end} of ${total}` : '0 records' }),
    el('div', { className: 'flex gap-2 items-center' }, [
      el('button', {
        type: 'button',
        className: 'btn btn-outline btn-sm',
        disabled: page <= 0,
        text: 'Previous',
        onClick: () => onPage(Math.max(0, page - 1))
      }),
      el('span', { className: 'text-xs fw-600 mono', text: `${page + 1} / ${safeTotalPages}` }),
      el('button', {
        type: 'button',
        className: 'btn btn-outline btn-sm',
        disabled: page >= safeTotalPages - 1,
        text: 'Next',
        onClick: () => onPage(Math.min(safeTotalPages - 1, page + 1))
      })
    ])
  ]);
}

/**
 * PrasaTek SpendFlow — Core Views: Dashboard, Accounts, Transactions, Transfers
 */

import { ACCOUNT_TYPES } from './config.js';
import {
  computeAccountSummaries,
  computeBudgetUsage,
  computeMonthlyCashflow,
  computeNetWorthSummary,
  computeTrendMonths,
  computeUpcomingPayments
} from './ledger.js';
import { renderCashflowBarChart, renderCategoryDoughnutChart } from './charts.js';
import { getBaseCurrency, getScopedList, notify, state } from './state.js';
import { convertMoney, el, formatDate, formatMoney, normalizeCurrency, resolveHistoricalAmount, roundCurrency } from './utils.js';

function emptyState(title, message, actionLabel, onAction) {
  return el('div', { className: 'empty-state' }, [
    el('div', { style: { fontSize: '2rem' }, text: '○' }),
    el('h3', { text: title }),
    el('p', { className: 'text-sm', style: { maxWidth: '380px', margin: '0' }, text: message }),
    actionLabel && onAction
      ? el('button', { className: 'btn btn-primary mt-2', text: actionLabel, onClick: onAction })
      : null
  ]);
}

export function renderDashboard(actions) {
  const baseCur = getBaseCurrency();
  const accounts = getScopedList(state.accounts);
  const txs = getScopedList(state.transactions);
  const transfers = getScopedList(state.transfers);
  const budgets = getScopedList(state.budgets);
  const goals = getScopedList(state.goals);
  const debts = getScopedList(state.debts);
  const nwItems = getScopedList(state.netWorthItems);
  const recurring = getScopedList(state.recurringTransactions);
  const subs = getScopedList(state.subscriptions);

  const accSummaries = computeAccountSummaries(accounts, txs, transfers, baseCur, state.exchangeRates);
  const nw = computeNetWorthSummary(accSummaries, nwItems, debts, baseCur, state.exchangeRates);
  const cashflow = computeMonthlyCashflow(txs, baseCur, state.exchangeRates);
  const budgetRows = computeBudgetUsage(budgets, txs, baseCur, state.exchangeRates);
  const totalBudgetLimit = budgetRows.reduce((s, r) => s + r.limitInBase, 0);
  const totalBudgetSpent = budgetRows.reduce((s, r) => s + r.spentInBase, 0);
  const budgetPct = totalBudgetLimit > 0 ? Math.min(100, (totalBudgetSpent / totalBudgetLimit) * 100) : 0;

  const totalGoalTarget = goals.reduce(
    (s, g) => s + convertMoney(Number(g.targetAmount || 0), g.currency || baseCur, baseCur, state.exchangeRates),
    0
  );
  const totalGoalCurrent = goals.reduce(
    (s, g) => s + convertMoney(Number(g.currentAmount || 0), g.currency || baseCur, baseCur, state.exchangeRates),
    0
  );
  const goalPct = totalGoalTarget > 0 ? Math.min(100, (totalGoalCurrent / totalGoalTarget) * 100) : 0;

  const upcoming = computeUpcomingPayments(recurring, subs, debts, 30).slice(0, 5);
  const recentTxs = txs.filter((t) => !t.transferId).slice(0, 6);
  const trends = computeTrendMonths(txs, baseCur, state.exchangeRates, 6);

  const container = el('div', { className: 'flex-col gap-4' });

  // Platform maintenance & active announcements (set by Super Admin, read-only for normal users)
  if (state.systemConfig?.maintenanceMode) {
    container.appendChild(el('div', { className: 'banner banner-amber' }, [
      el('div', {}, [
        el('div', { className: 'fw-700', text: 'Scheduled Maintenance Notice' }),
        el('div', { className: 'text-sm mt-1', text: state.systemConfig.maintenanceMessage || 'System maintenance is currently in progress.' })
      ])
    ]));
  }
  const activeAnnouncements = (state.announcements || []).filter((a) => a.active).slice(0, 3);
  for (const ann of activeAnnouncements) {
    const cls = ann.severity === 'warn' ? 'banner-amber' : ann.severity === 'success' ? 'banner-emerald' : 'banner-info';
    container.appendChild(el('div', { className: `banner ${cls}` }, [
      el('div', {}, [
        el('div', { className: 'fw-700', text: ann.title }),
        el('div', { className: 'text-sm mt-1', text: ann.body })
      ])
    ]));
  }

  // Hero Balance + Quick Actions
  container.appendChild(el('div', { className: 'card card-hero' }, [
    el('div', { className: 'flex justify-between items-center wrap gap-3' }, [
      el('div', {}, [
        el('div', { className: 'text-sm text-muted', text: `Total Net Worth (${baseCur})` }),
        el('div', { className: 'hero-value mt-1', text: formatMoney(nw.netWorthInBase, baseCur) }),
        el('div', { className: 'text-sm text-muted mt-1', text: `Available Account Balance: ${formatMoney(nw.totalBalanceInBase, baseCur)}` })
      ]),
      el('div', { className: 'flex gap-2 wrap no-print' }, [
        el('button', { className: 'btn btn-sm', style: { background: '#10B981', color: '#061311' }, text: '+ Income', onClick: () => actions.openTxModal(null, 'income') }),
        el('button', { className: 'btn btn-sm', style: { background: '#FB7185', color: '#4C0519' }, text: '− Expense', onClick: () => actions.openTxModal(null, 'expense') }),
        el('button', { className: 'btn btn-sm', style: { background: 'rgba(255,255,255,0.14)', color: '#ECFDF5' }, text: '⇄ Transfer', onClick: () => actions.navigate('transfers') })
      ])
    ])
  ]));

  // KPI Grid
  container.appendChild(el('div', { className: 'grid-stats' }, [
    statCard('Monthly Income', formatMoney(cashflow.income, baseCur), 'pill-emerald', 'This month'),
    statCard('Monthly Expenses', formatMoney(cashflow.expense, baseCur), 'pill-coral', 'This month'),
    statCard('Net Cashflow', formatMoney(cashflow.net, baseCur, { signed: true }), cashflow.net >= 0 ? 'pill-emerald' : 'pill-coral', cashflow.net >= 0 ? 'Surplus' : 'Deficit'),
    statCard('Budget Used', totalBudgetLimit > 0 ? `${budgetPct.toFixed(0)}%` : 'No budgets', budgetPct >= 100 ? 'pill-coral' : budgetPct >= 80 ? 'pill-amber' : 'pill-emerald', totalBudgetLimit > 0 ? `${formatMoney(totalBudgetSpent, baseCur)} / ${formatMoney(totalBudgetLimit, baseCur)}` : 'Create a budget')
  ]));

  // Charts Row
  container.appendChild(el('div', { className: 'grid-2' }, [
    el('div', { className: 'card' }, [
      el('div', { className: 'card-header' }, [
        el('h2', { className: 'card-title', text: '6-Month Cashflow Trend' }),
        el('button', { className: 'btn btn-outline btn-sm', text: 'Analytics', onClick: () => actions.navigate('analytics') })
      ]),
      el('div', { className: 'chart-box' }, [el('canvas', { id: 'dashCashflowChart' })])
    ]),
    el('div', { className: 'card' }, [
      el('div', { className: 'card-header' }, [
        el('h2', { className: 'card-title', text: 'This Month Spending Mix' }),
        el('span', { className: 'pill pill-muted', text: baseCur })
      ]),
      cashflow.breakdown.length
        ? el('div', { className: 'chart-box' }, [el('canvas', { id: 'dashCategoryChart' })])
        : emptyState('No expenses this month', 'Add an expense on Web or Android to see category breakdowns.', 'Add Expense', () => actions.openTxModal(null, 'expense'))
    ])
  ]));

  // Recent Transactions + Accounts Overview
  container.appendChild(el('div', { className: 'grid-2' }, [
    el('div', { className: 'card' }, [
      el('div', { className: 'card-header' }, [
        el('h2', { className: 'card-title', text: 'Recent Transactions' }),
        el('button', { className: 'btn btn-outline btn-sm', text: 'View All', onClick: () => actions.navigate('transactions') })
      ]),
      recentTxs.length
        ? el('div', {}, recentTxs.map((tx) => el('div', { className: 'list-row' }, [
          el('div', { className: 'flex items-center gap-3 grow' }, [
            el('div', {
              className: 'avatar-dot',
              style: { background: tx.type === 'income' ? '#047857' : '#E11D48' },
              text: tx.type === 'income' ? '↓' : '↑'
            }),
            el('div', { className: 'grow' }, [
              el('div', { className: 'fw-600 truncate', text: tx.note || tx.categoryName }),
              el('div', { className: 'text-xs text-muted truncate', text: `${tx.categoryName} • ${formatDate(tx.transactionDateMillis)}` })
            ])
          ]),
          el('div', { style: { textAlign: 'right' } }, [
            el('div', {
              className: `mono fw-700 ${tx.type === 'income' ? 'text-primary' : 'text-danger'}`,
              text: `${tx.type === 'income' ? '+' : '-'}${formatMoney(tx.amount, tx.currency)}`
            }),
            normalizeCurrency(tx.currency) !== baseCur
              ? el('div', { className: 'text-xs text-muted mono', text: `≈ ${formatMoney(resolveHistoricalAmount(tx, baseCur, state.exchangeRates), baseCur)}` })
              : null
          ])
        ])))
        : emptyState('No transactions yet', 'Records added on Android or Web will appear here in real time.', 'Add First Transaction', () => actions.openTxModal())
    ]),
    el('div', { className: 'card' }, [
      el('div', { className: 'card-header' }, [
        el('h2', { className: 'card-title', text: 'Accounts Overview' }),
        el('button', { className: 'btn btn-outline btn-sm', text: 'Manage', onClick: () => actions.navigate('accounts') })
      ]),
      accSummaries.length
        ? el('div', {}, accSummaries.slice(0, 5).map((s) => el('div', { className: 'list-row' }, [
          el('div', { className: 'flex items-center gap-3 grow' }, [
            el('div', { className: 'avatar-dot', style: { background: s.account.colorHex || '#047857' }, text: (s.account.name || 'A').slice(0, 2).toUpperCase() }),
            el('div', { className: 'grow' }, [
              el('div', { className: 'fw-600 truncate', text: s.account.name }),
              el('div', { className: 'text-xs text-muted', text: `${s.account.currency} • ${s.transactionCount} tx` })
            ])
          ]),
          el('div', { style: { textAlign: 'right' } }, [
            el('div', { className: 'mono fw-700', text: formatMoney(s.currentBalance, s.account.currency) }),
            normalizeCurrency(s.account.currency) !== baseCur
              ? el('div', { className: 'text-xs text-muted mono', text: `≈ ${formatMoney(s.currentBalanceInBase, baseCur)}` })
              : null
          ])
        ])))
        : emptyState('No accounts yet', 'Add a bank, savings, cash wallet, or credit card account.', 'Add Account', () => actions.openAccountModal())
    ])
  ]));

  // Savings Progress + Upcoming Payments
  container.appendChild(el('div', { className: 'grid-2' }, [
    el('div', { className: 'card' }, [
      el('div', { className: 'card-header' }, [
        el('h2', { className: 'card-title', text: 'Savings Goals Progress' }),
        el('button', { className: 'btn btn-outline btn-sm', text: 'Goals', onClick: () => actions.navigate('goals') })
      ]),
      goals.length
        ? el('div', { className: 'flex-col gap-3' }, [
          el('div', { className: 'flex justify-between text-sm' }, [
            el('span', { className: 'fw-600', text: `${goals.length} active goal(s)` }),
            el('span', { className: 'mono fw-700', text: `${goalPct.toFixed(0)}%` })
          ]),
          el('div', { className: 'progress-track' }, [el('div', { className: 'progress-fill', style: { width: `${goalPct}%` } })]),
          ...goals.slice(0, 3).map((g) => {
            const p = g.targetAmount > 0 ? Math.min(100, (g.currentAmount / g.targetAmount) * 100) : 0;
            return el('div', { className: 'text-sm' }, [
              el('div', { className: 'flex justify-between mb-2' }, [
                el('span', { className: 'fw-600', text: g.name }),
                el('span', { className: 'mono text-muted', text: `${formatMoney(g.currentAmount, g.currency)} / ${formatMoney(g.targetAmount, g.currency)}` })
              ]),
              el('div', { className: 'progress-track' }, [el('div', { className: 'progress-fill', style: { width: `${p}%` } })])
            ]);
          })
        ])
        : emptyState('No savings goals yet', 'Set a target to track emergency funds or milestones.', 'Add Goal', () => actions.navigate('goals'))
    ]),
    el('div', { className: 'card' }, [
      el('div', { className: 'card-header' }, [
        el('h2', { className: 'card-title', text: 'Upcoming Payments (30d)' }),
        el('button', { className: 'btn btn-outline btn-sm', text: 'Calendar', onClick: () => actions.navigate('calendar') })
      ]),
      upcoming.length
        ? el('div', {}, upcoming.map((u) => el('div', { className: 'list-row' }, [
          el('div', { className: 'grow' }, [
            el('div', { className: 'fw-600 truncate', text: u.title }),
            el('div', { className: 'text-xs text-muted', text: `${u.subtitle} • Due ${formatDate(u.dueMillis)}` })
          ]),
          el('div', { className: 'mono fw-700', text: formatMoney(u.amount, u.currency) })
        ])))
        : emptyState('Nothing due soon', 'Upcoming recurring bills, subscriptions, and debt due dates appear here.')
    ])
  ]));

  requestAnimationFrame(() => {
    renderCashflowBarChart('dashCashflowChart', trends, baseCur);
    if (cashflow.breakdown.length) renderCategoryDoughnutChart('dashCategoryChart', cashflow.breakdown, baseCur);
  });

  return container;
}

function statCard(label, value, pillClass, sublabel) {
  return el('div', { className: 'card' }, [
    el('div', { className: 'flex justify-between items-center gap-2' }, [
      el('span', { className: 'text-sm text-muted fw-600', text: label }),
      el('span', { className: `pill ${pillClass}`, text: sublabel.length > 18 ? 'Status' : sublabel })
    ]),
    el('div', { className: 'stat-value mt-2', text: value }),
    sublabel.length > 18 ? el('div', { className: 'text-xs text-muted mt-1 truncate', text: sublabel }) : null
  ]);
}

// ---------- Accounts View ----------

export function renderAccounts(actions) {
  const baseCur = getBaseCurrency();
  const summaries = computeAccountSummaries(
    getScopedList(state.accounts),
    getScopedList(state.transactions),
    getScopedList(state.transfers),
    baseCur,
    state.exchangeRates
  );

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
      el('div', {}, [
        el('h2', { className: 'card-title', style: { fontSize: '1.2rem' }, text: `Accounts (${summaries.length})` }),
        el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'Each account preserves its native currency and live ledger balance.' })
      ]),
      el('button', { className: 'btn btn-primary', text: '+ Add Account', onClick: () => actions.openAccountModal() })
    ]),
    summaries.length
      ? el('div', { className: 'grid-3' }, summaries.map((s) => {
        const typeLabel = ACCOUNT_TYPES.find((t) => t.value === s.account.type)?.label || s.account.type;
        return el('div', { className: 'card flex-col gap-3' }, [
          el('div', { className: 'flex justify-between items-center gap-2' }, [
            el('div', { className: 'flex items-center gap-3 grow' }, [
              el('div', { className: 'avatar-dot', style: { background: s.account.colorHex || '#047857' }, text: (s.account.name || 'A').slice(0, 2).toUpperCase() }),
              el('div', { className: 'grow' }, [
                el('div', { className: 'fw-700 truncate', text: s.account.name }),
                el('div', { className: 'text-xs text-muted', text: `${typeLabel}${s.account.institutionName ? ` • ${s.account.institutionName}` : ''}` })
              ])
            ]),
            el('span', { className: `pill ${s.account.archived ? 'pill-muted' : 'pill-emerald'}`, text: s.account.archived ? 'Archived' : s.account.currency })
          ]),
          el('div', {}, [
            el('div', { className: 'text-xs text-muted', text: 'Current Balance' }),
            el('div', { className: 'stat-value', text: formatMoney(s.currentBalance, s.account.currency) }),
            normalizeCurrency(s.account.currency) !== baseCur
              ? el('div', { className: 'text-xs text-muted mono', text: `≈ ${formatMoney(s.currentBalanceInBase, baseCur)}` })
              : null
          ]),
          el('div', { className: 'flex justify-between text-xs text-muted', style: { borderTop: '1px solid var(--outline-soft)', paddingTop: '10px' } }, [
            el('span', { text: `In: ${formatMoney(s.totalIncome, s.account.currency)}` }),
            el('span', { text: `Out: ${formatMoney(s.totalExpense, s.account.currency)}` }),
            el('span', { text: `${s.transactionCount + s.transferCount} entries` })
          ]),
          el('div', { className: 'flex gap-2 wrap' }, [
            el('button', { className: 'btn btn-secondary btn-sm', text: 'Reconcile', onClick: () => actions.openReconcileModal(s) }),
            el('button', { className: 'btn btn-outline btn-sm', text: 'Edit', onClick: () => actions.openAccountModal(s.account) }),
            el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('accounts', s.account, `Delete account "${s.account.name}"?`) })
          ])
        ]);
      }))
      : el('div', { className: 'card' }, [
        emptyState('No financial accounts', 'Create your first bank, cash wallet, savings, or credit card account to track balances accurately.', 'Add Account', () => actions.openAccountModal())
      ])
  ]);
}

// ---------- Transactions View ----------

export function renderTransactions(actions) {
  const baseCur = getBaseCurrency();
  const accounts = getScopedList(state.accounts);
  const accMap = new Map(accounts.map((a) => [a.id, a]));
  const allTxs = getScopedList(state.transactions).filter((t) => !t.transferId);

  const search = state.txSearch.trim().toLowerCase();
  const filtered = allTxs.filter((tx) => {
    if (state.txTypeFilter !== 'all' && tx.type !== state.txTypeFilter) return false;
    if (state.txAccountFilter !== 'all' && tx.accountId !== state.txAccountFilter) return false;
    if (state.txCurrencyFilter !== 'all' && normalizeCurrency(tx.currency) !== state.txCurrencyFilter) return false;
    if (search) {
      const hay = `${tx.note || ''} ${tx.categoryName || ''} ${tx.currency || ''} ${tx.amount || ''} ${accMap.get(tx.accountId)?.name || ''} ${tx.paymentMethod || ''}`.toLowerCase();
      if (!hay.includes(search)) return false;
    }
    return true;
  });

  const totalPages = Math.max(1, Math.ceil(filtered.length / state.txPageSize));
  if (state.txPage > totalPages) state.txPage = totalPages;
  const startIdx = (state.txPage - 1) * state.txPageSize;
  const pageItems = filtered.slice(startIdx, startIdx + state.txPageSize);
  const distinctCurrencies = Array.from(new Set(allTxs.map((t) => normalizeCurrency(t.currency))));

  const searchInput = el('input', {
    className: 'input',
    type: 'search',
    'data-focus-id': 'tx-search',
    placeholder: 'Search merchant, category, amount, currency…',
    value: state.txSearch,
    onInput: (e) => {
      state.txSearch = e.target.value;
      state.txPage = 1;
      notify();
    }
  });

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card flex-col gap-3' }, [
      el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
        el('h2', { className: 'card-title', style: { fontSize: '1.15rem' }, text: `Transactions (${filtered.length})` }),
        el('div', { className: 'flex gap-2 wrap' }, [
          el('button', { className: 'btn btn-primary btn-sm', text: '+ Income', onClick: () => actions.openTxModal(null, 'income') }),
          el('button', { className: 'btn btn-secondary btn-sm', text: '− Expense', onClick: () => actions.openTxModal(null, 'expense') })
        ])
      ]),
      el('div', { className: 'grid-3' }, [
        searchInput,
        el('select', {
          className: 'select',
          value: state.txTypeFilter,
          onChange: (e) => { state.txTypeFilter = e.target.value; state.txPage = 1; notify(); }
        }, [
          el('option', { value: 'all', text: 'All Types' }),
          el('option', { value: 'income', text: 'Income Only' }),
          el('option', { value: 'expense', text: 'Expenses Only' })
        ]),
        el('select', {
          className: 'select',
          value: state.txAccountFilter,
          onChange: (e) => { state.txAccountFilter = e.target.value; state.txPage = 1; notify(); }
        }, [
          el('option', { value: 'all', text: 'All Accounts' }),
          ...accounts.map((a) => el('option', { value: a.id, text: `${a.name} (${a.currency})` }))
        ])
      ]),
      distinctCurrencies.length > 1 ? el('div', { className: 'flex gap-2 wrap' }, [
        el('button', { className: `btn btn-sm ${state.txCurrencyFilter === 'all' ? 'btn-primary' : 'btn-outline'}`, text: 'All Currencies', onClick: () => { state.txCurrencyFilter = 'all'; state.txPage = 1; notify(); } }),
        ...distinctCurrencies.map((c) => el('button', {
          className: `btn btn-sm ${state.txCurrencyFilter === c ? 'btn-primary' : 'btn-outline'}`,
          text: c,
          onClick: () => { state.txCurrencyFilter = c; state.txPage = 1; notify(); }
        }))
      ]) : null
    ]),
    el('div', { className: 'card' }, [
      pageItems.length
        ? el('div', { className: 'table-wrap' }, [
          el('table', { className: 'data-table' }, [
            el('thead', {}, [el('tr', {}, [
              el('th', { text: 'Date' }),
              el('th', { text: 'Description' }),
              el('th', { text: 'Category' }),
              el('th', { text: 'Account' }),
              el('th', { text: 'Amount' }),
              el('th', { text: 'Actions' })
            ])]),
            el('tbody', {}, pageItems.map((tx) => el('tr', {}, [
              el('td', { className: 'text-sm text-muted', text: formatDate(tx.transactionDateMillis) }),
              el('td', {}, [
                el('div', { className: 'fw-600', text: tx.note || tx.categoryName }),
                el('div', { className: 'text-xs text-muted', text: tx.paymentMethod || '' })
              ]),
              el('td', {}, [el('span', { className: 'pill pill-muted', text: tx.categoryName })]),
              el('td', { className: 'text-sm', text: accMap.get(tx.accountId)?.name || 'Default' }),
              el('td', {}, [
                el('div', {
                  className: `mono fw-700 ${tx.type === 'income' ? 'text-primary' : 'text-danger'}`,
                  text: `${tx.type === 'income' ? '+' : '-'}${formatMoney(tx.amount, tx.currency)}`
                }),
                normalizeCurrency(tx.currency) !== baseCur
                  ? el('div', { className: 'text-xs text-muted mono', text: `≈ ${formatMoney(resolveHistoricalAmount(tx, baseCur, state.exchangeRates), baseCur)}` })
                  : null
              ]),
              el('td', {}, [
                el('div', { className: 'flex gap-1' }, [
                  el('button', { className: 'btn btn-outline btn-sm', text: 'Edit', onClick: () => actions.openTxModal(tx) }),
                  el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('transactions', tx, 'Delete this transaction?') })
                ])
              ])
            ])))
          ])
        ])
        : emptyState('No matching transactions', 'Try adjusting your search filter or add a new income/expense entry.', 'Add Transaction', () => actions.openTxModal()),
      totalPages > 1 ? el('div', { className: 'flex justify-between items-center mt-4' }, [
        el('button', { className: 'btn btn-outline btn-sm', disabled: state.txPage <= 1, text: '← Previous', onClick: () => { state.txPage--; notify(); } }),
        el('span', { className: 'text-sm text-muted', text: `Page ${state.txPage} of ${totalPages}` }),
        el('button', { className: 'btn btn-outline btn-sm', disabled: state.txPage >= totalPages, text: 'Next →', onClick: () => { state.txPage++; notify(); } })
      ]) : null
    ])
  ]);
}

// ---------- Transfers View ----------

export function renderTransfers(actions) {
  const accounts = getScopedList(state.accounts).filter((a) => !a.archived);
  const transfers = getScopedList(state.transfers);

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
      el('div', {}, [
        el('h2', { className: 'card-title', style: { fontSize: '1.2rem' }, text: `Account Transfers (${transfers.length})` }),
        el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'Transfers move balances between accounts without inflating income or expense totals.' })
      ]),
      el('button', {
        className: 'btn btn-primary',
        disabled: accounts.length < 2,
        text: '⇄ New Transfer',
        onClick: () => actions.openTransferModal()
      })
    ]),
    accounts.length < 2
      ? el('div', { className: 'banner banner-amber' }, [
        el('div', { text: 'Add at least two active accounts to record account-to-account transfers.' })
      ])
      : null,
    el('div', { className: 'card' }, [
      transfers.length
        ? el('div', { className: 'table-wrap' }, [
          el('table', { className: 'data-table' }, [
            el('thead', {}, [el('tr', {}, [
              el('th', { text: 'Date' }),
              el('th', { text: 'From → To' }),
              el('th', { text: 'Sent' }),
              el('th', { text: 'Received' }),
              el('th', { text: 'Note' }),
              el('th', { text: 'Action' })
            ])]),
            el('tbody', {}, transfers.map((tr) => el('tr', {}, [
              el('td', { className: 'text-sm text-muted', text: formatDate(tr.transferDateMillis) }),
              el('td', { className: 'fw-600', text: `${tr.fromAccountName} → ${tr.toAccountName}` }),
              el('td', { className: 'mono', text: formatMoney(tr.amount, tr.fromCurrency) }),
              el('td', { className: 'mono text-primary fw-700', text: formatMoney(tr.convertedAmount, tr.toCurrency) }),
              el('td', { className: 'text-sm text-muted', text: tr.note || '—' }),
              el('td', {}, [el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('transfers', tr, 'Delete this transfer?') })])
            ])))
          ])
        ])
        : emptyState('No transfers recorded', 'Move money between bank, savings, or wallet accounts seamlessly.')
    ])
  ]);
}

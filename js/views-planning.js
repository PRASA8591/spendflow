/**
 * PrasaTek SpendFlow — Planning Views
 * Budgets, Savings Goals, Subscriptions & Recurring, Debts & Payments, Net Worth, Categories, Financial Calendar
 */

import {
  computeAccountSummaries,
  computeBudgetUsage,
  computeDebtOverview,
  computeNetWorthSummary,
  computeSubscriptionMonthlyBurn
} from './ledger.js';
import { getAllCategories, getBaseCurrency, getScopedList, notify, state } from './state.js';
import { el, formatDate, formatMoney, resolveHistoricalAmount } from './utils.js';

function empty(title, msg, cta, onCta) {
  return el('div', { className: 'empty-state' }, [
    el('h3', { text: title }),
    el('p', { className: 'text-sm', style: { margin: 0, maxWidth: '380px' }, text: msg }),
    cta ? el('button', { className: 'btn btn-primary mt-2', text: cta, onClick: onCta }) : null
  ]);
}

// ---------- Budgets ----------

export function renderBudgets(actions) {
  const baseCur = getBaseCurrency();
  const rows = computeBudgetUsage(getScopedList(state.budgets), getScopedList(state.transactions), baseCur, state.exchangeRates);

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
      el('h2', { className: 'card-title', style: { fontSize: '1.2rem' }, text: `Budgets (${rows.length})` }),
      el('button', { className: 'btn btn-primary', text: '+ Add Budget', onClick: () => actions.openBudgetModal() })
    ]),
    rows.length
      ? el('div', { className: 'grid-2' }, rows.map((r) => {
        const b = r.budget;
        const pctWidth = Math.min(100, r.percent);
        return el('div', { className: 'card flex-col gap-3' }, [
          el('div', { className: 'flex justify-between items-center gap-2' }, [
            el('div', {}, [
              el('div', { className: 'fw-700', text: b.name }),
              el('div', { className: 'text-xs text-muted', text: `${b.categoryName} • ${b.period} • Alert @ ${b.alertThresholdPercent}%` })
            ]),
            el('span', {
              className: `pill ${r.status === 'over' ? 'pill-coral' : r.status === 'warn' ? 'pill-amber' : 'pill-emerald'}`,
              text: `${r.percent.toFixed(0)}%`
            })
          ]),
          el('div', { className: 'progress-track' }, [
            el('div', { className: `progress-fill ${r.status === 'over' ? 'over' : r.status === 'warn' ? 'warn' : ''}`, style: { width: `${pctWidth}%` } })
          ]),
          el('div', { className: 'flex justify-between text-sm mono' }, [
            el('span', { text: `Spent: ${formatMoney(r.spent, b.currency)}` }),
            el('span', { className: 'text-muted', text: `Limit: ${formatMoney(b.amount, b.currency)}` })
          ]),
          el('div', { className: 'flex gap-2' }, [
            el('button', { className: 'btn btn-outline btn-sm', text: 'Edit', onClick: () => actions.openBudgetModal(b) }),
            el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('budgets', b, `Delete budget "${b.name}"?`) })
          ])
        ]);
      }))
      : el('div', { className: 'card' }, [empty('No budgets set', 'Create weekly, monthly, or custom category budgets to stay on track.', 'Create Budget', () => actions.openBudgetModal())])
  ]);
}

// ---------- Savings Goals ----------

export function renderGoals(actions) {
  const goals = getScopedList(state.goals);

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
      el('h2', { className: 'card-title', style: { fontSize: '1.2rem' }, text: `Savings Goals (${goals.length})` }),
      el('button', { className: 'btn btn-primary', text: '+ Add Goal', onClick: () => actions.openGoalModal() })
    ]),
    goals.length
      ? el('div', { className: 'grid-3' }, goals.map((g) => {
        const pct = g.targetAmount > 0 ? Math.min(100, (Number(g.currentAmount) / Number(g.targetAmount)) * 100) : 0;
        return el('div', { className: 'card flex-col gap-3' }, [
          el('div', { className: 'flex justify-between items-center' }, [
            el('div', { className: 'fw-700', text: g.name }),
            el('span', { className: 'pill pill-emerald', text: `${pct.toFixed(0)}%` })
          ]),
          el('div', { className: 'progress-track' }, [el('div', { className: 'progress-fill', style: { width: `${pct}%` } })]),
          el('div', { className: 'flex justify-between text-sm mono' }, [
            el('span', { text: formatMoney(g.currentAmount, g.currency) }),
            el('span', { className: 'text-muted', text: `/ ${formatMoney(g.targetAmount, g.currency)}` })
          ]),
          el('div', { className: 'text-xs text-muted', text: `Target date: ${formatDate(g.deadlineMillis)}` }),
          el('div', { className: 'flex gap-2 wrap' }, [
            el('button', { className: 'btn btn-primary btn-sm', text: '+ Contribute', onClick: () => actions.openGoalContributeModal(g) }),
            el('button', { className: 'btn btn-outline btn-sm', text: 'Edit', onClick: () => actions.openGoalModal(g) }),
            el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('goals', g, `Delete goal "${g.name}"?`) })
          ])
        ]);
      }))
      : el('div', { className: 'card' }, [empty('No savings goals yet', 'Track emergency funds, travel plans, or major purchases.', 'Add Savings Goal', () => actions.openGoalModal())])
  ]);
}

// ---------- Subscriptions & Recurring ----------

export function renderSubscriptions(actions) {
  const baseCur = getBaseCurrency();
  const subs = getScopedList(state.subscriptions);
  const recurring = getScopedList(state.recurringTransactions);
  const burn = computeSubscriptionMonthlyBurn(subs, baseCur, state.exchangeRates);

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card card-hero' }, [
      el('div', { className: 'flex justify-between items-center wrap gap-3' }, [
        el('div', {}, [
          el('div', { className: 'text-sm text-muted', text: `Monthly Subscription Burn (${baseCur})` }),
          el('div', { className: 'hero-value', text: formatMoney(burn, baseCur) }),
          el('div', { className: 'text-sm text-muted', text: `${formatMoney(burn * 12, baseCur)} / year across active plans` })
        ]),
        el('div', { className: 'flex gap-2 wrap' }, [
          el('button', { className: 'btn btn-sm', style: { background: '#10B981', color: '#061311' }, text: '+ Subscription', onClick: () => actions.openSubscriptionModal() }),
          el('button', { className: 'btn btn-sm', style: { background: 'rgba(255,255,255,0.16)', color: '#ECFDF5' }, text: '+ Recurring Rule', onClick: () => actions.openRecurringModal() })
        ])
      ])
    ]),
    el('div', { className: 'card' }, [
      el('div', { className: 'card-header' }, [el('h2', { className: 'card-title', text: `Subscriptions (${subs.length})` })]),
      subs.length
        ? el('div', {}, subs.map((s) => el('div', { className: 'list-row wrap' }, [
          el('div', { className: 'grow' }, [
            el('div', { className: 'fw-700', text: s.name }),
            el('div', { className: 'text-xs text-muted', text: `${s.categoryName} • ${s.billingFrequency} • Next: ${formatDate(s.nextRenewalMillis)}` })
          ]),
          el('span', { className: `pill ${s.status === 'active' ? 'pill-emerald' : 'pill-muted'}`, text: s.status }),
          el('span', { className: 'mono fw-700', text: formatMoney(s.amount, s.currency) }),
          el('div', { className: 'flex gap-1' }, [
            el('button', { className: 'btn btn-outline btn-sm', text: 'Edit', onClick: () => actions.openSubscriptionModal(s) }),
            el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('subscriptions', s, `Delete "${s.name}"?`) })
          ])
        ])))
        : empty('No subscriptions tracked', 'Monitor recurring software, streaming, utility, or gym memberships.')
    ]),
    el('div', { className: 'card' }, [
      el('div', { className: 'card-header' }, [el('h2', { className: 'card-title', text: `Recurring Schedules (${recurring.length})` })]),
      recurring.length
        ? el('div', {}, recurring.map((r) => el('div', { className: 'list-row wrap' }, [
          el('div', { className: 'grow' }, [
            el('div', { className: 'fw-700', text: `${r.note || r.categoryName}` }),
            el('div', { className: 'text-xs text-muted', text: `${r.type} • ${r.frequency}${r.frequency === 'custom' ? ` (${r.intervalDays}d)` : ''} • Next: ${formatDate(r.nextDueDateMillis)}` })
          ]),
          el('span', { className: `pill ${r.active ? 'pill-emerald' : 'pill-muted'}`, text: r.active ? 'Active' : 'Paused' }),
          el('span', { className: `mono fw-700 ${r.type === 'income' ? 'text-primary' : 'text-danger'}`, text: formatMoney(r.amount, r.currency) }),
          el('div', { className: 'flex gap-1' }, [
            el('button', { className: 'btn btn-outline btn-sm', text: 'Edit', onClick: () => actions.openRecurringModal(r) }),
            el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('recurringTransactions', r, 'Delete recurring schedule?') })
          ])
        ])))
        : empty('No recurring rules', 'Automate tracking of rent, salary, bills, and regular transfers.')
    ])
  ]);
}

// ---------- Debts & Repayments ----------

export function renderDebts(actions) {
  const baseCur = getBaseCurrency();
  const debts = getScopedList(state.debts);
  const overview = computeDebtOverview(debts, baseCur, state.exchangeRates);

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'grid-3' }, [
      el('div', { className: 'card' }, [
        el('div', { className: 'text-sm text-muted', text: 'Owed To You (Lent)' }),
        el('div', { className: 'stat-value text-primary mt-1', text: formatMoney(overview.totalLentOutstandingInBase, baseCur) })
      ]),
      el('div', { className: 'card' }, [
        el('div', { className: 'text-sm text-muted', text: 'You Owe (Borrowed)' }),
        el('div', { className: 'stat-value text-danger mt-1', text: formatMoney(overview.totalBorrowedOutstandingInBase, baseCur) })
      ]),
      el('div', { className: 'card flex justify-between items-center wrap gap-2' }, [
        el('div', {}, [
          el('div', { className: 'text-sm text-muted', text: 'Active / Overdue' }),
          el('div', { className: 'stat-value mt-1', text: `${overview.activeCount} / ${overview.overdueCount}` })
        ]),
        el('button', { className: 'btn btn-primary btn-sm', text: '+ Add Debt', onClick: () => actions.openDebtModal() })
      ])
    ]),
    debts.length
      ? el('div', { className: 'grid-2' }, debts.map((d) => {
        const remaining = Math.max(0, Number(d.principalAmount || 0) - Number(d.paidAmount || 0));
        const pct = d.principalAmount > 0 ? Math.min(100, (d.paidAmount / d.principalAmount) * 100) : 0;
        return el('div', { className: 'card flex-col gap-3' }, [
          el('div', { className: 'flex justify-between items-center' }, [
            el('div', {}, [
              el('div', { className: 'fw-700', text: d.personName }),
              el('div', { className: 'text-xs text-muted', text: `${d.direction === 'lent' ? 'Money Lent' : 'Money Borrowed'}${d.dueDateMillis ? ` • Due ${formatDate(d.dueDateMillis)}` : ''}` })
            ]),
            el('span', { className: `pill ${d.status === 'settled' ? 'pill-emerald' : d.direction === 'lent' ? 'pill-info' : 'pill-coral'}`, text: d.status })
          ]),
          el('div', { className: 'progress-track' }, [el('div', { className: 'progress-fill', style: { width: `${pct}%` } })]),
          el('div', { className: 'flex justify-between text-sm mono' }, [
            el('span', { text: `Remaining: ${formatMoney(remaining, d.currency)}` }),
            el('span', { className: 'text-muted', text: `of ${formatMoney(d.principalAmount, d.currency)}` })
          ]),
          el('div', { className: 'flex gap-2 wrap' }, [
            d.status !== 'settled' ? el('button', { className: 'btn btn-primary btn-sm', text: 'Record Payment', onClick: () => actions.openDebtPaymentModal(d) }) : null,
            el('button', { className: 'btn btn-outline btn-sm', text: 'Edit', onClick: () => actions.openDebtModal(d) }),
            el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('debts', d, `Delete record for "${d.personName}"?`) })
          ])
        ]);
      }))
      : el('div', { className: 'card' }, [empty('No debts or loans', 'Track money lent to friends or borrowed loans with partial repayment history.', 'Add Debt Record', () => actions.openDebtModal())])
  ]);
}

// ---------- Net Worth ----------

export function renderNetWorth(actions) {
  const baseCur = getBaseCurrency();
  const items = getScopedList(state.netWorthItems);
  const accSummaries = computeAccountSummaries(getScopedList(state.accounts), getScopedList(state.transactions), getScopedList(state.transfers), baseCur, state.exchangeRates);
  const nw = computeNetWorthSummary(accSummaries, items, getScopedList(state.debts), baseCur, state.exchangeRates);

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card card-hero' }, [
      el('div', { className: 'flex justify-between items-center wrap gap-3' }, [
        el('div', {}, [
          el('div', { className: 'text-sm text-muted', text: `Total Net Worth (${baseCur})` }),
          el('div', { className: 'hero-value', text: formatMoney(nw.netWorthInBase, baseCur) }),
          el('div', { className: 'text-sm text-muted mt-1', text: `Assets ${formatMoney(nw.totalAssetsInBase, baseCur)} − Liabilities ${formatMoney(nw.totalLiabilitiesInBase, baseCur)}` })
        ]),
        el('button', { className: 'btn btn-sm', style: { background: '#10B981', color: '#061311' }, text: '+ Add Asset / Liability', onClick: () => actions.openNetWorthModal() })
      ])
    ]),
    el('div', { className: 'grid-2' }, [
      el('div', { className: 'card' }, [
        el('h2', { className: 'card-title mb-3', text: 'Assets Breakdown' }),
        el('div', { className: 'list-row' }, [el('span', { text: 'Positive Account Balances' }), el('span', { className: 'mono fw-700', text: formatMoney(nw.accountAssetsInBase, baseCur) })]),
        el('div', { className: 'list-row' }, [el('span', { text: 'Receivables (Lent Money)' }), el('span', { className: 'mono fw-700', text: formatMoney(nw.lentReceivablesInBase, baseCur) })]),
        el('div', { className: 'list-row' }, [el('span', { text: 'Manual Assets' }), el('span', { className: 'mono fw-700', text: formatMoney(nw.manualAssetsInBase, baseCur) })])
      ]),
      el('div', { className: 'card' }, [
        el('h2', { className: 'card-title mb-3', text: 'Liabilities Breakdown' }),
        el('div', { className: 'list-row' }, [el('span', { text: 'Negative / Credit Balances' }), el('span', { className: 'mono fw-700 text-danger', text: formatMoney(nw.creditAccountLiabilitiesInBase, baseCur) })]),
        el('div', { className: 'list-row' }, [el('span', { text: 'Borrowed Debts' }), el('span', { className: 'mono fw-700 text-danger', text: formatMoney(nw.borrowedDebtsInBase, baseCur) })]),
        el('div', { className: 'list-row' }, [el('span', { text: 'Manual Liabilities' }), el('span', { className: 'mono fw-700 text-danger', text: formatMoney(nw.manualLiabilitiesInBase, baseCur) })])
      ])
    ]),
    el('div', { className: 'card' }, [
      el('div', { className: 'card-header' }, [el('h2', { className: 'card-title', text: `Manual Assets & Liabilities (${items.length})` })]),
      items.length
        ? el('div', {}, items.map((it) => el('div', { className: 'list-row wrap' }, [
          el('div', { className: 'grow' }, [
            el('div', { className: 'fw-700', text: it.name }),
            el('div', { className: 'text-xs text-muted', text: `${it.category}${it.note ? ` • ${it.note}` : ''}` })
          ]),
          el('span', { className: `pill ${it.itemType === 'asset' ? 'pill-emerald' : 'pill-coral'}`, text: it.itemType }),
          el('span', { className: 'mono fw-700', text: formatMoney(it.amount, it.currency) }),
          el('div', { className: 'flex gap-1' }, [
            el('button', { className: 'btn btn-outline btn-sm', text: 'Edit', onClick: () => actions.openNetWorthModal(it) }),
            el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('netWorthItems', it, `Delete "${it.name}"?`) })
          ])
        ])))
        : empty('No manual items', 'Add property, vehicles, investments, or loans not tracked in bank accounts.')
    ])
  ]);
}

// ---------- Categories ----------

export function renderCategories(actions) {
  const all = getAllCategories();
  const income = all.filter((c) => c.type === 'income');
  const expense = all.filter((c) => c.type === 'expense');

  const section = (title, list) => el('div', { className: 'card' }, [
    el('h2', { className: 'card-title mb-3', text: `${title} (${list.length})` }),
    el('div', { className: 'flex-col' }, list.map((c) => el('div', { className: 'list-row' }, [
      el('div', { className: 'flex items-center gap-3' }, [
        el('div', { className: 'avatar-dot', style: { background: c.colorHex || '#10B981', width: '32px', height: '32px' }, text: c.name.slice(0, 1).toUpperCase() }),
        el('div', {}, [
          el('div', { className: 'fw-600', text: c.name }),
          el('div', { className: 'text-xs text-muted', text: c.custom ? 'Custom (Synced)' : 'Built-in' })
        ])
      ]),
      c.custom
        ? el('div', { className: 'flex gap-1' }, [
          el('button', { className: 'btn btn-outline btn-sm', text: 'Edit', onClick: () => actions.openCategoryModal(c) }),
          el('button', { className: 'btn btn-danger btn-sm', text: 'Delete', onClick: () => actions.deleteRecord('categories', c, `Delete category "${c.name}"?`) })
        ])
        : el('span', { className: 'pill pill-muted', text: 'Default' })
    ])))
  ]);

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
      el('h2', { className: 'card-title', style: { fontSize: '1.2rem' }, text: 'Categories' }),
      el('button', { className: 'btn btn-primary', text: '+ Custom Category', onClick: () => actions.openCategoryModal() })
    ]),
    el('div', { className: 'grid-2' }, [section('Expense Categories', expense), section('Income Categories', income)])
  ]);
}

// ---------- Financial Calendar ----------

export function renderCalendar() {
  const baseCur = getBaseCurrency();
  const ref = state.calendarMonth instanceof Date ? state.calendarMonth : new Date();
  const year = ref.getFullYear();
  const month = ref.getMonth();
  const monthLabel = new Intl.DateTimeFormat('en-US', { month: 'long', year: 'numeric' }).format(ref);
  const firstDow = new Date(year, month, 1).getDay();
  const daysInMonth = new Date(year, month + 1, 0).getDate();
  const todayKey = new Date().toDateString();

  const txs = getScopedList(state.transactions).filter((t) => !t.transferId);
  const byDay = new Map();
  for (const tx of txs) {
    const d = new Date(Number(tx.transactionDateMillis || 0));
    if (d.getFullYear() === year && d.getMonth() === month) {
      const k = d.getDate();
      if (!byDay.has(k)) byDay.set(k, { income: 0, expense: 0, count: 0 });
      const b = byDay.get(k);
      b.count++;
      const converted = resolveHistoricalAmount(tx, baseCur, state.exchangeRates);
      if (tx.type === 'income') b.income += converted;
      else b.expense += converted;
    }
  }

  const cells = [];
  for (let i = 0; i < firstDow; i++) cells.push(el('div', { className: 'calendar-cell muted' }));
  for (let day = 1; day <= daysInMonth; day++) {
    const dateObj = new Date(year, month, day);
    const info = byDay.get(day);
    const isToday = dateObj.toDateString() === todayKey;
    cells.push(el('div', { className: `calendar-cell ${isToday ? 'today' : ''}` }, [
      el('div', { className: 'fw-700', text: String(day) }),
      info?.income > 0 ? el('div', { className: 'text-primary mono truncate', text: `+${Math.round(info.income)}` }) : null,
      info?.expense > 0 ? el('div', { className: 'text-danger mono truncate', text: `-${Math.round(info.expense)}` }) : null
    ]));
  }

  return el('div', { className: 'card flex-col gap-4' }, [
    el('div', { className: 'flex justify-between items-center wrap gap-2' }, [
      el('h2', { className: 'card-title', style: { fontSize: '1.2rem' }, text: `Financial Calendar — ${monthLabel}` }),
      el('div', { className: 'flex gap-2' }, [
        el('button', { className: 'btn btn-outline btn-sm', text: '← Prev', onClick: () => { state.calendarMonth = new Date(year, month - 1, 1); notify(); } }),
        el('button', { className: 'btn btn-secondary btn-sm', text: 'Today', onClick: () => { state.calendarMonth = new Date(); notify(); } }),
        el('button', { className: 'btn btn-outline btn-sm', text: 'Next →', onClick: () => { state.calendarMonth = new Date(year, month + 1, 1); notify(); } })
      ])
    ]),
    el('div', { className: 'text-xs text-muted', text: `Daily totals shown in ${baseCur} (converted using saved FX rates).` }),
    el('div', { className: 'calendar-grid' }, [
      ...['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'].map((d) => el('div', { className: 'calendar-dow', text: d })),
      ...cells
    ])
  ]);
}

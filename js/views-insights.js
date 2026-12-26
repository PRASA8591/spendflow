/**
 * PrasaTek SpendFlow — Insights Views
 * Analytics, Reports (CSV + Print/PDF), Currency & FX, AI Financial Assistant
 */

import { SUPPORTED_CURRENCIES } from './config.js';
import {
  computeAccountSummaries,
  computeBudgetUsage,
  computeMonthlyCashflow,
  computeNetWorthSummary,
  computeTrendMonths
} from './ledger.js';
import { renderCashflowBarChart, renderCategoryDoughnutChart } from './charts.js';
import {
  deleteExchangeRateOverride,
  saveExchangeRateOverride,
  updateUserProfile
} from './firebase-service.js';
import { getBaseCurrency, getScopedList, pushToast, state } from './state.js';
import {
  convertMoney,
  downloadCsv,
  el,
  formatDate,
  formatMoney,
  getExchangeQuote,
  normalizeCurrency,
  resolveHistoricalAmount,
  validatePositiveNumber
} from './utils.js';

// ---------- Analytics ----------

export function renderAnalytics() {
  const baseCur = getBaseCurrency();
  const txs = getScopedList(state.transactions).filter((t) => !t.transferId);
  const trends = computeTrendMonths(txs, baseCur, state.exchangeRates, 6);
  const cashflow = computeMonthlyCashflow(txs, baseCur, state.exchangeRates);
  const prevMonthDate = new Date();
  prevMonthDate.setMonth(prevMonthDate.getMonth() - 1);
  const prevCashflow = computeMonthlyCashflow(txs, baseCur, state.exchangeRates, prevMonthDate.getTime());
  const deltaExp = prevCashflow.expense > 0 ? Math.round(((cashflow.expense - prevCashflow.expense) / prevCashflow.expense) * 100) : null;

  requestAnimationFrame(() => {
    renderCashflowBarChart('analyticsBarChart', trends, baseCur);
    if (cashflow.breakdown.length) renderCategoryDoughnutChart('analyticsPieChart', cashflow.breakdown, baseCur);
  });

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'grid-3' }, [
      el('div', { className: 'card' }, [
        el('div', { className: 'text-sm text-muted', text: 'This Month Income' }),
        el('div', { className: 'stat-value text-primary mt-1', text: formatMoney(cashflow.income, baseCur) })
      ]),
      el('div', { className: 'card' }, [
        el('div', { className: 'text-sm text-muted', text: 'This Month Expenses' }),
        el('div', { className: 'stat-value text-danger mt-1', text: formatMoney(cashflow.expense, baseCur) }),
        deltaExp !== null ? el('div', { className: 'text-xs text-muted mt-1', text: `${deltaExp >= 0 ? '+' : ''}${deltaExp}% vs last month` }) : null
      ]),
      el('div', { className: 'card' }, [
        el('div', { className: 'text-sm text-muted', text: 'Savings Rate' }),
        el('div', {
          className: 'stat-value mt-1',
          text: cashflow.income > 0 ? `${Math.round(((cashflow.income - cashflow.expense) / cashflow.income) * 100)}%` : '—'
        })
      ])
    ]),
    el('div', { className: 'grid-2' }, [
      el('div', { className: 'card' }, [
        el('h2', { className: 'card-title mb-3', text: '6-Month Income vs Expenses' }),
        el('div', { className: 'chart-box' }, [el('canvas', { id: 'analyticsBarChart' })])
      ]),
      el('div', { className: 'card' }, [
        el('h2', { className: 'card-title mb-3', text: 'Expense Distribution (This Month)' }),
        cashflow.breakdown.length
          ? el('div', { className: 'chart-box' }, [el('canvas', { id: 'analyticsPieChart' })])
          : el('div', { className: 'empty-state' }, [el('h3', { text: 'No expenses yet this month' })])
      ])
    ]),
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title mb-3', text: 'Top Expense Categories' }),
      cashflow.breakdown.length
        ? el('div', {}, cashflow.breakdown.map((c) => el('div', { className: 'mb-3' }, [
          el('div', { className: 'flex justify-between text-sm mb-2' }, [
            el('span', { className: 'fw-600', text: c.name }),
            el('span', { className: 'mono', text: `${formatMoney(c.amount, baseCur)} (${Math.round(c.share * 100)}%)` })
          ]),
          el('div', { className: 'progress-track' }, [el('div', { className: 'progress-fill', style: { width: `${Math.min(100, c.share * 100)}%` } })])
        ])))
        : el('p', { className: 'text-sm text-muted', text: 'Add expenses to see category rankings.' })
    ])
  ]);
}

// ---------- Reports ----------

export function renderReports() {
  const baseCur = getBaseCurrency();
  const accounts = getScopedList(state.accounts);
  const accMap = new Map(accounts.map((a) => [a.id, a.name]));
  const txs = getScopedList(state.transactions).filter((t) => !t.transferId);
  const transfers = getScopedList(state.transfers);
  const cashflow = computeMonthlyCashflow(txs, baseCur, state.exchangeRates);

  const exportTxCsv = () => {
    downloadCsv(
      `prasatek_spendflow_transactions_${baseCur}.csv`,
      ['Date', 'Type', 'Category', 'Description', 'Account', 'Payment Method', 'Amount', 'Currency', `Approx (${baseCur})`],
      txs.map((t) => [
        formatDate(t.transactionDateMillis),
        t.type,
        t.categoryName,
        t.note || '',
        accMap.get(t.accountId) || 'Default',
        t.paymentMethod || '',
        Number(t.amount).toFixed(2),
        t.currency,
        resolveHistoricalAmount(t, baseCur, state.exchangeRates).toFixed(2)
      ])
    );
    pushToast(`Exported ${txs.length} transactions to CSV`);
  };

  const exportJsonBackup = () => {
    const payload = {
      app: 'PrasaTek SpendFlow',
      exportedAt: new Date().toISOString(),
      baseCurrency: baseCur,
      accounts,
      transactions: txs,
      transfers,
      budgets: getScopedList(state.budgets),
      goals: getScopedList(state.goals),
      subscriptions: getScopedList(state.subscriptions),
      debts: getScopedList(state.debts),
      netWorthItems: getScopedList(state.netWorthItems)
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `prasatek_spendflow_backup_${Date.now()}.json`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    pushToast('Exported JSON snapshot backup');
  };

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card flex-col gap-3 no-print' }, [
      el('h2', { className: 'card-title', style: { fontSize: '1.2rem' }, text: 'Reports & Exports' }),
      el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'Download sanitized CSV spreadsheets, print/save PDF financial statements, or export a JSON snapshot of your cloud-synced ledger.' }),
      el('div', { className: 'flex gap-2 wrap' }, [
        el('button', { className: 'btn btn-primary', text: 'Download Transactions CSV', onClick: exportTxCsv }),
        el('button', { className: 'btn btn-secondary', text: 'Print / Save PDF Report', onClick: () => window.print() }),
        el('button', { className: 'btn btn-outline', text: 'Export JSON Snapshot', onClick: exportJsonBackup })
      ])
    ]),
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title mb-3', text: `Monthly Statement Summary (${baseCur})` }),
      el('div', { className: 'grid-3' }, [
        el('div', {}, [el('div', { className: 'text-xs text-muted', text: 'Income' }), el('div', { className: 'stat-value text-primary', text: formatMoney(cashflow.income, baseCur) })]),
        el('div', {}, [el('div', { className: 'text-xs text-muted', text: 'Expenses' }), el('div', { className: 'stat-value text-danger', text: formatMoney(cashflow.expense, baseCur) })]),
        el('div', {}, [el('div', { className: 'text-xs text-muted', text: 'Net Savings' }), el('div', { className: 'stat-value', text: formatMoney(cashflow.net, baseCur, { signed: true }) })])
      ]),
      el('div', { className: 'text-xs text-muted mt-3', text: `Generated from ${txs.length} synced transaction(s) and ${transfers.length} transfer(s).` })
    ])
  ]);
}

// ---------- Currency & FX ----------

export function renderCurrency() {
  const baseCur = getBaseCurrency();
  const baseSelect = el('select', {
    className: 'select',
    value: baseCur,
    onChange: async (e) => {
      try {
        await updateUserProfile({ baseCurrency: e.target.value });
        pushToast(`Base currency updated to ${e.target.value}`);
      } catch (err) {
        pushToast(err.message, 'error');
      }
    }
  }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: c.code === baseCur, text: `${c.code} — ${c.name} (${c.symbol})` })));

  // Live Converter Widget
  const amtInput = el('input', { className: 'input mono', type: 'number', step: '0.01', min: '0', value: '1000' });
  const fromSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: c.code === 'USD', text: `${c.code} (${c.symbol})` })));
  const toSel = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: c.code === baseCur, text: `${c.code} (${c.symbol})` })));
  const outEl = el('div', { className: 'stat-value text-primary' });
  const rateNote = el('div', { className: 'text-xs text-muted' });

  const recalc = () => {
    const a = Number(amtInput.value) || 0;
    const f = fromSel.value;
    const t = toSel.value;
    const q = getExchangeQuote(f, t, state.exchangeRates);
    outEl.textContent = formatMoney(convertMoney(a, f, t, state.exchangeRates), t);
    rateNote.textContent = `1 ${f} = ${q.rate.toFixed(4)} ${t} • ${q.isManual ? 'Custom override (synced)' : 'Reference/estimated FX'}`;
  };
  amtInput.addEventListener('input', recalc);
  fromSel.addEventListener('change', recalc);
  toSel.addEventListener('change', recalc);
  recalc();

  // Manual FX Override Form
  const ovBase = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: c.code === 'USD', text: c.code })));
  const ovTarget = el('select', { className: 'select' }, SUPPORTED_CURRENCIES.map((c) => el('option', { value: c.code, selected: c.code === baseCur, text: c.code })));
  const ovRate = el('input', { className: 'input mono', type: 'number', step: '0.0001', min: '0.0001', placeholder: 'e.g. 298.50' });

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'card flex-col gap-3' }, [
      el('h2', { className: 'card-title', text: 'Preferred Base Currency' }),
      el('p', { className: 'text-sm text-muted', style: { margin: 0 }, text: 'Changing your base currency updates Dashboard, Analytics, Budgets, Goals, and Net Worth totals immediately while preserving every historical transaction amount and original currency.' }),
      baseSelect
    ]),
    el('div', { className: 'grid-2' }, [
      el('div', { className: 'card flex-col gap-3' }, [
        el('h2', { className: 'card-title', text: 'Currency Converter' }),
        el('div', { className: 'field' }, [el('label', { text: 'Amount' }), amtInput]),
        el('div', { className: 'form-grid' }, [
          el('div', { className: 'field' }, [el('label', { text: 'From' }), fromSel]),
          el('div', { className: 'field' }, [el('label', { text: 'To' }), toSel])
        ]),
        outEl,
        rateNote
      ]),
      el('div', { className: 'card flex-col gap-3' }, [
        el('h2', { className: 'card-title', text: 'Custom FX Rate Override' }),
        el('p', { className: 'text-xs text-muted', style: { margin: 0 }, text: 'Overrides sync with Android via users/{uid}/exchangeRates.' }),
        el('div', { className: 'form-grid' }, [
          el('div', { className: 'field' }, [el('label', { text: 'Base' }), ovBase]),
          el('div', { className: 'field' }, [el('label', { text: 'Target' }), ovTarget])
        ]),
        el('div', { className: 'field' }, [el('label', { text: 'Rate (1 Base = X Target)' }), ovRate]),
        el('button', {
          className: 'btn btn-primary',
          text: 'Save Override',
          onClick: async () => {
            const valid = validatePositiveNumber(ovRate.value, 1_000_000);
            if (!valid) { pushToast('Enter a valid positive exchange rate.', 'error'); return; }
            try {
              await saveExchangeRateOverride(ovBase.value, ovTarget.value, valid);
              ovRate.value = '';
              pushToast('Custom FX rate saved & synced');
            } catch (err) {
              pushToast(err.message, 'error');
            }
          }
        })
      ])
    ]),
    el('div', { className: 'card' }, [
      el('h2', { className: 'card-title mb-3', text: `Saved FX Rates & Overrides (${state.exchangeRates.length})` }),
      state.exchangeRates.length
        ? el('div', {}, state.exchangeRates.map((r) => el('div', { className: 'list-row' }, [
          el('div', {}, [
            el('div', { className: 'fw-700 mono', text: `1 ${r.baseCurrency} = ${Number(r.rate).toFixed(4)} ${r.targetCurrency}` }),
            el('div', { className: 'text-xs text-muted', text: `${r.manualOverride ? 'Manual Override' : 'Cached'} • ${formatDate(r.rateTimestampMillis || r.clientUpdatedAtMillis)}` })
          ]),
          el('button', {
            className: 'btn btn-danger btn-sm',
            text: 'Remove',
            onClick: async () => {
              try {
                await deleteExchangeRateOverride(r.id);
                pushToast('Removed FX override');
              } catch (err) {
                pushToast(err.message, 'error');
              }
            }
          })
        ])))
        : el('p', { className: 'text-sm text-muted', text: 'No custom FX overrides stored. Using reference fallback rates.' })
    ])
  ]);
}

// ---------- AI Financial Assistant (Secure, No Client Keys) ----------

export function renderAiAssistant() {
  const baseCur = getBaseCurrency();
  const consented = Boolean(state.profile?.aiConsentGranted);
  const txs = getScopedList(state.transactions).filter((t) => !t.transferId);
  const accounts = getScopedList(state.accounts);
  const budgets = getScopedList(state.budgets);
  const nwItems = getScopedList(state.netWorthItems);
  const debts = getScopedList(state.debts);
  const accSummaries = computeAccountSummaries(accounts, txs, getScopedList(state.transfers), baseCur, state.exchangeRates);
  const nw = computeNetWorthSummary(accSummaries, nwItems, debts, baseCur, state.exchangeRates);
  const cashflow = computeMonthlyCashflow(txs, baseCur, state.exchangeRates);
  const budgetRows = computeBudgetUsage(budgets, txs, baseCur, state.exchangeRates);
  const overBudgets = budgetRows.filter((b) => b.status === 'over');
  const warnBudgets = budgetRows.filter((b) => b.status === 'warn');

  const insights = [];
  if (cashflow.income > 0) {
    const rate = Math.round(((cashflow.income - cashflow.expense) / cashflow.income) * 100);
    insights.push({
      title: `Monthly savings rate is ${rate}%`,
      detail: `You earned ${formatMoney(cashflow.income, baseCur)} and spent ${formatMoney(cashflow.expense, baseCur)} this month.`
    });
  }
  if (cashflow.breakdown.length) {
    const top = cashflow.breakdown[0];
    insights.push({
      title: `Top spending category: ${top.name}`,
      detail: `${formatMoney(top.amount, baseCur)} (${Math.round(top.share * 100)}% of this month's expenses).`
    });
  }
  if (overBudgets.length) {
    insights.push({
      title: `${overBudgets.length} budget(s) exceeded limit`,
      detail: overBudgets.map((b) => `${b.budget.name} (${b.percent.toFixed(0)}%)`).join(', ')
    });
  } else if (warnBudgets.length) {
    insights.push({
      title: `${warnBudgets.length} budget(s) nearing limit`,
      detail: warnBudgets.map((b) => `${b.budget.name} (${b.percent.toFixed(0)}%)`).join(', ')
    });
  }
  insights.push({
    title: `Current Net Worth: ${formatMoney(nw.netWorthInBase, baseCur)}`,
    detail: `Assets ${formatMoney(nw.totalAssetsInBase, baseCur)} minus liabilities ${formatMoney(nw.totalLiabilitiesInBase, baseCur)}.`
  });

  return el('div', { className: 'flex-col gap-4' }, [
    el('div', { className: 'banner banner-info' }, [
      el('div', {}, [
        el('div', { className: 'fw-700', text: 'Cloud Gemini AI Security Notice' }),
        el('div', { className: 'text-sm mt-1', text: 'For your security, no private Gemini API keys are embedded in browser JavaScript. Conversational Gemini AI runs securely on the native Android app via Firebase AI Logic + App Check. To enable live web chat, connect a server-side endpoint (e.g., Cloud Functions or Vercel Serverless Function) without exposing secrets to the client.' })
      ])
    ]),
    el('div', { className: 'card flex justify-between items-center wrap gap-3' }, [
      el('div', { className: 'grow' }, [
        el('div', { className: 'fw-700', text: 'AI Context Consent (Synced)' }),
        el('div', { className: 'text-sm text-muted', text: 'Controls whether PrasaTek SpendFlow AI on Android may summarize anonymized totals when answering questions. Personal emails and raw bank notifications are never sent.' })
      ]),
      el('button', {
        className: `btn ${consented ? 'btn-primary' : 'btn-outline'}`,
        text: consented ? 'Consent Granted' : 'Grant Consent',
        onClick: async () => {
          try {
            await updateUserProfile({ aiConsentGranted: !consented });
            pushToast(!consented ? 'AI context consent enabled' : 'AI context consent revoked');
          } catch (err) {
            pushToast(err.message, 'error');
          }
        }
      })
    ]),
    el('div', { className: 'card flex-col gap-3' }, [
      el('h2', { className: 'card-title', text: 'Instant On-Device Financial Insights' }),
      el('p', { className: 'text-xs text-muted', style: { margin: 0 }, text: 'Calculated locally in your browser directly from your authorized Firestore data (zero external AI calls).' }),
      ...insights.map((ins) => el('div', {
        style: { padding: '12px 14px', borderRadius: '12px', background: 'var(--surface-variant)' }
      }, [
        el('div', { className: 'fw-700 text-sm', text: ins.title }),
        el('div', { className: 'text-sm text-muted mt-1', text: ins.detail })
      ]))
    ])
  ]);
}

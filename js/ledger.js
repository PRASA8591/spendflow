/**
 * PrasaTek SpendFlow — Exact Ledger & Wealth Calculator
 * Mirrors Android LedgerCalculator.kt so Web and Android show identical balances, net worth, budgets & debt totals.
 * Formula: Account Balance = Opening Balance + Income - Expenses - Transfers Out + Transfers In.
 */

import { convertMoney, endOfMonth, getCurrencyMeta, normalizeCurrency, resolveHistoricalAmount, roundCurrency, startOfMonth } from './utils.js';

export function computeAccountSummaries(accounts, transactions, transfers, baseCurrency, exchangeRates = []) {
  const activeAccounts = accounts.filter((a) => !a.deleted);
  const activeTxs = transactions.filter((t) => !t.deleted && !t.transferId);
  const activeTransfers = transfers.filter((tr) => !tr.deleted);

  const txByAcc = new Map();
  for (const tx of activeTxs) {
    const aid = tx.accountId || '';
    if (!txByAcc.has(aid)) txByAcc.set(aid, []);
    txByAcc.get(aid).push(tx);
  }

  return activeAccounts.map((acc) => {
    const accCur = normalizeCurrency(acc.currency);
    const accTxs = txByAcc.get(acc.id) || [];
    let totalIncome = 0;
    let totalExpense = 0;

    for (const tx of accTxs) {
      const amt = resolveHistoricalAmount(tx, accCur, exchangeRates);
      if (tx.type === 'income') totalIncome += amt;
      else totalExpense += amt;
    }

    let totalTransfersOut = 0;
    let totalTransfersIn = 0;
    let transferCount = 0;

    for (const tr of activeTransfers) {
      if (tr.fromAccountId === acc.id) {
        transferCount++;
        totalTransfersOut += normalizeCurrency(tr.fromCurrency) === accCur
          ? Number(tr.amount || 0)
          : convertMoney(tr.amount, tr.fromCurrency, accCur, exchangeRates);
      }
      if (tr.toAccountId === acc.id) {
        transferCount++;
        totalTransfersIn += normalizeCurrency(tr.toCurrency) === accCur
          ? Number(tr.convertedAmount || 0)
          : convertMoney(tr.convertedAmount, tr.toCurrency, accCur, exchangeRates);
      }
    }

    const opening = Number(acc.initialBalance || 0);
    const currentBalance = roundCurrency(opening + totalIncome - totalExpense - totalTransfersOut + totalTransfersIn, accCur);
    const currentBalanceInBase = convertMoney(currentBalance, accCur, baseCurrency, exchangeRates);

    return {
      account: acc,
      openingBalance: opening,
      totalIncome: roundCurrency(totalIncome, accCur),
      totalExpense: roundCurrency(totalExpense, accCur),
      totalTransfersIn: roundCurrency(totalTransfersIn, accCur),
      totalTransfersOut: roundCurrency(totalTransfersOut, accCur),
      currentBalance,
      currentBalanceInBase,
      transactionCount: accTxs.length,
      transferCount
    };
  });
}

export function computeDebtOverview(debts, baseCurrency, exchangeRates = [], nowMillis = Date.now()) {
  let totalLentOutstandingInBase = 0;
  let totalBorrowedOutstandingInBase = 0;
  let overdueCount = 0;
  let activeCount = 0;

  for (const d of debts) {
    if (d.deleted) continue;
    const remaining = Math.max(0, Number(d.principalAmount || 0) - Number(d.paidAmount || 0));
    if (remaining <= 0.001 || d.status === 'settled') continue;
    activeCount++;
    if (Number(d.dueDateMillis) > 0 && Number(d.dueDateMillis) < nowMillis) overdueCount++;
    const inBase = convertMoney(remaining, d.currency, baseCurrency, exchangeRates);
    if (d.direction === 'lent') totalLentOutstandingInBase += inBase;
    else totalBorrowedOutstandingInBase += inBase;
  }

  return {
    totalLentOutstandingInBase: roundCurrency(totalLentOutstandingInBase, baseCurrency),
    totalBorrowedOutstandingInBase: roundCurrency(totalBorrowedOutstandingInBase, baseCurrency),
    overdueCount,
    activeCount
  };
}

export function computeNetWorthSummary(accountSummaries, netWorthItems, debts, baseCurrency, exchangeRates = []) {
  let accountAssets = 0;
  let creditLiabilities = 0;
  let totalBalanceInBase = 0;

  for (const s of accountSummaries) {
    if (s.account.archived || s.account.deleted) continue;
    totalBalanceInBase += s.currentBalanceInBase;
    if (s.currentBalanceInBase >= 0) accountAssets += s.currentBalanceInBase;
    else creditLiabilities += Math.abs(s.currentBalanceInBase);
  }

  let manualAssets = 0;
  let manualLiabilities = 0;
  for (const item of netWorthItems) {
    if (item.deleted) continue;
    const val = convertMoney(item.amount, item.currency, baseCurrency, exchangeRates);
    if (item.itemType === 'asset') manualAssets += val;
    else manualLiabilities += val;
  }

  const debtOverview = computeDebtOverview(debts, baseCurrency, exchangeRates);
  const totalAssets = accountAssets + manualAssets + debtOverview.totalLentOutstandingInBase;
  const totalLiabilities = creditLiabilities + manualLiabilities + debtOverview.totalBorrowedOutstandingInBase;

  return {
    totalBalanceInBase: roundCurrency(totalBalanceInBase, baseCurrency),
    accountAssetsInBase: roundCurrency(accountAssets, baseCurrency),
    manualAssetsInBase: roundCurrency(manualAssets, baseCurrency),
    lentReceivablesInBase: debtOverview.totalLentOutstandingInBase,
    totalAssetsInBase: roundCurrency(totalAssets, baseCurrency),
    creditAccountLiabilitiesInBase: roundCurrency(creditLiabilities, baseCurrency),
    manualLiabilitiesInBase: roundCurrency(manualLiabilities, baseCurrency),
    borrowedDebtsInBase: debtOverview.totalBorrowedOutstandingInBase,
    totalLiabilitiesInBase: roundCurrency(totalLiabilities, baseCurrency),
    netWorthInBase: roundCurrency(totalAssets - totalLiabilities, baseCurrency)
  };
}

export function computeMonthlyCashflow(transactions, baseCurrency, exchangeRates = [], refMillis = Date.now()) {
  const start = startOfMonth(refMillis);
  const end = endOfMonth(refMillis);
  let income = 0;
  let expense = 0;
  const categoryTotals = new Map();

  for (const tx of transactions) {
    if (tx.deleted || tx.transferId) continue;
    const dt = Number(tx.transactionDateMillis || 0);
    if (dt < start || dt > end) continue;
    const val = resolveHistoricalAmount(tx, baseCurrency, exchangeRates);
    if (tx.type === 'income') {
      income += val;
    } else {
      expense += val;
      const key = tx.categoryName || 'Other';
      categoryTotals.set(key, (categoryTotals.get(key) || 0) + val);
    }
  }

  const breakdown = Array.from(categoryTotals.entries())
    .map(([name, amount]) => ({ name, amount: roundCurrency(amount, baseCurrency), share: expense > 0 ? amount / expense : 0 }))
    .sort((a, b) => b.amount - a.amount);

  return {
    income: roundCurrency(income, baseCurrency),
    expense: roundCurrency(expense, baseCurrency),
    net: roundCurrency(income - expense, baseCurrency),
    breakdown
  };
}

export function computeBudgetUsage(budgets, transactions, baseCurrency, exchangeRates = []) {
  return budgets
    .filter((b) => !b.deleted)
    .map((b) => {
      const bCur = normalizeCurrency(b.currency);
      const start = Number(b.startDateMillis || 0);
      const end = Number(b.endDateMillis || Number.MAX_SAFE_INTEGER);
      let spent = 0;
      for (const tx of transactions) {
        if (tx.deleted || tx.transferId || tx.type !== 'expense') continue;
        const dt = Number(tx.transactionDateMillis || 0);
        if (dt < start || dt > end) continue;
        if (b.categoryId && b.categoryId !== 'all' && tx.categoryId !== b.categoryId) continue;
        spent += resolveHistoricalAmount(tx, bCur, exchangeRates);
      }
      const limit = Number(b.amount || 0);
      const pct = limit > 0 ? (spent / limit) * 100 : 0;
      return {
        budget: b,
        spent: roundCurrency(spent, bCur),
        spentInBase: convertMoney(spent, bCur, baseCurrency, exchangeRates),
        limitInBase: convertMoney(limit, bCur, baseCurrency, exchangeRates),
        percent: Math.round(pct * 10) / 10,
        status: pct >= 100 ? 'over' : (pct >= Number(b.alertThresholdPercent || 80) ? 'warn' : 'ok')
      };
    });
}

export function computeSubscriptionMonthlyBurn(subscriptions, baseCurrency, exchangeRates = []) {
  let monthly = 0;
  for (const s of subscriptions) {
    if (s.deleted || s.status !== 'active') continue;
    const baseAmt = convertMoney(s.amount, s.currency, baseCurrency, exchangeRates);
    const freq = s.billingFrequency;
    if (freq === 'daily') monthly += baseAmt * 30;
    else if (freq === 'weekly') monthly += baseAmt * 4.333;
    else if (freq === 'yearly') monthly += baseAmt / 12;
    else if (freq === 'custom' && Number(s.intervalDays) > 0) monthly += baseAmt * (30 / Number(s.intervalDays));
    else monthly += baseAmt;
  }
  return roundCurrency(monthly, baseCurrency);
}

export function computeTrendMonths(transactions, baseCurrency, exchangeRates = [], monthsCount = 6) {
  const buckets = [];
  const now = new Date();
  for (let i = monthsCount - 1; i >= 0; i--) {
    const d = new Date(now.getFullYear(), now.getMonth() - i, 1);
    const start = new Date(d.getFullYear(), d.getMonth(), 1, 0, 0, 0, 0).getTime();
    const end = new Date(d.getFullYear(), d.getMonth() + 1, 0, 23, 59, 59, 999).getTime();
    const label = new Intl.DateTimeFormat('en-US', { month: 'short' }).format(d);
    buckets.push({ label, start, end, income: 0, expense: 0 });
  }
  for (const tx of transactions) {
    if (tx.deleted || tx.transferId) continue;
    const dt = Number(tx.transactionDateMillis || 0);
    const b = buckets.find((x) => dt >= x.start && dt <= x.end);
    if (!b) continue;
    const val = resolveHistoricalAmount(tx, baseCurrency, exchangeRates);
    if (tx.type === 'income') b.income += val;
    else b.expense += val;
  }
  const decimals = getCurrencyMeta(baseCurrency).decimals;
  const f = 10 ** decimals;
  return buckets.map((b) => ({
    ...b,
    income: Math.round(b.income * f) / f,
    expense: Math.round(b.expense * f) / f
  }));
}

export function computeUpcomingPayments(recurring, subscriptions, debts, horizonDays = 30) {
  const now = Date.now();
  const limit = now + horizonDays * 86_400_000;
  const items = [];
  for (const r of recurring) {
    if (r.deleted || !r.active || r.type !== 'expense') continue;
    if (Number(r.nextDueDateMillis) <= limit) {
      items.push({ id: r.id, title: r.note || r.categoryName, subtitle: `Recurring (${r.frequency})`, amount: r.amount, currency: r.currency, dueMillis: Number(r.nextDueDateMillis), kind: 'recurring' });
    }
  }
  for (const s of subscriptions) {
    if (s.deleted || s.status !== 'active') continue;
    if (Number(s.nextRenewalMillis) <= limit) {
      items.push({ id: s.id, title: s.name, subtitle: `Subscription (${s.billingFrequency})`, amount: s.amount, currency: s.currency, dueMillis: Number(s.nextRenewalMillis), kind: 'subscription' });
    }
  }
  for (const d of debts) {
    if (d.deleted || d.status === 'settled' || !Number(d.dueDateMillis)) continue;
    const remaining = Math.max(0, Number(d.principalAmount || 0) - Number(d.paidAmount || 0));
    if (remaining > 0.001 && Number(d.dueDateMillis) <= limit) {
      items.push({ id: d.id, title: `${d.direction === 'lent' ? 'Collect from' : 'Pay'} ${d.personName}`, subtitle: d.direction === 'lent' ? 'Receivable' : 'Borrowed debt', amount: remaining, currency: d.currency, dueMillis: Number(d.dueDateMillis), kind: 'debt' });
    }
  }
  return items.sort((a, b) => a.dueMillis - b.dueMillis);
}

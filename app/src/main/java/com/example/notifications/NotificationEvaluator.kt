package com.example.notifications

import android.content.Context
import com.example.data.currency.CurrencyManager
import com.example.data.local.BudgetEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NotificationLogEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.local.RecurringTransactionEntity
import com.example.data.local.SavingsGoalEntity
import com.example.data.local.SpendWiseDao
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import com.example.data.model.LedgerCalculator
import com.example.data.model.TransactionType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AlertCandidate(
    val dedupKey: String,
    val channelId: String,
    val title: String,
    val message: String
)

/**
 * Evaluates financial conditions against notification settings and records deduplicated alerts.
 */
class NotificationEvaluator(
    private val dao: SpendWiseDao,
    private val currencyManager: CurrencyManager
) {
    suspend fun evaluateAndDispatch(
        context: Context?,
        userId: String,
        baseCurrency: String,
        nowMillis: Long = System.currentTimeMillis()
    ): List<AlertCandidate> {
        val settings = dao.getNotificationSettings(userId) ?: NotificationSettingsEntity(userId = userId)
        val accounts = dao.getActiveAccountsSync(userId)
        val transfers = dao.getTransfersSync(userId)
        val budgets = dao.getBudgetsSync(userId)
        val goals = dao.getGoalsSync(userId)
        val recurring = dao.getActiveRecurring(userId)

        val activeBudgets = if (settings.budgetAlertsEnabled) {
            budgets.filter { !it.deleted && it.endDateMillis >= nowMillis && it.amount > 0.0 }
        } else {
            emptyList()
        }
        val windowTransactions = if (activeBudgets.isNotEmpty()) {
            val minStart = activeBudgets.minOf { it.startDateMillis }
            val maxEnd = activeBudgets.maxOf { it.endDateMillis }
            dao.getTransactionsInWindow(userId, minStart, maxEnd)
        } else {
            emptyList()
        }
        val accountBalancesOverride = if (settings.lowBalanceAlertsEnabled) {
            val sums = dao.getAccountTransactionSums(userId)
            val activeAccounts = accounts.filter { !it.deleted && !it.archived }
            val accMap = activeAccounts.associateBy { it.id }
            val netDeltaByAcc = HashMap<String, Double>()
            for (row in sums) {
                val acc = accMap[row.accountId] ?: continue
                val inAcc = currencyManager.convert(row.totalAmount, row.currency, acc.currency)
                val signed = if (TransactionType.fromRaw(row.type) == TransactionType.INCOME) inAcc else -inAcc
                netDeltaByAcc[acc.id] = (netDeltaByAcc[acc.id] ?: 0.0) + signed
            }
            for (tr in transfers) {
                if (tr.deleted) continue
                accMap[tr.fromAccountId]?.let { acc ->
                    val outAmt = currencyManager.convert(tr.amount, tr.fromCurrency, acc.currency)
                    netDeltaByAcc[acc.id] = (netDeltaByAcc[acc.id] ?: 0.0) - outAmt
                }
                accMap[tr.toAccountId]?.let { acc ->
                    val inAmt = currencyManager.convert(tr.convertedAmount, tr.toCurrency, acc.currency)
                    netDeltaByAcc[acc.id] = (netDeltaByAcc[acc.id] ?: 0.0) + inAmt
                }
            }
            activeAccounts.associate { acc ->
                acc.id to (acc.initialBalance + (netDeltaByAcc[acc.id] ?: 0.0))
            }
        } else {
            null
        }

        val candidates = collectAlertCandidates(
            settings = settings,
            accounts = accounts,
            transactions = windowTransactions,
            transfers = transfers,
            budgets = budgets,
            goals = goals,
            recurring = recurring,
            baseCurrency = baseCurrency,
            nowMillis = nowMillis,
            precomputedAccountBalances = accountBalancesOverride
        )

        val dispatched = mutableListOf<AlertCandidate>()
        for (candidate in candidates) {
            if (dao.getNotificationLog(candidate.dedupKey) != null) continue
            dao.upsertNotificationLog(
                NotificationLogEntity(
                    dedupKey = candidate.dedupKey,
                    userId = userId,
                    channelId = candidate.channelId,
                    title = candidate.title,
                    message = candidate.message,
                    sentAtMillis = nowMillis
                )
            )
            if (context != null) {
                NotificationChannels.postNotification(
                    context = context,
                    channelId = candidate.channelId,
                    notificationId = candidate.dedupKey.hashCode(),
                    title = candidate.title,
                    message = candidate.message
                )
            }
            dispatched.add(candidate)
        }
        return dispatched
    }

    fun collectAlertCandidates(
        settings: NotificationSettingsEntity,
        accounts: List<FinancialAccountEntity>,
        transactions: List<TransactionEntity>,
        transfers: List<TransferEntity>,
        budgets: List<BudgetEntity>,
        goals: List<SavingsGoalEntity>,
        recurring: List<RecurringTransactionEntity>,
        baseCurrency: String,
        nowMillis: Long = System.currentTimeMillis(),
        precomputedAccountBalances: Map<String, Double>? = null
    ): List<AlertCandidate> {
        val results = mutableListOf<AlertCandidate>()
        val dayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))

        // 1. Budget threshold alerts (50%, 80%, 100%, exceeded, and user configured threshold) — single pass
        if (settings.budgetAlertsEnabled) {
            val activeBudgets = budgets.filter { !it.deleted && it.endDateMillis >= nowMillis && it.amount > 0.0 }
            if (activeBudgets.isNotEmpty()) {
                val spentByBudget = DoubleArray(activeBudgets.size)
                val wildcardIdx = ArrayList<Int>()
                val byCatIdx = HashMap<String, MutableList<Int>>()
                activeBudgets.forEachIndexed { idx, b ->
                    if (b.categoryId == "all") wildcardIdx.add(idx)
                    else byCatIdx.getOrPut(b.categoryId) { ArrayList(2) }.add(idx)
                }
                for (tx in transactions) {
                    if (tx.deleted || !tx.transferId.isNullOrBlank()) continue
                    if (TransactionType.fromRaw(tx.type) != TransactionType.EXPENSE) continue
                    for (idx in wildcardIdx) {
                        val b = activeBudgets[idx]
                        if (tx.transactionDateMillis in b.startDateMillis..b.endDateMillis) {
                            spentByBudget[idx] += currencyManager.resolveHistoricalAmount(
                                originalAmount = tx.amount,
                                originalCurrency = tx.currency,
                                storedExchangeRate = tx.exchangeRate,
                                storedConvertedAmount = tx.convertedAmount,
                                storedBaseCurrency = tx.baseCurrency,
                                targetBaseCurrency = b.currency
                            )
                        }
                    }
                    byCatIdx[tx.categoryId]?.forEach { idx ->
                        val b = activeBudgets[idx]
                        if (tx.transactionDateMillis in b.startDateMillis..b.endDateMillis) {
                            spentByBudget[idx] += currencyManager.resolveHistoricalAmount(
                                originalAmount = tx.amount,
                                originalCurrency = tx.currency,
                                storedExchangeRate = tx.exchangeRate,
                                storedConvertedAmount = tx.convertedAmount,
                                storedBaseCurrency = tx.baseCurrency,
                                targetBaseCurrency = b.currency
                            )
                        }
                    }
                }
                activeBudgets.forEachIndexed { idx, budget ->
                    val spent = spentByBudget[idx]
                    val pct = ((spent / budget.amount) * 100.0).toInt()
                    val milestones = buildList {
                        add(50)
                        add(80)
                        add(100)
                        val configured = settings.budgetThresholdPercent.coerceIn(1, 100)
                        if (configured !in this) add(configured)
                        if (budget.alertThresholdPercent !in this) add(budget.alertThresholdPercent)
                    }.sortedDescending()

                    val highestHit = milestones.firstOrNull { pct >= it }
                    if (highestHit != null) {
                        val exceeded = spent > budget.amount
                        val label = if (exceeded) "Exceeded" else "$highestHit% reached"
                        val title = if (exceeded) {
                            "Budget Exceeded: ${budget.name}"
                        } else {
                            "Budget Alert: ${budget.name} ($pct%)"
                        }
                        results.add(
                            AlertCandidate(
                                dedupKey = "budget:${budget.id}:${if (exceeded) "over" else highestHit}:${budget.startDateMillis}",
                                channelId = NotificationChannels.CHANNEL_BUDGET_ALERTS,
                                title = title,
                                message = "$label — Spent ${currencyManager.format(spent, budget.currency)} of ${currencyManager.format(budget.amount, budget.currency)}."
                            )
                        )
                    }
                }
            }
        }

        // 2. Low balance alerts
        if (settings.lowBalanceAlertsEnabled) {
            val activeAccounts = accounts.filter { !it.deleted && !it.archived }
            val summaryMap = if (precomputedAccountBalances == null && activeAccounts.isNotEmpty()) {
                LedgerCalculator.computeAllAccountSummaries(
                    accounts = activeAccounts,
                    transactions = transactions,
                    transfers = transfers,
                    baseCurrency = baseCurrency,
                    currencyManager = currencyManager
                ).associate { it.account.id to it.currentBalance }
            } else {
                emptyMap()
            }
            for (acc in activeAccounts) {
                val balance = precomputedAccountBalances?.get(acc.id)
                    ?: summaryMap[acc.id]
                    ?: acc.initialBalance
                val threshold = acc.lowBalanceThreshold ?: settings.lowBalanceThreshold
                if (threshold > 0.0 && balance <= threshold) {
                    results.add(
                        AlertCandidate(
                            dedupKey = "low_bal:${acc.id}:$dayKey",
                            channelId = NotificationChannels.CHANNEL_ACCOUNT_ALERTS,
                            title = "Low Balance: ${acc.name}",
                            message = "${acc.name} balance is ${currencyManager.format(balance, acc.currency)}, at or below your ${currencyManager.format(threshold, acc.currency)} alert threshold."
                        )
                    )
                }
            }
        }

        // 3. Savings Goal Milestones (25%, 50%, 75%, 100%)
        if (settings.goalMilestonesEnabled) {
            for (goal in goals.filter { !it.deleted && it.targetAmount > 0.0 }) {
                val pct = ((goal.currentAmount / goal.targetAmount) * 100.0).toInt()
                val hit = listOf(100, 75, 50, 25).firstOrNull { pct >= it }
                if (hit != null) {
                    results.add(
                        AlertCandidate(
                            dedupKey = "goal:${goal.id}:m_$hit",
                            channelId = NotificationChannels.CHANNEL_SAVINGS_GOALS,
                            title = if (hit == 100) "Goal Completed: ${goal.name}!" else "Goal Milestone: ${goal.name} ($hit%)",
                            message = "Saved ${currencyManager.format(goal.currentAmount, goal.currency)} toward your ${currencyManager.format(goal.targetAmount, goal.currency)} goal."
                        )
                    )
                }
            }
        }

        // 4. Upcoming Payment Reminders (within 48 hours)
        if (settings.paymentRemindersEnabled) {
            val horizonMillis = nowMillis + 48L * 60L * 60L * 1000L
            for (rec in recurring.filter { !it.deleted && it.active }) {
                if (rec.nextDueDateMillis in (nowMillis - 24L * 3600_000L)..horizonMillis) {
                    val dueStr = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(rec.nextDueDateMillis))
                    results.add(
                        AlertCandidate(
                            dedupKey = "reminder:${rec.id}:${rec.nextDueDateMillis}",
                            channelId = NotificationChannels.CHANNEL_PAYMENT_REMINDERS,
                            title = "Upcoming ${rec.type.replaceFirstChar { it.uppercase() }}: ${rec.categoryName}",
                            message = "${currencyManager.format(rec.amount, rec.currency)} scheduled on $dueStr (${rec.paymentMethod})."
                        )
                    )
                }
            }
        }

        return results
    }

    suspend fun recordSyncAlertIfEnabled(
        context: Context?,
        userId: String,
        failedCount: Int,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (failedCount <= 0) return
        val settings = dao.getNotificationSettings(userId) ?: NotificationSettingsEntity(userId = userId)
        if (!settings.syncAlertsEnabled) return
        val dayHourKey = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US).format(Date(nowMillis))
        val dedupKey = "sync_err:$userId:$dayHourKey"
        if (dao.getNotificationLog(dedupKey) != null) return
        val title = "PrasaTek SpendFlow Sync Attention"
        val message = "$failedCount offline record(s) couldn't sync yet and remain safely queued for retry."
        dao.upsertNotificationLog(
            NotificationLogEntity(
                dedupKey = dedupKey,
                userId = userId,
                channelId = NotificationChannels.CHANNEL_SYNC_UPDATES,
                title = title,
                message = message,
                sentAtMillis = nowMillis
            )
        )
        if (context != null) {
            NotificationChannels.postNotification(
                context = context,
                channelId = NotificationChannels.CHANNEL_SYNC_UPDATES,
                notificationId = dedupKey.hashCode(),
                title = title,
                message = message
            )
        }
    }
}

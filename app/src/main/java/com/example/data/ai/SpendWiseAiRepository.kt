package com.example.data.ai

import android.util.Log
import androidx.compose.runtime.Immutable
import com.example.data.currency.CurrencyManager
import com.example.data.local.BudgetEntity
import com.example.data.local.DebtEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NetWorthItemEntity
import com.example.data.local.RecurringTransactionEntity
import com.example.data.local.SavingsGoalEntity
import com.example.data.local.SubscriptionEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import com.example.data.model.AccountType
import com.example.data.model.LedgerCalculator
import com.example.data.model.TransactionType
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val TAG = "SpendWiseAI"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

@Immutable
data class AiChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val isOfflineRuleBased: Boolean = false,
    val timestampMillis: Long = System.currentTimeMillis()
)

class SpendWiseAiRepository(
    private val currencyManager: CurrencyManager
) {
    private val systemPrompt = content {
        text(
            """
            You are PrasaTek SpendFlow AI, a helpful personal finance assistant inside the PrasaTek SpendFlow mobile app.
            Rules you must strictly follow:
            1. Base your answers ONLY on the user's verified financial summary provided in the prompt. Never invent or fabricate accounts, transactions, transfers, categories, or amounts.
            2. Clearly distinguish actual recorded numbers from estimates or suggested budget targets.
            3. Internal transfers move funds between accounts and must NEVER be treated as income or expense.
            4. Keep responses concise, structured, and easy to scan on mobile (bullet points and clear totals with original & base currencies).
            """.trimIndent()
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemPrompt
        )

    private val primaryModel by lazy {
        createModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    /**
     * Minimized, PII-free financial context sent to Gemini only after user consent.
     */
    fun buildMinimizedFinancialContext(
        baseCurrency: String,
        transactions: List<TransactionEntity>,
        budgets: List<BudgetEntity>,
        goals: List<SavingsGoalEntity>,
        accounts: List<FinancialAccountEntity> = emptyList(),
        transfers: List<TransferEntity> = emptyList(),
        subscriptions: List<SubscriptionEntity> = emptyList(),
        debts: List<DebtEntity> = emptyList(),
        netWorthItems: List<NetWorthItemEntity> = emptyList(),
        recurring: List<RecurringTransactionEntity> = emptyList()
    ): String {
        val now = Calendar.getInstance()
        val thisMonthStart = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val lastMonthStart = Calendar.getInstance().apply {
            add(Calendar.MONTH, -1)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        var thisMonthIncome = 0.0
        var thisMonthExpense = 0.0
        var lastMonthExpense = 0.0
        var allTimeIncome = 0.0
        var allTimeExpense = 0.0
        val thisMonthByCategory = mutableMapOf<String, Double>()

        val regularTxs = transactions.filter { !it.deleted && it.transferId.isNullOrBlank() }
        regularTxs.forEach { tx ->
            val converted = LedgerCalculator.resolveTransactionInBase(tx, baseCurrency, currencyManager)
            val isIncome = TransactionType.fromRaw(tx.type) == TransactionType.INCOME
            if (isIncome) {
                allTimeIncome += converted
                if (tx.transactionDateMillis >= thisMonthStart) thisMonthIncome += converted
            } else {
                allTimeExpense += converted
                if (tx.transactionDateMillis >= thisMonthStart) {
                    thisMonthExpense += converted
                    thisMonthByCategory[tx.categoryName] =
                        (thisMonthByCategory[tx.categoryName] ?: 0.0) + converted
                } else if (tx.transactionDateMillis >= lastMonthStart) {
                    lastMonthExpense += converted
                }
            }
        }

        val accountSummaries = LedgerCalculator.computeAllAccountSummaries(
            accounts = accounts.filter { !it.archived },
            transactions = regularTxs,
            transfers = transfers,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )
        val totalWealthAcrossAccounts = if (accountSummaries.isNotEmpty()) {
            accountSummaries.sumOf { it.currentBalanceInBase }
        } else {
            allTimeIncome - allTimeExpense
        }

        val accountsLine = if (accountSummaries.isEmpty()) {
            "Default Cashflow Ledger Only"
        } else {
            accountSummaries.joinToString("; ") { sum ->
                val typeLabel = AccountType.fromRaw(sum.account.type).label
                "${sum.account.name} ($typeLabel, ${sum.account.currency}): " +
                    "${currencyManager.format(sum.currentBalance, sum.account.currency)} " +
                    "(≈ ${currencyManager.format(sum.currentBalanceInBase, baseCurrency)})"
            }
        }

        val activeTransfers = transfers.filter { !it.deleted }
        val transferVolume = activeTransfers.filter { it.transferDateMillis >= thisMonthStart }
            .sumOf { currencyManager.convert(it.amount, it.fromCurrency, baseCurrency) }

        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val topCategories = thisMonthByCategory.entries
            .sortedByDescending { it.value }
            .take(8)
            .joinToString("; ") { "${it.key}: ${currencyManager.format(it.value, baseCurrency)}" }
            .ifBlank { "None recorded this month" }

        val budgetSummary = budgets.take(6).joinToString("; ") { b ->
            val limit = currencyManager.convert(b.amount, b.currency, baseCurrency)
            "${b.name} (${b.categoryName}, ${b.period}): limit ${currencyManager.format(limit, baseCurrency)}"
        }.ifBlank { "No budgets configured" }

        val goalSummary = goals.take(5).joinToString("; ") { g ->
            val target = currencyManager.convert(g.targetAmount, g.currency, baseCurrency)
            val current = currencyManager.convert(g.currentAmount, g.currency, baseCurrency)
            "${g.name}: ${currencyManager.format(current, baseCurrency)} / ${currencyManager.format(target, baseCurrency)}"
        }.ifBlank { "No savings goals configured" }

        val recentTxLines = regularTxs.take(12).joinToString("\n") { tx ->
            val converted = LedgerCalculator.resolveTransactionInBase(tx, baseCurrency, currencyManager)
            "- ${dateFmt.format(Date(tx.transactionDateMillis))} | ${tx.type} | ${tx.categoryName} | ${currencyManager.format(converted, baseCurrency)} (orig ${tx.amount} ${tx.currency})"
        }.ifBlank { "No transactions recorded yet." }

        val subMonthlyBurn = LedgerCalculator.computeSubscriptionMonthlySpendInBase(
            subscriptions = subscriptions,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )
        val activeSubCount = subscriptions.count { !it.deleted && it.status == "active" }
        val debtOverview = LedgerCalculator.computeDebtOverview(
            debts = debts,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )
        val netWorthSummary = LedgerCalculator.computeNetWorthSummary(
            accounts = accounts.filter { !it.archived },
            transactions = regularTxs,
            transfers = activeTransfers,
            debts = debts,
            netWorthItems = netWorthItems,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )
        val upcomingRecurringTotal = LedgerCalculator.computeUpcomingRecurringInBase(
            recurring = recurring,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )

        return """
            [USER FINANCIAL SUMMARY - ACTUAL RECORDS]
            Current Date: ${dateFmt.format(now.time)}
            Base Currency: $baseCurrency
            Total Wealth Across Accounts: ${currencyManager.format(totalWealthAcrossAccounts, baseCurrency)}
            Net Worth: ${currencyManager.format(netWorthSummary.netWorthInBase, baseCurrency)} (Assets ${currencyManager.format(netWorthSummary.totalAssetsInBase, baseCurrency)} minus Liabilities ${currencyManager.format(netWorthSummary.totalLiabilitiesInBase, baseCurrency)})
            Accounts (${accountSummaries.size}): $accountsLine
            This Month Income: ${currencyManager.format(thisMonthIncome, baseCurrency)}
            This Month Expenses: ${currencyManager.format(thisMonthExpense, baseCurrency)}
            This Month Net Savings: ${currencyManager.format(thisMonthIncome - thisMonthExpense, baseCurrency)}
            Active Subscriptions ($activeSubCount): est. ${currencyManager.format(subMonthlyBurn, baseCurrency)}/month
            Upcoming Scheduled Recurring Expenses (30d): ${currencyManager.format(upcomingRecurringTotal, baseCurrency)}
            Debts & Lending: Owed to user ${currencyManager.format(debtOverview.totalOwedToUserInBase, baseCurrency)} | User owes ${currencyManager.format(debtOverview.totalUserOwesInBase, baseCurrency)} (${debtOverview.overdueCount} overdue)
            This Month Internal Transfers (excluded from income/expense): ${activeTransfers.size} total, ${currencyManager.format(transferVolume, baseCurrency)} this month
            Last Month Expenses: ${currencyManager.format(lastMonthExpense, baseCurrency)}
            This Month Spending by Category: $topCategories
            Active Budgets: $budgetSummary
            Savings Goals: $goalSummary
            Recent Transactions (up to 12):
            $recentTxLines
        """.trimIndent()
    }

    suspend fun streamAnswer(
        question: String,
        financialContext: String,
        history: List<AiChatMessage>,
        onChunk: (String) -> Unit
    ): String {
        val chatHistory = mutableListOf<Content>()
        history.takeLast(6).forEach { msg ->
            if (!msg.isOfflineRuleBased && msg.text.isNotBlank()) {
                chatHistory.add(content(if (msg.isUser) "user" else "model") { text(msg.text) })
            }
        }
        val promptWithContext = """
            $financialContext

            User Question: $question
        """.trimIndent()

        return runWithFallback { model ->
            val chat = model.startChat(history = chatHistory)
            val buffer = StringBuilder()
            chat.sendMessageStream(promptWithContext).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onChunk(buffer.toString())
                }
            }
            buffer.toString()
        }
    }

    /**
     * Offline rule-based local financial insights computed strictly from SQLite records.
     */
    fun generateOfflineInsights(
        question: String,
        baseCurrency: String,
        transactions: List<TransactionEntity>,
        budgets: List<BudgetEntity>,
        goals: List<SavingsGoalEntity>,
        accounts: List<FinancialAccountEntity> = emptyList(),
        transfers: List<TransferEntity> = emptyList(),
        subscriptions: List<SubscriptionEntity> = emptyList(),
        debts: List<DebtEntity> = emptyList(),
        netWorthItems: List<NetWorthItemEntity> = emptyList()
    ): String {
        val q = question.lowercase()
        val monthStart = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val lastMonthStart = Calendar.getInstance().apply {
            add(Calendar.MONTH, -1)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val regularTxs = transactions.filter { !it.deleted && it.transferId.isNullOrBlank() }

        val monthIncome = regularTxs
            .filter { TransactionType.fromRaw(it.type) == TransactionType.INCOME && it.transactionDateMillis >= monthStart }
            .sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) }
        val monthExpense = regularTxs
            .filter { TransactionType.fromRaw(it.type) == TransactionType.EXPENSE && it.transactionDateMillis >= monthStart }
            .sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) }
        val lastMonthExpense = regularTxs
            .filter {
                TransactionType.fromRaw(it.type) == TransactionType.EXPENSE &&
                    it.transactionDateMillis in lastMonthStart until monthStart
            }
            .sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) }

        val byCategory = regularTxs
            .filter { TransactionType.fromRaw(it.type) == TransactionType.EXPENSE && it.transactionDateMillis >= monthStart }
            .groupBy { it.categoryName }
            .mapValues { (_, list) -> list.sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) } }
            .entries.sortedByDescending { it.value }

        val topCategoryText = byCategory.firstOrNull()?.let {
            "${it.key} (${currencyManager.format(it.value, baseCurrency)})"
        } ?: "None recorded this month"

        val accountSummaries = LedgerCalculator.computeAllAccountSummaries(
            accounts = accounts.filter { !it.archived },
            transactions = regularTxs,
            transfers = transfers,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )

        val header = "Offline Insights (from local SQLite records):\n\n"
        return when {
            "account" in q || "balance" in q || "wallet" in q || "bank" in q || "wealth" in q -> {
                if (accountSummaries.isEmpty()) {
                    "${header}No financial accounts created yet."
                } else {
                    val totalWealth = accountSummaries.sumOf { it.currentBalanceInBase }
                    val lines = accountSummaries.joinToString("\n") { sum ->
                        "• ${sum.account.name} (${AccountType.fromRaw(sum.account.type).label}): " +
                            "${currencyManager.format(sum.currentBalance, sum.account.currency)} " +
                            "(≈ ${currencyManager.format(sum.currentBalanceInBase, baseCurrency)})"
                    }
                    "${header}Total Wealth across ${accountSummaries.size} account(s): ${currencyManager.format(totalWealth, baseCurrency)}\n\n$lines"
                }
            }

            "category" in q || "highest" in q -> {
                val breakdown = byCategory.take(5).joinToString("\n") {
                    "• ${it.key}: ${currencyManager.format(it.value, baseCurrency)}"
                }.ifBlank { "No expenses recorded this month." }
                "${header}Highest expense category this month: $topCategoryText.\n\nTop Categories:\n$breakdown"
            }

            "compare" in q || "last month" in q -> {
                val diff = monthExpense - lastMonthExpense
                val direction = if (diff >= 0) "more" else "less"
                "${header}Actual spending comparison:\n" +
                    "• This month: ${currencyManager.format(monthExpense, baseCurrency)}\n" +
                    "• Last month: ${currencyManager.format(lastMonthExpense, baseCurrency)}\n" +
                    "• Difference: ${currencyManager.format(kotlin.math.abs(diff), baseCurrency)} $direction than last month."
            }

            "save" in q || "saving" in q -> {
                val net = monthIncome - monthExpense
                val goalText = if (goals.isEmpty()) "No savings goals added yet." else {
                    goals.joinToString("\n") { g ->
                        "• ${g.name}: ${currencyManager.format(g.currentAmount, g.currency)} / ${currencyManager.format(g.targetAmount, g.currency)}"
                    }
                }
                "${header}This month's net savings (Income − Expenses): ${currencyManager.format(net, baseCurrency)}.\n\nSavings Goals:\n$goalText"
            }

            "budget" in q || "reduce" in q -> {
                val suggestedTotal = if (monthIncome > 0) monthIncome * 0.7 else monthExpense * 0.9
                val top3 = byCategory.take(3).joinToString("\n") {
                    "• Cap ${it.key} near ${currencyManager.format(it.value * 0.85, baseCurrency)} (currently ${currencyManager.format(it.value, baseCurrency)})"
                }.ifBlank { "• Add expenses first so PrasaTek SpendFlow can suggest category targets." }
                "${header}Estimated monthly budget guide (reconnect for full Gemini AI coaching):\n" +
                    "• Active budgets: ${budgets.size}\n" +
                    "• Suggested expense ceiling estimate: ${currencyManager.format(suggestedTotal, baseCurrency)}\n$top3"
            }

            "subscription" in q || "recurring" in q || "bill" in q -> {
                val activeSubs = subscriptions.filter { !it.deleted && it.status == "active" }
                val monthlySub = LedgerCalculator.computeSubscriptionMonthlySpendInBase(subscriptions, baseCurrency, currencyManager)
                val listText = activeSubs.take(6).joinToString("\n") { s ->
                    "• ${s.name}: ${currencyManager.format(s.amount, s.currency)} (${s.billingFrequency})"
                }.ifBlank { "No active subscriptions recorded." }
                "${header}Active Subscriptions (${activeSubs.size}): ~${currencyManager.format(monthlySub, baseCurrency)}/month\n\n$listText"
            }

            "debt" in q || "loan" in q || "owe" in q || "lent" in q || "borrow" in q -> {
                val overview = LedgerCalculator.computeDebtOverview(debts, baseCurrency, currencyManager)
                "${header}Debt & Lending Overview:\n" +
                    "• Money Owed to You: ${currencyManager.format(overview.totalOwedToUserInBase, baseCurrency)}\n" +
                    "• Money You Owe: ${currencyManager.format(overview.totalUserOwesInBase, baseCurrency)}\n" +
                    "• Active Entries: ${overview.activeCount} (${overview.overdueCount} overdue)"
            }

            "net worth" in q || "asset" in q || "liability" in q -> {
                val nw = LedgerCalculator.computeNetWorthSummary(
                    accounts = accounts.filter { !it.archived },
                    transactions = regularTxs,
                    transfers = transfers,
                    debts = debts,
                    netWorthItems = netWorthItems,
                    baseCurrency = baseCurrency,
                    currencyManager = currencyManager
                )
                "${header}Net Worth Snapshot:\n" +
                    "• Net Worth: ${currencyManager.format(nw.netWorthInBase, baseCurrency)}\n" +
                    "• Total Assets: ${currencyManager.format(nw.totalAssetsInBase, baseCurrency)}\n" +
                    "• Total Liabilities: ${currencyManager.format(nw.totalLiabilitiesInBase, baseCurrency)}"
            }

            else -> {
                val totalWealth = accountSummaries.sumOf { it.currentBalanceInBase }
                val monthlySub = LedgerCalculator.computeSubscriptionMonthlySpendInBase(subscriptions, baseCurrency, currencyManager)
                "${header}This Month Actuals:\n" +
                    "• Total Wealth (${accountSummaries.size} accounts): ${currencyManager.format(totalWealth, baseCurrency)}\n" +
                    "• Income: ${currencyManager.format(monthIncome, baseCurrency)}\n" +
                    "• Expenses: ${currencyManager.format(monthExpense, baseCurrency)}\n" +
                    "• Active Subscriptions Burn: ${currencyManager.format(monthlySub, baseCurrency)}/mo\n" +
                    "• Net Savings: ${currencyManager.format(monthIncome - monthExpense, baseCurrency)}\n" +
                    "• Top Category: $topCategoryText\n\n" +
                    "Connect to the internet for full Gemini AI analysis."
            }
        }
    }
}

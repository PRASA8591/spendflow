package com.example.data.model

import androidx.compose.runtime.Immutable
import com.example.data.currency.CurrencyFormatter
import com.example.data.local.TransactionEntity
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

@Immutable
data class ReconciliationResult(
    val accountId: String,
    val currency: String,
    val ledgerBalance: Double,
    val statementBalance: Double,
    val difference: Double, // statementBalance - ledgerBalance
    val isBalanced: Boolean
) {
    val adjustmentType: TransactionType
        get() = if (difference >= 0.0) TransactionType.INCOME else TransactionType.EXPENSE

    val adjustmentAmount: Double
        get() = abs(CurrencyFormatter.roundForCurrency(difference, currency))
}

@Immutable
data class RecurringCandidate(
    val key: String,
    val label: String,
    val type: TransactionType,
    val estimatedAmount: Double,
    val currency: String,
    val categoryId: String,
    val categoryName: String,
    val accountId: String,
    val paymentMethod: String,
    val detectedIntervalDays: Int,
    val suggestedFrequency: RecurrenceFrequency,
    val occurrences: Int,
    val lastDateMillis: Long,
    val nextSuggestedDueMillis: Long
)

@Immutable
data class SpendingPatternInsight(
    val id: String,
    val title: String,
    val detail: String,
    val categoryName: String,
    val currentMonthAmount: Double,
    val previousMonthAmount: Double,
    val changePercent: Int,
    val isIncrease: Boolean
)

/**
 * Pure deterministic local financial intelligence helpers (zero network / zero AI calls).
 * Never mutates data and never makes unsupported financial predictions.
 */
object FinancialIntelligenceEngine {

    fun calculateReconciliation(
        accountId: String,
        currency: String,
        ledgerBalance: Double,
        statementBalance: Double
    ): ReconciliationResult {
        val diff = CurrencyFormatter.roundForCurrency(statementBalance - ledgerBalance, currency)
        return ReconciliationResult(
            accountId = accountId,
            currency = currency,
            ledgerBalance = CurrencyFormatter.roundForCurrency(ledgerBalance, currency),
            statementBalance = CurrencyFormatter.roundForCurrency(statementBalance, currency),
            difference = diff,
            isBalanced = abs(diff) < 0.01
        )
    }

    /**
     * Scans local transactions to detect repeated merchant/note + similar amount patterns
     * occurring at consistent intervals (weekly ~7d, monthly ~26-35d, yearly ~350-380d).
     */
    fun detectRecurringCandidates(
        transactions: List<TransactionEntity>,
        existingRecurringNotes: Set<String> = emptySet()
    ): List<RecurringCandidate> {
        val normalizedExisting = existingRecurringNotes
            .map { normalizeLabel(it) }
            .filter { it.length >= 3 }
            .toSet()

        val groups = HashMap<String, MutableList<TransactionEntity>>()
        for (tx in transactions) {
            if (tx.deleted || !tx.transferId.isNullOrBlank()) continue
            val rawLabel = tx.note?.substringBefore("•")?.trim()?.takeIf { it.length >= 3 }
                ?: tx.categoryName.takeIf { it.isNotBlank() }
                ?: continue
            val norm = normalizeLabel(rawLabel)
            if (norm.length < 3) continue
            if (normalizedExisting.contains(norm)) continue
            val key = "${tx.type}|${tx.currency.uppercase(Locale.US)}|$norm"
            groups.getOrPut(key) { mutableListOf() }.add(tx)
        }

        val candidates = mutableListOf<RecurringCandidate>()
        for ((key, items) in groups) {
            if (items.size < 2) continue
            val sorted = items.sortedBy { it.transactionDateMillis }
            val latest = sorted.last()
            val amounts = sorted.map { it.amount }
            val avgAmount = amounts.average()
            if (avgAmount <= 0.0) continue
            // Amounts should be reasonably consistent (within 15% of mean)
            if (amounts.any { abs(it - avgAmount) / avgAmount > 0.15 }) continue

            val intervalsDays = mutableListOf<Long>()
            for (i in 1 until sorted.size) {
                val days = (sorted[i].transactionDateMillis - sorted[i - 1].transactionDateMillis) / 86_400_000L
                if (days >= 4L) intervalsDays.add(days)
            }
            if (intervalsDays.isEmpty()) continue
            val avgInterval = intervalsDays.average().toInt()
            val freq = when (avgInterval) {
                in 5..9 -> RecurrenceFrequency.WEEKLY
                in 25..35 -> RecurrenceFrequency.MONTHLY
                in 350..380 -> RecurrenceFrequency.YEARLY
                else -> continue
            }
            val displayLabel = latest.note?.substringBefore("•")?.trim()?.takeIf { it.length >= 3 }
                ?: latest.categoryName
            val nextDue = latest.transactionDateMillis + avgInterval.toLong() * 86_400_000L

            candidates.add(
                RecurringCandidate(
                    key = key,
                    label = displayLabel.take(48),
                    type = TransactionType.fromRaw(latest.type),
                    estimatedAmount = CurrencyFormatter.roundForCurrency(avgAmount, latest.currency),
                    currency = latest.currency,
                    categoryId = latest.categoryId,
                    categoryName = latest.categoryName,
                    accountId = latest.accountId,
                    paymentMethod = latest.paymentMethod,
                    detectedIntervalDays = avgInterval,
                    suggestedFrequency = freq,
                    occurrences = sorted.size,
                    lastDateMillis = latest.transactionDateMillis,
                    nextSuggestedDueMillis = nextDue
                )
            )
        }
        return candidates
            .sortedWith(compareByDescending<RecurringCandidate> { it.occurrences }.thenByDescending { it.estimatedAmount })
            .take(10)
    }

    /**
     * Compares current-month vs previous-month expenses by category (excluding transfers)
     * in [baseCurrency] to surface notable spending shifts factually.
     */
    fun computeSpendingPatternInsights(
        transactions: List<TransactionEntity>,
        baseCurrency: String,
        convertToBase: (TransactionEntity) -> Double,
        nowMillis: Long = System.currentTimeMillis()
    ): List<SpendingPatternInsight> {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val thisMonthEnd = nowMillis
        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val thisMonthStart = cal.timeInMillis

        cal.add(Calendar.MONTH, -1)
        val prevMonthStart = cal.timeInMillis
        val prevMonthEnd = thisMonthStart - 1L

        val curByCat = HashMap<String, Double>()
        val prevByCat = HashMap<String, Double>()
        val catNames = HashMap<String, String>()

        for (tx in transactions) {
            if (tx.deleted || !tx.transferId.isNullOrBlank()) continue
            if (TransactionType.fromRaw(tx.type) != TransactionType.EXPENSE) continue
            val valBase = convertToBase(tx)
            catNames.putIfAbsent(tx.categoryId, tx.categoryName.ifBlank { "Other" })
            when (tx.transactionDateMillis) {
                in thisMonthStart..thisMonthEnd -> {
                    curByCat[tx.categoryId] = (curByCat[tx.categoryId] ?: 0.0) + valBase
                }
                in prevMonthStart..prevMonthEnd -> {
                    prevByCat[tx.categoryId] = (prevByCat[tx.categoryId] ?: 0.0) + valBase
                }
            }
        }

        val allCats = (curByCat.keys + prevByCat.keys).toSet()
        val insights = mutableListOf<SpendingPatternInsight>()
        for (catId in allCats) {
            val cur = curByCat[catId] ?: 0.0
            val prev = prevByCat[catId] ?: 0.0
            if (prev <= 0.0 || cur <= 0.0) continue
            val pct = (((cur - prev) / prev) * 100.0).toInt()
            if (abs(pct) < 20) continue
            val name = catNames[catId] ?: "Other"
            val increase = pct > 0
            val verb = if (increase) "up" else "down"
            insights.add(
                SpendingPatternInsight(
                    id = "insight_$catId",
                    title = "$name spending is $verb ${abs(pct)}%",
                    detail = "${CurrencyFormatter.format(cur, baseCurrency)} this month vs ${CurrencyFormatter.format(prev, baseCurrency)} last month.",
                    categoryName = name,
                    currentMonthAmount = cur,
                    previousMonthAmount = prev,
                    changePercent = pct,
                    isIncrease = increase
                )
            )
        }
        return insights
            .sortedByDescending { abs(it.changePercent) }
            .take(5)
    }

    private fun normalizeLabel(raw: String): String =
        raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(28)
}

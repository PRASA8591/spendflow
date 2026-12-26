package com.example.data.currency

import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.SupportedCurrency
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

/**
 * Single source of truth for formatting monetary values across PrasaTek SpendFlow.
 *
 * Ensures consistent symbols (e.g., "Rs. 25,000.00" and "Rs. 1,250.50" for LKR),
 * proper grouping, exact ISO decimal precision, and zero rounding drift via BigDecimal.
 */
object CurrencyFormatter {

    private val decimalFormatCache = object : ThreadLocal<MutableMap<String, DecimalFormat>>() {
        override fun initialValue(): MutableMap<String, DecimalFormat> = HashMap(16)
    }

    fun normalizeCode(currencyCode: String?): String =
        SupportedCurrency.fromCode(currencyCode ?: DEFAULT_BASE_CURRENCY).code

    fun symbolFor(currencyCode: String?): String =
        SupportedCurrency.fromCode(currencyCode ?: DEFAULT_BASE_CURRENCY).symbol

    fun decimalsFor(currencyCode: String?): Int =
        SupportedCurrency.fromCode(currencyCode ?: DEFAULT_BASE_CURRENCY).decimals

    fun round(value: Double, decimals: Int = 2): Double {
        if (value.isNaN() || value.isInfinite()) return 0.0
        return BigDecimal.valueOf(value)
            .setScale(decimals.coerceIn(0, 6), RoundingMode.HALF_UP)
            .toDouble()
    }

    fun roundForCurrency(value: Double, currencyCode: String?): Double =
        round(value, decimalsFor(currencyCode))

    /**
     * Exact decimal accumulation helper to avoid IEEE-754 floating-point drift when summing ledgers.
     */
    fun sumExact(values: Iterable<Double>, currencyCode: String = DEFAULT_BASE_CURRENCY): Double {
        var acc = BigDecimal.ZERO
        for (v in values) {
            if (!v.isNaN() && !v.isInfinite()) {
                acc = acc.add(BigDecimal.valueOf(v))
            }
        }
        return acc.setScale(decimalsFor(currencyCode), RoundingMode.HALF_UP).toDouble()
    }

    fun format(
        amount: Double,
        currencyCode: String? = DEFAULT_BASE_CURRENCY,
        locale: Locale = Locale.US,
        includeCodeSuffix: Boolean = false
    ): String {
        val cur = SupportedCurrency.fromCode(currencyCode ?: DEFAULT_BASE_CURRENCY)
        val safeAmount = if (amount.isNaN() || amount.isInfinite()) 0.0 else amount
        val rounded = round(safeAmount, cur.decimals)
        val isNegative = rounded < 0.0
        val absRounded = abs(rounded)

        val numberStr = formatPlainNumber(absRounded, cur.decimals, locale)
        val separator = if (needsSpaceAfterSymbol(cur)) " " else ""
        val sign = if (isNegative) "-" else ""
        val base = "$sign${cur.symbol}$separator$numberStr"
        return if (includeCodeSuffix) "$base ${cur.code}" else base
    }

    fun formatSigned(
        amount: Double,
        currencyCode: String? = DEFAULT_BASE_CURRENCY,
        locale: Locale = Locale.US
    ): String {
        val safe = if (amount.isNaN() || amount.isInfinite()) 0.0 else amount
        val prefix = if (safe > 0.0) "+" else ""
        return "$prefix${format(safe, currencyCode, locale)}"
    }

    fun formatCompact(
        amount: Double,
        currencyCode: String? = DEFAULT_BASE_CURRENCY,
        locale: Locale = Locale.US
    ): String {
        val cur = SupportedCurrency.fromCode(currencyCode ?: DEFAULT_BASE_CURRENCY)
        val safe = if (amount.isNaN() || amount.isInfinite()) 0.0 else amount
        val absVal = abs(safe)
        val sign = if (safe < 0.0) "-" else ""
        val separator = if (needsSpaceAfterSymbol(cur)) " " else ""
        return when {
            absVal >= 1_000_000_000 -> "$sign${cur.symbol}$separator${String.format(locale, "%.1fB", absVal / 1_000_000_000.0)}"
            absVal >= 1_000_000 -> "$sign${cur.symbol}$separator${String.format(locale, "%.1fM", absVal / 1_000_000.0)}"
            absVal >= 1_000 -> "$sign${cur.symbol}$separator${String.format(locale, "%.1fK", absVal / 1_000.0)}"
            else -> format(safe, cur.code, locale)
        }
    }

    fun formatRate(rate: Double, decimals: Int = 4, locale: Locale = Locale.US): String {
        if (rate.isNaN() || rate.isInfinite() || rate <= 0.0) return "—"
        val pattern = buildString {
            append("0")
            if (decimals > 0) {
                append('.')
                repeat(decimals.coerceIn(1, 6)) { append('0') }
            }
        }
        val key = "rate_${decimals}_${locale.toLanguageTag()}"
        val cache = decimalFormatCache.get()!!
        val fmt = cache.getOrPut(key) {
            DecimalFormat(pattern, DecimalFormatSymbols.getInstance(locale))
        }
        return fmt.format(rate)
    }

    private fun formatPlainNumber(absValue: Double, decimals: Int, locale: Locale): String {
        val pattern = if (decimals <= 0) {
            "#,##0"
        } else {
            buildString {
                append("#,##0.")
                repeat(decimals) { append('0') }
            }
        }
        val key = "num_${decimals}_${locale.toLanguageTag()}"
        val cache = decimalFormatCache.get()!!
        val formatter = cache.getOrPut(key) {
            DecimalFormat(pattern, DecimalFormatSymbols.getInstance(locale)).apply {
                roundingMode = RoundingMode.HALF_UP
                minimumFractionDigits = decimals
                maximumFractionDigits = decimals
            }
        }
        return formatter.format(absValue)
    }

    private fun needsSpaceAfterSymbol(cur: SupportedCurrency): Boolean {
        // Explicit readable spacing for multi-letter symbols like "Rs.", "AED", "SAR", "QAR", "CHF", "RM", "Rp"
        return cur.symbol.length > 1 || cur.symbol.endsWith(".")
    }
}

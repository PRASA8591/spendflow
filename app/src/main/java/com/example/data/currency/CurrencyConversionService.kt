package com.example.data.currency

import androidx.compose.runtime.Immutable
import com.example.data.model.SupportedCurrency
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class ConversionResult(
    val originalAmount: Double,
    val originalCurrency: String,
    val convertedAmount: Double,
    val targetCurrency: String,
    val rate: Double,
    val isEstimated: Boolean,
    val isHistorical: Boolean = false,
    val isManualOverride: Boolean = false,
    val isUnavailable: Boolean = false,
    val rateTimestampMillis: Long = 0L
) {
    val badgeLabel: String?
        get() = when {
            originalCurrency.equals(targetCurrency, ignoreCase = true) -> null
            isUnavailable -> "Rate unavailable"
            isManualOverride -> "Custom rate"
            isHistorical -> "Historical FX"
            isEstimated -> "Estimated FX"
            else -> null
        }
}

/**
 * High-performance currency conversion engine with cached pair rates per FX snapshot version.
 * Uses BigDecimal arithmetic to prevent rounding drift on financial totals.
 */
class CurrencyConversionService {

    private data class CacheKey(
        val snapshotVersion: Long,
        val fromCurrency: String,
        val toCurrency: String
    )

    private val rateCache = ConcurrentHashMap<CacheKey, ExchangeRateQuote>()

    @Volatile
    private var lastSnapshotVersion: Long = -1L

    fun getQuote(
        fromCurrency: String,
        toCurrency: String,
        snapshot: ExchangeRatesSnapshot
    ): ExchangeRateQuote {
        val from = SupportedCurrency.fromCode(fromCurrency).code
        val to = SupportedCurrency.fromCode(toCurrency).code
        if (from == to) {
            return ExchangeRateQuote(
                rate = 1.0,
                updatedAtMillis = snapshot.updatedAtMillis,
                isManual = false,
                isLive = true
            )
        }
        val version = computeVersion(snapshot)
        if (version != lastSnapshotVersion) {
            rateCache.clear()
            lastSnapshotVersion = version
        }
        val key = CacheKey(version, from, to)
        rateCache[key]?.let { return it }

        val fromKnown = SupportedCurrency.isSupported(fromCurrency)
        val toKnown = SupportedCurrency.isSupported(toCurrency)
        val fromRate = snapshot.ratesPerUsd[from] ?: SupportedCurrency.fromCode(from).fallbackRatePerUsd
        val toRate = snapshot.ratesPerUsd[to] ?: SupportedCurrency.fromCode(to).fallbackRatePerUsd
        val rate = if (fromRate > 0.0 && toRate > 0.0) {
            BigDecimal.valueOf(toRate)
                .divide(BigDecimal.valueOf(fromRate), 8, RoundingMode.HALF_UP)
                .toDouble()
        } else {
            1.0
        }
        val isManual = snapshot.manualRatesPerUsd.containsKey(from) || snapshot.manualRatesPerUsd.containsKey(to)
        val quote = ExchangeRateQuote(
            rate = rate,
            updatedAtMillis = snapshot.updatedAtMillis,
            isManual = isManual,
            isLive = snapshot.isLive && fromKnown && toKnown
        )
        rateCache[key] = quote
        return quote
    }

    fun convertDetailed(
        amount: Double,
        fromCurrency: String,
        toCurrency: String,
        snapshot: ExchangeRatesSnapshot
    ): ConversionResult {
        val from = SupportedCurrency.fromCode(fromCurrency)
        val to = SupportedCurrency.fromCode(toCurrency)
        val safeAmount = if (amount.isNaN() || amount.isInfinite()) 0.0 else amount

        if (from.code == to.code) {
            return ConversionResult(
                originalAmount = safeAmount,
                originalCurrency = from.code,
                convertedAmount = CurrencyFormatter.round(safeAmount, to.decimals),
                targetCurrency = to.code,
                rate = 1.0,
                isEstimated = false,
                isHistorical = false,
                isManualOverride = false,
                isUnavailable = false,
                rateTimestampMillis = snapshot.updatedAtMillis
            )
        }

        val quote = getQuote(from.code, to.code, snapshot)
        val fromRate = snapshot.ratesPerUsd[from.code] ?: from.fallbackRatePerUsd
        val toRate = snapshot.ratesPerUsd[to.code] ?: to.fallbackRatePerUsd
        val unavailable = fromRate <= 0.0 || toRate <= 0.0 || quote.rate <= 0.0

        val converted = if (unavailable) {
            safeAmount
        } else {
            BigDecimal.valueOf(safeAmount)
                .multiply(BigDecimal.valueOf(toRate))
                .divide(BigDecimal.valueOf(fromRate), to.decimals, RoundingMode.HALF_UP)
                .toDouble()
        }

        return ConversionResult(
            originalAmount = safeAmount,
            originalCurrency = from.code,
            convertedAmount = converted,
            targetCurrency = to.code,
            rate = if (unavailable) 1.0 else quote.rate,
            isEstimated = !quote.isLive && !quote.isManual,
            isHistorical = false,
            isManualOverride = quote.isManual,
            isUnavailable = unavailable,
            rateTimestampMillis = snapshot.updatedAtMillis
        )
    }

    fun resolveHistoricalDetailed(
        originalAmount: Double,
        originalCurrency: String,
        storedExchangeRate: Double,
        storedConvertedAmount: Double,
        storedBaseCurrency: String,
        storedRateTimestampMillis: Long,
        targetBaseCurrency: String,
        snapshot: ExchangeRatesSnapshot
    ): ConversionResult {
        val fromCode = SupportedCurrency.fromCode(originalCurrency).code
        val toCur = SupportedCurrency.fromCode(targetBaseCurrency)
        val safeAmount = if (originalAmount.isNaN() || originalAmount.isInfinite()) 0.0 else originalAmount

        if (fromCode.equals(toCur.code, ignoreCase = true)) {
            return ConversionResult(
                originalAmount = safeAmount,
                originalCurrency = fromCode,
                convertedAmount = CurrencyFormatter.round(safeAmount, toCur.decimals),
                targetCurrency = toCur.code,
                rate = 1.0,
                isEstimated = false,
                isHistorical = false,
                rateTimestampMillis = storedRateTimestampMillis
            )
        }

        if (storedBaseCurrency.equals(toCur.code, ignoreCase = true)) {
            if (storedConvertedAmount > 0.0) {
                return ConversionResult(
                    originalAmount = safeAmount,
                    originalCurrency = fromCode,
                    convertedAmount = CurrencyFormatter.round(storedConvertedAmount, toCur.decimals),
                    targetCurrency = toCur.code,
                    rate = if (storedExchangeRate > 0.0) storedExchangeRate else (storedConvertedAmount / safeAmount.coerceAtLeast(0.0001)),
                    isEstimated = storedRateTimestampMillis <= 0L,
                    isHistorical = true,
                    rateTimestampMillis = storedRateTimestampMillis
                )
            }
            if (storedExchangeRate > 0.0) {
                val computed = BigDecimal.valueOf(safeAmount)
                    .multiply(BigDecimal.valueOf(storedExchangeRate))
                    .setScale(toCur.decimals, RoundingMode.HALF_UP)
                    .toDouble()
                return ConversionResult(
                    originalAmount = safeAmount,
                    originalCurrency = fromCode,
                    convertedAmount = computed,
                    targetCurrency = toCur.code,
                    rate = storedExchangeRate,
                    isEstimated = storedRateTimestampMillis <= 0L,
                    isHistorical = true,
                    rateTimestampMillis = storedRateTimestampMillis
                )
            }
        }

        return convertDetailed(safeAmount, fromCode, toCur.code, snapshot)
    }

    fun invalidateCache() {
        rateCache.clear()
        lastSnapshotVersion = -1L
    }

    private fun computeVersion(snapshot: ExchangeRatesSnapshot): Long {
        var h = snapshot.updatedAtMillis
        h = 31L * h + if (snapshot.isLive) 1L else 0L
        h = 31L * h + snapshot.manualRatesPerUsd.hashCode().toLong()
        h = 31L * h + snapshot.ratesPerUsd.size.toLong()
        return h
    }
}

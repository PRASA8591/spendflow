package com.example.data.currency

import android.util.Log
import androidx.compose.runtime.Immutable
import com.example.data.local.PreferencesStore
import com.example.data.model.SupportedCurrency
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import java.util.concurrent.TimeUnit

@Immutable
data class ExchangeRatesSnapshot(
    val ratesPerUsd: Map<String, Double>,
    val manualRatesPerUsd: Map<String, Double> = emptyMap(),
    val updatedAtMillis: Long = 0L,
    val isLive: Boolean = false
)

@Immutable
data class ExchangeRateQuote(
    val rate: Double,
    val updatedAtMillis: Long,
    val isManual: Boolean,
    val isLive: Boolean
)

class CurrencyManager(
    private val preferencesStore: PreferencesStore,
    scope: CoroutineScope
) {
    private val defaultRates: Map<String, Double> =
        SupportedCurrency.entries.associate { it.code to it.fallbackRatePerUsd }

    private val _ratesState = MutableStateFlow(
        ExchangeRatesSnapshot(
            ratesPerUsd = defaultRates,
            manualRatesPerUsd = emptyMap(),
            updatedAtMillis = 0L,
            isLive = false
        )
    )
    val ratesState: StateFlow<ExchangeRatesSnapshot> = _ratesState.asStateFlow()

    init {
        scope.launch {
            val (cachedJson, updatedAt) = preferencesStore.cachedRates.first()
            val manualJson = preferencesStore.manualRatesJson.first()
            val parsedCached = if (!cachedJson.isNullOrBlank()) parseRatesJson(cachedJson) else emptyMap()
            val parsedManual = if (!manualJson.isNullOrBlank()) parseRatesJson(manualJson) else emptyMap()
            if (parsedCached.isNotEmpty() || parsedManual.isNotEmpty()) {
                _ratesState.value = ExchangeRatesSnapshot(
                    ratesPerUsd = defaultRates + parsedCached + parsedManual,
                    manualRatesPerUsd = parsedManual,
                    updatedAtMillis = updatedAt,
                    isLive = parsedCached.isNotEmpty()
                )
            }
        }
    }

    suspend fun refreshRates(): Boolean = withContext(Dispatchers.IO) {
        val fetched = mutableMapOf("USD" to 1.0)
        // Primary: Frankfurter (ECB) + Secondary: open.er-api.com (covers LKR, AED, PKR, BDT, SAR, QAR, etc.)
        fetchRatesFromEndpoint("https://open.er-api.com/v6/latest/USD", "rates", fetched)
        fetchRatesFromEndpoint("https://api.frankfurter.app/latest?from=USD", "rates", fetched)

        if (fetched.size <= 1) {
            Log.w("CurrencyManager", "FX refresh unavailable; preserving cached/reference rates")
            return@withContext false
        }
        val now = System.currentTimeMillis()
        val currentManual = _ratesState.value.manualRatesPerUsd
        val baseMerged = defaultRates + fetched
        val effective = baseMerged + currentManual
        preferencesStore.saveRates(JSONObject(baseMerged).toString(), now)
        _ratesState.value = ExchangeRatesSnapshot(
            ratesPerUsd = effective,
            manualRatesPerUsd = currentManual,
            updatedAtMillis = now,
            isLive = true
        )
        true
    }

    private fun fetchRatesFromEndpoint(url: String, jsonKey: String, out: MutableMap<String, Double>) {
        try {
            val request = Request.Builder().url(url).build()
            sharedClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return
                val body = response.body?.string() ?: return
                val json = JSONObject(body)
                val ratesObj = json.optJSONObject(jsonKey) ?: return
                SupportedCurrency.entries.forEach { currency ->
                    if (currency != SupportedCurrency.USD && ratesObj.has(currency.code)) {
                        val value = ratesObj.optDouble(currency.code, -1.0)
                        if (value > 0.0 && !value.isNaN() && !value.isInfinite()) {
                            out[currency.code] = value
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("CurrencyManager", "FX fetch failed for $url: ${e.message}")
        }
    }

    /**
     * Allows user to manually set an exchange rate between any pair (1 [fromCurrency] = [directRate] [toCurrency]).
     * Stores an overridden USD-anchored rate so cross-conversions stay globally consistent offline.
     */
    suspend fun setManualPairRate(fromCurrency: String, toCurrency: String, directRate: Double): Boolean {
        if (directRate <= 0.0 || directRate.isNaN() || directRate.isInfinite()) return false
        val from = SupportedCurrency.fromCode(fromCurrency).code
        val to = SupportedCurrency.fromCode(toCurrency).code
        if (from == to) return false

        val currentRates = _ratesState.value.ratesPerUsd
        val nextManual = _ratesState.value.manualRatesPerUsd.toMutableMap()

        when {
            from == "USD" -> {
                nextManual[to] = directRate
            }
            to == "USD" -> {
                nextManual[from] = 1.0 / directRate
            }
            else -> {
                val fromRatePerUsd = currentRates[from] ?: SupportedCurrency.fromCode(from).fallbackRatePerUsd
                nextManual[to] = fromRatePerUsd * directRate
            }
        }

        val (cachedJson, updatedAt) = preferencesStore.cachedRates.first()
        val baseCached = if (!cachedJson.isNullOrBlank()) parseRatesJson(cachedJson) else emptyMap()
        val effective = defaultRates + baseCached + nextManual
        preferencesStore.saveManualRates(JSONObject(nextManual).toString())
        _ratesState.value = _ratesState.value.copy(
            ratesPerUsd = effective,
            manualRatesPerUsd = nextManual,
            updatedAtMillis = maxOf(updatedAt, System.currentTimeMillis())
        )
        return true
    }

    suspend fun clearManualRate(currencyCode: String) {
        val code = SupportedCurrency.fromCode(currencyCode).code
        val nextManual = _ratesState.value.manualRatesPerUsd.toMutableMap()
        if (!nextManual.containsKey(code)) return
        nextManual.remove(code)
        val (cachedJson, _) = preferencesStore.cachedRates.first()
        val baseCached = if (!cachedJson.isNullOrBlank()) parseRatesJson(cachedJson) else emptyMap()
        preferencesStore.saveManualRates(JSONObject(nextManual).toString())
        _ratesState.value = _ratesState.value.copy(
            ratesPerUsd = defaultRates + baseCached + nextManual,
            manualRatesPerUsd = nextManual
        )
    }

    fun getExchangeRate(fromCurrency: String, toCurrency: String): ExchangeRateQuote {
        val from = SupportedCurrency.fromCode(fromCurrency).code
        val to = SupportedCurrency.fromCode(toCurrency).code
        val snap = _ratesState.value
        if (from == to) {
            return ExchangeRateQuote(
                rate = 1.0,
                updatedAtMillis = snap.updatedAtMillis,
                isManual = false,
                isLive = snap.isLive
            )
        }
        val fromRate = snap.ratesPerUsd[from] ?: SupportedCurrency.fromCode(from).fallbackRatePerUsd
        val toRate = snap.ratesPerUsd[to] ?: SupportedCurrency.fromCode(to).fallbackRatePerUsd
        val rate = if (fromRate > 0.0) toRate / fromRate else 1.0
        val isManual = snap.manualRatesPerUsd.containsKey(from) || snap.manualRatesPerUsd.containsKey(to)
        return ExchangeRateQuote(
            rate = rate,
            updatedAtMillis = snap.updatedAtMillis,
            isManual = isManual,
            isLive = snap.isLive
        )
    }

    fun convert(amount: Double, fromCurrency: String, toCurrency: String): Double {
        if (fromCurrency.equals(toCurrency, ignoreCase = true)) return amount
        val rates = _ratesState.value.ratesPerUsd
        val fromCur = SupportedCurrency.fromCode(fromCurrency)
        val toCur = SupportedCurrency.fromCode(toCurrency)
        val fromRate = rates[fromCur.code] ?: fromCur.fallbackRatePerUsd
        val toRate = rates[toCur.code] ?: toCur.fallbackRatePerUsd
        if (fromRate <= 0.0) return amount
        val raw = (amount / fromRate) * toRate
        return roundCurrency(raw, toCur.decimals)
    }

    /**
     * Resolves an amount for historical reporting without silently recalculating historical records
     * that were captured under the same [targetBaseCurrency].
     */
    fun resolveHistoricalAmount(
        originalAmount: Double,
        originalCurrency: String,
        storedExchangeRate: Double,
        storedConvertedAmount: Double,
        storedBaseCurrency: String,
        targetBaseCurrency: String
    ): Double {
        if (originalCurrency.equals(targetBaseCurrency, ignoreCase = true)) {
            return originalAmount
        }
        if (storedBaseCurrency.equals(targetBaseCurrency, ignoreCase = true)) {
            if (storedConvertedAmount > 0.0) return storedConvertedAmount
            if (storedExchangeRate > 0.0) {
                return roundCurrency(
                    originalAmount * storedExchangeRate,
                    SupportedCurrency.fromCode(targetBaseCurrency).decimals
                )
            }
        }
        return convert(originalAmount, originalCurrency, targetBaseCurrency)
    }

    fun format(amount: Double, currencyCode: String, locale: Locale = Locale.getDefault()): String {
        val cur = SupportedCurrency.fromCode(currencyCode)
        return try {
            val cacheKey = "${cur.code}_${locale.toLanguageTag()}"
            val map = formatterCache.get()!!
            val formatter = map.getOrPut(cacheKey) {
                NumberFormat.getCurrencyInstance(locale).apply {
                    currency = Currency.getInstance(cur.code)
                    maximumFractionDigits = cur.decimals
                    minimumFractionDigits = cur.decimals
                }
            }
            formatter.format(amount)
        } catch (_: Exception) {
            val pattern = "%.${cur.decimals}f"
            "${cur.symbol} ${pattern.format(locale, amount)}"
        }
    }

    fun formatCompact(amount: Double, currencyCode: String): String {
        val symbol = SupportedCurrency.fromCode(currencyCode).symbol
        val absVal = kotlin.math.abs(amount)
        val sign = if (amount < 0) "-" else ""
        return when {
            absVal >= 1_000_000 -> "$sign$symbol${"%.1fM".format(absVal / 1_000_000.0)}"
            absVal >= 1_000 -> "$sign$symbol${"%.1fK".format(absVal / 1_000.0)}"
            else -> format(amount, currencyCode)
        }
    }

    private fun parseRatesJson(raw: String): Map<String, Double> {
        return try {
            val obj = JSONObject(raw)
            val result = mutableMapOf<String, Double>()
            obj.keys().forEach { key ->
                val v = obj.optDouble(key, -1.0)
                if (v > 0.0) result[key] = v
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    companion object {
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()
        }

        private val formatterCache = object : ThreadLocal<MutableMap<String, NumberFormat>>() {
            override fun initialValue(): MutableMap<String, NumberFormat> = HashMap(16)
        }

        fun roundCurrency(value: Double, decimals: Int = 2): Double {
            if (value.isNaN() || value.isInfinite()) return 0.0
            return BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP).toDouble()
        }
    }
}

package com.example.data.ocr

import android.content.Context
import android.net.Uri
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.SupportedCurrency
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ParsedReceiptData(
    val rawText: String,
    val amount: Double? = null,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val merchant: String? = null,
    val dateMillis: Long? = null,
    val suggestedCategoryId: String = "exp_other",
    val suggestedCategoryName: String = "Other",
    val confidenceHint: String = "Review extracted fields before saving"
)

/**
 * Pure Kotlin receipt text parser supporting itemized/grand totals, currencies,
 * common date formats, and merchant/category inference.
 */
object ReceiptTextParser {
    private val PRIORITY_TOTAL_REGEX = Regex(
        """(?i)(?:grand\s+total|total\s+due|total\s+amount|amount\s+paid|balance\s+due|net\s+total|total)\s*[:\-]?\s*(USD|EUR|GBP|LKR|INR|AUD|CAD|SGD|AED|JPY|US\$|Rs\.?|SLR|\$|€|£|₹|¥)?\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{2})|[0-9]+\.[0-9]{2})"""
    )

    private val GENERIC_AMOUNT_REGEX = Regex(
        """(?i)(USD|EUR|GBP|LKR|INR|AUD|CAD|SGD|AED|JPY|US\$|Rs\.?|SLR|\$|€|£|₹|¥)?\s*([0-9]{1,3}(?:,[0-9]{3})*\.[0-9]{2}|[0-9]+\.[0-9]{2})\b"""
    )

    private val DATE_FORMATS = listOf(
        SimpleDateFormat("yyyy-MM-dd", Locale.US),
        SimpleDateFormat("dd/MM/yyyy", Locale.US),
        SimpleDateFormat("MM/dd/yyyy", Locale.US),
        SimpleDateFormat("dd-MM-yyyy", Locale.US),
        SimpleDateFormat("dd MMM yyyy", Locale.US),
        SimpleDateFormat("MMM dd, yyyy", Locale.US),
        SimpleDateFormat("dd MMM yy", Locale.US)
    ).onEach { it.isLenient = false }

    private val DATE_REGEX = Regex(
        """(?i)(\b\d{4}[-/]\d{2}[-/]\d{2}\b|\b\d{1,2}[-/]\d{1,2}[-/]\d{2,4}\b|\b\d{1,2}\s+[A-Za-z]{3}\s+\d{2,4}\b|\b[A-Za-z]{3}\s+\d{1,2},?\s+\d{4}\b)"""
    )

    fun parse(rawText: String, fallbackCurrency: String = DEFAULT_BASE_CURRENCY): ParsedReceiptData {
        val cleaned = rawText.trim()
        if (cleaned.isBlank()) {
            return ParsedReceiptData(rawText = "", currency = SupportedCurrency.fromCode(fallbackCurrency).code)
        }
        val lines = cleaned.lines().map { it.trim() }.filter { it.isNotBlank() }
        val lower = cleaned.lowercase(Locale.US)

        val merchant = extractMerchant(lines)
        var detectedAmount: Double? = null
        var detectedCurrency = SupportedCurrency.fromCode(fallbackCurrency).code

        // Prefer lines explicitly mentioning total / amount paid (taking the last match in case subtotal precedes grand total)
        val totalMatches = lines.flatMap { line ->
            PRIORITY_TOTAL_REGEX.findAll(line).toList()
        }
        if (totalMatches.isNotEmpty()) {
            val best = totalMatches.last()
            val curToken = best.groupValues[1]
            val amt = best.groupValues[2].replace(",", "").toDoubleOrNull()
            if (amt != null && amt > 0.0) {
                detectedAmount = amt
                if (curToken.isNotBlank()) {
                    detectedCurrency = mapCurrencyToken(curToken, lower, fallbackCurrency)
                }
            }
        }

        if (detectedAmount == null) {
            val candidates = GENERIC_AMOUNT_REGEX.findAll(cleaned).mapNotNull { m ->
                val amt = m.groupValues[2].replace(",", "").toDoubleOrNull()
                if (amt != null && amt in 0.01..10_000_000.0) {
                    amt to m.groupValues[1]
                } else null
            }.toList()
            val maxCandidate = candidates.maxByOrNull { it.first }
            if (maxCandidate != null) {
                detectedAmount = maxCandidate.first
                if (maxCandidate.second.isNotBlank()) {
                    detectedCurrency = mapCurrencyToken(maxCandidate.second, lower, fallbackCurrency)
                }
            }
        }

        val parsedDateMillis = extractDateMillis(cleaned)
        val (catId, catName) = inferCategory(merchant.orEmpty(), lower)

        return ParsedReceiptData(
            rawText = cleaned,
            amount = detectedAmount,
            currency = detectedCurrency,
            merchant = merchant,
            dateMillis = parsedDateMillis,
            suggestedCategoryId = catId,
            suggestedCategoryName = catName,
            confidenceHint = if (detectedAmount != null) {
                "Extracted total & details — verify before saving"
            } else {
                "Receipt text read; please confirm the total amount"
            }
        )
    }

    private fun extractMerchant(lines: List<String>): String? {
        val ignoredPrefixes = listOf("receipt", "tax invoice", "invoice", "welcome", "thank you", "tel:", "phone:", "date:")
        return lines.firstOrNull { line ->
            val l = line.lowercase(Locale.US)
            line.length in 3..45 &&
                line.any { it.isLetter() } &&
                !ignoredPrefixes.any { l.startsWith(it) } &&
                !l.contains("vat reg") &&
                !line.matches(Regex("^[0-9\\s\\-/,:]+$"))
        }?.take(45)
    }

    private fun extractDateMillis(text: String): Long? {
        val matches = DATE_REGEX.findAll(text).map { it.value.trim() }.toList()
        for (raw in matches) {
            val normalized = raw.replace('/', '-')
            for (fmt in DATE_FORMATS) {
                val parsed = runCatching { fmt.parse(raw) ?: fmt.parse(normalized) }.getOrNull()
                if (parsed != null && parsed.time > 946684800000L) {
                    return parsed.time
                }
            }
        }
        return null
    }

    private fun mapCurrencyToken(token: String, fullLower: String, fallbackCurrency: String): String {
        val clean = token.trim().uppercase(Locale.US)
        if (SupportedCurrency.isSupported(clean)) return clean
        return when {
            clean == "$" || clean == "US$" -> "USD"
            clean == "€" -> "EUR"
            clean == "£" -> "GBP"
            clean == "₹" -> "INR"
            clean == "¥" -> "JPY"
            clean == "SLR" -> "LKR"
            clean == "RS" || clean == "RS." -> when {
                fullLower.contains("lkr") || fullLower.contains("colombo") || fullLower.contains("keells") ||
                    fullLower.contains("cargills") || fullLower.contains("arpico") -> "LKR"
                fallbackCurrency.equals("INR", true) || fallbackCurrency.equals("PKR", true) ->
                    fallbackCurrency.uppercase(Locale.US)
                else -> "LKR"
            }
            else -> SupportedCurrency.fromCode(fallbackCurrency).code
        }
    }

    private fun inferCategory(merchant: String, lower: String): Pair<String, String> {
        val text = "${merchant.lowercase(Locale.US)} $lower"
        return when {
            listOf("starbucks", "coffee", "cafe", "restaurant", "pizza", "burger", "kfc", "mcdonald", "keells", "cargills", "supermarket", "bakery", "dining", "food", "grocery")
                .any { text.contains(it) } -> "exp_food" to "Food"
            listOf("fuel", "petrol", "diesel", "shell", "uber", "pickme", "taxi", "parking", "station")
                .any { text.contains(it) } -> "exp_transport" to "Transport"
            listOf("pharmacy", "chemist", "clinic", "hospital", "medical", "dental", "med")
                .any { text.contains(it) } -> "exp_health" to "Health"
            listOf("electric", "water", "internet", "dialog", "slt", "utility", "bill")
                .any { text.contains(it) } -> "exp_utilities" to "Utilities"
            listOf("hotel", "airline", "booking", "resort", "airport")
                .any { text.contains(it) } -> "exp_travel" to "Travel"
            else -> "exp_shopping" to "Shopping"
        }
    }
}

object ReceiptOcrEngine {
    suspend fun recognizeTextFromUri(
        context: Context,
        uri: Uri,
        fallbackCurrency: String = DEFAULT_BASE_CURRENCY
    ): Result<ParsedReceiptData> = withContext(Dispatchers.IO) {
        runCatching {
            val image = InputImage.fromFilePath(context, uri)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val textResult = suspendCancellableCoroutine<String> { cont ->
                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        cont.resume(visionText.text)
                    }
                    .addOnFailureListener { e ->
                        cont.resumeWithException(e)
                    }
            }
            ReceiptTextParser.parse(textResult, fallbackCurrency)
        }
    }
}

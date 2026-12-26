package com.example.notifications.reader

import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import java.text.SimpleDateFormat
import java.util.Locale

enum class ConfidenceLevel(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low"),
    IGNORED("Ignored")
}

enum class NotificationRecognitionStatus(val label: String, val isSuccess: Boolean = false) {
    NOTIFICATION_ACCESS_DISABLED("Notification Access Disabled"),
    UNSUPPORTED_APPLICATION("Unsupported Application"),
    SOURCE_NOT_CONFIGURED("Source Not Configured"),
    NO_FINANCIAL_TRANSACTION_DETECTED("No Financial Transaction Detected"),
    AMOUNT_NOT_FOUND("Amount Not Found"),
    AMBIGUOUS_TRANSACTION("Ambiguous Transaction"),
    DUPLICATE_NOTIFICATION("Duplicate Notification"),
    ADDED_TO_REVIEW("Successfully Added to Review", isSuccess = true),
    AUTO_SAVED("Auto-Saved to Ledger", isSuccess = true)
}

data class NotificationRecognitionDiagnostic(
    val status: NotificationRecognitionStatus,
    val sourcePackage: String,
    val sourceName: String,
    val sourceMatched: Boolean,
    val accountMatched: Boolean,
    val linkedAccountName: String = "",
    val transactionDetected: Boolean,
    val amountExtracted: Double? = null,
    val currency: String = "",
    val transactionType: String = "",
    val isDuplicate: Boolean = false,
    val reviewStatus: String = "",
    val failureReason: String = "",
    val parserSummary: String = "",
    val parsedResult: ParsedNotificationResult? = null
)

data class ParsedNotificationResult(
    val isTransaction: Boolean,
    val ignoreReason: String? = null,
    val failureStatus: NotificationRecognitionStatus? = null,
    val type: TransactionType = TransactionType.EXPENSE,
    val amount: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val merchant: String = "Unknown Merchant",
    val accountHint: String? = null,
    val suggestedCategoryId: String = "exp_other",
    val suggestedCategoryName: String = "Other",
    val paymentMethod: String = "Bank Transfer",
    val confidenceScore: Float = 0f,
    val confidenceLevel: ConfidenceLevel = ConfidenceLevel.IGNORED,
    val sanitizedSummary: String = "",
    val timestampMillis: Long = System.currentTimeMillis(),
    val matchedTemplateLabel: String? = null,
    val referenceId: String? = null
)

/**
 * Pure local rule-based bank/wallet/card notification parser.
 * Strictly rejects OTPs, verification codes, security/login alerts, promotional messages,
 * failed/declined transactions, and uncertain non-transaction alerts.
 */
object TransactionNotificationParser {

    private val OTP_AND_SECURITY_KEYWORDS = listOf(
        "otp",
        "one-time password",
        "one time password",
        "one-time passcode",
        "verification code",
        "verify your",
        "security code",
        "auth code",
        "2fa",
        "two-factor",
        "login alert",
        "logged in",
        "signed in",
        "new device",
        "password changed",
        "pin changed",
        "reset code",
        "do not share",
        "never share this code",
        "cvv",
        "activation code",
        "código de verificación",
        "clave temporal",
        "code de vérification",
        "einmalpasswort",
        "bestätigungscode",
        "código de verificação",
        "senha temporária"
    )

    private val PROMO_KEYWORDS = listOf(
        "% off",
        "discount",
        "cashback offer",
        "promo code",
        "exclusive deal",
        "exclusive offer",
        "apply now",
        "pre-approved",
        "preapproved",
        "eligible for",
        "limited time offer",
        "invite friends",
        "refer and earn",
        "earn up to",
        "win a ",
        "lottery",
        "congratulations you won",
        "upgrade your card",
        "loan offer"
    )

    private val FAILED_OR_PENDING_KEYWORDS = listOf(
        "failed",
        "declined",
        "unsuccessful",
        "could not be processed",
        "unable to process",
        "insufficient funds",
        "insufficient balance",
        "rejected",
        "cancelled",
        "canceled",
        "authentication failed",
        "invalid pin",
        "card blocked",
        "payment due",
        "upcoming bill",
        "due tomorrow",
        "scheduled to be debited",
        "will be debited",
        "pending approval",
        "awaiting confirmation",
        "authorization hold",
        "rechazada",
        "fallida",
        "refusé",
        "échoué",
        "abgelehnt",
        "fehlgeschlagen",
        "recusado",
        "falhou"
    )

    private val EXPENSE_VERBS = listOf(
        "spent",
        "paid",
        "debited",
        "debit alert",
        "purchase",
        "purchased",
        "charged",
        "withdrawn",
        "withdrawal",
        "atm",
        "pos ",
        "sent to",
        "transferred to",
        "payment to",
        "payment of",
        "bill payment",
        "auto-debit",
        "autodebit",
        "card used",
        "used at",
        "deducted",
        "you sent",
        "gastado",
        "pagado",
        "compra con tarjeta",
        "débité",
        "payé",
        "achat",
        "belastet",
        "bezahlt",
        "ausgegeben",
        "debitado",
        "pago",
        "compra com cartão",
        "kharch",
        "nikala"
    )

    private val INCOME_VERBS = listOf(
        "credited",
        "credit alert",
        "received",
        "money received",
        "you received",
        "you got paid",
        "deposited",
        "deposit of",
        "salary",
        "payroll",
        "refund",
        "refunded",
        "cashback credited",
        "inward remittance",
        "incoming transfer",
        "transferred from",
        "interest credited",
        "dividend",
        "acreditado",
        "recibido",
        "depósito",
        "nómina",
        "crédité",
        "reçu",
        "salaire",
        "virement reçu",
        "gutgeschrieben",
        "erhalten",
        "gehalt",
        "creditado",
        "recebido",
        "salário",
        "jama"
    )

    private val BALANCE_CLAUSE_REGEX = Regex(
        """(?i)\b(?:avl\.?\s*bal(?:ance)?|available\s+bal(?:ance)?|bal(?:ance)?|current\s+bal(?:ance)?|a/c\s+bal|ledger\s+bal)\b.*$"""
    )

    private val ACCOUNT_HINT_REGEX = Regex(
        """(?i)(?:card|a/c|acc(?:ount)?|acct)?\s*(?:no\.?|number|ending(?:\s+in)?|#|x{2,4}|\*{2,4})[\s:-]*(?:x{2,4}|\*{2,4})?(\d{4})\b"""
    )

    private val AMOUNT_CURRENCY_BEFORE_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9.])(USD|EUR|GBP|LKR|INR|AUD|CAD|JPY|SGD|AED|CHF|NZD|CNY|HKD|KRW|MYR|THB|PHP|IDR|ZAR|BRL|MXN|SAR|QAR|BDT|PKR|US\$|A\$|C\$|S\$|NZ\$|HK\$|MX\$|R\$|Rs\.?|SLR|RM|Rp|\$|€|£|₹|¥|₩|฿|₱|₺|৳)\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)"""
    )

    private val AMOUNT_CURRENCY_AFTER_REGEX = Regex(
        """(?i)([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)\s*(USD|EUR|GBP|LKR|INR|AUD|CAD|JPY|SGD|AED|CHF|NZD|MYR|THB|PHP|PKR|BDT|SAR|QAR)\b"""
    )

    private val MERCHANT_REGEXES = listOf(
        Regex("""(?i)\b(?:at|to)\s+([A-Za-z0-9&'.,\- ]{2,45}?)(?=\s+(?:on|via|using|with|for|ref|txn|avl|bal|card|a/c|from)\b|[.,;!\n]|$)"""),
        Regex("""(?i)\b(?:from)\s+([A-Za-z0-9&'.,\- ]{2,45}?)(?=\s+(?:on|via|to|into|for|ref|txn|avl|bal)\b|[.,;!\n]|$)"""),
        Regex("""(?i)\b(?:merchant|payee|vendor)\s*[:\-]\s*([A-Za-z0-9&'.,\- ]{2,45})""")
    )

    private val FINANCIAL_APP_PACKAGE_HINTS = setOf(
        "paypal", "wise", "transferwise", "revolut", "wallet", "pay", "bank",
        "frimi", "genie", "ezcash", "combank", "sampath", "boc", "hnb", "seylan",
        "ndb", "nsb", "chase", "hdfc", "icici", "sbi", "venmo", "cash", "stripe",
        "monzo", "starling", "n26", "chime", "amex", "citi", "hsbc"
    )

    private val DATE_FORMATS = listOf(
        SimpleDateFormat("yyyy-MM-dd", Locale.US),
        SimpleDateFormat("dd/MM/yyyy", Locale.US),
        SimpleDateFormat("MM/dd/yyyy", Locale.US),
        SimpleDateFormat("dd-MM-yyyy", Locale.US),
        SimpleDateFormat("dd-MMM-yyyy", Locale.US),
        SimpleDateFormat("dd MMM yyyy", Locale.US)
    ).onEach { it.isLenient = false }

    private val DATE_EXTRACT_REGEX = Regex(
        """(?i)(\b\d{4}[-/]\d{2}[-/]\d{2}\b|\b\d{1,2}[-/]\d{1,2}[-/]\d{2,4}\b|\b\d{1,2}[-\s][A-Za-z]{3}[-\s]\d{2,4}\b)"""
    )

    private val TIME_EXTRACT_REGEX = Regex(
        """(?i)\b(\d{1,2}):(\d{2})(?::(\d{2}))?\s*(AM|PM)?\b"""
    )

    private val REFERENCE_ID_REGEX = Regex(
        """(?i)\b(?:utr|txn(?:\s*(?:id|no|ref))?|ref(?:erence)?(?:\s*(?:id|no|#))?|approval(?:\s*code)?|rrn)\s*(?:no\.?|#|id|code)?\s*[:\-]?\s*([A-Z0-9][A-Z0-9\-]{4,24})\b"""
    )

    fun extractReferenceId(text: String): String? {
        val candidate = REFERENCE_ID_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim() ?: return null
        if (candidate.length < 5) return null
        return candidate
    }

    fun extractAlertDateMillis(text: String, fallbackMillis: Long): Long {
        val dateCandidate = DATE_EXTRACT_REGEX.find(text)?.value?.trim()
        val timeMatch = TIME_EXTRACT_REGEX.find(text)
        var parsedDateMillis: Long? = null

        if (dateCandidate != null) {
            val alt = dateCandidate.replace('/', '-')
            for (fmt in DATE_FORMATS) {
                val parsed = runCatching { fmt.parse(dateCandidate) ?: fmt.parse(alt) }.getOrNull()
                if (parsed != null && parsed.time > 946684800000L) {
                    parsedDateMillis = parsed.time
                    break
                }
            }
        }

        if (parsedDateMillis == null && timeMatch == null) {
            return fallbackMillis
        }

        val baseCal = java.util.Calendar.getInstance().apply {
            timeInMillis = parsedDateMillis ?: fallbackMillis
        }
        if (timeMatch != null) {
            val rawHour = timeMatch.groupValues[1].toIntOrNull()
            val minute = timeMatch.groupValues[2].toIntOrNull()
            val second = timeMatch.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
            val amPm = timeMatch.groupValues.getOrNull(4)?.uppercase(Locale.US).orEmpty()
            if (rawHour != null && minute != null && minute in 0..59 && second in 0..59) {
                val hour24 = when {
                    amPm == "PM" && rawHour in 1..11 -> rawHour + 12
                    amPm == "AM" && rawHour == 12 -> 0
                    rawHour in 0..23 -> rawHour
                    else -> null
                }
                if (hour24 != null) {
                    baseCal.set(java.util.Calendar.HOUR_OF_DAY, hour24)
                    baseCal.set(java.util.Calendar.MINUTE, minute)
                    baseCal.set(java.util.Calendar.SECOND, second)
                    baseCal.set(java.util.Calendar.MILLISECOND, 0)
                }
            }
        } else if (parsedDateMillis != null) {
            val fbCal = java.util.Calendar.getInstance().apply { timeInMillis = fallbackMillis }
            baseCal.set(java.util.Calendar.HOUR_OF_DAY, fbCal.get(java.util.Calendar.HOUR_OF_DAY))
            baseCal.set(java.util.Calendar.MINUTE, fbCal.get(java.util.Calendar.MINUTE))
            baseCal.set(java.util.Calendar.SECOND, fbCal.get(java.util.Calendar.SECOND))
            baseCal.set(java.util.Calendar.MILLISECOND, 0)
        }
        return baseCal.timeInMillis
    }

    fun parseWithSourceConfig(
        packageName: String,
        sourceConfig: NotificationSourceConfigEntity?,
        appDisplayName: String,
        title: String,
        body: String,
        templates: List<BankParserTemplateEntity> = emptyList(),
        timestampMillis: Long = System.currentTimeMillis(),
        fallbackCurrency: String = DEFAULT_BASE_CURRENCY
    ): ParsedNotificationResult {
        val combinedRaw = listOf(title.trim(), body.trim())
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (combinedRaw.length < 6) {
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "Notification too short",
                failureStatus = NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED
            )
        }
        val lower = combinedRaw.lowercase(Locale.US)
        val effectiveFallbackCurrency = sourceConfig?.expectedCurrency
            ?.takeIf { SupportedCurrency.isSupported(it) }
            ?: SupportedCurrency.fromCode(fallbackCurrency).code
        val effectiveSourceName = sourceConfig?.displayName?.takeIf { it.isNotBlank() } ?: appDisplayName

        // 1. Optional custom keyword gate on mapped source: if user set custom keywords, check if any match
        val customKeywords = sourceConfig?.matchingKeywords
            ?.split(',', ';', '\n')
            ?.map { it.trim().lowercase(Locale.US) }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val keywordMatched = customKeywords.isEmpty() || customKeywords.any {
            lower.contains(it) || packageName.lowercase(Locale.US).contains(it) ||
                effectiveSourceName.lowercase(Locale.US).contains(it)
        }

        // 2. Always run strict OTP / promo / failed-alert rejection first
        OTP_AND_SECURITY_KEYWORDS.firstOrNull { lower.contains(it) }?.let { kw ->
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "Security/OTP alert ignored ($kw)",
                failureStatus = NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED
            )
        }
        PROMO_KEYWORDS.firstOrNull { lower.contains(it) }?.let { kw ->
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "Promotional notification ignored ($kw)",
                failureStatus = NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED
            )
        }
        FAILED_OR_PENDING_KEYWORDS.firstOrNull { lower.contains(it) }?.let { kw ->
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "Failed/pending alert ignored ($kw)",
                failureStatus = NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED
            )
        }

        // 3. Base parse (flexible regex + currency + bank verb classification)
        val baseParsed = parse(
            packageName = packageName,
            appDisplayName = effectiveSourceName,
            title = title,
            body = body,
            timestampMillis = timestampMillis,
            fallbackCurrency = effectiveFallbackCurrency
        )

        // 4. Optional custom amount pattern regex from Source Mapping
        val customAmount = sourceConfig?.amountPattern?.takeIf { it.isNotBlank() }?.let { pattern ->
            runCatching { Regex(pattern).find(combinedRaw) }.getOrNull()?.let { m ->
                val rawNum = if (m.groupValues.size > 1 && m.groupValues[1].isNotBlank()) m.groupValues[1] else m.value
                rawNum.replace(Regex("[^0-9.]"), "").toDoubleOrNull()
            }
        }?.takeIf { it > 0.0 && it <= 1_000_000_000.0 }

        // 5. Optional custom type indicators (e.g., "debit:paid,spent;credit:received,deposited")
        val customType = parseCustomTypeIndicators(sourceConfig?.typeIndicators.orEmpty(), lower)

        // 6. Optional parser template keyword boost
        val templateMatch = templates.firstOrNull { tpl ->
            tpl.enabled && tpl.senderOrKeyword.isNotBlank() &&
                lower.contains(tpl.senderOrKeyword.trim().lowercase(Locale.US))
        } ?: sourceConfig?.parserTemplate?.takeIf { it.isNotBlank() }?.let { tplLabel ->
            templates.firstOrNull { it.enabled && it.label.equals(tplLabel, ignoreCase = true) }
        }

        val resolvedAmount = customAmount ?: baseParsed.amount.takeIf { it > 0.0 }
        if (resolvedAmount == null) {
            if (templateMatch != null) {
                val tplParsed = parseWithTemplates(
                    rawText = combinedRaw,
                    sourceLabel = effectiveSourceName,
                    templates = listOf(templateMatch),
                    timestampMillis = timestampMillis,
                    fallbackCurrency = effectiveFallbackCurrency
                )
                if (tplParsed.isTransaction) return tplParsed
            }
            return baseParsed.copy(
                failureStatus = if (hasTransactionVerb(lower)) {
                    NotificationRecognitionStatus.AMOUNT_NOT_FOUND
                } else {
                    NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED
                }
            )
        }

        if (baseParsed.isTransaction) {
            val boosted = if (keywordMatched && sourceConfig != null) {
                (baseParsed.confidenceScore + 0.08f).coerceIn(0f, 0.99f)
            } else baseParsed.confidenceScore
            val finalType = customType ?: baseParsed.type
            val finalLevel = scoreToLevel(boosted)
            return baseParsed.copy(
                type = finalType,
                amount = resolvedAmount,
                currency = if (baseParsed.currency.isNotBlank()) baseParsed.currency else effectiveFallbackCurrency,
                confidenceScore = boosted,
                confidenceLevel = finalLevel,
                matchedTemplateLabel = baseParsed.matchedTemplateLabel ?: sourceConfig?.displayName
            )
        }

        // Handle custom source rule or custom template rescue when standard parser missed verb/amount
        if (templateMatch != null) {
            val tplParsed = parseWithTemplates(
                rawText = combinedRaw,
                sourceLabel = effectiveSourceName,
                templates = listOf(templateMatch),
                timestampMillis = timestampMillis,
                fallbackCurrency = effectiveFallbackCurrency
            )
            if (tplParsed.isTransaction) return tplParsed
        }

        if (customAmount != null && (customType != null || keywordMatched && sourceConfig != null)) {
            val finalType = customType ?: inferTypeLoose(lower) ?: TransactionType.EXPENSE
            val merchant = extractMerchant(combinedRaw, title, effectiveSourceName, finalType)
            val (catId, catName) = inferCategory(finalType, merchant, lower)
            val refId = extractReferenceId(combinedRaw)
            val isAmbiguous = customType == null && !hasTransactionVerb(lower)
            val score = if (isAmbiguous) 0.48f else 0.78f
            val level = if (isAmbiguous) ConfidenceLevel.LOW else ConfidenceLevel.MEDIUM
            return ParsedNotificationResult(
                isTransaction = true,
                failureStatus = if (isAmbiguous) NotificationRecognitionStatus.AMBIGUOUS_TRANSACTION else null,
                type = finalType,
                amount = customAmount,
                currency = effectiveFallbackCurrency,
                merchant = merchant,
                accountHint = ACCOUNT_HINT_REGEX.find(combinedRaw)?.groupValues?.getOrNull(1)?.let { "A/C ••$it" },
                suggestedCategoryId = catId,
                suggestedCategoryName = catName,
                paymentMethod = inferPaymentMethod(lower, effectiveSourceName),
                confidenceScore = score,
                confidenceLevel = level,
                sanitizedSummary = "${if (finalType == TransactionType.INCOME) "Income" else "Expense"} • $merchant • Custom source rule",
                timestampMillis = extractAlertDateMillis(combinedRaw, timestampMillis),
                matchedTemplateLabel = sourceConfig?.displayName,
                referenceId = refId
            )
        }

        return baseParsed
    }

    private fun parseCustomTypeIndicators(raw: String, lowerBody: String): TransactionType? {
        if (raw.isBlank()) return null
        val lowerRaw = raw.lowercase(Locale.US)
        val sections = lowerRaw.split(';', '\n')
        var matchedDebit = false
        var matchedCredit = false
        for (section in sections) {
            val trimmed = section.trim()
            when {
                trimmed.startsWith("debit:") || trimmed.startsWith("expense:") -> {
                    val tokens = trimmed.substringAfter(':').split(',').map { it.trim() }.filter { it.isNotBlank() }
                    if (tokens.any { lowerBody.contains(it) }) matchedDebit = true
                }
                trimmed.startsWith("credit:") || trimmed.startsWith("income:") -> {
                    val tokens = trimmed.substringAfter(':').split(',').map { it.trim() }.filter { it.isNotBlank() }
                    if (tokens.any { lowerBody.contains(it) }) matchedCredit = true
                }
            }
        }
        return when {
            matchedCredit && !matchedDebit -> TransactionType.INCOME
            matchedDebit && !matchedCredit -> TransactionType.EXPENSE
            else -> null
        }
    }

    private fun hasTransactionVerb(lower: String): Boolean {
        val norm = lower
            .replace("credit card", "card_instrument")
            .replace("debit card", "card_instrument")
        return INCOME_VERBS.any { norm.contains(it) } || EXPENSE_VERBS.any { norm.contains(it) }
    }

    private fun inferTypeLoose(lower: String): TransactionType? {
        val norm = lower.replace("credit card", "card_instrument").replace("debit card", "card_instrument")
        val inc = INCOME_VERBS.any { norm.contains(it) }
        val exp = EXPENSE_VERBS.any { norm.contains(it) }
        return when {
            inc && !exp -> TransactionType.INCOME
            exp && !inc -> TransactionType.EXPENSE
            else -> null
        }
    }

    private fun scoreToLevel(score: Float): ConfidenceLevel = when {
        score >= 0.80f -> ConfidenceLevel.HIGH
        score >= 0.55f -> ConfidenceLevel.MEDIUM
        score >= 0.35f -> ConfidenceLevel.LOW
        else -> ConfidenceLevel.IGNORED
    }

    fun parseWithTemplates(
        rawText: String,
        sourceLabel: String = "Bank Alert",
        templates: List<BankParserTemplateEntity> = emptyList(),
        timestampMillis: Long = System.currentTimeMillis(),
        fallbackCurrency: String = DEFAULT_BASE_CURRENCY
    ): ParsedNotificationResult {
        val cleaned = rawText.replace(Regex("\\s+"), " ").trim()
        if (cleaned.length < 6) {
            return ParsedNotificationResult(isTransaction = false, ignoreReason = "Alert text too short")
        }
        val lower = cleaned.lowercase(Locale.US)
        val matchedTemplate = templates.firstOrNull { tpl ->
            tpl.enabled && tpl.senderOrKeyword.isNotBlank() &&
                lower.contains(tpl.senderOrKeyword.trim().lowercase(Locale.US))
        }
        val baseParsed = parse(
            packageName = NotificationAccessManager.SHARE_SOURCE_PACKAGE,
            appDisplayName = sourceLabel,
            title = sourceLabel,
            body = cleaned,
            timestampMillis = extractAlertDateMillis(cleaned, timestampMillis),
            fallbackCurrency = matchedTemplate?.defaultCurrency ?: fallbackCurrency
        )
        if (matchedTemplate == null) return baseParsed

        val customAmount = matchedTemplate.amountRegex.takeIf { it.isNotBlank() }?.let { pattern ->
            runCatching { Regex(pattern).find(cleaned) }.getOrNull()?.let { m ->
                (m.groupValues.getOrNull(1) ?: m.value)
                    .replace(Regex("[^0-9.]"), "")
                    .toDoubleOrNull()
            }
        }
        val customMerchant = matchedTemplate.merchantRegex.takeIf { it.isNotBlank() }?.let { pattern ->
            runCatching { Regex(pattern).find(cleaned) }.getOrNull()?.groupValues?.getOrNull(1)?.trim()
        }?.takeIf { it.isNotBlank() }

        val finalAmount = customAmount ?: baseParsed.amount
        if (finalAmount <= 0.0) return baseParsed

        val finalType = when {
            matchedTemplate.defaultType.equals("income", true) -> TransactionType.INCOME
            matchedTemplate.defaultType.equals("expense", true) -> TransactionType.EXPENSE
            else -> baseParsed.type
        }
        val finalCurrency = matchedTemplate.defaultCurrency?.takeIf { SupportedCurrency.isSupported(it) }
            ?: baseParsed.currency
        val finalMerchant = customMerchant ?: baseParsed.merchant
        val catPair = if (!matchedTemplate.defaultCategoryId.isNullOrBlank()) {
            matchedTemplate.defaultCategoryId to baseParsed.suggestedCategoryName
        } else {
            inferCategory(finalType, finalMerchant, lower)
        }
        val resolvedDate = extractAlertDateMillis(cleaned, timestampMillis)
        val refId = extractReferenceId(cleaned) ?: baseParsed.referenceId
        val boostedScore = maxOf(baseParsed.confidenceScore, 0.85f)
        val summaryWithRef = buildString {
            append(if (finalType == TransactionType.INCOME) "Income" else "Expense")
            append(" • ")
            append(finalMerchant)
            if (!refId.isNullOrBlank()) {
                append(" • Ref ")
                append(refId)
            }
            append(" • Rule: ")
            append(matchedTemplate.label)
        }
        return ParsedNotificationResult(
            isTransaction = true,
            type = finalType,
            amount = finalAmount,
            currency = finalCurrency,
            merchant = finalMerchant,
            accountHint = baseParsed.accountHint,
            suggestedCategoryId = catPair.first,
            suggestedCategoryName = catPair.second,
            paymentMethod = baseParsed.paymentMethod,
            confidenceScore = boostedScore,
            confidenceLevel = ConfidenceLevel.HIGH,
            sanitizedSummary = summaryWithRef,
            timestampMillis = resolvedDate,
            matchedTemplateLabel = matchedTemplate.label,
            referenceId = refId
        )
    }

    fun parse(
        packageName: String,
        appDisplayName: String,
        title: String,
        body: String,
        timestampMillis: Long = System.currentTimeMillis(),
        fallbackCurrency: String = DEFAULT_BASE_CURRENCY
    ): ParsedNotificationResult {
        val combinedRaw = listOf(title.trim(), body.trim())
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (combinedRaw.length < 6) {
            return ParsedNotificationResult(isTransaction = false, ignoreReason = "Notification too short")
        }

        val lower = combinedRaw.lowercase(Locale.US)

        // 1. Strictly reject OTP / security verification / login notifications
        OTP_AND_SECURITY_KEYWORDS.firstOrNull { lower.contains(it) }?.let { kw ->
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "Security/OTP alert ignored ($kw)"
            )
        }

        // 2. Strictly reject marketing / promotional alerts
        PROMO_KEYWORDS.firstOrNull { lower.contains(it) }?.let { kw ->
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "Promotional notification ignored ($kw)"
            )
        }

        // 3. Strictly reject failed, declined, cancelled, or future pending notifications
        FAILED_OR_PENDING_KEYWORDS.firstOrNull { lower.contains(it) }?.let { kw ->
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "Failed/pending alert ignored ($kw)"
            )
        }

        // 4. Strip trailing balance clauses before extracting transaction amount
        val primarySegment = combinedRaw.replace(BALANCE_CLAUSE_REGEX, " ").trim()
            .ifBlank { combinedRaw }

        // 5. Extract amount and currency
        val (amount, detectedCurrency, currencyExplicit) = extractAmountAndCurrency(
            text = primarySegment,
            fullLower = lower,
            fallbackCurrency = fallbackCurrency
        ) ?: return ParsedNotificationResult(
            isTransaction = false,
            ignoreReason = "No valid monetary amount detected",
            failureStatus = if (hasTransactionVerb(lower)) {
                NotificationRecognitionStatus.AMOUNT_NOT_FOUND
            } else {
                NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED
            }
        )

        if (amount <= 0.0 || amount > 1_000_000_000.0) {
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "Amount out of bounds",
                failureStatus = NotificationRecognitionStatus.AMOUNT_NOT_FOUND
            )
        }

        // 6. Classify Income vs Expense safely (handle "credit card" without misclassifying as income!)
        val normalizedForDirection = lower
            .replace("credit card", "card_instrument")
            .replace("debit card", "card_instrument")
            .replace("debit/credit card", "card_instrument")

        val hasIncomeVerb = INCOME_VERBS.any { normalizedForDirection.contains(it) }
        val hasExpenseVerb = EXPENSE_VERBS.any { normalizedForDirection.contains(it) }

        if (!hasIncomeVerb && !hasExpenseVerb) {
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "No completed transaction confirmation verb",
                failureStatus = NotificationRecognitionStatus.AMBIGUOUS_TRANSACTION,
                amount = amount,
                currency = detectedCurrency
            )
        }

        val txType = when {
            hasIncomeVerb && !hasExpenseVerb -> TransactionType.INCOME
            hasExpenseVerb && !hasIncomeVerb -> TransactionType.EXPENSE
            // Both appeared (e.g., "Refund credited for payment at Amazon" or "Transfer received")
            lower.contains("refund") || lower.contains("salary") || lower.contains("credited") ->
                TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }

        // 7. Extract account hint & merchant
        val accountDigits = ACCOUNT_HINT_REGEX.find(combinedRaw)?.groupValues?.getOrNull(1)
        val accountHint = accountDigits?.let {
            if (lower.contains("card") || lower.contains("visa") || lower.contains("master")) {
                "Card ••$it"
            } else {
                "A/C ••$it"
            }
        }

        val merchant = extractMerchant(primarySegment, title, appDisplayName, txType)
        val paymentMethod = inferPaymentMethod(lower, appDisplayName)
        val (categoryId, categoryName) = inferCategory(txType, merchant, lower)

        // 8. Confidence score calculation
        var score = 0.42f
        val isKnownFinancialPkg = FINANCIAL_APP_PACKAGE_HINTS.any {
            packageName.lowercase(Locale.US).contains(it) ||
                appDisplayName.lowercase(Locale.US).contains(it)
        }
        if (isKnownFinancialPkg) score += 0.16f
        if (currencyExplicit) score += 0.14f
        if (hasIncomeVerb xor hasExpenseVerb) score += 0.15f else score -= 0.05f
        if (merchant != "Unknown Merchant" && merchant != appDisplayName) score += 0.10f
        if (accountHint != null) score += 0.08f
        if (lower.contains("ref") || lower.contains("txn") || lower.contains("successful") || lower.contains("completed")) {
            score += 0.05f
        }
        val clampedScore = score.coerceIn(0f, 0.99f)
        val confidenceLevel = when {
            clampedScore >= 0.80f -> ConfidenceLevel.HIGH
            clampedScore >= 0.55f -> ConfidenceLevel.MEDIUM
            clampedScore >= 0.35f -> ConfidenceLevel.LOW
            else -> ConfidenceLevel.IGNORED
        }

        if (confidenceLevel == ConfidenceLevel.IGNORED) {
            return ParsedNotificationResult(
                isTransaction = false,
                ignoreReason = "Confidence below minimum threshold"
            )
        }

        val refId = extractReferenceId(combinedRaw)
        val summary = buildString {
            append(if (txType == TransactionType.INCOME) "Income" else "Expense")
            append(" • ")
            append(merchant)
            if (accountHint != null) {
                append(" • ")
                append(accountHint)
            }
            if (!refId.isNullOrBlank()) {
                append(" • Ref ")
                append(refId)
            }
            append(" • ")
            append("${(clampedScore * 100).toInt()}% match")
        }

        val extractedDateMillis = extractAlertDateMillis(combinedRaw, timestampMillis)

        return ParsedNotificationResult(
            isTransaction = true,
            type = txType,
            amount = amount,
            currency = detectedCurrency,
            merchant = merchant,
            accountHint = accountHint,
            suggestedCategoryId = categoryId,
            suggestedCategoryName = categoryName,
            paymentMethod = paymentMethod,
            confidenceScore = clampedScore,
            confidenceLevel = confidenceLevel,
            sanitizedSummary = summary,
            timestampMillis = extractedDateMillis,
            referenceId = refId
        )
    }

    private fun extractAmountAndCurrency(
        text: String,
        fullLower: String,
        fallbackCurrency: String
    ): Triple<Double, String, Boolean>? {
        val beforeMatch = AMOUNT_CURRENCY_BEFORE_REGEX.find(text)
        if (beforeMatch != null) {
            val token = beforeMatch.groupValues[1]
            val numStr = beforeMatch.groupValues[2].replace(",", "")
            val amount = numStr.toDoubleOrNull()
            if (amount != null && amount > 0.0) {
                val cur = mapCurrencyToken(token, fullLower, fallbackCurrency)
                return Triple(amount, cur, true)
            }
        }

        val afterMatch = AMOUNT_CURRENCY_AFTER_REGEX.find(text)
        if (afterMatch != null) {
            val numStr = afterMatch.groupValues[1].replace(",", "")
            val token = afterMatch.groupValues[2]
            val amount = numStr.toDoubleOrNull()
            if (amount != null && amount > 0.0) {
                val cur = mapCurrencyToken(token, fullLower, fallbackCurrency)
                return Triple(amount, cur, true)
            }
        }

        // Bare number right after transaction verb (low explicit currency certainty)
        val verbAmountMatch = Regex(
            """(?i)\b(?:spent|paid|debited|credited|received|withdrawn|charged)\s+(?:of\s+)?([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)\b"""
        ).find(text)
        val bareAmount = verbAmountMatch?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()
        if (bareAmount != null && bareAmount > 0.0) {
            return Triple(bareAmount, SupportedCurrency.fromCode(fallbackCurrency).code, false)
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
            clean == "₩" -> "KRW"
            clean == "฿" -> "THB"
            clean == "₱" -> "PHP"
            clean == "₺" -> "TRY"
            clean == "৳" -> "BDT"
            clean == "A$" -> "AUD"
            clean == "C$" -> "CAD"
            clean == "S$" -> "SGD"
            clean == "NZ$" -> "NZD"
            clean == "HK$" -> "HKD"
            clean == "MX$" -> "MXN"
            clean == "R$" -> "BRL"
            clean == "RM" -> "MYR"
            clean == "RP" -> "IDR"
            clean == "SLR" -> "LKR"
            clean == "RS" || clean == "RS." -> when {
                fullLower.contains("lkr") || fullLower.contains("sri lanka") ||
                    fullLower.contains("boc") || fullLower.contains("combank") ||
                    fullLower.contains("sampath") || fullLower.contains("hnb") ||
                    fullLower.contains("frimi") || fullLower.contains("genie") -> "LKR"
                fullLower.contains("pkr") || fullLower.contains("pakistan") -> "PKR"
                fullLower.contains("inr") || fullLower.contains("hdfc") ||
                    fullLower.contains("icici") || fullLower.contains("sbi") ||
                    fullLower.contains("upi") -> "INR"
                fallbackCurrency.equals("INR", true) || fallbackCurrency.equals("PKR", true) ||
                    fallbackCurrency.equals("LKR", true) -> fallbackCurrency.uppercase(Locale.US)
                else -> "LKR"
            }
            else -> SupportedCurrency.fromCode(fallbackCurrency).code
        }
    }

    private fun extractMerchant(
        primarySegment: String,
        title: String,
        appDisplayName: String,
        type: TransactionType
    ): String {
        for (regex in MERCHANT_REGEXES) {
            val found = regex.find(primarySegment)?.groupValues?.getOrNull(1)?.trim()
            if (!found.isNullOrBlank()) {
                val cleaned = found
                    .replace(Regex("^(?i)(merchant|the)\\s+"), "")
                    .trim(' ', '.', ',', '-', ':')
                if (cleaned.length >= 2 && !cleaned.all { it.isDigit() }) {
                    return cleaned.take(45)
                }
            }
        }
        val cleanedTitle = title
            .replace(Regex("(?i)(debit alert|credit alert|transaction alert|payment alert)"), "")
            .trim(' ', '-', ':')
        return when {
            cleanedTitle.length in 2..40 && !cleanedTitle.any { it.isDigit() } -> cleanedTitle
            appDisplayName.isNotBlank() -> appDisplayName.take(40)
            type == TransactionType.INCOME -> "Incoming Deposit"
            else -> "Unknown Merchant"
        }
    }

    private fun inferPaymentMethod(lower: String, appDisplayName: String): String {
        return when {
            lower.contains("atm") -> "ATM / Cash"
            lower.contains("visa") || lower.contains("mastercard") || lower.contains("card") -> "Card"
            lower.contains("paypal") || appDisplayName.contains("PayPal", true) -> "PayPal"
            lower.contains("wallet") || lower.contains("frimi") || lower.contains("genie") ||
                lower.contains("gpay") || lower.contains("upi") -> "Digital Wallet"
            else -> "Bank Transfer"
        }
    }

    private fun inferCategory(
        type: TransactionType,
        merchant: String,
        lower: String
    ): Pair<String, String> {
        val text = "${merchant.lowercase(Locale.US)} $lower"
        if (type == TransactionType.INCOME) {
            return when {
                listOf("salary", "payroll", "wages").any { text.contains(it) } -> "inc_salary" to "Salary"
                listOf("freelance", "upwork", "fiverr", "stripe").any { text.contains(it) } -> "inc_freelance" to "Freelance Income"
                listOf("dividend", "interest", "return").any { text.contains(it) } -> "inc_investment" to "Investment Income"
                else -> "inc_other" to "Other Income"
            }
        }
        return when {
            listOf("starbucks", "mcdonald", "kfc", "pizza", "uber eats", "doordash", "keells", "cargills", "arpico", "grocery", "cafe", "restaurant", "coffee", "food")
                .any { text.contains(it) } -> "exp_food" to "Food"
            listOf("uber", "pickme", "lyft", "grab", "fuel", "petrol", "diesel", "shell", "taxi", "metro", "bus", "parking")
                .any { text.contains(it) } -> "exp_transport" to "Transport"
            listOf("netflix", "spotify", "youtube", "apple", "icloud", "prime", "adobe", "subscription", "chatgpt")
                .any { text.contains(it) } -> "exp_subscriptions" to "Subscriptions"
            listOf("amazon", "ebay", "daraz", "walmart", "target", "store", "mart", "mall", "shop", "ikea")
                .any { text.contains(it) } -> "exp_shopping" to "Shopping"
            listOf("ceb", "leco", "dialog", "mobitel", "slt", "water", "electric", "internet", "fiber", "bill", "utility")
                .any { text.contains(it) } -> "exp_utilities" to "Utilities"
            listOf("pharmacy", "hospital", "clinic", "doctor", "medical", "asiri", "lanka hospital")
                .any { text.contains(it) } -> "exp_health" to "Health"
            listOf("airline", "flight", "hotel", "booking.com", "airbnb", "emirates", "srilankan")
                .any { text.contains(it) } -> "exp_travel" to "Travel"
            listOf("cinema", "movie", "ticket", "steam", "playstation", "xbox")
                .any { text.contains(it) } -> "exp_entertainment" to "Entertainment"
            else -> "exp_other" to "Other"
        }
    }
}

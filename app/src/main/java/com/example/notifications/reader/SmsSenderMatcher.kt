package com.example.notifications.reader

import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.SmsSenderMappingEntity
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure, deterministic SMS sender matching and transaction extraction helper.
 *
 * Security & privacy design:
 * - Processes ONLY senders explicitly configured & enabled by the user.
 * - Ignores OTPs, login alerts, security warnings, failed transactions, and promotions.
 * - Zero AI API calls. Zero storage of raw SMS content or OTP codes.
 * - Extracts transaction metadata via the existing hardened [TransactionNotificationParser].
 */
object SmsSenderMatcher {

    const val SMS_SOURCE_PACKAGE_PREFIX = "sms.sender."

    private val NON_ALPHANUM_CLEAN = Regex("[^A-Z0-9+\\-_ ]")
    private val EXTRA_WS = Regex("\\s+")

    /**
     * Normalizes an SMS sender ID for consistent comparison and storage
     * (e.g. "  combank " -> "COMBANK", "VM-HNB" -> "VM-HNB").
     */
    fun normalizeSenderName(raw: String): String {
        return raw.trim()
            .uppercase(Locale.US)
            .replace(NON_ALPHANUM_CLEAN, "")
            .replace(EXTRA_WS, " ")
            .trim()
            .take(32)
    }

    /**
     * Stable synthetic source package identifier for a configured sender name so SMS
     * detections reuse existing deduplication, diagnostics, and review queues cleanly.
     */
    fun buildSmsSourcePackage(senderName: String): String {
        val norm = normalizeSenderName(senderName)
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]"), "_")
            .trim('_')
            .ifBlank { "unknown" }
        return "$SMS_SOURCE_PACKAGE_PREFIX$norm"
    }

    /**
     * Builds a non-reversible deterministic SMS message ID key (never stores the raw text)
     * so duplicate broadcasts of the same SMS multipart message are safely ignored.
     */
    fun buildSmsDedupKey(
        senderName: String,
        body: String,
        timestampMillis: Long
    ): String {
        val minuteBucket = timestampMillis / 60_000L
        val normalizedBody = body.trim().lowercase(Locale.US).replace(EXTRA_WS, " ")
        val raw = "${normalizeSenderName(senderName)}|$minuteBucket|$normalizedBody"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }.take(32)
        return "sms_$hex"
    }

    /**
     * Matches an incoming SMS or notification header against the user's configured enabled sender mappings.
     * Supports exact match and standard Sri Lankan / telecom sender prefix forms (e.g., "LK-COMBANK", "AD-BOC").
     */
    fun findMatchingMapping(
        incomingSender: String,
        mappings: List<SmsSenderMappingEntity>
    ): SmsSenderMappingEntity? {
        val normalizedIncoming = normalizeSenderName(incomingSender)
        if (normalizedIncoming.isBlank()) return null

        val enabledMappings = mappings.filter { it.enabled && it.senderName.isNotBlank() }
        if (enabledMappings.isEmpty()) return null

        // 1. Exact normalized match
        enabledMappings.firstOrNull {
            normalizeSenderName(it.senderName) == normalizedIncoming
        }?.let { return it }

        // 2. Telecom prefix/suffix match (e.g., "LK-COMBANK" or "COMBANK-LK" matching "COMBANK")
        val tokens = normalizedIncoming.split('-', '_', ' ').filter { it.length >= 2 }
        enabledMappings.firstOrNull { mapping ->
            val target = normalizeSenderName(mapping.senderName)
            target.length >= 2 && tokens.any { it == target }
        }?.let { return it }

        return null
    }

    /**
     * Validates whether a sender mapping is well-formed before saving.
     */
    fun validateMapping(senderName: String, linkedAccountId: String): String? {
        val norm = normalizeSenderName(senderName)
        return when {
            norm.length < 2 -> "Enter a valid SMS sender name (at least 2 characters, e.g. COMBANK, BOC, HNB)."
            linkedAccountId.isBlank() -> "Select a financial account to link with $norm."
            else -> null
        }
    }

    /**
     * Parses an incoming SMS from a matched sender mapping.
     * Never throws; returns ignored result for OTPs, promos, login alerts, or unparseable alerts.
     */
    fun parseConfiguredSms(
        mapping: SmsSenderMappingEntity,
        body: String,
        templates: List<BankParserTemplateEntity> = emptyList(),
        timestampMillis: Long = System.currentTimeMillis(),
        fallbackCurrency: String = "LKR"
    ): ParsedNotificationResult {
        val senderNorm = normalizeSenderName(mapping.senderName)
        val sourcePkg = buildSmsSourcePackage(senderNorm)
        val baseParsed = TransactionNotificationParser.parseWithSourceConfig(
            packageName = sourcePkg,
            sourceConfig = null,
            appDisplayName = senderNorm,
            title = senderNorm,
            body = body,
            templates = templates,
            timestampMillis = timestampMillis,
            fallbackCurrency = fallbackCurrency
        )
        if (!baseParsed.isTransaction) {
            return baseParsed
        }

        // Preserve extracted merchant & summary; ensure transfer/withdrawal/debit hints are clear
        val isWithdrawalOrTransfer = body.contains("withdraw", ignoreCase = true) ||
            body.contains("atm", ignoreCase = true) ||
            body.contains("transfer", ignoreCase = true)
        val safePaymentMethod = when {
            body.contains("atm", ignoreCase = true) || body.contains("withdraw", ignoreCase = true) -> "Cash"
            body.contains("transfer", ignoreCase = true) -> "Bank Transfer"
            else -> baseParsed.paymentMethod
        }
        // Slightly lower confidence for ambiguous transfer messages so Review Queue highlights them clearly
        val adjustedLevel = if (isWithdrawalOrTransfer && baseParsed.confidenceLevel == ConfidenceLevel.HIGH) {
            ConfidenceLevel.MEDIUM
        } else {
            baseParsed.confidenceLevel
        }

        return baseParsed.copy(
            paymentMethod = safePaymentMethod,
            confidenceLevel = adjustedLevel,
            sanitizedSummary = "SMS ($senderNorm): ${baseParsed.sanitizedSummary}"
        )
    }
}

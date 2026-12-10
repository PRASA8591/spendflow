package com.example.notifications.reader

import android.content.Context
import com.example.data.currency.CurrencyManager
import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.DetectedTransactionEntity
import com.example.data.local.NotificationFingerprintEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.local.SpendWiseDao
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import com.example.data.remote.SpendWiseRepository
import com.example.notifications.NotificationChannels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

enum class DetectionOutcome {
    IGNORED,
    DUPLICATE_SKIPPED,
    AUTO_SAVED,
    QUEUED_FOR_REVIEW
}

data class DetectionProcessResult(
    val outcome: DetectionOutcome,
    val detectedId: String? = null,
    val linkedTransactionId: String? = null
)

/**
 * Coordinates duplicate detection, confidence-based auto-entry, pending review isolation,
 * and approval/rejection workflows using the exact same SpendWiseRepository ledger.
 */
class DetectedTransactionRepository(
    private val dao: SpendWiseDao,
    private val spendWiseRepository: SpendWiseRepository,
    private val currencyManager: CurrencyManager,
    private val appContext: Context? = null
) {

    fun observeBankParserTemplates(userId: String): Flow<List<BankParserTemplateEntity>> =
        dao.observeBankParserTemplates(userId)

    suspend fun saveBankParserTemplate(template: BankParserTemplateEntity) = withContext(Dispatchers.IO) {
        dao.upsertBankParserTemplate(template.copy(updatedAtMillis = System.currentTimeMillis()))
    }

    suspend fun deleteBankParserTemplate(templateId: String) = withContext(Dispatchers.IO) {
        dao.deleteBankParserTemplateById(templateId)
    }

    suspend fun wipeLocalBankReaderData(userId: String) = withContext(Dispatchers.IO) {
        dao.deleteDetectedTransactionsForUser(userId)
        dao.deleteNotificationFingerprintsForUser(userId)
    }

    /**
     * Play-policy compliant entry point for shared/pasted bank alert text.
     * Enforces Pending Review first so users always verify before committing to the ledger.
     */
    suspend fun ingestSharedOrPastedText(
        userId: String,
        sourceLabel: String,
        rawText: String,
        fallbackCurrency: String = "USD"
    ): DetectionProcessResult = withContext(Dispatchers.IO) {
        val templates = dao.getEnabledBankParserTemplatesSync(userId)
        val parsed = TransactionNotificationParser.parseWithTemplates(
            rawText = rawText,
            sourceLabel = sourceLabel.ifBlank { "Shared Bank Alert" },
            templates = templates,
            fallbackCurrency = fallbackCurrency
        )
        processParsedNotification(
            userId = userId,
            sourcePackage = NotificationAccessManager.SHARE_SOURCE_PACKAGE,
            sourceAppName = parsed.matchedTemplateLabel ?: sourceLabel.ifBlank { "Shared Bank Alert" },
            parsed = parsed,
            respectSettingsGate = false,
            forcePendingReview = true
        )
    }

    suspend fun processParsedNotification(
        userId: String,
        sourcePackage: String,
        sourceAppName: String,
        parsed: ParsedNotificationResult,
        respectSettingsGate: Boolean = true,
        forcePendingReview: Boolean = false
    ): DetectionProcessResult = withContext(Dispatchers.IO) {
        if (!parsed.isTransaction || parsed.amount <= 0.0) {
            return@withContext DetectionProcessResult(DetectionOutcome.IGNORED)
        }

        val settings = dao.getNotificationSettings(userId)
            ?: NotificationSettingsEntity(userId = userId)
        if (respectSettingsGate && !settings.smartDetectionEnabled) {
            return@withContext DetectionProcessResult(DetectionOutcome.IGNORED)
        }

        // Verify source enablement (default enabled for recognized sources unless user turned off)
        val sourceId = "$userId|$sourcePackage"
        val sourceConfig = dao.getNotificationSourceById(sourceId)
        if (sourceConfig != null && !sourceConfig.enabled) {
            return@withContext DetectionProcessResult(DetectionOutcome.IGNORED)
        }

        val normalizedMerchant = normalizeMerchant(parsed.merchant)
        val fingerprint = buildFingerprint(
            userId = userId,
            sourcePackage = sourcePackage,
            amount = parsed.amount,
            currency = parsed.currency,
            type = parsed.type,
            accountHint = parsed.accountHint,
            merchantNormalized = normalizedMerchant,
            timestampMillis = parsed.timestampMillis,
            referenceId = parsed.referenceId
        )

        // 1. Fingerprint duplicate check (reposted notifications, restarts, re-notifications)
        val existingFp = dao.getNotificationFingerprint(fingerprint)
        val existingDetected = dao.getDetectedByFingerprint(userId, fingerprint)
        if (existingFp != null || existingDetected != null) {
            return@withContext DetectionProcessResult(
                outcome = DetectionOutcome.DUPLICATE_SKIPPED,
                detectedId = existingDetected?.id,
                linkedTransactionId = existingFp?.linkedTransactionId
            )
        }

        // 2. Check existing confirmed ledger transactions within +/- 10 minutes (manual entry overlap)
        val windowStart = parsed.timestampMillis - 10L * 60_000L
        val windowEnd = parsed.timestampMillis + 10L * 60_000L
        val nearbyTxs = dao.getTransactionsInWindow(userId, windowStart, windowEnd)
        val ledgerMatch = nearbyTxs.firstOrNull { tx ->
            !tx.deleted &&
                tx.type.equals(parsed.type.value, ignoreCase = true) &&
                tx.currency.equals(parsed.currency, ignoreCase = true) &&
                abs(tx.amount - parsed.amount) <= 0.01 &&
                (
                    (!parsed.referenceId.isNullOrBlank() && tx.note?.contains(parsed.referenceId, ignoreCase = true) == true) ||
                        normalizedMerchant.isBlank() ||
                        (tx.note?.lowercase(Locale.US)?.contains(normalizedMerchant.take(6)) == true) ||
                        abs(tx.transactionDateMillis - parsed.timestampMillis) <= 3L * 60_000L
                    )
        }

        val resolvedAccountId = resolveTargetAccountId(
            userId = userId,
            sourceConfig = sourceConfig,
            parsed = parsed
        )
        val detectedId = "det_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()

        if (ledgerMatch != null) {
            // Record duplicate entry cleanly so user can inspect without polluting balances
            dao.upsertNotificationFingerprint(
                NotificationFingerprintEntity(
                    fingerprint = fingerprint,
                    userId = userId,
                    sourcePackage = sourcePackage,
                    amount = parsed.amount,
                    currency = parsed.currency,
                    type = parsed.type.value,
                    merchantNormalized = normalizedMerchant,
                    timestampBucket = timestampBucket(parsed.timestampMillis),
                    linkedTransactionId = ledgerMatch.id,
                    createdAtMillis = now
                )
            )
            dao.upsertDetectedTransaction(
                DetectedTransactionEntity(
                    id = detectedId,
                    userId = userId,
                    sourcePackage = sourcePackage,
                    sourceAppName = sourceAppName,
                    type = parsed.type.value,
                    amount = parsed.amount,
                    currency = parsed.currency,
                    merchant = parsed.merchant,
                    accountHint = parsed.accountHint,
                    suggestedAccountId = resolvedAccountId,
                    suggestedCategoryId = parsed.suggestedCategoryId,
                    suggestedCategoryName = parsed.suggestedCategoryName,
                    paymentMethod = parsed.paymentMethod,
                    confidenceScore = parsed.confidenceScore,
                    confidenceLevel = parsed.confidenceLevel.name,
                    status = "DUPLICATE",
                    linkedTransactionId = ledgerMatch.id,
                    fingerprint = fingerprint,
                    detectedAtMillis = now,
                    notificationTimestampMillis = parsed.timestampMillis,
                    sanitizedSummary = "${parsed.sanitizedSummary} • Matched existing entry"
                )
            )
            return@withContext DetectionProcessResult(
                outcome = DetectionOutcome.DUPLICATE_SKIPPED,
                detectedId = detectedId,
                linkedTransactionId = ledgerMatch.id
            )
        }

        val canAutoSaveType = if (parsed.type == TransactionType.EXPENSE) {
            settings.autoSaveExpenseEnabled
        } else {
            settings.autoSaveIncomeEnabled
        }
        val shouldAutoSave = !forcePendingReview &&
            parsed.confidenceLevel == ConfidenceLevel.HIGH &&
            canAutoSaveType &&
            resolvedAccountId.isNotBlank()

        if (shouldAutoSave) {
            val noteText = buildString {
                append(parsed.merchant)
                if (!parsed.accountHint.isNullOrBlank()) {
                    append(" (")
                    append(parsed.accountHint)
                    append(")")
                }
                if (!parsed.referenceId.isNullOrBlank()) {
                    append(" • Ref ")
                    append(parsed.referenceId)
                }
                append(" • Auto-detected")
            }
            val saveRes = spendWiseRepository.saveTransaction(
                userId = userId,
                existingId = null,
                type = parsed.type,
                amount = parsed.amount,
                currency = SupportedCurrency.fromCode(parsed.currency).code,
                categoryId = parsed.suggestedCategoryId,
                categoryName = parsed.suggestedCategoryName,
                note = noteText,
                paymentMethod = parsed.paymentMethod,
                receiptUri = null,
                transactionDateMillis = parsed.timestampMillis,
                accountId = resolvedAccountId
            )
            val savedTxId = saveRes.getOrNull()
            if (savedTxId != null) {
                dao.upsertNotificationFingerprint(
                    NotificationFingerprintEntity(
                        fingerprint = fingerprint,
                        userId = userId,
                        sourcePackage = sourcePackage,
                        amount = parsed.amount,
                        currency = parsed.currency,
                        type = parsed.type.value,
                        merchantNormalized = normalizedMerchant,
                        timestampBucket = timestampBucket(parsed.timestampMillis),
                        linkedTransactionId = savedTxId,
                        createdAtMillis = now
                    )
                )
                dao.upsertDetectedTransaction(
                    DetectedTransactionEntity(
                        id = detectedId,
                        userId = userId,
                        sourcePackage = sourcePackage,
                        sourceAppName = sourceAppName,
                        type = parsed.type.value,
                        amount = parsed.amount,
                        currency = parsed.currency,
                        merchant = parsed.merchant,
                        accountHint = parsed.accountHint,
                        suggestedAccountId = resolvedAccountId,
                        suggestedCategoryId = parsed.suggestedCategoryId,
                        suggestedCategoryName = parsed.suggestedCategoryName,
                        paymentMethod = parsed.paymentMethod,
                        confidenceScore = parsed.confidenceScore,
                        confidenceLevel = parsed.confidenceLevel.name,
                        status = "AUTO_SAVED",
                        linkedTransactionId = savedTxId,
                        fingerprint = fingerprint,
                        detectedAtMillis = now,
                        notificationTimestampMillis = parsed.timestampMillis,
                        sanitizedSummary = parsed.sanitizedSummary
                    )
                )
                return@withContext DetectionProcessResult(
                    outcome = DetectionOutcome.AUTO_SAVED,
                    detectedId = detectedId,
                    linkedTransactionId = savedTxId
                )
            }
        }

        if (!settings.queueUncertainForReview && parsed.confidenceLevel != ConfidenceLevel.HIGH) {
            return@withContext DetectionProcessResult(DetectionOutcome.IGNORED)
        }

        // Queue for user review WITHOUT modifying confirmed balances or analytics
        dao.upsertNotificationFingerprint(
            NotificationFingerprintEntity(
                fingerprint = fingerprint,
                userId = userId,
                sourcePackage = sourcePackage,
                amount = parsed.amount,
                currency = parsed.currency,
                type = parsed.type.value,
                merchantNormalized = normalizedMerchant,
                timestampBucket = timestampBucket(parsed.timestampMillis),
                linkedTransactionId = null,
                createdAtMillis = now
            )
        )
        dao.upsertDetectedTransaction(
            DetectedTransactionEntity(
                id = detectedId,
                userId = userId,
                sourcePackage = sourcePackage,
                sourceAppName = sourceAppName,
                type = parsed.type.value,
                amount = parsed.amount,
                currency = parsed.currency,
                merchant = parsed.merchant,
                accountHint = parsed.accountHint,
                suggestedAccountId = resolvedAccountId,
                suggestedCategoryId = parsed.suggestedCategoryId,
                suggestedCategoryName = parsed.suggestedCategoryName,
                paymentMethod = parsed.paymentMethod,
                confidenceScore = parsed.confidenceScore,
                confidenceLevel = parsed.confidenceLevel.name,
                status = "PENDING_REVIEW",
                linkedTransactionId = null,
                fingerprint = fingerprint,
                detectedAtMillis = now,
                notificationTimestampMillis = parsed.timestampMillis,
                sanitizedSummary = parsed.sanitizedSummary
            )
        )

        if (appContext != null && settings.pendingReviewAlertsEnabled) {
            NotificationChannels.postNotification(
                context = appContext,
                channelId = NotificationChannels.CHANNEL_ACCOUNT_ALERTS,
                notificationId = detectedId.hashCode(),
                title = "Detected Transaction Needs Review",
                message = "${currencyManager.format(parsed.amount, parsed.currency)} at ${parsed.merchant} ($sourceAppName)"
            )
        }

        DetectionProcessResult(
            outcome = DetectionOutcome.QUEUED_FOR_REVIEW,
            detectedId = detectedId
        )
    }

    suspend fun approveDetection(
        userId: String,
        detectionId: String,
        accountId: String,
        categoryId: String,
        categoryName: String,
        type: TransactionType? = null,
        amount: Double? = null,
        merchantNote: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val item = dao.getDetectedTransactionById(detectionId)
            ?: return@withContext Result.failure(IllegalStateException("Detected transaction not found."))
        if (item.linkedTransactionId != null && (item.status == "APPROVED" || item.status == "AUTO_SAVED")) {
            return@withContext Result.success(item.linkedTransactionId)
        }
        val finalType = type ?: TransactionType.fromRaw(item.type)
        val finalAmount = amount?.takeIf { it > 0.0 } ?: item.amount
        val finalNote = merchantNote?.takeIf { it.isNotBlank() } ?: buildString {
            append(item.merchant)
            if (!item.accountHint.isNullOrBlank()) append(" (${item.accountHint})")
            append(" • Verified")
        }

        val saveRes = spendWiseRepository.saveTransaction(
            userId = userId,
            existingId = null,
            type = finalType,
            amount = finalAmount,
            currency = item.currency,
            categoryId = categoryId,
            categoryName = categoryName,
            note = finalNote,
            paymentMethod = item.paymentMethod,
            receiptUri = null,
            transactionDateMillis = item.notificationTimestampMillis,
            accountId = accountId.ifBlank { item.suggestedAccountId }
        )
        saveRes.onSuccess { txId ->
            dao.upsertDetectedTransaction(
                item.copy(
                    status = "APPROVED",
                    linkedTransactionId = txId,
                    suggestedAccountId = accountId.ifBlank { item.suggestedAccountId },
                    suggestedCategoryId = categoryId,
                    suggestedCategoryName = categoryName,
                    amount = finalAmount,
                    type = finalType.value
                )
            )
            dao.getNotificationFingerprint(item.fingerprint)?.let { fp ->
                dao.upsertNotificationFingerprint(fp.copy(linkedTransactionId = txId))
            }
        }
    }

    suspend fun rejectDetection(detectionId: String) = withContext(Dispatchers.IO) {
        val item = dao.getDetectedTransactionById(detectionId) ?: return@withContext
        dao.upsertDetectedTransaction(item.copy(status = "REJECTED"))
    }

    suspend fun markAsDuplicate(detectionId: String) = withContext(Dispatchers.IO) {
        val item = dao.getDetectedTransactionById(detectionId) ?: return@withContext
        dao.upsertDetectedTransaction(item.copy(status = "DUPLICATE"))
    }

    suspend fun deleteDetection(detectionId: String) = withContext(Dispatchers.IO) {
        dao.deleteDetectedTransactionById(detectionId)
    }

    private suspend fun resolveTargetAccountId(
        userId: String,
        sourceConfig: NotificationSourceConfigEntity?,
        parsed: ParsedNotificationResult
    ): String {
        val activeAccounts = dao.getActiveAccountsSync(userId).filter { !it.archived && !it.deleted }
        sourceConfig?.defaultAccountId?.let { mappedId ->
            if (activeAccounts.any { it.id == mappedId }) return mappedId
        }
        val digits = parsed.accountHint?.takeLast(4)
        if (!digits.isNullOrBlank()) {
            activeAccounts.firstOrNull {
                it.name.contains(digits) || (it.description?.contains(digits) == true)
            }?.let { return it.id }
        }
        activeAccounts.firstOrNull { it.currency.equals(parsed.currency, ignoreCase = true) }
            ?.let { return it.id }
        return activeAccounts.firstOrNull()?.id ?: DEFAULT_ACCOUNT_ID
    }

    companion object {
        fun timestampBucket(timestampMillis: Long): Long = timestampMillis / (5L * 60_000L)

        fun normalizeMerchant(merchant: String): String =
            merchant.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "").take(32)

        fun buildFingerprint(
            userId: String,
            sourcePackage: String,
            amount: Double,
            currency: String,
            type: TransactionType,
            accountHint: String?,
            merchantNormalized: String,
            timestampMillis: Long,
            referenceId: String? = null
        ): String {
            val amountNorm = String.format(Locale.US, "%.2f", amount)
            val accNorm = accountHint?.takeLast(4).orEmpty()
            val bucket = timestampBucket(timestampMillis)
            val cleanRef = referenceId?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
            val payload = if (cleanRef != null) {
                "$userId|$sourcePackage|$amountNorm|${currency.uppercase(Locale.US)}|${type.value}|ref:$cleanRef"
            } else {
                "$userId|$sourcePackage|$amountNorm|${currency.uppercase(Locale.US)}|${type.value}|$accNorm|$merchantNormalized|$bucket"
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

package com.example.notifications.reader

import android.content.Context
import com.example.data.currency.CurrencyFormatter
import com.example.data.currency.CurrencyManager
import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.DetectedTransactionEntity
import com.example.data.local.NotificationFingerprintEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.local.SmsSenderMappingEntity
import com.example.data.local.SpendWiseDao
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import com.example.data.remote.SpendWiseRepository
import com.example.notifications.NotificationChannels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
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

    suspend fun saveNotificationSource(source: NotificationSourceConfigEntity) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dao.upsertNotificationSource(
            source.copy(
                id = source.id.ifBlank { "${source.userId}|${source.packageName.trim()}" },
                packageName = source.packageName.trim(),
                displayName = source.displayName.trim().ifBlank { NotificationSourceCatalog.resolveDisplayName(source.packageName.trim()) },
                expectedCurrency = SupportedCurrency.fromCode(source.expectedCurrency).code,
                createdAtMillis = if (source.createdAtMillis > 0L) source.createdAtMillis else now,
                updatedAtMillis = now
            )
        )
    }

    suspend fun deleteNotificationSource(sourceId: String) = withContext(Dispatchers.IO) {
        dao.deleteNotificationSourceById(sourceId)
    }

    fun observeSmsSenderMappings(userId: String): Flow<List<SmsSenderMappingEntity>> =
        dao.observeSmsSenderMappings(userId)

    suspend fun saveSmsSenderMapping(mapping: SmsSenderMappingEntity) = withContext(Dispatchers.IO) {
        val normSender = SmsSenderMatcher.normalizeSenderName(mapping.senderName)
        val existingByName = dao.getSmsSenderMappingByName(mapping.userId, normSender)
        val now = System.currentTimeMillis()
        val effectiveId = when {
            existingByName != null && existingByName.id != mapping.id -> existingByName.id
            mapping.id.isNotBlank() -> mapping.id
            else -> "sms_${UUID.randomUUID()}"
        }
        dao.upsertSmsSenderMapping(
            mapping.copy(
                id = effectiveId,
                senderName = normSender,
                createdAtMillis = when {
                    mapping.createdAtMillis > 0L -> mapping.createdAtMillis
                    existingByName != null && existingByName.createdAtMillis > 0L -> existingByName.createdAtMillis
                    else -> now
                },
                updatedAtMillis = now
            )
        )
    }

    suspend fun toggleSmsSenderMapping(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        dao.setSmsSenderMappingEnabled(id, enabled, System.currentTimeMillis())
    }

    suspend fun deleteSmsSenderMapping(id: String) = withContext(Dispatchers.IO) {
        dao.deleteSmsSenderMappingById(id)
    }

    suspend fun exportReviewHistoryCsv(userId: String): String = withContext(Dispatchers.IO) {
        val rows = dao.getDetectedTransactionsSync(userId)
        val accounts = dao.getAllAccountsRaw(userId).associateBy { it.id }
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        buildString {
            appendLine("Detected At,Source App,Package,Type,Amount,Currency,Merchant,Linked Account,Category,Confidence,Status,Reference ID")
            for (item in rows) {
                val accName = accounts[item.suggestedAccountId]?.name ?: item.suggestedAccountId
                val cols = listOf(
                    fmt.format(Date(item.detectedAtMillis)),
                    item.sourceAppName,
                    item.sourcePackage,
                    item.type,
                    String.format(Locale.US, "%.2f", item.amount),
                    item.currency,
                    item.merchant,
                    accName,
                    item.suggestedCategoryName,
                    "${(item.confidenceScore * 100).toInt()}%",
                    item.status,
                    item.referenceId.orEmpty()
                )
                appendLine(cols.joinToString(",") { escapeCsv(it) })
            }
        }
    }

    private fun escapeCsv(value: String): String {
        val clean = value.replace("\r", " ").replace("\n", " ")
        return if (clean.contains(',') || clean.contains('"')) {
            "\"${clean.replace("\"", "\"\"")}\""
        } else clean
    }

    /**
     * Runs the exact real source-matching, parser, account-mapping, and dedup pipeline
     * in dry-run diagnostic mode (zero DB writes, zero raw text returned in diagnostic output).
     */
    suspend fun analyzeDiagnosticTest(
        userId: String,
        packageName: String,
        title: String,
        body: String,
        listenerAccessEnabled: Boolean,
        fallbackCurrency: String = DEFAULT_BASE_CURRENCY,
        requireAccessForLive: Boolean = false
    ): NotificationRecognitionDiagnostic = withContext(Dispatchers.IO) {
        val cleanPkg = packageName.trim()
        val sourceConfig = dao.getNotificationSourceByPackage(userId, cleanPkg)
        val sourceMatched = sourceConfig != null && sourceConfig.enabled
        val resolvedSourceName = sourceConfig?.displayName
            ?: NotificationSourceCatalog.defaultSources.firstOrNull { it.packageName == cleanPkg }?.displayName
            ?: cleanPkg.ifBlank { "Unknown App" }

        if (requireAccessForLive && !listenerAccessEnabled) {
            return@withContext NotificationRecognitionDiagnostic(
                status = NotificationRecognitionStatus.NOTIFICATION_ACCESS_DISABLED,
                sourcePackage = cleanPkg,
                sourceName = resolvedSourceName,
                sourceMatched = sourceMatched,
                accountMatched = false,
                transactionDetected = false,
                failureReason = "Notification Access is disabled in Android Settings."
            )
        }

        if (cleanPkg.isBlank()) {
            return@withContext NotificationRecognitionDiagnostic(
                status = NotificationRecognitionStatus.UNSUPPORTED_APPLICATION,
                sourcePackage = cleanPkg,
                sourceName = "Unknown App",
                sourceMatched = false,
                accountMatched = false,
                transactionDetected = false,
                failureReason = "Application package name is empty."
            )
        }

        val knownCatalog = NotificationSourceCatalog.defaultSources.any { it.packageName == cleanPkg }
        val templates = dao.getEnabledBankParserTemplatesSync(userId)
        val parsed = TransactionNotificationParser.parseWithSourceConfig(
            packageName = cleanPkg,
            sourceConfig = sourceConfig,
            appDisplayName = resolvedSourceName,
            title = title,
            body = body,
            templates = templates,
            timestampMillis = System.currentTimeMillis(),
            fallbackCurrency = fallbackCurrency
        )

        if (!parsed.isTransaction) {
            val status = when {
                sourceConfig == null && !knownCatalog -> NotificationRecognitionStatus.SOURCE_NOT_CONFIGURED
                sourceConfig != null && !sourceConfig.enabled -> NotificationRecognitionStatus.UNSUPPORTED_APPLICATION
                parsed.failureStatus != null -> parsed.failureStatus
                else -> NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED
            }
            return@withContext NotificationRecognitionDiagnostic(
                status = status,
                sourcePackage = cleanPkg,
                sourceName = resolvedSourceName,
                sourceMatched = sourceMatched,
                accountMatched = false,
                transactionDetected = false,
                amountExtracted = parsed.amount.takeIf { it > 0.0 },
                currency = parsed.currency,
                failureReason = parsed.ignoreReason ?: status.label,
                parserSummary = status.label,
                parsedResult = parsed
            )
        }

        val resolvedAccId = resolveTargetAccountId(userId, sourceConfig, parsed)
        val activeAccounts = dao.getActiveAccountsSync(userId).filter { !it.deleted }
        val linkedAccName = activeAccounts.firstOrNull { it.id == resolvedAccId }?.name.orEmpty()
        val accountMatched = linkedAccName.isNotBlank()

        val normMerchant = normalizeMerchant(parsed.merchant)
        val fingerprint = buildFingerprint(
            userId = userId,
            sourcePackage = cleanPkg,
            amount = parsed.amount,
            currency = parsed.currency,
            type = parsed.type,
            accountHint = parsed.accountHint,
            merchantNormalized = normMerchant,
            timestampMillis = parsed.timestampMillis,
            referenceId = parsed.referenceId
        )
        val refDup = !parsed.referenceId.isNullOrBlank() &&
            dao.getDetectedByReferenceId(userId, parsed.referenceId, parsed.amount, parsed.currency) != null
        val fpDup = dao.getNotificationFingerprint(fingerprint) != null ||
            dao.getDetectedByFingerprint(userId, fingerprint) != null
        val isDuplicate = refDup || fpDup

        val finalStatus = when {
            sourceConfig == null && !knownCatalog -> NotificationRecognitionStatus.SOURCE_NOT_CONFIGURED
            sourceConfig != null && !sourceConfig.enabled -> NotificationRecognitionStatus.UNSUPPORTED_APPLICATION
            isDuplicate -> NotificationRecognitionStatus.DUPLICATE_NOTIFICATION
            parsed.failureStatus == NotificationRecognitionStatus.AMBIGUOUS_TRANSACTION ->
                NotificationRecognitionStatus.AMBIGUOUS_TRANSACTION
            else -> NotificationRecognitionStatus.ADDED_TO_REVIEW
        }

        NotificationRecognitionDiagnostic(
            status = finalStatus,
            sourcePackage = cleanPkg,
            sourceName = resolvedSourceName,
            sourceMatched = sourceMatched,
            accountMatched = accountMatched,
            linkedAccountName = linkedAccName,
            transactionDetected = true,
            amountExtracted = parsed.amount,
            currency = parsed.currency,
            transactionType = parsed.type.label,
            isDuplicate = isDuplicate,
            reviewStatus = if (isDuplicate) "Skipped (Duplicate)" else "Ready for Review",
            failureReason = if (isDuplicate) "Matching reference or fingerprint already exists." else "",
            parserSummary = "${parsed.type.label} • ${CurrencyFormatter.format(parsed.amount, parsed.currency)} • ${parsed.merchant}",
            parsedResult = parsed
        )
    }

    /**
     * Play-policy compliant entry point for shared/pasted bank alert text.
     * Enforces Pending Review first so users always verify before committing to the ledger.
     */
    suspend fun ingestSharedOrPastedText(
        userId: String,
        sourceLabel: String,
        rawText: String,
        fallbackCurrency: String = DEFAULT_BASE_CURRENCY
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
        forcePendingReview: Boolean = false,
        notificationKey: String? = null,
        explicitAccountId: String? = null,
        sourceConfigIdOverride: String? = null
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
            ?: dao.getNotificationSourceByPackage(userId, sourcePackage)
        if (sourceConfig != null && !sourceConfig.enabled) {
            return@withContext DetectionProcessResult(DetectionOutcome.IGNORED)
        }

        val cleanKey = notificationKey?.trim()?.takeIf { it.isNotBlank() }
        // 0. Notification key check (prevents repost/update duplicates without affecting distinct alerts)
        if (cleanKey != null) {
            val existingByKey = dao.getDetectedByNotificationKey(userId, cleanKey)
            if (existingByKey != null &&
                abs(existingByKey.amount - parsed.amount) <= 0.01 &&
                existingByKey.currency.equals(parsed.currency, ignoreCase = true)
            ) {
                return@withContext DetectionProcessResult(
                    outcome = DetectionOutcome.DUPLICATE_SKIPPED,
                    detectedId = existingByKey.id,
                    linkedTransactionId = existingByKey.linkedTransactionId
                )
            }
        }

        // 1. Reference ID exact check (strongest bank dedup signal; prevents false collisions on same-amount txs with different refs)
        val cleanRef = parsed.referenceId?.trim()?.takeIf { it.isNotBlank() }
        if (cleanRef != null) {
            val existingByRef = dao.getDetectedByReferenceId(userId, cleanRef, parsed.amount, parsed.currency)
            if (existingByRef != null) {
                return@withContext DetectionProcessResult(
                    outcome = DetectionOutcome.DUPLICATE_SKIPPED,
                    detectedId = existingByRef.id,
                    linkedTransactionId = existingByRef.linkedTransactionId
                )
            }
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
            referenceId = cleanRef
        )

        // 2. Fingerprint duplicate check (reposted notifications, restarts, re-notifications)
        val existingFp = dao.getNotificationFingerprint(fingerprint)
        val existingDetected = dao.getDetectedByFingerprint(userId, fingerprint)
        if (existingFp != null || existingDetected != null) {
            return@withContext DetectionProcessResult(
                outcome = DetectionOutcome.DUPLICATE_SKIPPED,
                detectedId = existingDetected?.id,
                linkedTransactionId = existingFp?.linkedTransactionId
            )
        }

        // 3. Check existing confirmed ledger transactions within +/- 10 minutes (manual entry overlap)
        val windowStart = parsed.timestampMillis - 10L * 60_000L
        val windowEnd = parsed.timestampMillis + 10L * 60_000L
        val nearbyTxs = dao.getTransactionsInWindow(userId, windowStart, windowEnd)
        val ledgerMatch = nearbyTxs.firstOrNull { tx ->
            if (tx.deleted ||
                !tx.type.equals(parsed.type.value, ignoreCase = true) ||
                !tx.currency.equals(parsed.currency, ignoreCase = true) ||
                abs(tx.amount - parsed.amount) > 0.01
            ) return@firstOrNull false
            // If both carry a distinct reference ID, they are two legitimate same-amount transactions!
            if (cleanRef != null && !tx.note.isNullOrBlank() && tx.note.contains("Ref ", ignoreCase = true)) {
                return@firstOrNull tx.note.contains(cleanRef, ignoreCase = true)
            }
            (cleanRef != null && tx.note?.contains(cleanRef, ignoreCase = true) == true) ||
                (normalizedMerchant.isNotBlank() && tx.note?.lowercase(Locale.US)?.contains(normalizedMerchant.take(6)) == true) ||
                abs(tx.transactionDateMillis - parsed.timestampMillis) <= 3L * 60_000L
        }

        val resolvedAccountId = explicitAccountId
            ?.takeIf { it.isNotBlank() && dao.getAccountById(it)?.deleted == false }
            ?: resolveTargetAccountId(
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
                    sanitizedSummary = "${parsed.sanitizedSummary} • Matched existing entry",
                    notificationKey = cleanKey,
                    sourceConfigId = sourceConfigIdOverride ?: sourceConfig?.id,
                    referenceId = cleanRef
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
                        sanitizedSummary = parsed.sanitizedSummary,
                        notificationKey = cleanKey,
                        sourceConfigId = sourceConfig?.id,
                        referenceId = cleanRef
                    )
                )
                sourceConfig?.id?.let { dao.recordSourceDetection(it, now) }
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
                sanitizedSummary = parsed.sanitizedSummary,
                notificationKey = cleanKey,
                sourceConfigId = sourceConfig?.id,
                referenceId = cleanRef
            )
        )
        sourceConfig?.id?.let { dao.recordSourceDetection(it, now) }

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
        currency: String? = null,
        transactionDateMillis: Long? = null,
        merchantNote: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val item = dao.getDetectedTransactionById(detectionId)
            ?: return@withContext Result.failure(IllegalStateException("Detected transaction not found."))
        if (item.linkedTransactionId != null && (item.status == "APPROVED" || item.status == "AUTO_SAVED")) {
            return@withContext Result.success(item.linkedTransactionId)
        }
        val finalType = type ?: TransactionType.fromRaw(item.type)
        val finalAmount = amount?.takeIf { it > 0.0 } ?: item.amount
        val finalCurrency = currency?.takeIf { SupportedCurrency.isSupported(it) }?.uppercase(Locale.US) ?: item.currency
        val finalDateMillis = transactionDateMillis?.takeIf { it > 0L } ?: item.notificationTimestampMillis
        val finalNote = merchantNote?.takeIf { it.isNotBlank() } ?: buildString {
            append(item.merchant)
            if (!item.accountHint.isNullOrBlank()) append(" (${item.accountHint})")
            if (!item.referenceId.isNullOrBlank()) append(" • Ref ${item.referenceId}")
            append(" • Verified")
        }

        val saveRes = spendWiseRepository.saveTransaction(
            userId = userId,
            existingId = null,
            type = finalType,
            amount = finalAmount,
            currency = finalCurrency,
            categoryId = categoryId,
            categoryName = categoryName,
            note = finalNote,
            paymentMethod = item.paymentMethod,
            receiptUri = null,
            transactionDateMillis = finalDateMillis,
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
                    currency = finalCurrency,
                    notificationTimestampMillis = finalDateMillis,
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

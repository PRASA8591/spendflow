package com.example.notifications.reader

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.R
import com.example.data.currency.CurrencyFormatter
import com.example.data.currency.CurrencyManager
import com.example.data.local.PreferencesStore
import com.example.data.local.SanitizedReaderDiagnostics
import com.example.data.local.SpendWiseDatabase
import com.example.data.model.SupportedCurrency
import com.example.data.remote.NetworkMonitor
import com.example.data.remote.SpendWiseRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure filter helper so unit & Robolectric tests can verify OS notification noise,
 * ongoing event, group summary, and privacy safeguards deterministically.
 */
object NotificationListenerFilter {
    private val IGNORED_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.vending",
        "com.google.android.gms",
        "com.google.android.packageinstaller"
    )

    private val IGNORED_CATEGORIES = setOf(
        Notification.CATEGORY_ALARM,
        Notification.CATEGORY_CALL,
        Notification.CATEGORY_NAVIGATION,
        Notification.CATEGORY_PROGRESS,
        Notification.CATEGORY_SERVICE,
        Notification.CATEGORY_STOPWATCH,
        Notification.CATEGORY_SYSTEM,
        Notification.CATEGORY_TRANSPORT
    )

    fun shouldInspectNotification(
        sourcePackage: String?,
        selfPackage: String,
        flags: Int,
        category: String?,
        title: String,
        body: String
    ): Boolean {
        val pkg = sourcePackage?.trim().orEmpty()
        if (pkg.isBlank() || pkg == selfPackage) return false
        if (pkg in IGNORED_PACKAGES) return false
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return false
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return false
        if (!category.isNullOrBlank() && category in IGNORED_CATEGORIES) return false

        val combinedLength = title.trim().length + body.trim().length
        return combinedLength >= 6
    }

    fun resolveAppDisplayName(
        packageManager: PackageManager?,
        packageName: String
    ): String {
        val catalogMatch = NotificationSourceCatalog.defaultSources
            .firstOrNull { it.packageName == packageName }
            ?.displayName
        if (!catalogMatch.isNullOrBlank()) return catalogMatch

        if (packageManager != null) {
            val label = runCatching {
                val appInfo = packageManager.getApplicationInfo(packageName, 0)
                packageManager.getApplicationLabel(appInfo).toString()
            }.getOrNull()?.takeIf { it.isNotBlank() }
            if (label != null) return label
        }

        return NotificationSourceCatalog.resolveDisplayName(packageName)
    }
}

/**
 * Opt-in Play-policy compliant Android NotificationListenerService.
 * Only inspects posted notifications when explicitly enabled by the user in Android
 * Notification Access Settings AND Smart Bank Reader is turned on.
 *
 * Processing runs strictly off the main thread. Raw notification content never leaves the device,
 * is never written to diagnostic logs, and is never sent to Firestore or AI.
 */
class SpendFlowNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Bounded in-memory signature tracker for notification updates (key -> sanitized hash)
    private val activeNotificationSignatures = ConcurrentHashMap<String, Int>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        val appCtx = applicationContext
        serviceScope.launch {
            runCatching { PreferencesStore(appCtx).setListenerConnected(true) }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        val appCtx = applicationContext
        serviceScope.launch {
            runCatching { PreferencesStore(appCtx).setListenerConnected(false) }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        activeNotificationSignatures.remove(key)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val notification = posted.notification ?: return
        val extras = notification.extras

        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val normalText = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val body = listOf(
            bigText.ifBlank { normalText },
            subText
        ).filter { it.isNotBlank() }.joinToString(" ")

        if (!NotificationListenerFilter.shouldInspectNotification(
                sourcePackage = posted.packageName,
                selfPackage = packageName,
                flags = notification.flags,
                category = notification.category,
                title = title,
                body = body
            )
        ) {
            return
        }

        // Skip identical re-posted updates on the same notification key
        val notifKey = posted.key.orEmpty().ifBlank { "${posted.packageName}|${posted.id}|${posted.postTime}" }
        val payloadHash = (title + "|" + body).hashCode()
        if (activeNotificationSignatures[notifKey] == payloadHash) {
            return
        }
        if (activeNotificationSignatures.size > 256) {
            activeNotificationSignatures.clear()
        }
        activeNotificationSignatures[notifKey] = payloadHash

        val appCtx = applicationContext
        val postedAtMillis = posted.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val sourcePkg = posted.packageName
        val appLabel = NotificationListenerFilter.resolveAppDisplayName(appCtx.packageManager, sourcePkg)

        serviceScope.launch {
            runCatching {
                val prefs = PreferencesStore(appCtx)
                val activeUid = prefs.activeUserId.first()?.takeIf { it.isNotBlank() }
                    ?: runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
                if (activeUid.isNullOrBlank()) return@launch

                val db = SpendWiseDatabase.getInstance(appCtx)
                val dao = db.spendWiseDao()
                val settings = dao.getNotificationSettings(activeUid) ?: return@launch
                if (!settings.smartDetectionEnabled) return@launch

                val sourceConfig = dao.getNotificationSourceById("$activeUid|$sourcePkg")
                    ?: dao.getNotificationSourceByPackage(activeUid, sourcePkg)
                val enabledSmsMappings = dao.getEnabledSmsSenderMappingsSync(activeUid)
                val smsSenderMatch = SmsSenderMatcher.findMatchingMapping(title, enabledSmsMappings)

                val resolvedSourceName = when {
                    smsSenderMatch != null -> "SMS: ${SmsSenderMatcher.normalizeSenderName(smsSenderMatch.senderName)}"
                    sourceConfig?.displayName?.isNotBlank() == true -> sourceConfig.displayName
                    else -> appLabel
                }
                val sourceMatched = smsSenderMatch != null || (sourceConfig != null && sourceConfig.enabled)

                if (smsSenderMatch == null && sourceConfig != null && !sourceConfig.enabled) {
                    prefs.saveSanitizedDiagnostics(
                        SanitizedReaderDiagnostics(
                            listenerConnected = true,
                            lastReceivedAtMillis = postedAtMillis,
                            lastAppPackage = sourcePkg,
                            lastSourceName = resolvedSourceName,
                            sourceMatched = false,
                            accountMatched = false,
                            transactionDetected = false,
                            lastStatus = NotificationRecognitionStatus.UNSUPPORTED_APPLICATION.label,
                            lastParserResult = "Source disabled by user",
                            lastFailureReason = "Source is disabled in Notification Source Mapping"
                        )
                    )
                    return@launch
                }

                val profile = dao.getProfile(activeUid)
                val fallbackCurrency = SupportedCurrency.fromCode(profile?.baseCurrency).code
                val templates = dao.getEnabledBankParserTemplatesSync(activeUid)

                val parsed = if (smsSenderMatch != null) {
                    SmsSenderMatcher.parseConfiguredSms(
                        mapping = smsSenderMatch,
                        body = body,
                        templates = templates,
                        timestampMillis = postedAtMillis,
                        fallbackCurrency = fallbackCurrency
                    )
                } else {
                    TransactionNotificationParser.parseWithSourceConfig(
                        packageName = sourcePkg,
                        sourceConfig = sourceConfig,
                        appDisplayName = resolvedSourceName,
                        title = title,
                        body = body,
                        templates = templates,
                        timestampMillis = postedAtMillis,
                        fallbackCurrency = fallbackCurrency
                    )
                }

                if (!parsed.isTransaction) {
                    val failStatus = parsed.failureStatus
                        ?: if (sourceConfig == null && NotificationSourceCatalog.defaultSources.none { it.packageName == sourcePkg }) {
                            NotificationRecognitionStatus.SOURCE_NOT_CONFIGURED
                        } else {
                            NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED
                        }
                    // Only overwrite diagnostics for configured/known financial sources so chat apps don't drown bank diagnostics
                    if (sourceMatched || NotificationSourceCatalog.financialPackageHints.any { sourcePkg.lowercase().contains(it) }) {
                        prefs.saveSanitizedDiagnostics(
                            SanitizedReaderDiagnostics(
                                listenerConnected = true,
                                lastReceivedAtMillis = postedAtMillis,
                                lastAppPackage = sourcePkg,
                                lastSourceName = resolvedSourceName,
                                sourceMatched = sourceMatched,
                                accountMatched = smsSenderMatch != null,
                                transactionDetected = false,
                                amountExtracted = if (parsed.amount > 0.0) parsed.amount.toString() else "",
                                currency = parsed.currency,
                                lastStatus = failStatus.label,
                                lastParserResult = failStatus.label,
                                lastFailureReason = parsed.ignoreReason ?: failStatus.label
                            )
                        )
                    }
                    return@launch
                }

                val networkMonitor = NetworkMonitor(appCtx)
                val currencyManager = CurrencyManager(prefs, serviceScope)
                val firestoreDb = FirebaseFirestore.getInstance(appCtx.getString(R.string.firestore_database_id))
                val repository = SpendWiseRepository(
                    db = firestoreDb,
                    dao = dao,
                    preferencesStore = prefs,
                    networkMonitor = networkMonitor,
                    auth = Firebase.auth,
                    currencyManager = currencyManager,
                    appContext = appCtx
                )
                val detectedRepo = DetectedTransactionRepository(
                    dao = dao,
                    spendWiseRepository = repository,
                    currencyManager = currencyManager,
                    appContext = appCtx
                )
                try {
                    val effectivePkg = smsSenderMatch?.let {
                        SmsSenderMatcher.buildSmsSourcePackage(it.senderName)
                    } ?: sourcePkg
                    val effectiveKey = smsSenderMatch?.let {
                        SmsSenderMatcher.buildSmsDedupKey(it.senderName, body, postedAtMillis)
                    } ?: notifKey

                    // Always route real notifications to Review so users verify account, amount, currency & date
                    val result = detectedRepo.processParsedNotification(
                        userId = activeUid,
                        sourcePackage = effectivePkg,
                        sourceAppName = resolvedSourceName,
                        parsed = parsed,
                        respectSettingsGate = true,
                        forcePendingReview = true,
                        notificationKey = effectiveKey,
                        explicitAccountId = smsSenderMatch?.linkedAccountId,
                        sourceConfigIdOverride = smsSenderMatch?.id
                    )
                    if (smsSenderMatch != null &&
                        result.outcome != DetectionOutcome.DUPLICATE_SKIPPED &&
                        result.outcome != DetectionOutcome.IGNORED
                    ) {
                        dao.recordSmsSenderDetection(smsSenderMatch.id, postedAtMillis)
                    }
                    val linkedAccId = smsSenderMatch?.linkedAccountId
                        ?: result.detectedId?.let { dao.getDetectedTransactionById(it)?.suggestedAccountId }
                        ?: sourceConfig?.defaultAccountId
                    val linkedAccName = linkedAccId?.let { dao.getAccountById(it)?.name }.orEmpty()

                    val isDup = result.outcome == DetectionOutcome.DUPLICATE_SKIPPED
                    val statusLabel = when (result.outcome) {
                        DetectionOutcome.QUEUED_FOR_REVIEW -> NotificationRecognitionStatus.ADDED_TO_REVIEW.label
                        DetectionOutcome.AUTO_SAVED -> NotificationRecognitionStatus.AUTO_SAVED.label
                        DetectionOutcome.DUPLICATE_SKIPPED -> NotificationRecognitionStatus.DUPLICATE_NOTIFICATION.label
                        DetectionOutcome.IGNORED -> NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED.label
                    }
                    prefs.saveSanitizedDiagnostics(
                        SanitizedReaderDiagnostics(
                            listenerConnected = true,
                            lastReceivedAtMillis = postedAtMillis,
                            lastAppPackage = sourcePkg,
                            lastSourceName = resolvedSourceName,
                            sourceMatched = sourceMatched,
                            accountMatched = linkedAccName.isNotBlank(),
                            transactionDetected = true,
                            amountExtracted = CurrencyFormatter.format(parsed.amount, parsed.currency),
                            transactionType = parsed.type.label,
                            currency = parsed.currency,
                            duplicateDetected = isDup,
                            reviewStatus = when (result.outcome) {
                                DetectionOutcome.QUEUED_FOR_REVIEW -> "Pending Review"
                                DetectionOutcome.AUTO_SAVED -> "Auto-Saved"
                                DetectionOutcome.DUPLICATE_SKIPPED -> "Skipped (Duplicate)"
                                DetectionOutcome.IGNORED -> "Ignored"
                            },
                            lastStatus = statusLabel,
                            lastParserResult = "${parsed.type.label} • ${parsed.merchant}",
                            lastLinkedAccount = linkedAccName,
                            lastFailureReason = if (isDup) "Duplicate notification skipped safely" else ""
                        )
                    )
                } finally {
                    networkMonitor.release()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}

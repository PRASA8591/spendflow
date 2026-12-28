package com.example.notifications.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lightweight BroadcastReceiver for user-configured SMS Sender Name auto-detection.
 *
 * Play-policy & privacy notes:
 * - Uses only the runtime RECEIVE_SMS permission (no broad READ_SMS history scanning).
 * - Immediately ignores any sender not explicitly enabled in sms_sender_mappings.
 * - Executes parsing off the main thread using goAsync() with a strict timeout to prevent ANRs.
 * - Discards raw SMS text immediately after parsing; never stores OTPs or raw messages.
 * - Zero AI API calls. Ambiguous entries always route to the Review Queue.
 */
class SmsTransactionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }.getOrNull()
        if (messages.isNullOrEmpty()) return

        // Group multipart SMS segments belonging to the same sender
        val groupedBySender = linkedMapOf<String, Pair<StringBuilder, Long>>()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress ?: sms.originatingAddress ?: continue
            val body = sms.messageBody ?: continue
            val ts = sms.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
            val entry = groupedBySender.getOrPut(sender) { StringBuilder() to ts }
            entry.first.append(body)
        }
        if (groupedBySender.isEmpty()) return

        val appCtx = context.applicationContext
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val prefs = PreferencesStore(appCtx)
                    val activeUid = prefs.activeUserId.first()?.takeIf { it.isNotBlank() }
                        ?: runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
                    if (activeUid.isNullOrBlank()) return@withTimeoutOrNull

                    val db = SpendWiseDatabase.getInstance(appCtx)
                    val dao = db.spendWiseDao()
                    val enabledMappings = dao.getEnabledSmsSenderMappingsSync(activeUid)
                    if (enabledMappings.isEmpty()) return@withTimeoutOrNull

                    val profile = dao.getProfile(activeUid)
                    val fallbackCurrency = SupportedCurrency.fromCode(profile?.baseCurrency).code
                    val templates = dao.getEnabledBankParserTemplatesSync(activeUid)

                    val networkMonitor = NetworkMonitor(appCtx)
                    try {
                        val currencyManager = CurrencyManager(prefs, scope)
                        val firestoreDb = FirebaseFirestore.getInstance(
                            appCtx.getString(R.string.firestore_database_id)
                        )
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

                        for ((rawSender, payload) in groupedBySender) {
                            val mapping = SmsSenderMatcher.findMatchingMapping(rawSender, enabledMappings)
                                ?: continue // Strictly ignore unconfigured senders

                            val fullBody = payload.first.toString()
                            val timestampMillis = payload.second
                            val senderNorm = SmsSenderMatcher.normalizeSenderName(mapping.senderName)
                            val sourcePkg = SmsSenderMatcher.buildSmsSourcePackage(senderNorm)

                            val parsed = SmsSenderMatcher.parseConfiguredSms(
                                mapping = mapping,
                                body = fullBody,
                                templates = templates,
                                timestampMillis = timestampMillis,
                                fallbackCurrency = fallbackCurrency
                            )

                            if (!parsed.isTransaction) {
                                // Save only sanitized failure metadata — never raw SMS or OTP text
                                prefs.saveSanitizedDiagnostics(
                                    SanitizedReaderDiagnostics(
                                        listenerConnected = true,
                                        lastReceivedAtMillis = timestampMillis,
                                        lastAppPackage = sourcePkg,
                                        lastSourceName = "SMS: $senderNorm",
                                        sourceMatched = true,
                                        accountMatched = true,
                                        transactionDetected = false,
                                        lastStatus = (parsed.failureStatus
                                            ?: NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED).label,
                                        lastParserResult = "Ignored non-transaction SMS",
                                        lastFailureReason = parsed.ignoreReason ?: "Filtered safely"
                                    )
                                )
                                continue
                            }

                            val dedupKey = SmsSenderMatcher.buildSmsDedupKey(
                                senderName = senderNorm,
                                body = fullBody,
                                timestampMillis = timestampMillis
                            )
                            val result = detectedRepo.processParsedNotification(
                                userId = activeUid,
                                sourcePackage = sourcePkg,
                                sourceAppName = "SMS: $senderNorm",
                                parsed = parsed,
                                respectSettingsGate = false,
                                forcePendingReview = true,
                                notificationKey = dedupKey,
                                explicitAccountId = mapping.linkedAccountId,
                                sourceConfigIdOverride = mapping.id
                            )
                            if (result.outcome != DetectionOutcome.DUPLICATE_SKIPPED &&
                                result.outcome != DetectionOutcome.IGNORED
                            ) {
                                dao.recordSmsSenderDetection(mapping.id, timestampMillis)
                            }
                            val linkedAccName = dao.getAccountById(mapping.linkedAccountId)?.name.orEmpty()
                            val isDup = result.outcome == DetectionOutcome.DUPLICATE_SKIPPED
                            prefs.saveSanitizedDiagnostics(
                                SanitizedReaderDiagnostics(
                                    listenerConnected = true,
                                    lastReceivedAtMillis = timestampMillis,
                                    lastAppPackage = sourcePkg,
                                    lastSourceName = "SMS: $senderNorm",
                                    sourceMatched = true,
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
                                    lastStatus = when (result.outcome) {
                                        DetectionOutcome.QUEUED_FOR_REVIEW -> NotificationRecognitionStatus.ADDED_TO_REVIEW.label
                                        DetectionOutcome.AUTO_SAVED -> NotificationRecognitionStatus.AUTO_SAVED.label
                                        DetectionOutcome.DUPLICATE_SKIPPED -> NotificationRecognitionStatus.DUPLICATE_NOTIFICATION.label
                                        DetectionOutcome.IGNORED -> NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED.label
                                    },
                                    lastParserResult = "SMS ${parsed.type.label} • ${parsed.merchant}",
                                    lastLinkedAccount = linkedAccName,
                                    lastFailureReason = if (isDup) "Duplicate SMS skipped safely" else ""
                                )
                            )
                        }
                    } finally {
                        networkMonitor.release()
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

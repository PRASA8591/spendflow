package com.example.notifications.reader

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.R
import com.example.data.currency.CurrencyManager
import com.example.data.local.PreferencesStore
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
 * Raw notification content never leaves the device, is never logged, and never sent to Firestore or AI.
 */
class SpendFlowNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
                if (sourceConfig != null && !sourceConfig.enabled) return@launch

                val profile = dao.getProfile(activeUid)
                val fallbackCurrency = SupportedCurrency.fromCode(profile?.baseCurrency).code

                val templates = dao.getEnabledBankParserTemplatesSync(activeUid)
                val baseParsed = TransactionNotificationParser.parse(
                    packageName = sourcePkg,
                    appDisplayName = appLabel,
                    title = title,
                    body = body,
                    timestampMillis = postedAtMillis,
                    fallbackCurrency = fallbackCurrency
                )
                val finalParsed = if (baseParsed.isTransaction) {
                    baseParsed
                } else {
                    val combinedText = listOf(title.trim(), body.trim()).filter { it.isNotBlank() }.joinToString(" ")
                    TransactionNotificationParser.parseWithTemplates(
                        rawText = combinedText,
                        sourceLabel = appLabel,
                        templates = templates,
                        timestampMillis = postedAtMillis,
                        fallbackCurrency = fallbackCurrency
                    )
                }

                if (!finalParsed.isTransaction) return@launch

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
                    detectedRepo.processParsedNotification(
                        userId = activeUid,
                        sourcePackage = sourcePkg,
                        sourceAppName = appLabel,
                        parsed = finalParsed,
                        respectSettingsGate = true,
                        forcePendingReview = false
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

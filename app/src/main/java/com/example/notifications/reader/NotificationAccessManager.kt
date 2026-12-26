package com.example.notifications.reader

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.local.SpendWiseDao
import com.example.data.model.DEFAULT_BASE_CURRENCY

data class InstalledAppOption(
    val packageName: String,
    val appName: String,
    val isLikelyFinancial: Boolean
)

object NotificationSourceCatalog {
    data class DefaultSourceSpec(
        val packageName: String,
        val displayName: String,
        val categoryHint: String,
        val expectedCurrency: String = DEFAULT_BASE_CURRENCY,
        val defaultKeywords: String = ""
    )

    val defaultSources: List<DefaultSourceSpec> = listOf(
        DefaultSourceSpec(
            packageName = "share.manual.import",
            displayName = "Share-to-SpendFlow / Pasted Alert",
            categoryHint = "Manual Share",
            expectedCurrency = DEFAULT_BASE_CURRENCY
        ),
        // Configurable Sri Lankan Banking & Wallet Sources (actual package names customizable in UI)
        DefaultSourceSpec(
            packageName = "lk.combank.digital",
            displayName = "ComBank Digital",
            categoryHint = "Bank",
            expectedCurrency = "LKR",
            defaultKeywords = "combank,commercial bank,card,lkr,rs."
        ),
        DefaultSourceSpec(
            packageName = "lk.combank.epassbook",
            displayName = "Commercial Bank ePassbook",
            categoryHint = "Bank",
            expectedCurrency = "LKR",
            defaultKeywords = "epassbook,commercial bank,debited,credited,lkr"
        ),
        DefaultSourceSpec(
            packageName = "lk.boc.smartpassbook",
            displayName = "BOC SmartPassbook",
            categoryHint = "Bank",
            expectedCurrency = "LKR",
            defaultKeywords = "smartpassbook,boc,bank of ceylon,lkr,rs."
        ),
        DefaultSourceSpec(
            packageName = "lk.boc.bapp",
            displayName = "BOC B-App / SmartPay",
            categoryHint = "Bank",
            expectedCurrency = "LKR",
            defaultKeywords = "boc,smartpay,b-app,lkr"
        ),
        DefaultSourceSpec(
            packageName = "lk.sampath.vishwa",
            displayName = "Sampath Vishwa",
            categoryHint = "Bank",
            expectedCurrency = "LKR",
            defaultKeywords = "sampath,vishwa,lkr"
        ),
        DefaultSourceSpec(
            packageName = "lk.hnb.digital",
            displayName = "HNB Digital",
            categoryHint = "Bank",
            expectedCurrency = "LKR",
            defaultKeywords = "hnb,hatton national,lkr"
        ),
        DefaultSourceSpec(
            packageName = "lk.frimi",
            displayName = "FriMi",
            categoryHint = "Bank",
            expectedCurrency = "LKR",
            defaultKeywords = "frimi,lkr,rs."
        ),
        DefaultSourceSpec(
            packageName = "lk.dialog.genie",
            displayName = "Genie",
            categoryHint = "Wallet",
            expectedCurrency = "LKR",
            defaultKeywords = "genie,dialog,lkr"
        ),
        DefaultSourceSpec(
            packageName = "com.dialog.ezcash",
            displayName = "eZ Cash",
            categoryHint = "Wallet",
            expectedCurrency = "LKR",
            defaultKeywords = "ez cash,ezcash,lkr"
        ),
        // International Banks & Wallets
        DefaultSourceSpec("com.paypal.android.p2pmobile", "PayPal", "Wallet", "USD", "paypal,you sent,you received"),
        DefaultSourceSpec("com.transferwise.android", "Wise", "Payments", "USD", "wise,transfer,received,sent"),
        DefaultSourceSpec("com.revolut.revolut", "Revolut", "Bank", "EUR", "revolut,paid,received"),
        DefaultSourceSpec("com.google.android.apps.walletnfcrel", "Google Wallet", "Wallet", DEFAULT_BASE_CURRENCY, "google wallet,tap"),
        DefaultSourceSpec("com.google.android.apps.nbu.paisa.user", "Google Pay", "Wallet", "INR", "gpay,upi,paid"),
        DefaultSourceSpec("com.venmo", "Venmo", "Wallet", "USD", "venmo,paid you,you paid"),
        DefaultSourceSpec("com.squareup.cash", "Cash App", "Wallet", "USD", "cash app,sent,received"),
        DefaultSourceSpec("com.chase.sig.android", "Chase Mobile", "Bank", "USD", "chase,transaction,charged"),
        DefaultSourceSpec("com.snapwork.hdfc", "HDFC Bank Mobile", "Bank", "INR", "hdfc,debited,credited,upi")
    )

    val financialPackageHints: Set<String> = setOf(
        "bank", "pay", "wallet", "cash", "money", "combank", "boc", "sampath",
        "hnb", "seylan", "ndb", "nsb", "frimi", "genie", "ezcash", "paypal",
        "wise", "revolut", "venmo", "chase", "hdfc", "icici", "sbi", "passbook",
        "finance", "card", "credit", "debit", "upi", "remit", "stripe", "qpay"
    )

    fun resolveDisplayName(packageName: String): String {
        return defaultSources.firstOrNull { it.packageName == packageName }?.displayName
            ?: packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }

    suspend fun ensureDefaultSourcesSeeded(dao: SpendWiseDao, userId: String) {
        val existing = dao.getNotificationSourcesSync(userId).associateBy { it.packageName }
        val now = System.currentTimeMillis()
        val missing = defaultSources
            .filter { !existing.containsKey(it.packageName) }
            .map { spec ->
                NotificationSourceConfigEntity(
                    id = "$userId|${spec.packageName}",
                    userId = userId,
                    packageName = spec.packageName,
                    displayName = spec.displayName,
                    categoryHint = spec.categoryHint,
                    enabled = true,
                    defaultAccountId = null,
                    updatedAtMillis = now,
                    expectedCurrency = spec.expectedCurrency,
                    matchingKeywords = spec.defaultKeywords,
                    createdAtMillis = now
                )
            }
        if (missing.isNotEmpty()) {
            dao.upsertNotificationSources(missing)
        }
    }
}

/**
 * Play-policy compliant Notification & Share Reader helper.
 * Combines user-initiated Share Sheet (ACTION_SEND), Pasted Bank Alerts, Custom Rules,
 * Notification Source Mapping, and optional user-enabled Notification Access (Android Settings)
 * with ZERO SMS permissions and ZERO QUERY_ALL_PACKAGES permission.
 */
object NotificationAccessManager {
    const val SHARE_SOURCE_PACKAGE = "share.manual.import"

    val setupGuideSteps: List<String> = listOf(
        "Tap \"Open Notification Access\" below to open Android Settings.",
        "Find \"PrasaTek SpendFlow\" in the Notification Access list and turn it ON.",
        "If Android shows Restricted Settings (Android 13+), open App Info > ⋮ Menu > Allow restricted settings first.",
        "Return here and confirm your banking apps in Notification Source Mapping are enabled and linked to the right accounts.",
        "Run a sample check in the Reader Test Center to verify matching without exposing sensitive messages."
    )

    fun isPlayCompliantShareImportReady(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = true

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val compatEnabled = runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }.getOrDefault(false)
        if (compatEnabled) return true

        val componentName = ComponentName(context, SpendFlowNotificationListenerService::class.java).flattenToString()
        val enabledFlat = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull().orEmpty()
        return enabledFlat.split(':').any {
            it.equals(componentName, ignoreCase = true) ||
                it.startsWith("${context.packageName}/", ignoreCase = true)
        }
    }

    fun openNotificationListenerSettings(context: Context): Boolean {
        return runCatching {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Play-compliant discovery of launchable apps (no QUERY_ALL_PACKAGES required).
     * Users can also manually enter any exact package name in Source Mapping.
     */
    fun getInstalledCandidateApps(context: Context): List<InstalledAppOption> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = runCatching {
            pm.queryIntentActivities(intent, 0)
        }.getOrDefault(emptyList())

        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName?.takeIf { it.isNotBlank() && it != context.packageName }
                    ?: return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg.substringAfterLast('.')
                val lowerPkg = pkg.lowercase()
                val lowerLabel = label.lowercase()
                val likelyFinancial = NotificationSourceCatalog.financialPackageHints.any {
                    lowerPkg.contains(it) || lowerLabel.contains(it)
                } || NotificationSourceCatalog.defaultSources.any { it.packageName == pkg }
                InstalledAppOption(
                    packageName = pkg,
                    appName = label,
                    isLikelyFinancial = likelyFinancial
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(compareByDescending<InstalledAppOption> { it.isLikelyFinancial }.thenBy { it.appName.lowercase() })
    }

    fun defaultExampleTemplates(userId: String): List<BankParserTemplateEntity> {
        val now = System.currentTimeMillis()
        return listOf(
            BankParserTemplateEntity(
                id = "${userId}_tpl_card",
                userId = userId,
                label = "Card Purchase Alert",
                senderOrKeyword = "card purchase",
                amountRegex = """(?i)(?:LKR|USD|EUR|GBP|INR|Rs\.?|\$)\s*([0-9,]+\.[0-9]{2})""",
                merchantRegex = """(?i)\bat\s+([A-Za-z0-9 &'._-]{2,40})""",
                defaultType = "expense",
                defaultCurrency = DEFAULT_BASE_CURRENCY,
                enabled = true,
                updatedAtMillis = now
            )
        )
    }
}

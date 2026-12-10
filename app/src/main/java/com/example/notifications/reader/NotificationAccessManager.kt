package com.example.notifications.reader

import android.content.Context
import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.local.SpendWiseDao

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

object NotificationSourceCatalog {
    data class DefaultSourceSpec(
        val packageName: String,
        val displayName: String,
        val categoryHint: String
    )

    val defaultSources: List<DefaultSourceSpec> = listOf(
        DefaultSourceSpec("share.manual.import", "Share-to-SpendFlow / Pasted Alert", "Manual Share"),
        DefaultSourceSpec("com.paypal.android.p2pmobile", "PayPal", "Wallet"),
        DefaultSourceSpec("com.transferwise.android", "Wise", "Payments"),
        DefaultSourceSpec("com.revolut.revolut", "Revolut", "Bank"),
        DefaultSourceSpec("com.google.android.apps.walletnfcrel", "Google Wallet", "Wallet"),
        DefaultSourceSpec("com.google.android.apps.nbu.paisa.user", "Google Pay", "Wallet"),
        DefaultSourceSpec("com.venmo", "Venmo", "Wallet"),
        DefaultSourceSpec("com.squareup.cash", "Cash App", "Wallet"),
        DefaultSourceSpec("lk.frimi", "FriMi", "Bank"),
        DefaultSourceSpec("lk.dialog.genie", "Genie", "Wallet"),
        DefaultSourceSpec("com.dialog.ezcash", "eZ Cash", "Wallet"),
        DefaultSourceSpec("lk.boc.bapp", "BOC B-App / SmartPay", "Bank"),
        DefaultSourceSpec("lk.combank.digital", "Commercial Bank Digital", "Bank"),
        DefaultSourceSpec("lk.sampath.vishwa", "Sampath Vishwa", "Bank"),
        DefaultSourceSpec("lk.hnb.digital", "HNB Digital", "Bank"),
        DefaultSourceSpec("com.chase.sig.android", "Chase Mobile", "Bank"),
        DefaultSourceSpec("com.snapwork.hdfc", "HDFC Bank Mobile", "Bank")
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
                    updatedAtMillis = now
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
 * and optional user-enabled Notification Access (Android Settings) with zero SMS permissions.
 */
object NotificationAccessManager {
    const val SHARE_SOURCE_PACKAGE = "share.manual.import"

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
                enabled = true,
                updatedAtMillis = now
            )
        )
    }
}

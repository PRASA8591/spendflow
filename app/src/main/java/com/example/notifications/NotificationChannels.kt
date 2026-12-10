package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object NotificationChannels {
    const val CHANNEL_BUDGET_ALERTS = "spendwise_budget_alerts"
    const val CHANNEL_PAYMENT_REMINDERS = "spendwise_payment_reminders"
    const val CHANNEL_DAILY_SUMMARY = "spendwise_daily_summary"
    const val CHANNEL_WEEKLY_REPORTS = "spendwise_weekly_reports"
    const val CHANNEL_SAVINGS_GOALS = "spendwise_savings_goals"
    const val CHANNEL_ACCOUNT_ALERTS = "spendwise_account_alerts"
    const val CHANNEL_SYNC_UPDATES = "spendwise_sync_updates"

    data class ChannelSpec(
        val id: String,
        val name: String,
        val description: String,
        val importance: Int
    )

    val allSpecs: List<ChannelSpec> = listOf(
        ChannelSpec(
            id = CHANNEL_BUDGET_ALERTS,
            name = "Budget Alerts",
            description = "Alerts when budgets reach 50%, 80%, 100%, or exceed limits.",
            importance = NotificationManager.IMPORTANCE_HIGH
        ),
        ChannelSpec(
            id = CHANNEL_PAYMENT_REMINDERS,
            name = "Payment Reminders",
            description = "Reminders for upcoming recurring bills and subscriptions.",
            importance = NotificationManager.IMPORTANCE_DEFAULT
        ),
        ChannelSpec(
            id = CHANNEL_DAILY_SUMMARY,
            name = "Daily Financial Summary",
            description = "Daily recap of income, spending, and account balances.",
            importance = NotificationManager.IMPORTANCE_DEFAULT
        ),
        ChannelSpec(
            id = CHANNEL_WEEKLY_REPORTS,
            name = "Weekly Reports",
            description = "Weekly financial insights and net cashflow summaries.",
            importance = NotificationManager.IMPORTANCE_LOW
        ),
        ChannelSpec(
            id = CHANNEL_SAVINGS_GOALS,
            name = "Savings Goals",
            description = "Celebrations when savings goals pass 25%, 50%, 75%, or 100%.",
            importance = NotificationManager.IMPORTANCE_DEFAULT
        ),
        ChannelSpec(
            id = CHANNEL_ACCOUNT_ALERTS,
            name = "Account Alerts",
            description = "Low balance warnings and important account notices.",
            importance = NotificationManager.IMPORTANCE_HIGH
        ),
        ChannelSpec(
            id = CHANNEL_SYNC_UPDATES,
            name = "Synchronization Updates",
            description = "Offline queue sync and retry error notifications.",
            importance = NotificationManager.IMPORTANCE_LOW
        )
    )

    fun registerAllChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val channels = allSpecs.map { spec ->
            NotificationChannel(spec.id, spec.name, spec.importance).apply {
                description = spec.description
            }
        }
        manager.createNotificationChannels(channels)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun postNotification(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        message: String
    ): Boolean {
        registerAllChannels(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return try {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(
                    if (channelId == CHANNEL_BUDGET_ALERTS || channelId == CHANNEL_ACCOUNT_ALERTS) {
                        NotificationCompat.PRIORITY_HIGH
                    } else {
                        NotificationCompat.PRIORITY_DEFAULT
                    }
                )
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
            true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }
}

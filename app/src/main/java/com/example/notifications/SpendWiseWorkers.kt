package com.example.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.currency.CurrencyManager
import com.example.data.local.NotificationLogEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.local.PreferencesStore
import com.example.data.local.SpendWiseDatabase
import com.example.data.model.LedgerCalculator
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class DailySummaryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val prefs = PreferencesStore(applicationContext)
        val userId = prefs.activeUserId.first() ?: return Result.success()
        val db = SpendWiseDatabase.getInstance(applicationContext)
        val dao = db.spendWiseDao()
        val settings = dao.getNotificationSettings(userId) ?: NotificationSettingsEntity(userId = userId)
        if (!settings.dailySummaryEnabled) return Result.success()

        val now = System.currentTimeMillis()
        val dayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val dedupKey = "daily_summary:$userId:$dayKey"
        if (dao.getNotificationLog(dedupKey) != null) return Result.success()

        val profile = dao.getProfile(userId)
        val baseCurrency = SupportedCurrency.fromCode(profile?.baseCurrency).code
        val currencyManager = CurrencyManager(prefs, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        val todayStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val txs = dao.getTransactionsInWindow(userId, todayStart, now).filter {
            !it.deleted && it.transferId.isNullOrBlank()
        }
        val todayExpense = txs.filter { TransactionType.fromRaw(it.type) == TransactionType.EXPENSE }
            .sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) }
        val todayIncome = txs.filter { TransactionType.fromRaw(it.type) == TransactionType.INCOME }
            .sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) }

        val title = "Daily Financial Summary"
        val message = "Today: ${currencyManager.format(todayIncome, baseCurrency)} in, " +
            "${currencyManager.format(todayExpense, baseCurrency)} spent across ${txs.size} entries."
        dao.upsertNotificationLog(
            NotificationLogEntity(
                dedupKey = dedupKey,
                userId = userId,
                channelId = NotificationChannels.CHANNEL_DAILY_SUMMARY,
                title = title,
                message = message,
                sentAtMillis = now
            )
        )
        NotificationChannels.postNotification(
            context = applicationContext,
            channelId = NotificationChannels.CHANNEL_DAILY_SUMMARY,
            notificationId = dedupKey.hashCode(),
            title = title,
            message = message
        )
        return Result.success()
    }
}

class WeeklyReportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val prefs = PreferencesStore(applicationContext)
        val userId = prefs.activeUserId.first() ?: return Result.success()
        val db = SpendWiseDatabase.getInstance(applicationContext)
        val dao = db.spendWiseDao()
        val settings = dao.getNotificationSettings(userId) ?: NotificationSettingsEntity(userId = userId)
        if (!settings.weeklySummaryEnabled) return Result.success()

        val now = System.currentTimeMillis()
        val weekKey = SimpleDateFormat("yyyy-'W'ww", Locale.US).format(Date(now))
        val dedupKey = "weekly_report:$userId:$weekKey"
        if (dao.getNotificationLog(dedupKey) != null) return Result.success()

        val profile = dao.getProfile(userId)
        val baseCurrency = SupportedCurrency.fromCode(profile?.baseCurrency).code
        val currencyManager = CurrencyManager(prefs, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        val weekStart = now - 7L * 24L * 3600_000L

        val txs = dao.getTransactionsInWindow(userId, weekStart, now).filter {
            !it.deleted && it.transferId.isNullOrBlank()
        }
        val income = txs.filter { TransactionType.fromRaw(it.type) == TransactionType.INCOME }
            .sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) }
        val expense = txs.filter { TransactionType.fromRaw(it.type) == TransactionType.EXPENSE }
            .sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) }

        val title = "Weekly Financial Report"
        val message = "Last 7 days: ${currencyManager.format(income, baseCurrency)} income, " +
            "${currencyManager.format(expense, baseCurrency)} expenses (Net ${currencyManager.format(income - expense, baseCurrency)})."
        dao.upsertNotificationLog(
            NotificationLogEntity(
                dedupKey = dedupKey,
                userId = userId,
                channelId = NotificationChannels.CHANNEL_WEEKLY_REPORTS,
                title = title,
                message = message,
                sentAtMillis = now
            )
        )
        NotificationChannels.postNotification(
            context = applicationContext,
            channelId = NotificationChannels.CHANNEL_WEEKLY_REPORTS,
            notificationId = dedupKey.hashCode(),
            title = title,
            message = message
        )
        return Result.success()
    }
}

class PaymentReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val prefs = PreferencesStore(applicationContext)
        val userId = prefs.activeUserId.first() ?: return Result.success()
        val db = SpendWiseDatabase.getInstance(applicationContext)
        val dao = db.spendWiseDao()
        val profile = dao.getProfile(userId)
        val baseCurrency = SupportedCurrency.fromCode(profile?.baseCurrency).code
        val currencyManager = CurrencyManager(prefs, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        val evaluator = NotificationEvaluator(dao, currencyManager)
        evaluator.evaluateAndDispatch(
            context = applicationContext,
            userId = userId,
            baseCurrency = baseCurrency
        )
        return Result.success()
    }
}

object NotificationScheduler {
    private const val DAILY_WORK_NAME = "spendwise_daily_summary"
    private const val WEEKLY_WORK_NAME = "spendwise_weekly_report"
    private const val REMINDER_WORK_NAME = "spendwise_payment_reminders"

    fun syncSchedules(context: Context, settings: NotificationSettingsEntity) {
        NotificationChannels.registerAllChannels(context)
        val workManager = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return

        if (settings.dailySummaryEnabled) {
            val initialDelay = computeDelayUntilHour(settings.dailySummaryHour)
            val request = PeriodicWorkRequestBuilder<DailySummaryWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelay, TimeUnit.MILLISECONDS)
                .build()
            workManager.enqueueUniquePeriodicWork(
                DAILY_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        } else {
            workManager.cancelUniqueWork(DAILY_WORK_NAME)
        }

        if (settings.weeklySummaryEnabled) {
            val request = PeriodicWorkRequestBuilder<WeeklyReportWorker>(7, TimeUnit.DAYS).build()
            workManager.enqueueUniquePeriodicWork(
                WEEKLY_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        } else {
            workManager.cancelUniqueWork(WEEKLY_WORK_NAME)
        }

        if (settings.paymentRemindersEnabled || settings.budgetAlertsEnabled || settings.lowBalanceAlertsEnabled) {
            val request = PeriodicWorkRequestBuilder<PaymentReminderWorker>(12, TimeUnit.HOURS).build()
            workManager.enqueueUniquePeriodicWork(
                REMINDER_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        } else {
            workManager.cancelUniqueWork(REMINDER_WORK_NAME)
        }
    }

    private fun computeDelayUntilHour(targetHour: Int): Long {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, targetHour.coerceIn(0, 23))
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now.timeInMillis) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return (target.timeInMillis - now.timeInMillis).coerceAtLeast(60_000L)
    }
}

package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.data.currency.CurrencyManager
import com.example.data.local.PreferencesStore
import com.example.data.local.SpendWiseDatabase
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.LedgerCalculator
import com.example.data.model.TransactionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar

class SpendWiseBalanceWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                updateWidgetViews(context, appWidgetManager, appWidgetIds)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_ADD_TX = "extra_open_add_tx"

        fun refreshWidgets(context: Context) {
            val appCtx = context.applicationContext
            val manager = AppWidgetManager.getInstance(appCtx)
            val component = ComponentName(appCtx, SpendWiseBalanceWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                updateWidgetViews(appCtx, manager, ids)
            }
        }

        private suspend fun updateWidgetViews(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray
        ) {
            val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val prefs = PreferencesStore(context)
            val dao = SpendWiseDatabase.getInstance(context).spendWiseDao()
            val currencyManager = CurrencyManager(prefs, appScope)

            val activeUserId = prefs.activeUserId.first()
            val activeProfileId = prefs.activeProfileId.first()

            val profileTitle: String
            val balanceText: String
            val spentText: String

            if (activeUserId.isNullOrBlank()) {
                profileTitle = "PrasaTek SpendFlow"
                balanceText = "Sign in to view"
                spentText = "Offline ledger ready"
            } else {
                val userProfile = dao.getProfile(activeUserId)
                val baseCurrency = userProfile?.baseCurrency ?: DEFAULT_BASE_CURRENCY
                val financeProfile = if (activeProfileId == "all") {
                    null
                } else {
                    dao.getFinanceProfileById(activeProfileId)
                }
                profileTitle = when {
                    activeProfileId == "all" -> "PrasaTek SpendFlow • All Profiles"
                    financeProfile != null -> "PrasaTek SpendFlow • ${financeProfile.name}"
                    else -> "PrasaTek SpendFlow • Personal"
                }

                val allAccounts = dao.getActiveAccountsSync(activeUserId).filter { !it.archived }
                val scopedProfileId = activeProfileId.takeIf { it != "all" && it.isNotBlank() }
                val scopedAccounts = if (scopedProfileId == null) {
                    allAccounts
                } else {
                    allAccounts.filter { it.profileId == scopedProfileId }
                }
                val allTransfers = dao.getTransfersSync(activeUserId)
                val scopedTransfers = if (scopedProfileId == null) {
                    allTransfers
                } else {
                    allTransfers.filter { it.profileId == scopedProfileId }
                }

                val accountSums = dao.getAccountTransactionSums(activeUserId, scopedProfileId)
                val totalBalance = if (scopedAccounts.isNotEmpty()) {
                    val accountMap = scopedAccounts.associateBy { it.id }
                    val txBalanceInBaseByAcc = HashMap<String, Double>()
                    for (row in accountSums) {
                        val acc = accountMap[row.accountId] ?: continue
                        val inAccCur = currencyManager.convert(row.totalAmount, row.currency, acc.currency)
                        val signedInBase = currencyManager.convert(
                            if (TransactionType.fromRaw(row.type) == TransactionType.INCOME) inAccCur else -inAccCur,
                            acc.currency,
                            baseCurrency
                        )
                        txBalanceInBaseByAcc[acc.id] = (txBalanceInBaseByAcc[acc.id] ?: 0.0) + signedInBase
                    }
                    val transferOutByAcc = HashMap<String, Double>()
                    val transferInByAcc = HashMap<String, Double>()
                    for (tr in scopedTransfers) {
                        if (tr.deleted) continue
                        transferOutByAcc[tr.fromAccountId] = (transferOutByAcc[tr.fromAccountId] ?: 0.0) +
                            currencyManager.convert(tr.amount, tr.fromCurrency, baseCurrency)
                        transferInByAcc[tr.toAccountId] = (transferInByAcc[tr.toAccountId] ?: 0.0) +
                            currencyManager.convert(tr.convertedAmount, tr.toCurrency, baseCurrency)
                    }
                    scopedAccounts.sumOf { acc ->
                        currencyManager.convert(acc.initialBalance, acc.currency, baseCurrency) +
                            (txBalanceInBaseByAcc[acc.id] ?: 0.0) -
                            (transferOutByAcc[acc.id] ?: 0.0) +
                            (transferInByAcc[acc.id] ?: 0.0)
                    }
                } else {
                    accountSums.sumOf { row ->
                        val v = currencyManager.convert(row.totalAmount, row.currency, baseCurrency)
                        if (TransactionType.fromRaw(row.type) == TransactionType.INCOME) v else -v
                    }
                }

                val monthStart = Calendar.getInstance().apply {
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis

                val monthSums = dao.getTransactionWindowSums(
                    userId = activeUserId,
                    startMillis = monthStart,
                    endMillis = System.currentTimeMillis(),
                    profileId = scopedProfileId
                )
                val monthSpent = monthSums
                    .filter { TransactionType.fromRaw(it.type) == TransactionType.EXPENSE }
                    .sumOf { currencyManager.convert(it.totalAmount, it.currency, baseCurrency) }

                balanceText = currencyManager.format(totalBalance, baseCurrency)
                spentText = "This month spent: ${currencyManager.format(monthSpent, baseCurrency)}"
            }

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPending = PendingIntent.getActivity(
                context,
                100,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val quickAddIntent = Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_OPEN_ADD_TX, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val quickAddPending = PendingIntent.getActivity(
                context,
                101,
                quickAddIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            for (widgetId in appWidgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_spendwise_summary).apply {
                    setTextViewText(R.id.widget_profile_name, profileTitle)
                    setTextViewText(R.id.widget_balance_value, balanceText)
                    setTextViewText(R.id.widget_month_spent, spentText)
                    setOnClickPendingIntent(R.id.widget_root, openAppPending)
                    setOnClickPendingIntent(R.id.widget_quick_add, quickAddPending)
                }
                appWidgetManager.updateAppWidget(widgetId, views)
            }
        }
    }
}

package com.example.data.model

import androidx.compose.runtime.Immutable
import com.example.data.currency.CurrencyManager
import com.example.data.local.DebtEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NetWorthItemEntity
import com.example.data.local.RecurringTransactionEntity
import com.example.data.local.SubscriptionEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import java.util.Calendar

@Immutable
data class AccountLedgerSummary(
    val account: FinancialAccountEntity,
    val openingBalance: Double,
    val totalIncome: Double,
    val totalExpense: Double,
    val totalTransfersIn: Double,
    val totalTransfersOut: Double,
    val currentBalance: Double,
    val currentBalanceInBase: Double,
    val recentTransactions: List<TransactionEntity>,
    val transactionCount: Int,
    val transferCount: Int
)

@Immutable
data class NetWorthSummary(
    val accountAssetsInBase: Double = 0.0,
    val manualAssetsInBase: Double = 0.0,
    val lentReceivablesInBase: Double = 0.0,
    val totalAssetsInBase: Double = 0.0,
    val creditAccountLiabilitiesInBase: Double = 0.0,
    val manualLiabilitiesInBase: Double = 0.0,
    val borrowedDebtsInBase: Double = 0.0,
    val totalLiabilitiesInBase: Double = 0.0,
    val netWorthInBase: Double = 0.0
) {
    val liquidAccountsInBase: Double get() = accountAssetsInBase
    val creditCardDebtInBase: Double get() = creditAccountLiabilitiesInBase
    val receivablesInBase: Double get() = lentReceivablesInBase
    val borrowedDebtInBase: Double get() = borrowedDebtsInBase
}

@Immutable
data class DebtOverviewSummary(
    val totalLentOutstandingInBase: Double = 0.0,
    val totalBorrowedOutstandingInBase: Double = 0.0,
    val overdueCount: Int = 0,
    val activeCount: Int = 0
) {
    val totalOwedToUserInBase: Double get() = totalLentOutstandingInBase
    val totalUserOwesInBase: Double get() = totalBorrowedOutstandingInBase
    val netDebtPosition: Double get() = totalLentOutstandingInBase - totalBorrowedOutstandingInBase
}

/**
 * Pure ledger & wealth calculation engine enforcing:
 * Account Balance = Opening Balance + Income - Expenses - Transfers Out + Transfers In.
 * Never alters historical FX rates stored on transactions/transfers.
 */
object LedgerCalculator {

    fun computeAccountSummary(
        account: FinancialAccountEntity,
        transactions: List<TransactionEntity>,
        transfers: List<TransferEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager
    ): AccountLedgerSummary {
        val accountTxs = transactions.filter { !it.deleted && it.accountId == account.id }
        val accountTransfersOut = transfers.filter { !it.deleted && it.fromAccountId == account.id }
        val accountTransfersIn = transfers.filter { !it.deleted && it.toAccountId == account.id }

        var totalIncome = 0.0
        var totalExpense = 0.0
        accountTxs.forEach { tx ->
            if (!tx.transferId.isNullOrBlank()) return@forEach
            val amountInAccCurrency = currencyManager.resolveHistoricalAmount(
                originalAmount = tx.amount,
                originalCurrency = tx.currency,
                storedExchangeRate = tx.exchangeRate,
                storedConvertedAmount = tx.convertedAmount,
                storedBaseCurrency = tx.baseCurrency,
                targetBaseCurrency = account.currency
            )
            if (TransactionType.fromRaw(tx.type) == TransactionType.INCOME) {
                totalIncome += amountInAccCurrency
            } else {
                totalExpense += amountInAccCurrency
            }
        }

        val totalTransfersOut = accountTransfersOut.sumOf { tr ->
            if (tr.fromCurrency.equals(account.currency, ignoreCase = true)) {
                tr.amount
            } else {
                currencyManager.convert(tr.amount, tr.fromCurrency, account.currency)
            }
        }

        val totalTransfersIn = accountTransfersIn.sumOf { tr ->
            if (tr.toCurrency.equals(account.currency, ignoreCase = true)) {
                tr.convertedAmount
            } else {
                currencyManager.convert(tr.convertedAmount, tr.toCurrency, account.currency)
            }
        }

        val currentBalance = CurrencyManager.roundCurrency(
            account.initialBalance + totalIncome - totalExpense - totalTransfersOut + totalTransfersIn,
            SupportedCurrency.fromCode(account.currency).decimals
        )

        val currentBalanceInBase = currencyManager.convert(
            currentBalance,
            account.currency,
            baseCurrency
        )

        return AccountLedgerSummary(
            account = account,
            openingBalance = account.initialBalance,
            totalIncome = totalIncome,
            totalExpense = totalExpense,
            totalTransfersIn = totalTransfersIn,
            totalTransfersOut = totalTransfersOut,
            currentBalance = currentBalance,
            currentBalanceInBase = currentBalanceInBase,
            recentTransactions = accountTxs
                .sortedByDescending { it.transactionDateMillis }
                .take(10),
            transactionCount = accountTxs.size,
            transferCount = accountTransfersIn.size + accountTransfersOut.size
        )
    }

    fun computeAllAccountSummaries(
        accounts: List<FinancialAccountEntity>,
        transactions: List<TransactionEntity>,
        transfers: List<TransferEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager
    ): List<AccountLedgerSummary> {
        val activeAccounts = accounts.filter { !it.deleted }
        if (activeAccounts.isEmpty()) return emptyList()

        val accountCurrencies = activeAccounts.associate { it.id to it.currency }
        val incomeByAccount = HashMap<String, Double>(activeAccounts.size * 2)
        val expenseByAccount = HashMap<String, Double>(activeAccounts.size * 2)
        val txCountByAccount = HashMap<String, Int>(activeAccounts.size * 2)
        val recentByAccount = HashMap<String, ArrayList<TransactionEntity>>(activeAccounts.size * 2)

        for (tx in transactions) {
            if (tx.deleted) continue
            val accId = tx.accountId
            val accCur = accountCurrencies[accId] ?: continue

            txCountByAccount[accId] = (txCountByAccount[accId] ?: 0) + 1

            val recentList = recentByAccount.getOrPut(accId) { ArrayList(11) }
            if (recentList.size < 10) {
                recentList.add(tx)
                if (recentList.size == 10) {
                    recentList.sortByDescending { it.transactionDateMillis }
                }
            } else if (tx.transactionDateMillis > recentList.last().transactionDateMillis) {
                var insertIdx = recentList.size - 1
                while (insertIdx > 0 && recentList[insertIdx - 1].transactionDateMillis < tx.transactionDateMillis) {
                    insertIdx--
                }
                recentList.add(insertIdx, tx)
                recentList.removeAt(recentList.size - 1)
            }

            if (!tx.transferId.isNullOrBlank()) continue
            val amountInAccCurrency = currencyManager.resolveHistoricalAmount(
                originalAmount = tx.amount,
                originalCurrency = tx.currency,
                storedExchangeRate = tx.exchangeRate,
                storedConvertedAmount = tx.convertedAmount,
                storedBaseCurrency = tx.baseCurrency,
                targetBaseCurrency = accCur
            )
            if (TransactionType.fromRaw(tx.type) == TransactionType.INCOME) {
                incomeByAccount[accId] = (incomeByAccount[accId] ?: 0.0) + amountInAccCurrency
            } else {
                expenseByAccount[accId] = (expenseByAccount[accId] ?: 0.0) + amountInAccCurrency
            }
        }

        val transfersOutByAccount = HashMap<String, Double>(activeAccounts.size * 2)
        val transfersInByAccount = HashMap<String, Double>(activeAccounts.size * 2)
        val transferCountByAccount = HashMap<String, Int>(activeAccounts.size * 2)

        for (tr in transfers) {
            if (tr.deleted) continue
            val fromCur = accountCurrencies[tr.fromAccountId]
            if (fromCur != null) {
                val outAmt = if (tr.fromCurrency.equals(fromCur, ignoreCase = true)) {
                    tr.amount
                } else {
                    currencyManager.convert(tr.amount, tr.fromCurrency, fromCur)
                }
                transfersOutByAccount[tr.fromAccountId] = (transfersOutByAccount[tr.fromAccountId] ?: 0.0) + outAmt
                transferCountByAccount[tr.fromAccountId] = (transferCountByAccount[tr.fromAccountId] ?: 0) + 1
            }
            val toCur = accountCurrencies[tr.toAccountId]
            if (toCur != null) {
                val inAmt = if (tr.toCurrency.equals(toCur, ignoreCase = true)) {
                    tr.convertedAmount
                } else {
                    currencyManager.convert(tr.convertedAmount, tr.toCurrency, toCur)
                }
                transfersInByAccount[tr.toAccountId] = (transfersInByAccount[tr.toAccountId] ?: 0.0) + inAmt
                transferCountByAccount[tr.toAccountId] = (transferCountByAccount[tr.toAccountId] ?: 0) + 1
            }
        }

        return activeAccounts.map { account ->
            val totalIncome = incomeByAccount[account.id] ?: 0.0
            val totalExpense = expenseByAccount[account.id] ?: 0.0
            val totalTransfersOut = transfersOutByAccount[account.id] ?: 0.0
            val totalTransfersIn = transfersInByAccount[account.id] ?: 0.0
            val currentBalance = CurrencyManager.roundCurrency(
                account.initialBalance + totalIncome - totalExpense - totalTransfersOut + totalTransfersIn,
                SupportedCurrency.fromCode(account.currency).decimals
            )
            val currentBalanceInBase = currencyManager.convert(currentBalance, account.currency, baseCurrency)
            val recent = recentByAccount[account.id]?.let {
                if (it.size > 1 && it.size < 10) it.sortedByDescending { tx -> tx.transactionDateMillis } else it
            } ?: emptyList()

            AccountLedgerSummary(
                account = account,
                openingBalance = account.initialBalance,
                totalIncome = totalIncome,
                totalExpense = totalExpense,
                totalTransfersIn = totalTransfersIn,
                totalTransfersOut = totalTransfersOut,
                currentBalance = currentBalance,
                currentBalanceInBase = currentBalanceInBase,
                recentTransactions = recent,
                transactionCount = txCountByAccount[account.id] ?: 0,
                transferCount = transferCountByAccount[account.id] ?: 0
            )
        }
    }

    fun resolveTransactionInBase(
        tx: TransactionEntity,
        baseCurrency: String,
        currencyManager: CurrencyManager
    ): Double = currencyManager.resolveHistoricalAmount(
        originalAmount = tx.amount,
        originalCurrency = tx.currency,
        storedExchangeRate = tx.exchangeRate,
        storedConvertedAmount = tx.convertedAmount,
        storedBaseCurrency = tx.baseCurrency,
        targetBaseCurrency = baseCurrency
    )

    fun advanceDueDateMillis(
        currentDueMillis: Long,
        frequencyRaw: String,
        intervalDays: Int = 30
    ): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = currentDueMillis }
        when (RecurrenceFrequency.fromRaw(frequencyRaw)) {
            RecurrenceFrequency.DAILY -> cal.add(Calendar.DAY_OF_YEAR, 1)
            RecurrenceFrequency.WEEKLY -> cal.add(Calendar.WEEK_OF_YEAR, 1)
            RecurrenceFrequency.MONTHLY -> cal.add(Calendar.MONTH, 1)
            RecurrenceFrequency.YEARLY -> cal.add(Calendar.YEAR, 1)
            RecurrenceFrequency.CUSTOM -> cal.add(Calendar.DAY_OF_YEAR, intervalDays.coerceIn(1, 3650))
        }
        return cal.timeInMillis
    }

    fun monthlyEquivalentAmount(
        amount: Double,
        frequencyRaw: String,
        intervalDays: Int = 30
    ): Double {
        return when (RecurrenceFrequency.fromRaw(frequencyRaw)) {
            RecurrenceFrequency.DAILY -> amount * 30.0
            RecurrenceFrequency.WEEKLY -> amount * (52.0 / 12.0)
            RecurrenceFrequency.MONTHLY -> amount
            RecurrenceFrequency.YEARLY -> amount / 12.0
            RecurrenceFrequency.CUSTOM -> amount * (30.0 / intervalDays.coerceIn(1, 3650).toDouble())
        }
    }

    fun computeSubscriptionMonthlySpendInBase(
        subscriptions: List<SubscriptionEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager
    ): Double = subscriptions
        .filter { !it.deleted && SubscriptionStatus.fromRaw(it.status) == SubscriptionStatus.ACTIVE }
        .sumOf { sub ->
            val inBase = currencyManager.convert(sub.amount, sub.currency, baseCurrency)
            monthlyEquivalentAmount(inBase, sub.billingFrequency, sub.intervalDays)
        }

    fun computeDebtOverview(
        debts: List<DebtEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager,
        nowMillis: Long = System.currentTimeMillis()
    ): DebtOverviewSummary {
        var lentTotal = 0.0
        var borrowedTotal = 0.0
        var overdueCount = 0
        var activeCount = 0
        debts.filter { !it.deleted }.forEach { debt ->
            val remaining = debt.remainingAmount
            if (remaining > 0.001 && DebtStatus.fromRaw(debt.status) == DebtStatus.ACTIVE) {
                activeCount++
                if (debt.dueDateMillis in 1 until nowMillis) {
                    overdueCount++
                }
                val inBase = currencyManager.convert(remaining, debt.currency, baseCurrency)
                if (DebtDirection.fromRaw(debt.direction) == DebtDirection.LENT) {
                    lentTotal += inBase
                } else {
                    borrowedTotal += inBase
                }
            }
        }
        return DebtOverviewSummary(
            totalLentOutstandingInBase = lentTotal,
            totalBorrowedOutstandingInBase = borrowedTotal,
            overdueCount = overdueCount,
            activeCount = activeCount
        )
    }

    fun computeNetWorthSummary(
        accountSummaries: List<AccountLedgerSummary>,
        netWorthItems: List<NetWorthItemEntity>,
        debts: List<DebtEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager
    ): NetWorthSummary {
        var accountAssets = 0.0
        var creditLiabilities = 0.0
        accountSummaries.filter { !it.account.archived && !it.account.deleted }.forEach { summary ->
            if (summary.currentBalanceInBase >= 0.0) {
                accountAssets += summary.currentBalanceInBase
            } else {
                creditLiabilities += kotlin.math.abs(summary.currentBalanceInBase)
            }
        }

        val activeItems = netWorthItems.filter { !it.deleted }
        val manualAssets = activeItems
            .filter { it.itemType.equals("asset", ignoreCase = true) }
            .sumOf { currencyManager.convert(it.amount, it.currency, baseCurrency) }
        val manualLiabilities = activeItems
            .filter { it.itemType.equals("liability", ignoreCase = true) }
            .sumOf { currencyManager.convert(it.amount, it.currency, baseCurrency) }

        val debtOverview = computeDebtOverview(debts, baseCurrency, currencyManager)
        val totalAssets = accountAssets + manualAssets + debtOverview.totalLentOutstandingInBase
        val totalLiabilities = creditLiabilities + manualLiabilities + debtOverview.totalBorrowedOutstandingInBase

        val decimals = SupportedCurrency.fromCode(baseCurrency).decimals
        return NetWorthSummary(
            accountAssetsInBase = CurrencyManager.roundCurrency(accountAssets, decimals),
            manualAssetsInBase = CurrencyManager.roundCurrency(manualAssets, decimals),
            lentReceivablesInBase = CurrencyManager.roundCurrency(debtOverview.totalLentOutstandingInBase, decimals),
            totalAssetsInBase = CurrencyManager.roundCurrency(totalAssets, decimals),
            creditAccountLiabilitiesInBase = CurrencyManager.roundCurrency(creditLiabilities, decimals),
            manualLiabilitiesInBase = CurrencyManager.roundCurrency(manualLiabilities, decimals),
            borrowedDebtsInBase = CurrencyManager.roundCurrency(debtOverview.totalBorrowedOutstandingInBase, decimals),
            totalLiabilitiesInBase = CurrencyManager.roundCurrency(totalLiabilities, decimals),
            netWorthInBase = CurrencyManager.roundCurrency(totalAssets - totalLiabilities, decimals)
        )
    }

    fun computeNetWorthSummary(
        accounts: List<FinancialAccountEntity>,
        transactions: List<TransactionEntity>,
        transfers: List<TransferEntity>,
        debts: List<DebtEntity>,
        netWorthItems: List<NetWorthItemEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager
    ): NetWorthSummary {
        val accountSummaries = computeAllAccountSummaries(
            accounts = accounts,
            transactions = transactions,
            transfers = transfers,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )
        return computeNetWorthSummary(
            accountSummaries = accountSummaries,
            netWorthItems = netWorthItems,
            debts = debts,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )
    }

    fun computeUpcomingRecurringInBase(
        recurring: List<RecurringTransactionEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager,
        horizonMillis: Long = 30L * 86_400_000L,
        nowMillis: Long = System.currentTimeMillis()
    ): Double = recurring
        .filter { !it.deleted && it.active && TransactionType.fromRaw(it.type) == TransactionType.EXPENSE && it.nextDueDateMillis <= nowMillis + horizonMillis }
        .sumOf { currencyManager.convert(it.amount, it.currency, baseCurrency) }
}

package com.example

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.example.data.ai.SpendWiseAiRepository
import com.example.data.currency.CurrencyManager
import com.example.data.local.BudgetEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.local.PreferencesStore
import com.example.data.local.RecurringTransactionEntity
import com.example.data.local.SavingsGoalEntity
import com.example.data.local.SpendWiseDatabase
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import com.example.data.model.AccountType
import com.example.data.model.BudgetPeriod
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.LedgerCalculator
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.SupportedCurrency
import com.example.data.model.SyncStatus
import com.example.data.model.TransactionType
import com.example.data.remote.AccountHasHistoryException
import com.example.data.remote.NetworkMonitor
import com.example.data.remote.ReportExporter
import com.example.data.remote.SpendWiseRepository
import com.example.notifications.DailySummaryWorker
import com.example.notifications.NotificationChannels
import com.example.notifications.NotificationEvaluator
import com.example.notifications.PaymentReminderWorker
import com.example.notifications.WeeklyReportWorker
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpendWiseUpgradeTest {

    private lateinit var context: Context
    private lateinit var dbFile: File
    private lateinit var db: SpendWiseDatabase
    private lateinit var prefs: PreferencesStore
    private lateinit var currencyManager: CurrencyManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFile = File(context.cacheDir, "upgrade_test_${System.nanoTime()}.db")
        db = Room.databaseBuilder(context, SpendWiseDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                SpendWiseDatabase.MIGRATION_1_2,
                SpendWiseDatabase.MIGRATION_2_3,
                SpendWiseDatabase.MIGRATION_3_4,
                SpendWiseDatabase.MIGRATION_4_5,
                SpendWiseDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()
        prefs = PreferencesStore(context)
        currencyManager = CurrencyManager(prefs, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
    }

    @After
    fun tearDown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
        dbFile.delete()
        File("${dbFile.absolutePath}-wal").delete()
        File("${dbFile.absolutePath}-shm").delete()
    }

    @Test
    fun `room migration 1 to 2 preserves all existing v1 records and seeds default account columns`() =
        runBlocking {
            val migDbFile = File(context.cacheDir, "migration_v1_v2_${System.nanoTime()}.db")
            try {
                // Create genuine Room v1 schema on disk using FrameworkSQLiteOpenHelper
                val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
                    SupportSQLiteOpenHelper.Configuration.builder(context)
                        .name(migDbFile.absolutePath)
                        .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                            override fun onCreate(db: SupportSQLiteDatabase) {
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS `user_profiles` (
                                        `userId` TEXT NOT NULL,
                                        `displayName` TEXT NOT NULL,
                                        `email` TEXT,
                                        `photoUrl` TEXT,
                                        `baseCurrency` TEXT NOT NULL,
                                        `language` TEXT NOT NULL,
                                        `themeMode` TEXT NOT NULL,
                                        `budgetWarningPercent` INTEGER NOT NULL,
                                        `aiConsentGranted` INTEGER NOT NULL,
                                        `syncStatus` TEXT NOT NULL,
                                        `clientUpdatedAtMillis` INTEGER NOT NULL,
                                        PRIMARY KEY(`userId`)
                                    )
                                    """.trimIndent()
                                )
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS `transactions` (
                                        `id` TEXT NOT NULL,
                                        `userId` TEXT NOT NULL,
                                        `type` TEXT NOT NULL,
                                        `amount` REAL NOT NULL,
                                        `currency` TEXT NOT NULL,
                                        `categoryId` TEXT NOT NULL,
                                        `categoryName` TEXT NOT NULL,
                                        `note` TEXT,
                                        `paymentMethod` TEXT NOT NULL,
                                        `receiptUri` TEXT,
                                        `transactionDateMillis` INTEGER NOT NULL,
                                        `recurringId` TEXT,
                                        `deleted` INTEGER NOT NULL,
                                        `syncStatus` TEXT NOT NULL,
                                        `clientUpdatedAtMillis` INTEGER NOT NULL,
                                        PRIMARY KEY(`id`)
                                    )
                                    """.trimIndent()
                                )
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS `budgets` (
                                        `id` TEXT NOT NULL, `userId` TEXT NOT NULL, `name` TEXT NOT NULL,
                                        `categoryId` TEXT NOT NULL, `categoryName` TEXT NOT NULL, `amount` REAL NOT NULL,
                                        `currency` TEXT NOT NULL, `period` TEXT NOT NULL, `alertThresholdPercent` INTEGER NOT NULL,
                                        `startDateMillis` INTEGER NOT NULL, `endDateMillis` INTEGER NOT NULL,
                                        `deleted` INTEGER NOT NULL, `syncStatus` TEXT NOT NULL, `clientUpdatedAtMillis` INTEGER NOT NULL,
                                        PRIMARY KEY(`id`)
                                    )
                                    """.trimIndent()
                                )
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS `goals` (
                                        `id` TEXT NOT NULL, `userId` TEXT NOT NULL, `name` TEXT NOT NULL,
                                        `targetAmount` REAL NOT NULL, `currentAmount` REAL NOT NULL,
                                        `currency` TEXT NOT NULL, `deadlineMillis` INTEGER NOT NULL,
                                        `deleted` INTEGER NOT NULL, `syncStatus` TEXT NOT NULL, `clientUpdatedAtMillis` INTEGER NOT NULL,
                                        PRIMARY KEY(`id`)
                                    )
                                    """.trimIndent()
                                )
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS `categories` (
                                        `id` TEXT NOT NULL, `userId` TEXT NOT NULL, `name` TEXT NOT NULL,
                                        `type` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `colorHex` TEXT NOT NULL,
                                        `custom` INTEGER NOT NULL, `deleted` INTEGER NOT NULL,
                                        `syncStatus` TEXT NOT NULL, `clientUpdatedAtMillis` INTEGER NOT NULL,
                                        PRIMARY KEY(`id`)
                                    )
                                    """.trimIndent()
                                )
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS `recurring_transactions` (
                                        `id` TEXT NOT NULL, `userId` TEXT NOT NULL, `type` TEXT NOT NULL,
                                        `amount` REAL NOT NULL, `currency` TEXT NOT NULL,
                                        `categoryId` TEXT NOT NULL, `categoryName` TEXT NOT NULL,
                                        `note` TEXT, `paymentMethod` TEXT NOT NULL, `frequency` TEXT NOT NULL,
                                        `nextDueDateMillis` INTEGER NOT NULL, `active` INTEGER NOT NULL,
                                        `deleted` INTEGER NOT NULL, `syncStatus` TEXT NOT NULL, `clientUpdatedAtMillis` INTEGER NOT NULL,
                                        PRIMARY KEY(`id`)
                                    )
                                    """.trimIndent()
                                )
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS `pending_sync_ops` (
                                        `opKey` TEXT NOT NULL, `userId` TEXT NOT NULL, `collectionName` TEXT NOT NULL,
                                        `documentId` TEXT NOT NULL, `operation` TEXT NOT NULL, `retryCount` INTEGER NOT NULL,
                                        `lastError` TEXT, `queuedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`opKey`)
                                    )
                                    """.trimIndent()
                                )

                                // Insert pre-existing v1 financial records
                                db.execSQL(
                                    """
                                    INSERT INTO user_profiles VALUES ('u_legacy', 'Legacy User', 'legacy@spendwise.app', NULL, 'LKR', 'en', 'dark', 80, 1, 'SYNCED', 1000)
                                    """.trimIndent()
                                )
                                db.execSQL(
                                    """
                                    INSERT INTO transactions VALUES ('tx_v1_1', 'u_legacy', 'expense', 4500.0, 'LKR', 'exp_food', 'Food', 'Legacy dinner', 'Cash', NULL, 2000, NULL, 0, 'SYNCED', 2000)
                                    """.trimIndent()
                                )
                                db.execSQL(
                                    """
                                    INSERT INTO recurring_transactions VALUES ('rec_v1_1', 'u_legacy', 'expense', 1200.0, 'LKR', 'exp_utilities', 'Utilities', 'Water', 'Bank', 'monthly', 3000, 1, 0, 'SYNCED', 3000)
                                    """.trimIndent()
                                )
                            }

                            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                        })
                        .build()
                )
                v1Helper.writableDatabase.close()
                v1Helper.close()

                // Open via Room v3 with explicit MIGRATION_1_2 + MIGRATION_2_3 (must NOT wipe legacy rows!)
                val migratedDb = Room.databaseBuilder(context, SpendWiseDatabase::class.java, migDbFile.absolutePath)
                    .addMigrations(
                        SpendWiseDatabase.MIGRATION_1_2,
                        SpendWiseDatabase.MIGRATION_2_3,
                        SpendWiseDatabase.MIGRATION_3_4,
                        SpendWiseDatabase.MIGRATION_4_5,
                        SpendWiseDatabase.MIGRATION_5_6,
                        SpendWiseDatabase.MIGRATION_6_7
                    )
                    .allowMainThreadQueries()
                    .build()
                try {
                    val dao = migratedDb.spendWiseDao()
                    val profile = dao.getProfile("u_legacy")
                    assertNotNull(profile)
                    assertEquals("LKR", profile!!.baseCurrency)

                    val txs = dao.getTransactionsSync("u_legacy")
                    assertEquals(1, txs.size)
                    assertEquals("Legacy dinner", txs.first().note)
                    assertEquals(DEFAULT_ACCOUNT_ID, txs.first().accountId)
                    assertEquals(1.0, txs.first().exchangeRate, 0.0001)

                    val rec = dao.observeRecurring("u_legacy").first()
                    assertEquals(1, rec.size)
                    assertEquals(DEFAULT_ACCOUNT_ID, rec.first().accountId)

                    // Ensure new v2 tables are operational immediately after migration
                    dao.upsertAccount(
                        FinancialAccountEntity(
                            id = "acc_boc",
                            userId = "u_legacy",
                            name = "BOC Savings",
                            type = AccountType.SAVINGS.value,
                            initialBalance = 50000.0,
                            currency = "LKR",
                            iconKey = "savings",
                            colorHex = "#10B981",
                            syncStatus = SyncStatus.PENDING_CREATE.value,
                            clientUpdatedAtMillis = 4000L
                        )
                    )
                    assertEquals(1, dao.getActiveAccountsSync("u_legacy").size)
                } finally {
                    migratedDb.close()
                }
            } finally {
                migDbFile.delete()
            }
        }

    @Test
    fun `multi-currency supports 31 ISO currencies, manual rate overrides, and historical FX preservation`() =
        runBlocking {
            assertTrue(SupportedCurrency.entries.size >= 31)
            assertEquals(0, SupportedCurrency.fromCode("JPY").decimals)
            assertEquals(0, SupportedCurrency.fromCode("KRW").decimals)
            assertEquals(2, SupportedCurrency.fromCode("LKR").decimals)

            // Capture a historical EUR transaction when rate 1 EUR = 1.10 USD
            val historicalConverted = 110.0
            val historicalRate = 1.10
            val historicalTx = TransactionEntity(
                id = "tx_hist_1",
                userId = "u_fx",
                type = TransactionType.EXPENSE.value,
                amount = 100.0,
                currency = "EUR",
                categoryId = "exp_food",
                categoryName = "Food",
                note = "Paris cafe",
                paymentMethod = "Card",
                receiptUri = null,
                transactionDateMillis = 1000L,
                recurringId = null,
                deleted = false,
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = 1000L,
                accountId = "acc_eur",
                exchangeRate = historicalRate,
                convertedAmount = historicalConverted,
                baseCurrency = "USD",
                exchangeRateTimestampMillis = 1000L
            )

            // Now manually change today's USD -> EUR FX rate dramatically (1 USD = 0.5 EUR => 1 EUR = 2.0 USD)
            assertTrue(currencyManager.setManualPairRate("USD", "EUR", 0.5))
            assertEquals(2.0, currencyManager.getExchangeRate("EUR", "USD").rate, 0.001)

            // Historical report MUST preserve the original 110.0 USD snapshot instead of recalculating to 200.0
            val resolvedHistorical = LedgerCalculator.resolveTransactionInBase(
                tx = historicalTx,
                baseCurrency = "USD",
                currencyManager = currencyManager
            )
            assertEquals(110.0, resolvedHistorical, 0.001)

            // Live conversion for new transactions uses the manual rate (100 EUR -> 200 USD)
            assertEquals(200.0, currencyManager.convert(100.0, "EUR", "USD"), 0.01)

            // Reset manual rate restores automatic reference rate
            currencyManager.clearManualRate("EUR")
            assertFalse(currencyManager.getExchangeRate("EUR", "USD").isManual)
        }

    @Test
    fun `ledger balance formula and transfer isolation compute exact multi-account balances`() =
        runBlocking {
            val usdWallet = FinancialAccountEntity(
                id = "acc_usd",
                userId = "u_ledger",
                name = "USD Cash",
                type = AccountType.CASH_WALLET.value,
                initialBalance = 1000.0,
                currency = "USD",
                iconKey = "cash",
                colorHex = "#10B981",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = 100L
            )
            val lkrBank = FinancialAccountEntity(
                id = "acc_lkr",
                userId = "u_ledger",
                name = "BOC Savings",
                type = AccountType.SAVINGS.value,
                initialBalance = 50_000.0,
                currency = "LKR",
                iconKey = "savings",
                colorHex = "#0EA5E9",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = 100L
            )

            val now = System.currentTimeMillis()
            val txs = listOf(
                // +500 USD income into USD Cash
                TransactionEntity(
                    id = "tx_inc",
                    userId = "u_ledger",
                    type = TransactionType.INCOME.value,
                    amount = 500.0,
                    currency = "USD",
                    categoryId = "inc_salary",
                    categoryName = "Salary",
                    note = null,
                    paymentMethod = "Bank",
                    receiptUri = null,
                    transactionDateMillis = now,
                    recurringId = null,
                    deleted = false,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = now,
                    accountId = "acc_usd",
                    exchangeRate = 1.0,
                    convertedAmount = 500.0,
                    baseCurrency = "USD"
                ),
                // -150 USD expense from USD Cash
                TransactionEntity(
                    id = "tx_exp",
                    userId = "u_ledger",
                    type = TransactionType.EXPENSE.value,
                    amount = 150.0,
                    currency = "USD",
                    categoryId = "exp_food",
                    categoryName = "Food",
                    note = null,
                    paymentMethod = "Cash",
                    receiptUri = null,
                    transactionDateMillis = now,
                    recurringId = null,
                    deleted = false,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = now,
                    accountId = "acc_usd",
                    exchangeRate = 1.0,
                    convertedAmount = 150.0,
                    baseCurrency = "USD"
                )
            )

            // Transfer 200 USD from USD Cash -> BOC Savings at 300.0 LKR/USD = 60,000 LKR
            val transfers = listOf(
                TransferEntity(
                    id = "tr_1",
                    userId = "u_ledger",
                    fromAccountId = "acc_usd",
                    toAccountId = "acc_lkr",
                    fromAccountName = "USD Cash",
                    toAccountName = "BOC Savings",
                    amount = 200.0,
                    fromCurrency = "USD",
                    toCurrency = "LKR",
                    exchangeRate = 300.0,
                    convertedAmount = 60_000.0,
                    transferDateMillis = now,
                    note = "Remittance",
                    deleted = false,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = now
                )
            )

            val summaries = LedgerCalculator.computeAllAccountSummaries(
                accounts = listOf(usdWallet, lkrBank),
                transactions = txs,
                transfers = transfers,
                baseCurrency = "USD",
                currencyManager = currencyManager
            )
            val usdSummary = summaries.first { it.account.id == "acc_usd" }
            val lkrSummary = summaries.first { it.account.id == "acc_lkr" }

            // USD Cash: 1000 + 500 - 150 - 200 + 0 = 1150 USD
            assertEquals(1150.0, usdSummary.currentBalance, 0.001)
            // BOC Savings: 50,000 + 0 - 0 - 0 + 60,000 = 110,000 LKR
            assertEquals(110_000.0, lkrSummary.currentBalance, 0.001)

            // AI context & CSV report must include accounts + transfer volume while keeping Income/Expense isolated
            val aiRepo = SpendWiseAiRepository(currencyManager)
            val ctx = aiRepo.buildMinimizedFinancialContext(
                baseCurrency = "USD",
                transactions = txs,
                budgets = emptyList(),
                goals = emptyList(),
                accounts = listOf(usdWallet, lkrBank),
                transfers = transfers
            )
            assertTrue(ctx.contains("USD Cash"))
            assertTrue(ctx.contains("BOC Savings"))
            assertTrue(ctx.contains("500.00"))
            assertTrue(ctx.contains("150.00"))
            assertTrue(ctx.contains("Internal Transfers (excluded from income/expense)"))

            val csvText = ReportExporter.buildCsvContent(
                transactions = txs,
                baseCurrency = "USD",
                currencyManager = currencyManager,
                accounts = listOf(usdWallet, lkrBank),
                transfers = transfers
            )
            assertTrue(csvText.contains("\"USD Cash\""))
            assertTrue(csvText.contains("\"Internal Transfer\""))
        }

    @Test
    fun `account safe delete guard rejects deleting active history until archived or reassigned`() =
        runBlocking {
            val dao = db.spendWiseDao()
            val networkMonitor = NetworkMonitor(context)
            val firestore = FirebaseFirestore.getInstance(context.getString(R.string.firestore_database_id))
            val repo = SpendWiseRepository(
                db = firestore,
                dao = dao,
                preferencesStore = prefs,
                networkMonitor = networkMonitor,
                currencyManager = currencyManager,
                appContext = context
            )
            try {
                val acc1 = repo.saveAccount(
                    userId = "u_acc",
                    existingId = null,
                    name = "Checking",
                    type = AccountType.CURRENT,
                    initialBalance = 500.0,
                    currency = "USD",
                    iconKey = "current",
                    colorHex = "#10B981",
                    institutionName = "Chase",
                    description = null,
                    lowBalanceThreshold = 100.0
                ).getOrThrow()

                val acc2 = repo.saveAccount(
                    userId = "u_acc",
                    existingId = null,
                    name = "Vault",
                    type = AccountType.SAVINGS,
                    initialBalance = 2000.0,
                    currency = "USD",
                    iconKey = "savings",
                    colorHex = "#0EA5E9",
                    institutionName = null,
                    description = null,
                    lowBalanceThreshold = null
                ).getOrThrow()

                val txId = repo.saveTransaction(
                    userId = "u_acc",
                    existingId = null,
                    type = TransactionType.EXPENSE,
                    amount = 45.0,
                    currency = "USD",
                    categoryId = "exp_food",
                    categoryName = "Food",
                    note = "Lunch",
                    paymentMethod = "Card",
                    receiptUri = null,
                    transactionDateMillis = System.currentTimeMillis(),
                    accountId = acc1
                ).getOrThrow()

                // 1. Delete without force/reassign fails with AccountHasHistoryException
                val failedDelete = repo.deleteAccountSafely(userId = "u_acc", accountId = acc1)
                assertTrue(failedDelete.isFailure)
                assertTrue(failedDelete.exceptionOrNull() is AccountHasHistoryException)

                // 2. Archive preserves history and hides from active accounts
                repo.setAccountArchived("u_acc", acc1, true).getOrThrow()
                assertTrue(dao.getAccountById(acc1)!!.archived)
                repo.setAccountArchived("u_acc", acc1, false).getOrThrow()

                // 3. Reassign transactions to acc2 & safely delete acc1
                repo.deleteAccountSafely(userId = "u_acc", accountId = acc1, reassignToAccountId = acc2).getOrThrow()
                assertTrue(dao.getAccountById(acc1)!!.deleted)
                val migratedTx = dao.getTransactionById(txId)
                assertNotNull(migratedTx)
                assertEquals(acc2, migratedTx!!.accountId)
            } finally {
                networkMonitor.release()
            }
        }

    @Test
    fun `smart notifications declare POST_NOTIFICATIONS, register 7 channels, evaluate & deduplicate alerts, and run workers`() =
        runBlocking {
            // Permission & Play-policy compliance audit (opt-in NotificationListenerService, no SMS, no READ_MEDIA_IMAGES)
            @Suppress("DEPRECATION")
            val pkgInfo = context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS
            )
            val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
            assertTrue(Manifest.permission.POST_NOTIFICATIONS in perms)
            assertTrue(Manifest.permission.CAMERA in perms)
            assertFalse(Manifest.permission.READ_EXTERNAL_STORAGE in perms)
            assertFalse("android.permission.READ_MEDIA_IMAGES" in perms)
            assertFalse(Manifest.permission.READ_SMS in perms)
            assertTrue(
                "Opt-in RECEIVE_SMS permission must be declared for configured SMS sender auto-detection",
                Manifest.permission.RECEIVE_SMS in perms
            )
            assertTrue(
                "SmsTransactionReceiver must be protected by BROADCAST_SMS permission",
                pkgInfo.receivers.orEmpty().any {
                    it.name.endsWith("SmsTransactionReceiver") &&
                        it.permission == Manifest.permission.BROADCAST_SMS
                }
            )
            val services = pkgInfo.services.orEmpty()
            assertTrue(
                "Opt-in SpendFlowNotificationListenerService must declare BIND_NOTIFICATION_LISTENER_SERVICE",
                services.any {
                    it.name.endsWith("SpendFlowNotificationListenerService") &&
                        it.permission == Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE
                }
            )
            val receivers = pkgInfo.receivers.orEmpty()
            assertTrue(
                "SpendWiseBalanceWidgetProvider must be registered",
                receivers.any { it.name.endsWith("SpendWiseBalanceWidgetProvider") }
            )

            // 7 Notification Channels
            NotificationChannels.registerAllChannels(context)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val registeredIds = manager.notificationChannels.map { it.id }.toSet()
            assertEquals(7, NotificationChannels.allSpecs.size)
            NotificationChannels.allSpecs.forEach { spec ->
                assertTrue("Channel ${spec.id} must be registered", spec.id in registeredIds)
            }

            // Populate budget (90% used), low balance account, approaching goal (75%), and recurring bill due tomorrow
            val dao = db.spendWiseDao()
            val now = System.currentTimeMillis()
            val monthStart = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

            dao.upsertNotificationSettings(NotificationSettingsEntity(userId = "u_notif"))
            dao.upsertAccount(
                FinancialAccountEntity(
                    id = "acc_low",
                    userId = "u_notif",
                    name = "Cash Pocket",
                    type = AccountType.CASH_WALLET.value,
                    initialBalance = 40.0,
                    currency = "USD",
                    iconKey = "cash",
                    colorHex = "#10B981",
                    lowBalanceThreshold = 100.0,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = now
                )
            )
            dao.upsertBudget(
                BudgetEntity(
                    id = "b_notif",
                    userId = "u_notif",
                    name = "Food Budget",
                    categoryId = "exp_food",
                    categoryName = "Food",
                    amount = 100.0,
                    currency = "USD",
                    period = BudgetPeriod.MONTHLY.value,
                    alertThresholdPercent = 80,
                    startDateMillis = monthStart,
                    endDateMillis = now + 86_400_000L,
                    deleted = false,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = now
                )
            )
            dao.upsertTransaction(
                TransactionEntity(
                    id = "tx_b_notif",
                    userId = "u_notif",
                    type = TransactionType.EXPENSE.value,
                    amount = 90.0,
                    currency = "USD",
                    categoryId = "exp_food",
                    categoryName = "Food",
                    note = "Dinner",
                    paymentMethod = "Cash",
                    receiptUri = null,
                    transactionDateMillis = now,
                    recurringId = null,
                    deleted = false,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = now,
                    accountId = "acc_low",
                    exchangeRate = 1.0,
                    convertedAmount = 90.0,
                    baseCurrency = "USD"
                )
            )
            dao.upsertGoal(
                SavingsGoalEntity(
                    id = "g_notif",
                    userId = "u_notif",
                    name = "Laptop",
                    targetAmount = 1000.0,
                    currentAmount = 750.0,
                    currency = "USD",
                    deadlineMillis = now + 86_400_000L * 20,
                    deleted = false,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = now
                )
            )
            dao.upsertRecurring(
                RecurringTransactionEntity(
                    id = "rec_notif",
                    userId = "u_notif",
                    type = TransactionType.EXPENSE.value,
                    amount = 20.0,
                    currency = "USD",
                    categoryId = "exp_subscriptions",
                    categoryName = "Subscriptions",
                    note = "Music",
                    paymentMethod = "Card",
                    frequency = RecurrenceFrequency.MONTHLY.value,
                    nextDueDateMillis = now + 12 * 3600_000L,
                    active = true,
                    deleted = false,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = now,
                    accountId = "acc_low"
                )
            )

            val evaluator = NotificationEvaluator(dao, currencyManager)
            val firstDispatched = evaluator.evaluateAndDispatch(context, "u_notif", "USD")
            assertTrue("Expected budget, low-balance, goal, and payment alerts", firstDispatched.size >= 4)

            // Deduplication check: immediate re-run dispatches 0 duplicate notifications
            val secondDispatched = evaluator.evaluateAndDispatch(context, "u_notif", "USD")
            assertTrue(secondDispatched.isEmpty())

            // Sync failure alert + deduplication
            evaluator.recordSyncAlertIfEnabled(context, "u_notif", 3)
            evaluator.recordSyncAlertIfEnabled(context, "u_notif", 3)
            val syncLogs = dao.observeNotificationLogs("u_notif").first()
                .filter { it.channelId == NotificationChannels.CHANNEL_SYNC_UPDATES }
            assertEquals(1, syncLogs.size)

            // WorkManager coroutine workers execute cleanly in TestListenableWorkerBuilder
            prefs.setActiveUserId("u_notif")
            val dailyResult = TestListenableWorkerBuilder<DailySummaryWorker>(context).build().doWork()
            val weeklyResult = TestListenableWorkerBuilder<WeeklyReportWorker>(context).build().doWork()
            val reminderResult = TestListenableWorkerBuilder<PaymentReminderWorker>(context).build().doWork()
            assertEquals(ListenableWorker.Result.success(), dailyResult)
            assertEquals(ListenableWorker.Result.success(), weeklyResult)
            assertEquals(ListenableWorker.Result.success(), reminderResult)
        }
}

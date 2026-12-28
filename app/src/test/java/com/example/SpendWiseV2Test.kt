package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.currency.CurrencyManager
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.local.PreferencesStore
import com.example.data.local.SpendWiseDatabase
import com.example.data.local.TransactionEntity
import com.example.data.model.AccountType
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.LedgerCalculator
import com.example.data.model.SyncStatus
import com.example.data.model.TransactionType
import com.example.data.remote.NetworkMonitor
import com.example.data.remote.SpendWiseRepository
import com.example.notifications.reader.ConfidenceLevel
import com.example.notifications.reader.DetectedTransactionRepository
import com.example.notifications.reader.DetectionOutcome
import com.example.notifications.reader.NotificationSourceCatalog
import com.example.notifications.reader.TransactionNotificationParser
import com.example.ui.auth.AuthValidator
import com.example.ui.screens.DeveloperBranding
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpendWiseV2Test {

    private lateinit var context: Context
    private lateinit var dbFile: File
    private lateinit var db: SpendWiseDatabase
    private lateinit var prefs: PreferencesStore
    private lateinit var currencyManager: CurrencyManager
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var repo: SpendWiseRepository
    private lateinit var detectedRepo: DetectedTransactionRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFile = File(context.cacheDir, "spendwise_v2_test_${System.nanoTime()}.db")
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
        networkMonitor = NetworkMonitor(context)
        val firestore = FirebaseFirestore.getInstance(context.getString(R.string.firestore_database_id))
        repo = SpendWiseRepository(
            db = firestore,
            dao = db.spendWiseDao(),
            preferencesStore = prefs,
            networkMonitor = networkMonitor,
            currencyManager = currencyManager,
            appContext = context
        )
        detectedRepo = DetectedTransactionRepository(
            dao = db.spendWiseDao(),
            spendWiseRepository = repo,
            currencyManager = currencyManager,
            appContext = context
        )
    }

    @After
    fun tearDown() {
        if (::networkMonitor.isInitialized) {
            networkMonitor.release()
        }
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
        dbFile.delete()
        File("${dbFile.absolutePath}-wal").delete()
        File("${dbFile.absolutePath}-shm").delete()
    }

    @Test
    fun `auth validator enforces email format, login rules, and strong password registration`() {
        assertTrue(AuthValidator.isValidEmail("user@prasatek.lk"))
        assertFalse(AuthValidator.isValidEmail("invalid-email"))

        assertNotNull(AuthValidator.validateLogin("", "secret123"))
        assertNotNull(AuthValidator.validateLogin("user@prasatek.lk", "123"))
        assertNull(AuthValidator.validateLogin("user@prasatek.lk", "secret123"))

        assertNotNull(AuthValidator.validateRegistration("A", "user@prasatek.lk", "Pass1234", "Pass1234"))
        assertNotNull(AuthValidator.validateRegistration("Kasun Perera", "user@prasatek.lk", "allletters", "allletters"))
        assertNotNull(AuthValidator.validateRegistration("Kasun Perera", "user@prasatek.lk", "12345678", "12345678"))
        assertNotNull(AuthValidator.validateRegistration("Kasun Perera", "user@prasatek.lk", "Pass1234", "Different1"))
        assertNull(AuthValidator.validateRegistration("Kasun Perera", "user@prasatek.lk", "Pass1234", "Pass1234"))
    }

    @Test
    fun `notification parser rejects OTPs, logins, promos, failed alerts and parses multi-currency banks`() {
        // Strict rejections
        val otp = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            appDisplayName = "Messages",
            title = "BOC Bank",
            body = "Your OTP is 482910 for Rs. 15,000.00 payment. Do not share this code."
        )
        assertFalse("OTP must be strictly ignored", otp.isTransaction)

        val loginAlert = TransactionNotificationParser.parse(
            packageName = "lk.combank.digital",
            appDisplayName = "ComBank",
            title = "Security Alert",
            body = "You signed in from a new device at 10:15 AM."
        )
        assertFalse("Login alert must be ignored", loginAlert.isTransaction)

        val promo = TransactionNotificationParser.parse(
            packageName = "lk.frimi",
            appDisplayName = "FriMi",
            title = "Weekend Offer",
            body = "Get 25% off cashback offer when you pay Rs. 5,000 at Keells!"
        )
        assertFalse("Promotional message must be ignored", promo.isTransaction)

        val declined = TransactionNotificationParser.parse(
            packageName = "lk.sampath.vishwa",
            appDisplayName = "Sampath",
            title = "Transaction Declined",
            body = "Payment of LKR 12,400.00 at Daraz failed due to insufficient funds."
        )
        assertFalse("Declined payment must be ignored", declined.isTransaction)

        val upcoming = TransactionNotificationParser.parse(
            packageName = "com.chase.sig.android",
            appDisplayName = "Chase",
            title = "Upcoming Bill",
            body = "Your bill payment of USD 85.00 is due tomorrow."
        )
        assertFalse("Upcoming bill notice must be ignored", upcoming.isTransaction)

        // Valid LKR bank debit with trailing Avl Bal (must extract transaction amount, NOT balance!)
        val lkrDebit = TransactionNotificationParser.parse(
            packageName = "lk.combank.digital",
            appDisplayName = "Commercial Bank Digital",
            title = "ComBank Debit Alert",
            body = "Rs. 4,250.00 spent at Keells Super using credit card ending 4421. Ref 991823. Avl Bal: Rs. 142,800.00"
        )
        assertTrue(lkrDebit.isTransaction)
        assertEquals(TransactionType.EXPENSE, lkrDebit.type)
        assertEquals(4250.0, lkrDebit.amount, 0.01)
        assertEquals("LKR", lkrDebit.currency)
        assertEquals("exp_food", lkrDebit.suggestedCategoryId)
        assertEquals("Card ••4421", lkrDebit.accountHint)
        assertEquals(ConfidenceLevel.HIGH, lkrDebit.confidenceLevel)

        // Valid multi-currency income notifications (USD, EUR, INR, AED, SGD)
        val usdSalary = TransactionNotificationParser.parse(
            packageName = "com.chase.sig.android",
            appDisplayName = "Chase Mobile",
            title = "Deposit Alert",
            body = "USD 3,500.00 credited as salary to A/C XX9102. Txn completed."
        )
        assertTrue(usdSalary.isTransaction)
        assertEquals(TransactionType.INCOME, usdSalary.type)
        assertEquals(3500.0, usdSalary.amount, 0.01)
        assertEquals("USD", usdSalary.currency)
        assertEquals("inc_salary", usdSalary.suggestedCategoryId)
        assertEquals(ConfidenceLevel.HIGH, usdSalary.confidenceLevel)

        val eurDebit = TransactionNotificationParser.parse(
            packageName = "com.revolut.revolut",
            appDisplayName = "Revolut",
            title = "Revolut Payment",
            body = "You paid €48.90 at Starbucks Paris via card ending 1188."
        )
        assertTrue(eurDebit.isTransaction)
        assertEquals("EUR", eurDebit.currency)
        assertEquals(48.90, eurDebit.amount, 0.01)
        assertEquals("exp_food", eurDebit.suggestedCategoryId)

        val inrDebit = TransactionNotificationParser.parse(
            packageName = "com.snapwork.hdfc",
            appDisplayName = "HDFC Bank Mobile",
            title = "HDFC UPI Debit",
            body = "Rs. 850.00 debited via HDFC UPI at Uber India. Ref TXN2201."
        )
        assertTrue(inrDebit.isTransaction)
        assertEquals("INR", inrDebit.currency)
        assertEquals("exp_transport", inrDebit.suggestedCategoryId)
    }

    @Test
    fun `auto-entry, duplicate detection, pending isolation, and approval preserve ledger accuracy`() =
        runBlocking {
            val uid = "u_reader_v2"
            val dao = db.spendWiseDao()
            dao.upsertNotificationSettings(
                NotificationSettingsEntity(
                    userId = uid,
                    smartDetectionEnabled = true,
                    autoSaveExpenseEnabled = true,
                    autoSaveIncomeEnabled = true,
                    queueUncertainForReview = true
                )
            )
            val lkrAccount = FinancialAccountEntity(
                id = "acc_lkr_4421",
                userId = uid,
                name = "ComBank Card 4421",
                type = AccountType.CREDIT_CARD.value,
                initialBalance = 50_000.0,
                currency = "LKR",
                iconKey = "card",
                colorHex = "#10B981",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = 100L
            )
            dao.upsertAccount(lkrAccount)
            NotificationSourceCatalog.ensureDefaultSourcesSeeded(dao, uid)

            val ts = System.currentTimeMillis()
            // 1. High-confidence notification -> AUTO_SAVED + pending Firestore sync queued
            val highParsed = TransactionNotificationParser.parse(
                packageName = "lk.combank.digital",
                appDisplayName = "Commercial Bank Digital",
                title = "ComBank Debit",
                body = "LKR 2,500.00 spent at Keells Super using card ending 4421. Ref 7711.",
                timestampMillis = ts
            )
            val firstRes = detectedRepo.processParsedNotification(
                userId = uid,
                sourcePackage = "lk.combank.digital",
                sourceAppName = "Commercial Bank Digital",
                parsed = highParsed
            )
            assertEquals(DetectionOutcome.AUTO_SAVED, firstRes.outcome)
            assertNotNull(firstRes.linkedTransactionId)

            val txsAfterFirst = dao.getTransactionsSync(uid)
            assertEquals(1, txsAfterFirst.size)
            assertEquals(2500.0, txsAfterFirst.first().amount, 0.01)
            assertEquals("acc_lkr_4421", txsAfterFirst.first().accountId)
            assertTrue(
                dao.getPendingSyncOps(uid).any { it.documentId == firstRes.linkedTransactionId }
            )

            // 2. Identical reposted notification within 5-minute bucket -> DUPLICATE_SKIPPED
            val dupRes = detectedRepo.processParsedNotification(
                userId = uid,
                sourcePackage = "lk.combank.digital",
                sourceAppName = "Commercial Bank Digital",
                parsed = highParsed.copy(timestampMillis = ts + 20_000L)
            )
            assertEquals(DetectionOutcome.DUPLICATE_SKIPPED, dupRes.outcome)
            assertEquals(1, dao.getTransactionsSync(uid).size)

            // 3. Different manual transaction already logged +-3 minutes away -> flagged DUPLICATE, not added again
            val manualTxId = repo.saveTransaction(
                userId = uid,
                existingId = null,
                type = TransactionType.EXPENSE,
                amount = 1800.0,
                currency = "LKR",
                categoryId = "exp_transport",
                categoryName = "Transport",
                note = "PickMe ride",
                paymentMethod = "Card",
                receiptUri = null,
                transactionDateMillis = ts + 1000L,
                accountId = "acc_lkr_4421"
            ).getOrThrow()
            val overlapParsed = TransactionNotificationParser.parse(
                packageName = "lk.frimi",
                appDisplayName = "FriMi",
                title = "FriMi Alert",
                body = "LKR 1,800.00 paid to PickMe using FriMi.",
                timestampMillis = ts + 30_000L
            )
            val overlapRes = detectedRepo.processParsedNotification(
                userId = uid,
                sourcePackage = "lk.frimi",
                sourceAppName = "FriMi",
                parsed = overlapParsed
            )
            assertEquals(DetectionOutcome.DUPLICATE_SKIPPED, overlapRes.outcome)
            assertEquals(manualTxId, overlapRes.linkedTransactionId)

            // 4. Uncertain / medium-confidence notification -> QUEUED_FOR_REVIEW and isolated from balances
            val uncertainParsed = TransactionNotificationParser.parse(
                packageName = "com.unknown.notify",
                appDisplayName = "Alert App",
                title = "Payment",
                body = "Paid 750 at Local Bakery",
                timestampMillis = ts + 60_000L,
                fallbackCurrency = "LKR"
            )
            assertTrue(uncertainParsed.isTransaction)
            assertEquals(ConfidenceLevel.MEDIUM, uncertainParsed.confidenceLevel)

            val queuedRes = detectedRepo.processParsedNotification(
                userId = uid,
                sourcePackage = "com.unknown.notify",
                sourceAppName = "Alert App",
                parsed = uncertainParsed
            )
            assertEquals(DetectionOutcome.QUEUED_FOR_REVIEW, queuedRes.outcome)
            assertEquals(1, dao.observePendingReviewCount(uid).first())

            // Balance before approval: 50,000 - 2,500 - 1,800 = 45,700 (750 pending is excluded!)
            val preSummary = LedgerCalculator.computeAllAccountSummaries(
                accounts = listOf(lkrAccount),
                transactions = dao.getTransactionsSync(uid),
                transfers = emptyList(),
                baseCurrency = "LKR",
                currencyManager = currencyManager
            ).first()
            assertEquals(45_700.0, preSummary.currentBalance, 0.01)

            // 5. Approve pending transaction -> promotes to confirmed ledger & updates balance
            val approvedTxId = detectedRepo.approveDetection(
                userId = uid,
                detectionId = queuedRes.detectedId!!,
                accountId = "acc_lkr_4421",
                categoryId = "exp_food",
                categoryName = "Food"
            ).getOrThrow()
            assertNotNull(approvedTxId)
            assertEquals(0, dao.observePendingReviewCount(uid).first())
            val postSummary = LedgerCalculator.computeAllAccountSummaries(
                accounts = listOf(lkrAccount),
                transactions = dao.getTransactionsSync(uid),
                transfers = emptyList(),
                baseCurrency = "LKR",
                currencyManager = currencyManager
            ).first()
            assertEquals(44_950.0, postSummary.currentBalance, 0.01)
        }

    @Test
    fun `room v1 to v2 to v3 migration preserves existing records and creates v3 reader schema`() =
        runBlocking {
            val migDbFile = File(context.cacheDir, "migration_v1_v3_${System.nanoTime()}.db")
            try {
                val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
                    SupportSQLiteOpenHelper.Configuration.builder(context)
                        .name(migDbFile.absolutePath)
                        .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                            override fun onCreate(db: SupportSQLiteDatabase) {
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS `user_profiles` (
                                        `userId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `email` TEXT,
                                        `photoUrl` TEXT, `baseCurrency` TEXT NOT NULL, `language` TEXT NOT NULL,
                                        `themeMode` TEXT NOT NULL, `budgetWarningPercent` INTEGER NOT NULL,
                                        `aiConsentGranted` INTEGER NOT NULL, `syncStatus` TEXT NOT NULL,
                                        `clientUpdatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`userId`)
                                    )
                                    """.trimIndent()
                                )
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS `transactions` (
                                        `id` TEXT NOT NULL, `userId` TEXT NOT NULL, `type` TEXT NOT NULL,
                                        `amount` REAL NOT NULL, `currency` TEXT NOT NULL, `categoryId` TEXT NOT NULL,
                                        `categoryName` TEXT NOT NULL, `note` TEXT, `paymentMethod` TEXT NOT NULL,
                                        `receiptUri` TEXT, `transactionDateMillis` INTEGER NOT NULL,
                                        `recurringId` TEXT, `deleted` INTEGER NOT NULL, `syncStatus` TEXT NOT NULL,
                                        `clientUpdatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`)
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
                                db.execSQL(
                                    "INSERT INTO transactions VALUES ('tx_v1_keep', 'u_mig', 'expense', 950.0, 'LKR', 'exp_food', 'Food', 'V1 coffee', 'Cash', NULL, 5000, NULL, 0, 'SYNCED', 5000)"
                                )
                            }

                            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                        })
                        .build()
                )
                v1Helper.writableDatabase.close()
                v1Helper.close()

                val upgraded = Room.databaseBuilder(context, SpendWiseDatabase::class.java, migDbFile.absolutePath)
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
                    val dao = upgraded.spendWiseDao()
                    val txs = dao.getTransactionsSync("u_mig")
                    assertEquals(1, txs.size)
                    assertEquals("V1 coffee", txs.first().note)
                    assertEquals(DEFAULT_ACCOUNT_ID, txs.first().accountId)

                    dao.upsertNotificationSettings(NotificationSettingsEntity(userId = "u_mig"))
                    val settings = dao.getNotificationSettings("u_mig")
                    assertNotNull(settings)
                    assertFalse(settings!!.smartDetectionEnabled)
                    assertTrue(settings.autoSaveExpenseEnabled)

                    NotificationSourceCatalog.ensureDefaultSourcesSeeded(dao, "u_mig")
                    assertTrue(dao.getNotificationSourcesSync("u_mig").size >= 15)
                } finally {
                    upgraded.close()
                }
            } finally {
                migDbFile.delete()
            }
        }

    @Test
    fun `developer branding constants and indexed ledger benchmark execute within budget`() =
        runBlocking {
            assertEquals("Prasatek System Solutions", DeveloperBranding.COMPANY_NAME)
            assertEquals("0719323239", DeveloperBranding.PHONE_NUMBER)
            assertEquals("info@prasatek.lk", DeveloperBranding.EMAIL)
            assertEquals("https://www.prasatek.lk", DeveloperBranding.WEBSITE_URL)
            assertEquals("PrasaTek SpendFlow", context.getString(R.string.app_name))

            val dao = db.spendWiseDao()
            val uid = "u_perf"
            val acc = FinancialAccountEntity(
                id = "acc_perf",
                userId = uid,
                name = "Perf Wallet",
                type = AccountType.CASH_WALLET.value,
                initialBalance = 100_000.0,
                currency = "USD",
                iconKey = "cash",
                colorHex = "#10B981",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = 100L
            )
            dao.upsertAccount(acc)
            val now = System.currentTimeMillis()
            val batch = (1..1000).map { idx ->
                TransactionEntity(
                    id = "tx_perf_$idx",
                    userId = uid,
                    type = if (idx % 5 == 0) TransactionType.INCOME.value else TransactionType.EXPENSE.value,
                    amount = 10.0 + (idx % 50),
                    currency = "USD",
                    categoryId = "exp_food",
                    categoryName = "Food",
                    note = "Item $idx",
                    paymentMethod = "Card",
                    receiptUri = null,
                    transactionDateMillis = now - idx * 60_000L,
                    recurringId = null,
                    deleted = false,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = now - idx
                ).copy(accountId = "acc_perf", exchangeRate = 1.0, convertedAmount = 10.0 + (idx % 50), baseCurrency = "USD")
            }

            val startMs = System.currentTimeMillis()
            dao.upsertTransactions(batch)
            val loaded = dao.getTransactionsSync(uid)
            val summaries = LedgerCalculator.computeAllAccountSummaries(
                accounts = listOf(acc),
                transactions = loaded,
                transfers = emptyList(),
                baseCurrency = "USD",
                currencyManager = currencyManager
            )
            val elapsedMs = System.currentTimeMillis() - startMs

            assertEquals(1000, loaded.size)
            assertEquals(1, summaries.size)
            assertTrue("Expected indexed 1,000-tx batch + calculation under 3000ms, took ${elapsedMs}ms", elapsedMs < 3000L)
        }
}

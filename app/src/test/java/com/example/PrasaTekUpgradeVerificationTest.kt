package com.example

import android.app.Notification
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
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.LedgerCalculator
import com.example.data.model.SyncStatus
import com.example.data.model.TransactionType
import com.example.data.remote.NetworkMonitor
import com.example.data.remote.SpendWiseRepository
import com.example.data.remote.SyncErrorClassifier
import com.example.data.remote.SyncErrorDisposition
import com.example.notifications.reader.ConfidenceLevel
import com.example.notifications.reader.DetectedTransactionRepository
import com.example.notifications.reader.DetectionOutcome
import com.example.notifications.reader.NotificationListenerFilter
import com.example.notifications.reader.NotificationSourceCatalog
import com.example.notifications.reader.TransactionNotificationParser
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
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
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PrasaTekUpgradeVerificationTest {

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
        dbFile = File(context.cacheDir, "prasatek_verify_${System.nanoTime()}.db")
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
    fun `migration 4 to 5 preserves v4 data and builds composite transaction indexes`() = runBlocking {
        val migFile = File(context.cacheDir, "mig_v4_v5_${System.nanoTime()}.db")
        try {
            val v4Helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(migFile.absolutePath)
                    .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            // Build schema v1 -> v4 using existing tested migrations
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS user_profiles (
                                    userId TEXT NOT NULL PRIMARY KEY, displayName TEXT NOT NULL,
                                    email TEXT, photoUrl TEXT, baseCurrency TEXT NOT NULL,
                                    language TEXT NOT NULL, themeMode TEXT NOT NULL,
                                    budgetWarningPercent INTEGER NOT NULL, aiConsentGranted INTEGER NOT NULL,
                                    syncStatus TEXT NOT NULL, clientUpdatedAtMillis INTEGER NOT NULL
                                )
                                """.trimIndent()
                            )
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS transactions (
                                    id TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, type TEXT NOT NULL,
                                    amount REAL NOT NULL, currency TEXT NOT NULL, categoryId TEXT NOT NULL,
                                    categoryName TEXT NOT NULL, note TEXT, paymentMethod TEXT NOT NULL,
                                    receiptUri TEXT, transactionDateMillis INTEGER NOT NULL, recurringId TEXT,
                                    deleted INTEGER NOT NULL, syncStatus TEXT NOT NULL, clientUpdatedAtMillis INTEGER NOT NULL
                                )
                                """.trimIndent()
                            )
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS budgets (
                                    id TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, name TEXT NOT NULL,
                                    categoryId TEXT NOT NULL, categoryName TEXT NOT NULL, amount REAL NOT NULL,
                                    currency TEXT NOT NULL, period TEXT NOT NULL, alertThresholdPercent INTEGER NOT NULL,
                                    startDateMillis INTEGER NOT NULL, endDateMillis INTEGER NOT NULL,
                                    deleted INTEGER NOT NULL, syncStatus TEXT NOT NULL, clientUpdatedAtMillis INTEGER NOT NULL
                                )
                                """.trimIndent()
                            )
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS goals (
                                    id TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, name TEXT NOT NULL,
                                    targetAmount REAL NOT NULL, currentAmount REAL NOT NULL, currency TEXT NOT NULL,
                                    deadlineMillis INTEGER NOT NULL, deleted INTEGER NOT NULL,
                                    syncStatus TEXT NOT NULL, clientUpdatedAtMillis INTEGER NOT NULL
                                )
                                """.trimIndent()
                            )
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS categories (
                                    id TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, name TEXT NOT NULL,
                                    type TEXT NOT NULL, iconKey TEXT NOT NULL, colorHex TEXT NOT NULL,
                                    custom INTEGER NOT NULL, deleted INTEGER NOT NULL,
                                    syncStatus TEXT NOT NULL, clientUpdatedAtMillis INTEGER NOT NULL
                                )
                                """.trimIndent()
                            )
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS recurring_transactions (
                                    id TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, type TEXT NOT NULL,
                                    amount REAL NOT NULL, currency TEXT NOT NULL, categoryId TEXT NOT NULL,
                                    categoryName TEXT NOT NULL, note TEXT, paymentMethod TEXT NOT NULL,
                                    frequency TEXT NOT NULL, nextDueDateMillis INTEGER NOT NULL,
                                    active INTEGER NOT NULL, deleted INTEGER NOT NULL,
                                    syncStatus TEXT NOT NULL, clientUpdatedAtMillis INTEGER NOT NULL
                                )
                                """.trimIndent()
                            )
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS pending_sync_ops (
                                    opKey TEXT NOT NULL PRIMARY KEY, userId TEXT NOT NULL, collectionName TEXT NOT NULL,
                                    documentId TEXT NOT NULL, operation TEXT NOT NULL, retryCount INTEGER NOT NULL,
                                    lastError TEXT, queuedAtMillis INTEGER NOT NULL
                                )
                                """.trimIndent()
                            )
                            SpendWiseDatabase.MIGRATION_1_2.migrate(db)
                            SpendWiseDatabase.MIGRATION_2_3.migrate(db)
                            SpendWiseDatabase.MIGRATION_3_4.migrate(db)
                            db.execSQL(
                                "INSERT INTO transactions VALUES ('tx_v4_keep', 'u_v5', 'expense', 75.25, 'USD', 'exp_food', 'Food', 'Pre-v5 dinner', 'Card', NULL, 1700000000000, NULL, 0, 'SYNCED', 1700000000000, 'acc_default_cash', 1.0, 75.25, 'USD', 1700000000000, NULL, 'default_personal')"
                            )
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    })
                    .build()
            )
            v4Helper.writableDatabase.close()
            v4Helper.close()

            val upgraded = Room.databaseBuilder(context, SpendWiseDatabase::class.java, migFile.absolutePath)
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
                val kept = dao.getTransactionsSync("u_v5")
                assertEquals(1, kept.size)
                assertEquals("Pre-v5 dinner", kept.first().note)
                assertEquals(75.25, kept.first().amount, 0.001)

                val indexNames = mutableSetOf<String>()
                upgraded.openHelper.readableDatabase.query("PRAGMA index_list('transactions')").use { cursor ->
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0) indexNames.add(cursor.getString(nameIdx))
                    }
                }
                assertTrue(
                    "Composite type+date index missing: $indexNames",
                    "idx_transactions_user_deleted_type_date" in indexNames
                )
                assertTrue(
                    "Composite category+date index missing: $indexNames",
                    "idx_transactions_user_profile_deleted_cat_date" in indexNames
                )
            } finally {
                upgraded.close()
            }
        } finally {
            migFile.delete()
        }
    }

    @Test
    fun `smart reader extracts date time refId multi-language alerts and rejects OTP and noise`() {
        // Date + Time extraction + Reference ID
        val alertWithDateTimeRef = TransactionNotificationParser.parse(
            packageName = "lk.combank.digital",
            appDisplayName = "Commercial Bank Digital",
            title = "ComBank Debit",
            body = "Rs. 6,400.00 spent at Cargills Food City via card ending 7712 on 2025-12-08 14:35. UTR: UTR98765432. Avl Bal: Rs. 88,000.00"
        )
        assertTrue(alertWithDateTimeRef.isTransaction)
        assertEquals(6400.0, alertWithDateTimeRef.amount, 0.01)
        assertEquals("LKR", alertWithDateTimeRef.currency)
        assertEquals("UTR98765432", alertWithDateTimeRef.referenceId)
        val cal = Calendar.getInstance().apply { timeInMillis = alertWithDateTimeRef.timestampMillis }
        assertEquals(2025, cal.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, cal.get(Calendar.MONTH))
        assertEquals(8, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(14, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(35, cal.get(Calendar.MINUTE))

        // Multi-language alert support (Spanish / French / German / Portuguese)
        val esExpense = TransactionNotificationParser.parse(
            packageName = "com.santander.app",
            appDisplayName = "Santander",
            title = "Movimiento de tarjeta",
            body = "Has pagado €34.50 en Mercadona con tu tarjeta ending 4102."
        )
        assertTrue(esExpense.isTransaction)
        assertEquals(TransactionType.EXPENSE, esExpense.type)
        assertEquals(34.50, esExpense.amount, 0.01)
        assertEquals("EUR", esExpense.currency)

        val frIncome = TransactionNotificationParser.parse(
            packageName = "com.revolut.revolut",
            appDisplayName = "Revolut",
            title = "Virement reçu",
            body = "Vous avez reçu €1,250.00 de Studio Client (salaire)."
        )
        assertTrue(frIncome.isTransaction)
        assertEquals(TransactionType.INCOME, frIncome.type)
        assertEquals(1250.0, frIncome.amount, 0.01)

        // Multi-language & English OTP / Failed strict rejections
        val esOtp = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            appDisplayName = "Messages",
            title = "Banco",
            body = "Tu código de verificación es 551290 para €200.00."
        )
        assertFalse(esOtp.isTransaction)

        val deDeclined = TransactionNotificationParser.parse(
            packageName = "com.n26",
            appDisplayName = "N26",
            title = "Zahlung abgelehnt",
            body = "Zahlung von €89.00 bei Amazon wurde abgelehnt."
        )
        assertFalse(deDeclined.isTransaction)

        // NotificationListenerFilter noise & privacy safeguards
        assertFalse(
            NotificationListenerFilter.shouldInspectNotification(
                sourcePackage = context.packageName,
                selfPackage = context.packageName,
                flags = 0,
                category = null,
                title = "PrasaTek SpendFlow",
                body = "Spent $50.00 at Store"
            )
        )
        assertFalse(
            NotificationListenerFilter.shouldInspectNotification(
                sourcePackage = "com.whatsapp",
                selfPackage = context.packageName,
                flags = Notification.FLAG_ONGOING_EVENT,
                category = Notification.CATEGORY_CALL,
                title = "Ongoing Call",
                body = "02:31 active call"
            )
        )
        assertFalse(
            NotificationListenerFilter.shouldInspectNotification(
                sourcePackage = "lk.combank.digital",
                selfPackage = context.packageName,
                flags = Notification.FLAG_GROUP_SUMMARY,
                category = null,
                title = "3 notifications",
                body = "Summary group"
            )
        )
        assertTrue(
            NotificationListenerFilter.shouldInspectNotification(
                sourcePackage = "lk.combank.digital",
                selfPackage = context.packageName,
                flags = 0,
                category = Notification.CATEGORY_MESSAGE,
                title = "ComBank Debit Alert",
                body = "Rs. 2,500.00 spent at Keells Super."
            )
        )
    }

    @Test
    fun `smart reader isolates shared alerts in PENDING_REVIEW and deduplicates by referenceId`() = runBlocking {
        val uid = "u_ref_dedup"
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
        dao.upsertAccount(
            FinancialAccountEntity(
                id = "acc_usd_ref",
                userId = uid,
                name = "Main Card 9901",
                type = AccountType.CREDIT_CARD.value,
                initialBalance = 1000.0,
                currency = "USD",
                iconKey = "card",
                colorHex = "#10B981",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = 100L
            )
        )
        NotificationSourceCatalog.ensureDefaultSourcesSeeded(dao, uid)

        // 1. Auto-save with Reference ID
        val p1 = TransactionNotificationParser.parse(
            packageName = "com.chase.sig.android",
            appDisplayName = "Chase Mobile",
            title = "Chase Alert",
            body = "USD 45.00 spent at Target via card ending 9901. Ref TXN778899.",
            timestampMillis = 1_700_000_000_000L
        )
        val res1 = detectedRepo.processParsedNotification(uid, "com.chase.sig.android", "Chase Mobile", p1)
        assertEquals(DetectionOutcome.AUTO_SAVED, res1.outcome)

        // 2. Duplicate alert referencing the SAME Ref TXN778899 even outside the 5-minute window -> skipped!
        val p2 = TransactionNotificationParser.parse(
            packageName = "com.chase.sig.android",
            appDisplayName = "Chase Mobile",
            title = "Chase Reminder",
            body = "USD 45.00 spent at Target via card ending 9901. Ref TXN778899.",
            timestampMillis = 1_700_001_800_000L // 30 mins later
        )
        val res2 = detectedRepo.processParsedNotification(uid, "com.chase.sig.android", "Chase Mobile", p2)
        assertEquals(DetectionOutcome.DUPLICATE_SKIPPED, res2.outcome)
        assertEquals(1, dao.getTransactionsSync(uid).size)

        // 3. Shared/pasted alert is strictly queued into PENDING_REVIEW without altering confirmed ledger
        val pasted = detectedRepo.ingestSharedOrPastedText(
            userId = uid,
            sourceLabel = "Shared Bank Alert",
            rawText = "USD 120.00 paid at Apple Store via card ending 9901. Ref TXN554433.",
            fallbackCurrency = "USD"
        )
        assertEquals(DetectionOutcome.QUEUED_FOR_REVIEW, pasted.outcome)
        assertEquals(1, dao.observePendingReviewCount(uid).first())
        assertEquals(1, dao.getTransactionsSync(uid).size)
    }

    @Test
    fun `sync diagnostics persist attempt timestamps, error context, and sanitize legacy dto maps`() = runBlocking {
        prefs.setLastSyncAttempt(1_700_000_123_000L, "[PERMISSION_DENIED] transactions/tx_1: Denied")
        assertEquals(1_700_000_123_000L, prefs.lastAttemptedSyncMillis.first())
        assertEquals("[PERMISSION_DENIED] transactions/tx_1: Denied", prefs.lastSyncError.first())

        prefs.setLastSyncMillis(1_700_000_555_000L)
        assertEquals(1_700_000_555_000L, prefs.lastSyncMillis.first())
        assertEquals(1_700_000_555_000L, prefs.lastAttemptedSyncMillis.first())
        assertNull(prefs.lastSyncError.first())

        val ctxErr = SyncErrorClassifier.analyzeWithContext(
            error = FirebaseFirestoreException("Denied", FirebaseFirestoreException.Code.PERMISSION_DENIED),
            collectionName = "transactions",
            documentId = "tx_bad_legacy"
        )
        assertEquals(SyncErrorDisposition.PERMANENT_FAILURE, ctxErr.disposition)
        assertTrue(ctxErr.userFriendlyMessage.contains("[PERMISSION_DENIED] transactions/tx_bad_legacy"))

        // Legacy edge values (0.0 exchangeRate, 0L dates, blank note) must serialize cleanly to valid positive schema values
        val legacyTx = TransactionEntity(
            id = "tx_legacy_zero",
            userId = "u_legacy",
            type = TransactionType.EXPENSE.value,
            amount = 10.0,
            currency = "",
            categoryId = "",
            categoryName = "",
            note = "   ",
            paymentMethod = "",
            receiptUri = "",
            transactionDateMillis = 0L,
            recurringId = null,
            deleted = false,
            syncStatus = SyncStatus.PENDING_CREATE.value,
            clientUpdatedAtMillis = 0L,
            accountId = "",
            exchangeRate = 0.0,
            convertedAmount = -5.0,
            baseCurrency = "",
            exchangeRateTimestampMillis = -1L,
            transferId = null,
            profileId = ""
        )
        val createMap = legacyTx.toCreateMap()
        assertEquals(1.0, createMap["exchangeRate"] as Double, 0.001)
        assertEquals(0.0, createMap["convertedAmount"] as Double, 0.001)
        assertEquals("LKR", createMap["currency"])
        assertEquals(DEFAULT_PROFILE_ID, createMap["profileId"])
        assertEquals(1L, createMap["transactionDateMillis"])
        assertEquals(1L, createMap["clientUpdatedAtMillis"])
    }

    @Test
    fun `50000 transaction benchmark proves fast indexed pagination, SQL aggregation, and single-pass ledger math`() =
        runBlocking {
            val dao = db.spendWiseDao()
            val uid = "u_50k_bench"
            val now = 1_750_000_000_000L
            val windowStart = now - 30L * 86_400_000L
            val acc = FinancialAccountEntity(
                id = "acc_50k_main",
                userId = uid,
                name = "Benchmark Checking",
                type = AccountType.CURRENT.value,
                initialBalance = 10_000.0,
                currency = "USD",
                iconKey = "bank",
                colorHex = "#0EA5E9",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertAccount(acc)

            val totalCount = 50_000
            val records = ArrayList<TransactionEntity>(totalCount)
            var expectedIncome = 0.0
            var expectedExpense = 0.0

            for (i in 0 until totalCount) {
                val isIncome = i % 5 == 0
                val amount = 10.0 + (i % 90)
                if (isIncome) expectedIncome += amount else expectedExpense += amount
                val isCoffee = i % 100 == 0
                records.add(
                    TransactionEntity(
                        id = "tx_50k_$i",
                        userId = uid,
                        type = if (isIncome) TransactionType.INCOME.value else TransactionType.EXPENSE.value,
                        amount = amount,
                        currency = "USD",
                        categoryId = if (isIncome) "inc_salary" else if (isCoffee) "exp_food" else "exp_shopping",
                        categoryName = if (isIncome) "Salary" else if (isCoffee) "Food" else "Shopping",
                        note = if (isCoffee) "Morning Coffee #$i" else "Purchase #$i",
                        paymentMethod = "Card",
                        receiptUri = null,
                        transactionDateMillis = now - (i.toLong() * 30_000L),
                        recurringId = null,
                        deleted = false,
                        syncStatus = SyncStatus.SYNCED.value,
                        clientUpdatedAtMillis = now - i,
                        accountId = "acc_50k_main",
                        exchangeRate = 1.0,
                        convertedAmount = amount,
                        baseCurrency = "USD",
                        exchangeRateTimestampMillis = now,
                        transferId = null,
                        profileId = DEFAULT_PROFILE_ID
                    )
                )
            }

            val tInsert0 = System.nanoTime()
            records.chunked(5_000).forEach { chunk ->
                dao.upsertTransactions(chunk)
            }
            val insertMs = (System.nanoTime() - tInsert0) / 1_000_000L

            val tPage0 = System.nanoTime()
            val page0 = dao.getTransactionsPage(uid, limit = 50, offset = 0)
            val pageMs = (System.nanoTime() - tPage0) / 1_000_000L

            val tSearch0 = System.nanoTime()
            val searchPage = dao.searchTransactionsPage(uid, "Coffee", limit = 50, offset = 0)
            val searchMs = (System.nanoTime() - tSearch0) / 1_000_000L

            val tCount0 = System.nanoTime()
            val filteredCount = dao.countTransactionsFiltered(
                userId = uid,
                profileId = null,
                type = null,
                categoryId = null,
                accountId = null,
                currency = null,
                startMillis = 0L,
                endMillis = Long.MAX_VALUE,
                query = ""
            )
            val countMs = (System.nanoTime() - tCount0) / 1_000_000L

            val tAgg0 = System.nanoTime()
            val windowSums = dao.getTransactionWindowSums(uid, windowStart, now, DEFAULT_PROFILE_ID)
            val catAggs = dao.getCategoryBreakdownAggregates(
                uid,
                TransactionType.EXPENSE.value,
                windowStart,
                now,
                DEFAULT_PROFILE_ID
            )
            val accSums = dao.getAccountTransactionSums(uid, DEFAULT_PROFILE_ID)
            val sqlAggMs = (System.nanoTime() - tAgg0) / 1_000_000L

            val tLedger0 = System.nanoTime()
            val loadedForMath = dao.getTransactionsSync(uid)
            val summaries = LedgerCalculator.computeAllAccountSummaries(
                accounts = listOf(acc),
                transactions = loadedForMath,
                transfers = emptyList(),
                baseCurrency = "USD",
                currencyManager = currencyManager
            )
            val ledgerMs = (System.nanoTime() - tLedger0) / 1_000_000L

            println(
                "[50K_BENCHMARK] insert50k=${insertMs}ms | page50=${pageMs}ms | " +
                    "searchPage50=${searchMs}ms | count=${countMs}ms | " +
                    "sqlAggregations=${sqlAggMs}ms | loadPlusLedger50k=${ledgerMs}ms"
            )

            assertEquals(50, page0.size)
            assertEquals("tx_50k_0", page0.first().id)
            assertEquals(50, searchPage.size)
            assertTrue(searchPage.all { it.note?.contains("Coffee") == true })
            assertEquals(totalCount, filteredCount)
            assertTrue(windowSums.isNotEmpty())
            assertTrue(catAggs.isNotEmpty())
            assertEquals(2, accSums.size) // income + expense groups
            val expectedBalance = 10_000.0 + expectedIncome - expectedExpense
            assertEquals(expectedBalance, summaries.first().currentBalance, 0.01)
            assertEquals(totalCount, summaries.first().transactionCount)

            assertTrue("Paged 50 query should complete quickly (< 1500ms), took ${pageMs}ms", pageMs < 1500L)
            assertTrue("SQL aggregation queries should complete quickly (< 2500ms), took ${sqlAggMs}ms", sqlAggMs < 2500L)
        }
}

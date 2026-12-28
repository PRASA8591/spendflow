package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.SpendWiseAiRepository
import com.example.data.currency.CurrencyManager
import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.DebtEntity
import com.example.data.local.FinanceProfileEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NetWorthItemEntity
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.PreferencesStore
import com.example.data.local.SpendWiseDatabase
import com.example.data.local.SubscriptionEntity
import com.example.data.local.TransactionEntity
import com.example.data.model.AccountType
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.DebtDirection
import com.example.data.model.DebtStatus
import com.example.data.model.LedgerCalculator
import com.example.data.model.NetWorthCategory
import com.example.data.model.ProfileType
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.SubscriptionStatus
import com.example.data.model.SyncOpStatus
import com.example.data.model.SyncStatus
import com.example.data.model.TransactionType
import com.example.data.ocr.ReceiptTextParser
import com.example.data.remote.CategoryInUseException
import com.example.data.remote.CsvImportExportManager
import com.example.data.remote.ExportFilterCriteria
import com.example.data.remote.NetworkMonitor
import com.example.data.remote.SpendWiseRepository
import com.example.data.remote.SyncErrorClassifier
import com.example.data.remote.SyncErrorDisposition
import com.example.data.security.PinSecurityHelper
import com.example.notifications.reader.ConfidenceLevel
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpendWiseUltimateTest {

    private lateinit var context: Context
    private lateinit var dbFile: File
    private lateinit var db: SpendWiseDatabase
    private lateinit var prefs: PreferencesStore
    private lateinit var currencyManager: CurrencyManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFile = File(context.cacheDir, "ultimate_test_${System.nanoTime()}.db")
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
    fun `room migration 1 to 4 preserves legacy records under default profile and enables v4 tables`() =
        runBlocking {
            val migDbFile = File(context.cacheDir, "migration_v1_v4_${System.nanoTime()}.db")
            try {
                val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
                    SupportSQLiteOpenHelper.Configuration.builder(context)
                        .name(migDbFile.absolutePath)
                        .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                            override fun onCreate(db: SupportSQLiteDatabase) {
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
                                db.execSQL(
                                    "INSERT INTO transactions VALUES ('tx_mig', 'u_v4', 'expense', 25.5, 'USD', 'exp_food', 'Food', 'Coffee', 'Card', NULL, 5000, NULL, 0, 'SYNCED', 5000)"
                                )
                                db.execSQL(
                                    "INSERT INTO recurring_transactions VALUES ('rec_mig', 'u_v4', 'expense', 15.0, 'USD', 'exp_subscriptions', 'Subscriptions', 'Cloud', 'Card', 'monthly', 9000, 1, 0, 'SYNCED', 9000)"
                                )
                            }

                            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                        })
                        .build()
                )
                v1Helper.writableDatabase.close()
                v1Helper.close()

                val v4Db = Room.databaseBuilder(context, SpendWiseDatabase::class.java, migDbFile.absolutePath)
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
                    val dao = v4Db.spendWiseDao()
                    val txs = dao.getTransactionsSync("u_v4")
                    assertEquals(1, txs.size)
                    assertEquals(DEFAULT_PROFILE_ID, txs.first().profileId)
                    assertEquals(DEFAULT_ACCOUNT_ID, txs.first().accountId)

                    val recs = dao.observeRecurring("u_v4").first()
                    assertEquals(1, recs.size)
                    assertEquals(DEFAULT_PROFILE_ID, recs.first().profileId)
                    assertEquals(30, recs.first().intervalDays)

                    val now = System.currentTimeMillis()
                    dao.upsertFinanceProfile(
                        FinanceProfileEntity(
                            id = "prof_biz",
                            userId = "u_v4",
                            name = "Studio Business",
                            profileType = ProfileType.BUSINESS.value,
                            defaultCurrency = "USD",
                            syncStatus = SyncStatus.PENDING_CREATE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertSubscription(
                        SubscriptionEntity(
                            id = "sub_1",
                            userId = "u_v4",
                            profileId = "prof_biz",
                            name = "Figma Pro",
                            amount = 15.0,
                            currency = "USD",
                            nextRenewalMillis = now + 86_400_000L,
                            syncStatus = SyncStatus.PENDING_CREATE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertDebt(
                        DebtEntity(
                            id = "debt_1",
                            userId = "u_v4",
                            personName = "Alex",
                            direction = DebtDirection.LENT.value,
                            principalAmount = 200.0,
                            currency = "USD",
                            createdDateMillis = now,
                            dueDateMillis = now + 86_400_000L * 5,
                            syncStatus = SyncStatus.PENDING_CREATE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertNetWorthItem(
                        NetWorthItemEntity(
                            id = "nw_1",
                            userId = "u_v4",
                            name = "Index ETF",
                            itemType = "asset",
                            category = NetWorthCategory.INVESTMENT.value,
                            amount = 5000.0,
                            currency = "USD",
                            syncStatus = SyncStatus.PENDING_CREATE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertBankParserTemplate(
                        BankParserTemplateEntity(
                            id = "tpl_1",
                            userId = "u_v4",
                            label = "BOC Card",
                            senderOrKeyword = "BOC",
                            amountRegex = "LKR\\s*([0-9,.]+)",
                            merchantRegex = "at\\s+([A-Za-z0-9 ]+)",
                            updatedAtMillis = now
                        )
                    )

                    assertEquals(1, dao.observeFinanceProfiles("u_v4").first().size)
                    assertEquals(1, dao.observeSubscriptions("u_v4").first().size)
                    assertEquals(1, dao.observeDebts("u_v4").first().size)
                    assertEquals(1, dao.observeNetWorthItems("u_v4").first().size)
                    assertEquals(1, dao.getEnabledBankParserTemplatesSync("u_v4").size)
                } finally {
                    v4Db.close()
                }
            } finally {
                migDbFile.delete()
            }
        }

    @Test
    fun `sync error classifier marks permanent failures FAILED, backs off transient errors, and resets retry queue`() =
        runBlocking {
            val dao = db.spendWiseDao()
            val now = 1_700_000_000_000L
            val initialOp = PendingSyncOpEntity(
                opKey = "transactions:tx_sync_1",
                userId = "u_sync",
                collectionName = "transactions",
                documentId = "tx_sync_1",
                operation = "CREATE",
                queuedAtMillis = now
            )

            val permErr = FirebaseFirestoreException("Denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
            val permAnalysis = SyncErrorClassifier.analyze(permErr)
            assertEquals(SyncErrorDisposition.PERMANENT_FAILURE, permAnalysis.disposition)
            val failedOp = SyncErrorClassifier.nextOpStateOnFailure(initialOp, permErr, now)
            assertEquals(SyncOpStatus.FAILED.value, failedOp.status)
            assertEquals("PERMISSION_DENIED", failedOp.errorCode)
            assertEquals(0L, failedOp.nextRetryAtMillis)

            val transientErr = FirebaseFirestoreException("Offline", FirebaseFirestoreException.Code.UNAVAILABLE)
            val transientAnalysis = SyncErrorClassifier.analyze(transientErr)
            assertEquals(SyncErrorDisposition.TRANSIENT_RETRY, transientAnalysis.disposition)
            val retriedOp = SyncErrorClassifier.nextOpStateOnFailure(initialOp, transientErr, now)
            assertEquals(SyncOpStatus.PENDING.value, retriedOp.status)
            assertEquals(1, retriedOp.retryCount)
            assertTrue(retriedOp.nextRetryAtMillis > now)

            dao.upsertPendingSyncOp(failedOp)
            dao.resetAllPendingSyncOpsToReady("u_sync")
            val reset = dao.getPendingSyncOp(failedOp.opKey)!!
            assertEquals(SyncOpStatus.PENDING.value, reset.status)
            assertEquals(0L, reset.nextRetryAtMillis)
        }

    @Test
    fun `financial calculators handle custom recurring intervals, subscriptions, debts, and net worth`() {
        val now = 1_700_000_000_000L
        val nextCustom = LedgerCalculator.advanceDueDateMillis(
            currentDueMillis = now,
            frequencyRaw = RecurrenceFrequency.CUSTOM.value,
            intervalDays = 14
        )
        assertEquals(14L * 86_400_000L, nextCustom - now)

        val subs = listOf(
            SubscriptionEntity(
                id = "s1",
                userId = "u_calc",
                name = "Yearly Cloud",
                amount = 120.0,
                currency = "USD",
                billingFrequency = RecurrenceFrequency.YEARLY.value,
                nextRenewalMillis = now + 86_400_000L,
                status = SubscriptionStatus.ACTIVE.value,
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            ),
            SubscriptionEntity(
                id = "s2",
                userId = "u_calc",
                name = "Paused App",
                amount = 50.0,
                currency = "USD",
                billingFrequency = RecurrenceFrequency.MONTHLY.value,
                nextRenewalMillis = now + 86_400_000L,
                status = SubscriptionStatus.PAUSED.value,
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            )
        )
        assertEquals(10.0, LedgerCalculator.computeSubscriptionMonthlySpendInBase(subs, "USD", currencyManager), 0.01)

        val debts = listOf(
            DebtEntity(
                id = "d_lent",
                userId = "u_calc",
                personName = "Sam",
                direction = DebtDirection.LENT.value,
                principalAmount = 500.0,
                paidAmount = 200.0,
                currency = "USD",
                createdDateMillis = now - 86_400_000L * 10,
                dueDateMillis = now - 86_400_000L, // overdue
                status = DebtStatus.ACTIVE.value,
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            ),
            DebtEntity(
                id = "d_borrowed",
                userId = "u_calc",
                personName = "Bank Loan",
                direction = DebtDirection.BORROWED.value,
                principalAmount = 1000.0,
                paidAmount = 400.0,
                currency = "USD",
                createdDateMillis = now - 86_400_000L * 10,
                dueDateMillis = now + 86_400_000L * 10,
                status = DebtStatus.ACTIVE.value,
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            )
        )
        val debtOverview = LedgerCalculator.computeDebtOverview(debts, "USD", currencyManager, nowMillis = now)
        assertEquals(300.0, debtOverview.totalOwedToUserInBase, 0.01)
        assertEquals(600.0, debtOverview.totalUserOwesInBase, 0.01)
        assertEquals(-300.0, debtOverview.netDebtPosition, 0.01)
        assertEquals(1, debtOverview.overdueCount)
        assertEquals(2, debtOverview.activeCount)

        val accounts = listOf(
            FinancialAccountEntity(
                id = "a_cash",
                userId = "u_calc",
                name = "Cash",
                type = AccountType.CASH_WALLET.value,
                initialBalance = 2000.0,
                currency = "USD",
                iconKey = "cash",
                colorHex = "#10B981",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            ),
            FinancialAccountEntity(
                id = "a_cc",
                userId = "u_calc",
                name = "Visa Credit",
                type = AccountType.CREDIT_CARD.value,
                initialBalance = -250.0,
                currency = "USD",
                iconKey = "card",
                colorHex = "#EF4444",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            )
        )
        val nwItems = listOf(
            NetWorthItemEntity(
                id = "n_asset",
                userId = "u_calc",
                name = "Gold",
                itemType = "asset",
                category = NetWorthCategory.OTHER_ASSET.value,
                amount = 1500.0,
                currency = "USD",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            ),
            NetWorthItemEntity(
                id = "n_liab",
                userId = "u_calc",
                name = "Auto Loan",
                itemType = "liability",
                category = NetWorthCategory.LOAN.value,
                amount = 400.0,
                currency = "USD",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            )
        )
        val nwSummary = LedgerCalculator.computeNetWorthSummary(
            accounts = accounts,
            transactions = emptyList(),
            transfers = emptyList(),
            debts = debts,
            netWorthItems = nwItems,
            baseCurrency = "USD",
            currencyManager = currencyManager
        )
        // Assets: 2000 (cash) + 1500 (gold) + 300 (lent) = 3800
        // Liabilities: 250 (credit card) + 400 (loan) + 600 (borrowed) = 1250
        // Net Worth: 2550
        assertEquals(3800.0, nwSummary.totalAssetsInBase, 0.01)
        assertEquals(1250.0, nwSummary.totalLiabilitiesInBase, 0.01)
        assertEquals(2550.0, nwSummary.netWorthInBase, 0.01)
    }

    @Test
    fun `safe category delete blocks in-use category until transactions are reassigned`() =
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
                val customCat = repo.saveCustomCategory("u_cat", "Pet Care", TransactionType.EXPENSE).getOrThrow()
                val txId = repo.saveTransaction(
                    userId = "u_cat",
                    existingId = null,
                    type = TransactionType.EXPENSE,
                    amount = 35.0,
                    currency = "USD",
                    categoryId = customCat.id,
                    categoryName = customCat.name,
                    note = "Dog food",
                    paymentMethod = "Cash",
                    receiptUri = null,
                    transactionDateMillis = System.currentTimeMillis()
                ).getOrThrow()

                val blocked = repo.upgrades.deleteCustomCategorySafely("u_cat", customCat.id)
                assertTrue(blocked.isFailure)
                assertTrue(blocked.exceptionOrNull() is CategoryInUseException)

                val reassigned = repo.upgrades.deleteCustomCategorySafely(
                    userId = "u_cat",
                    categoryId = customCat.id,
                    reassignToCategoryId = "exp_other",
                    reassignToCategoryName = "Other"
                )
                assertTrue(reassigned.isSuccess)
                assertTrue(dao.getCategoryById(customCat.id)!!.deleted)
                val updatedTx = dao.getTransactionById(txId)!!
                assertEquals("exp_other", updatedTx.categoryId)
                assertEquals("Other", updatedTx.categoryName)
            } finally {
                networkMonitor.release()
            }
        }

    @Test
    fun `receipt ocr text parser and custom bank templates extract amount, merchant, currency, and date`() {
        val receiptSample = """
            KEELLS SUPERMARKET COLOMBO
            Date: 2025-11-18
            Bread 250.00
            Milk 450.00
            Subtotal 700.00
            Grand Total: Rs. 1,450.50
            Thank you for shopping!
        """.trimIndent()
        val parsedReceipt = ReceiptTextParser.parse(receiptSample, fallbackCurrency = "LKR")
        assertNotNull(parsedReceipt.amount)
        assertEquals(1450.50, parsedReceipt.amount!!, 0.01)
        assertEquals("LKR", parsedReceipt.currency)
        assertEquals("exp_food", parsedReceipt.suggestedCategoryId)
        assertNotNull(parsedReceipt.dateMillis)
        assertTrue(parsedReceipt.merchant?.contains("KEELLS", ignoreCase = true) == true)

        val customTemplate = BankParserTemplateEntity(
            id = "tpl_custom",
            userId = "u_parse",
            label = "Ceylon Wallet",
            senderOrKeyword = "CEYLONWALLET",
            amountRegex = """AMT:([0-9,.]+)""",
            merchantRegex = """VENDOR:([A-Za-z0-9 ]+?)(?=\s+Date|$)""",
            defaultType = "expense",
            defaultCurrency = "LKR",
            defaultCategoryId = "exp_shopping",
            enabled = true,
            updatedAtMillis = 1000L
        )
        val parsedAlert = TransactionNotificationParser.parseWithTemplates(
            rawText = "CEYLONWALLET Notice AMT:3,250.00 VENDOR:Daraz LK Date 2025-11-20",
            sourceLabel = "Ceylon Wallet",
            templates = listOf(customTemplate),
            fallbackCurrency = "USD"
        )
        assertTrue(parsedAlert.isTransaction)
        assertEquals(3250.0, parsedAlert.amount, 0.01)
        assertEquals("LKR", parsedAlert.currency)
        assertEquals("Daraz LK", parsedAlert.merchant)
        assertEquals(ConfidenceLevel.HIGH, parsedAlert.confidenceLevel)
    }

    @Test
    fun `csv import deduplicates matching records and excel plus json backup roundtrip preserve data`() {
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val txMillis = dayFmt.parse("2025-11-15")!!.time + 3_600_000L
        val existingTx = TransactionEntity(
            id = "tx_existing",
            userId = "u_exp",
            type = TransactionType.EXPENSE.value,
            amount = 42.50,
            currency = "USD",
            categoryId = "exp_food",
            categoryName = "Food",
            note = "Lunch",
            paymentMethod = "Card",
            receiptUri = null,
            transactionDateMillis = txMillis,
            recurringId = null,
            deleted = false,
            syncStatus = SyncStatus.SYNCED.value,
            clientUpdatedAtMillis = txMillis
        )
        val accounts = listOf(
            FinancialAccountEntity(
                id = DEFAULT_ACCOUNT_ID,
                userId = "u_exp",
                name = "Main Cash",
                type = AccountType.CASH_WALLET.value,
                initialBalance = 500.0,
                currency = "USD",
                iconKey = "cash",
                colorHex = "#10B981",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = txMillis
            )
        )

        val csvExport = CsvImportExportManager.buildFilteredCsv(
            transactions = listOf(existingTx),
            transfers = emptyList(),
            accounts = accounts,
            baseCurrency = "USD",
            currencyManager = currencyManager,
            criteria = ExportFilterCriteria(typeFilter = "expense")
        )
        assertTrue(csvExport.contains("42.50"))

        val excelXml = CsvImportExportManager.buildExcelSpreadsheetMl(
            transactions = listOf(existingTx),
            transfers = emptyList(),
            accounts = accounts,
            baseCurrency = "USD",
            currencyManager = currencyManager
        )
        assertTrue(excelXml.contains("<Workbook"))
        assertTrue(excelXml.contains("Main Cash"))
        assertTrue(excelXml.contains("42.50"))

        val csvToImport = """
            Date,Type,Account,Category,Amount,Currency,Converted,FX,Payment Method,Note
            2025-11-15,expense,Main Cash,Food,42.50,USD,42.50,1.0,Card,Lunch
            2025-11-16,income,Main Cash,Salary,1200.00,USD,1200.00,1.0,Bank Transfer,Bonus
        """.trimIndent()
        val parsedImport = CsvImportExportManager.parseCsvForImport(
            csvContent = csvToImport,
            existingTransactions = listOf(existingTx),
            fallbackCurrency = "USD"
        )
        assertEquals(2, parsedImport.size)
        assertTrue("First row matches existing transaction date+amount+type", parsedImport[0].isDuplicate)
        assertFalse(parsedImport[1].isDuplicate)
        assertEquals(TransactionType.INCOME, parsedImport[1].type)

        val jsonBackup = CsvImportExportManager.buildFullJsonBackup(
            baseCurrency = "LKR",
            profiles = emptyList(),
            accounts = accounts,
            transactions = listOf(existingTx),
            transfers = emptyList(),
            budgets = emptyList(),
            goals = emptyList(),
            categories = emptyList(),
            recurring = emptyList(),
            subscriptions = emptyList(),
            debts = emptyList(),
            debtPayments = emptyList(),
            netWorthItems = emptyList()
        )
        val restored = CsvImportExportManager.parseAndValidateJsonBackup(jsonBackup).getOrThrow()
        assertEquals("LKR", restored.baseCurrency)
        assertEquals(1, restored.accounts.length())
        assertEquals(1, restored.transactions.length())
    }

    @Test
    fun `pin security helper uses salted stretching hash and auto-lock timeout enforcement`() {
        val saltA = PinSecurityHelper.generateSalt()
        val saltB = PinSecurityHelper.generateSalt()
        assertNotEquals(saltA, saltB)

        val hashA = PinSecurityHelper.hashPin("2580", saltA)
        val hashB = PinSecurityHelper.hashPin("2580", saltB)
        assertNotEquals(hashA, hashB)
        assertTrue(PinSecurityHelper.verifyPin("2580", hashA, saltA))
        assertFalse(PinSecurityHelper.verifyPin("9999", hashA, saltA))
        assertFalse(PinSecurityHelper.isValidPinFormat("12"))
        assertTrue(PinSecurityHelper.isValidPinFormat("258099"))

        val bgTime = 1_000_000L
        assertFalse(PinSecurityHelper.shouldLockAfterResume(bgTime, timeoutSeconds = 30, nowMillis = bgTime + 15_000L))
        assertTrue(PinSecurityHelper.shouldLockAfterResume(bgTime, timeoutSeconds = 30, nowMillis = bgTime + 31_000L))
        assertTrue(PinSecurityHelper.shouldLockAfterResume(bgTime, timeoutSeconds = 0, nowMillis = bgTime + 1L))
    }

    @Test
    fun `ai minimized context and offline insights include subscriptions, debts, and net worth without leaking pii`() {
        val now = System.currentTimeMillis()
        val aiRepo = SpendWiseAiRepository(currencyManager)
        val accounts = listOf(
            FinancialAccountEntity(
                id = "a1",
                userId = "u_ai",
                name = "Savings Vault",
                type = AccountType.SAVINGS.value,
                initialBalance = 4200.0,
                currency = "USD",
                iconKey = "savings",
                colorHex = "#10B981",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            )
        )
        val subs = listOf(
            SubscriptionEntity(
                id = "sub_ai",
                userId = "u_ai",
                name = "Spotify Duo",
                amount = 14.99,
                currency = "USD",
                nextRenewalMillis = now + 86_400_000L,
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            )
        )
        val debts = listOf(
            DebtEntity(
                id = "debt_ai",
                userId = "u_ai",
                personName = "Chris",
                direction = DebtDirection.LENT.value,
                principalAmount = 300.0,
                currency = "USD",
                createdDateMillis = now,
                dueDateMillis = now + 86_400_000L * 7,
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            )
        )
        val nw = listOf(
            NetWorthItemEntity(
                id = "nw_ai",
                userId = "u_ai",
                name = "Bond Fund",
                itemType = "asset",
                category = NetWorthCategory.INVESTMENT.value,
                amount = 800.0,
                currency = "USD",
                syncStatus = SyncStatus.SYNCED.value,
                clientUpdatedAtMillis = now
            )
        )

        val ctx = aiRepo.buildMinimizedFinancialContext(
            baseCurrency = "USD",
            transactions = emptyList(),
            budgets = emptyList(),
            goals = emptyList(),
            accounts = accounts,
            subscriptions = subs,
            debts = debts,
            netWorthItems = nw
        )
        assertTrue(ctx.contains("Net Worth:"))
        assertTrue(ctx.contains("Active Subscriptions (1)"))
        assertTrue(ctx.contains("Debts & Lending:"))
        assertFalse(ctx.contains("secret_user@example.com"))
        assertFalse(ctx.contains("OTP"))

        val subOffline = aiRepo.generateOfflineInsights(
            question = "What are my active subscriptions?",
            baseCurrency = "USD",
            transactions = emptyList(),
            budgets = emptyList(),
            goals = emptyList(),
            accounts = accounts,
            subscriptions = subs,
            debts = debts,
            netWorthItems = nw
        )
        assertTrue(subOffline.contains("Spotify Duo"))

        val nwOffline = aiRepo.generateOfflineInsights(
            question = "What is my net worth right now?",
            baseCurrency = "USD",
            transactions = emptyList(),
            budgets = emptyList(),
            goals = emptyList(),
            accounts = accounts,
            subscriptions = subs,
            debts = debts,
            netWorthItems = nw
        )
        assertTrue(nwOffline.contains("5,300.00") || nwOffline.contains("5300"))
    }
}

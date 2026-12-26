package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.currency.CurrencyConversionService
import com.example.data.currency.CurrencyFormatter
import com.example.data.currency.CurrencyManager
import com.example.data.currency.ExchangeRatesSnapshot
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.local.PreferencesStore
import com.example.data.local.SpendWiseDatabase
import com.example.data.local.TransactionEntity
import com.example.data.model.AccountType
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.FinancialIntelligenceEngine
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.SupportedCurrency
import com.example.data.model.SyncStatus
import com.example.data.model.TransactionType
import com.example.data.remote.NetworkMonitor
import com.example.data.remote.SpendWiseRepository
import com.example.notifications.reader.DetectedTransactionRepository
import com.example.notifications.reader.DetectionOutcome
import com.example.notifications.reader.NotificationRecognitionStatus
import com.example.notifications.reader.NotificationSourceCatalog
import com.example.notifications.reader.TransactionNotificationParser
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
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpendFlowCurrencyAndReaderUpgradeTest {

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
        dbFile = File(context.cacheDir, "spendflow_upgrade_${System.nanoTime()}.db")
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
        db.close()
        dbFile.delete()
        File(dbFile.absolutePath + "-wal").delete()
        File(dbFile.absolutePath + "-shm").delete()
        networkMonitor.release()
    }

    // --- Priority 1 & 2: LKR Default, Formatting, FX Caching & Historical Preservation ---

    @Test
    fun lkrDefaultCurrencyAndFormatting() {
        assertEquals("LKR", DEFAULT_BASE_CURRENCY)
        assertEquals(SupportedCurrency.LKR, SupportedCurrency.fromCode(null))
        assertEquals(SupportedCurrency.LKR, SupportedCurrency.fromCode(""))
        assertEquals("Rs.", SupportedCurrency.LKR.symbol)
        assertEquals("Rs. 25,000.00", CurrencyFormatter.format(25000.0, "LKR"))
        assertEquals("Rs. 1,250.50", CurrencyFormatter.format(1250.5, "LKR"))
        assertEquals("+Rs. 500.00", CurrencyFormatter.formatSigned(500.0, "LKR"))
        assertEquals("-Rs. 500.00", CurrencyFormatter.formatSigned(-500.0, "LKR"))

        // Zero floating-point drift using BigDecimal exact summation
        val sum = CurrencyFormatter.sumExact(listOf(0.1, 0.2, 0.3, 19.99, 0.01), "LKR")
        assertEquals(20.60, sum, 0.0)
    }

    @Test
    fun newUserDefaultsToLkrAndExplicitCurrencyPreserved() = runBlocking {
        val newUid = "uid_new_${System.nanoTime()}"
        val defaultProfile = com.example.data.local.UserProfileEntity(
            userId = newUid,
            displayName = "New User",
            email = "new@example.com",
            photoUrl = null,
            baseCurrency = DEFAULT_BASE_CURRENCY,
            language = "en",
            themeMode = com.example.data.model.ThemeMode.SYSTEM.value,
            budgetWarningPercent = 80,
            aiConsentGranted = false,
            syncStatus = SyncStatus.SYNCED.name,
            clientUpdatedAtMillis = System.currentTimeMillis()
        )
        db.spendWiseDao().upsertProfile(defaultProfile)
        val created = db.spendWiseDao().getProfile(newUid)
        assertNotNull(created)
        assertEquals("LKR", created?.baseCurrency)

        // Switching LKR -> USD -> LKR preserves transaction's original currency/amount
        val txRes = repo.saveTransaction(
            userId = newUid,
            existingId = null,
            type = TransactionType.EXPENSE,
            amount = 2500.0,
            currency = "LKR",
            categoryId = "exp_food",
            categoryName = "Food",
            note = "Keells",
            paymentMethod = "Card",
            receiptUri = null,
            transactionDateMillis = System.currentTimeMillis()
        )
        assertTrue(txRes.isSuccess)
        val txId = txRes.getOrThrow()

        repo.updateProfilePreferences(newUid, baseCurrency = "USD")
        assertEquals("USD", db.spendWiseDao().getProfile(newUid)?.baseCurrency)

        repo.updateProfilePreferences(newUid, baseCurrency = "LKR")
        assertEquals("LKR", db.spendWiseDao().getProfile(newUid)?.baseCurrency)

        val storedTx = db.spendWiseDao().getTransactionById(txId)
        assertNotNull(storedTx)
        assertEquals("LKR", storedTx?.currency)
        assertEquals(2500.0, storedTx?.amount ?: 0.0, 0.0)
    }

    @Test
    fun conversionServiceCachesAndFlagsEstimatedOrHistorical() {
        val service = CurrencyConversionService()
        val offlineSnap = ExchangeRatesSnapshot(
            updatedAtMillis = 1000L,
            ratesPerUsd = mapOf("USD" to 1.0, "LKR" to 300.0, "EUR" to 0.92),
            manualRatesPerUsd = emptyMap(),
            isLive = false
        )
        val res1 = service.convertDetailed(10.0, "USD", "LKR", offlineSnap)
        assertEquals(3000.0, res1.convertedAmount, 0.001)
        assertTrue(res1.isEstimated)
        assertFalse(res1.isHistorical)
        assertEquals("Estimated FX", res1.badgeLabel)

        val sameRes = service.convertDetailed(1250.5, "LKR", "LKR", offlineSnap)
        assertEquals(1250.5, sameRes.convertedAmount, 0.0)
        assertNull(sameRes.badgeLabel)

        val histRes = service.resolveHistoricalDetailed(
            originalAmount = 10.0,
            originalCurrency = "USD",
            storedExchangeRate = 295.0,
            storedConvertedAmount = 2950.0,
            storedBaseCurrency = "LKR",
            storedRateTimestampMillis = 5000L,
            targetBaseCurrency = "LKR",
            snapshot = offlineSnap
        )
        assertEquals(2950.0, histRes.convertedAmount, 0.0)
        assertTrue(histRes.isHistorical)
        assertEquals("Historical FX", histRes.badgeLabel)

        // Repeated quote should hit cache cleanly
        val q1 = service.getQuote("USD", "LKR", offlineSnap)
        val q2 = service.getQuote("USD", "LKR", offlineSnap)
        assertEquals(q1.rate, q2.rate, 0.0)
    }

    // --- Priority 3, 4, 5, 6, 7: Source Mapping, Custom Rules, Dedup, Diagnostics & Review ---

    @Test
    fun sriLankanBankSourcesAndMultiSourceAccountMapping() = runBlocking {
        val uid = "uid_bank_${System.nanoTime()}"
        val combankPkg = "lk.combank.digital"
        val epassPkg = "lk.combank.epassbook"
        val bocPkg = "lk.boc.smartpassbook"

        assertTrue(NotificationSourceCatalog.defaultSources.any { it.packageName == combankPkg })
        assertTrue(NotificationSourceCatalog.defaultSources.any { it.packageName == epassPkg })
        assertTrue(NotificationSourceCatalog.defaultSources.any { it.packageName == bocPkg })

        val now = System.currentTimeMillis()
        val combankAcc = FinancialAccountEntity(
            id = "acc_combank",
            userId = uid,
            name = "ComBank Savings",
            type = AccountType.BANK.value,
            initialBalance = 50000.0,
            currency = "LKR",
            iconKey = "bank",
            colorHex = "#0F766E",
            syncStatus = SyncStatus.SYNCED.name,
            clientUpdatedAtMillis = now,
            profileId = DEFAULT_PROFILE_ID
        )
        db.spendWiseDao().upsertAccount(combankAcc)

        // Link TWO bank apps to the SAME account
        detectedRepo.saveNotificationSource(
            NotificationSourceConfigEntity(
                id = "$uid|$combankPkg",
                userId = uid,
                packageName = combankPkg,
                displayName = "ComBank Digital",
                categoryHint = "Bank",
                enabled = true,
                defaultAccountId = combankAcc.id,
                expectedCurrency = "LKR",
                matchingKeywords = "debited,credited",
                createdAtMillis = now,
                updatedAtMillis = now
            )
        )
        detectedRepo.saveNotificationSource(
            NotificationSourceConfigEntity(
                id = "$uid|$epassPkg",
                userId = uid,
                packageName = epassPkg,
                displayName = "Commercial Bank ePassbook",
                categoryHint = "Bank",
                enabled = true,
                defaultAccountId = combankAcc.id,
                expectedCurrency = "LKR",
                createdAtMillis = now,
                updatedAtMillis = now
            )
        )

        val sources = db.spendWiseDao().observeNotificationSources(uid).first()
        assertEquals(2, sources.count { it.defaultAccountId == combankAcc.id })

        // Parse real-world style ComBank alert with custom config
        val config = db.spendWiseDao().getNotificationSourceByPackage(uid, combankPkg)
        val parsed = TransactionNotificationParser.parseWithSourceConfig(
            packageName = combankPkg,
            sourceConfig = config,
            appDisplayName = "ComBank Digital",
            title = "ComBank Alert",
            body = "LKR 2,500.00 debited from your account at Cargills Food City. Ref: CB998811",
            fallbackCurrency = "LKR"
        )
        assertTrue(parsed.isTransaction)
        assertEquals(2500.0, parsed.amount, 0.01)
        assertEquals("LKR", parsed.currency)
        assertEquals(TransactionType.EXPENSE, parsed.type)
        assertEquals("CB998811", parsed.referenceId)

        // Force pending review & verify linked account preselected
        db.spendWiseDao().upsertNotificationSettings(
            NotificationSettingsEntity(userId = uid, smartDetectionEnabled = true, autoSaveExpenseEnabled = false, autoSaveIncomeEnabled = false)
        )
        val result = detectedRepo.processParsedNotification(
            userId = uid,
            sourcePackage = combankPkg,
            sourceAppName = "ComBank Digital",
            parsed = parsed,
            respectSettingsGate = true,
            forcePendingReview = true,
            notificationKey = "notif_key_1"
        )
        assertEquals(DetectionOutcome.QUEUED_FOR_REVIEW, result.outcome)
        val detId = result.detectedId!!
        val storedDet = db.spendWiseDao().getDetectedTransactionById(detId)
        assertEquals(combankAcc.id, storedDet?.suggestedAccountId)

        // Activity count incremented
        val updatedSource = db.spendWiseDao().getNotificationSourceByPackage(uid, combankPkg)
        assertEquals(1, updatedSource?.detectedCount)

        // Editable approval with custom currency & date
        val customDate = now - 86_400_000L
        val approved = detectedRepo.approveDetection(
            userId = uid,
            detectionId = detId,
            accountId = combankAcc.id,
            categoryId = "exp_food",
            categoryName = "Groceries",
            type = TransactionType.EXPENSE,
            amount = 2450.0,
            currency = "LKR",
            transactionDateMillis = customDate,
            merchantNote = "Cargills Edited"
        )
        assertTrue(approved.isSuccess)
        val savedTx = db.spendWiseDao().getTransactionById(approved.getOrThrow())
        assertEquals(2450.0, savedTx?.amount ?: 0.0, 0.0)
        assertEquals("LKR", savedTx?.currency)
        assertEquals(customDate, savedTx?.transactionDateMillis)

        // Review history CSV export
        val csv = detectedRepo.exportReviewHistoryCsv(uid)
        assertTrue(csv.contains("Detected At,Source App"))
        assertTrue(csv.contains("ComBank Digital"))
        assertTrue(csv.contains("APPROVED"))

        // Delete source mapping cleanly
        detectedRepo.deleteNotificationSource("$uid|$epassPkg")
        assertNull(db.spendWiseDao().getNotificationSourceByPackage(uid, epassPkg))
    }

    @Test
    fun duplicateDetectionAllowsDistinctRefIdsOnSameAmount() = runBlocking {
        val uid = "uid_dedup_${System.nanoTime()}"
        val pkg = "lk.boc.smartpassbook"
        db.spendWiseDao().upsertNotificationSettings(
            NotificationSettingsEntity(userId = uid, smartDetectionEnabled = true, autoSaveExpenseEnabled = false, autoSaveIncomeEnabled = false)
        )
        val now = System.currentTimeMillis()
        val parsed1 = TransactionNotificationParser.parseWithSourceConfig(
            packageName = pkg,
            sourceConfig = null,
            appDisplayName = "BOC SmartPassbook",
            title = "BOC Debit",
            body = "Rs. 500.00 debited at Keells Super Ref: TXN11111",
            timestampMillis = now,
            fallbackCurrency = "LKR"
        )
        val parsed2SameRef = parsed1.copy(referenceId = "TXN11111", timestampMillis = now + 5_000L)
        val parsed3DiffRef = parsed1.copy(referenceId = "TXN22222", timestampMillis = now + 10_000L)

        val r1 = detectedRepo.processParsedNotification(uid, pkg, "BOC SmartPassbook", parsed1, false, true, "k1")
        assertEquals(DetectionOutcome.QUEUED_FOR_REVIEW, r1.outcome)

        // Duplicate same referenceId skipped
        val r2 = detectedRepo.processParsedNotification(uid, pkg, "BOC SmartPassbook", parsed2SameRef, false, true, "k2")
        assertEquals(DetectionOutcome.DUPLICATE_SKIPPED, r2.outcome)

        // Same notificationKey skipped
        val r2Key = detectedRepo.processParsedNotification(uid, pkg, "BOC SmartPassbook", parsed3DiffRef, false, true, "k1")
        assertEquals(DetectionOutcome.DUPLICATE_SKIPPED, r2Key.outcome)

        // Different referenceId AND different notificationKey with same amount MUST NOT falsely collide
        val r3 = detectedRepo.processParsedNotification(uid, pkg, "BOC SmartPassbook", parsed3DiffRef, false, true, "k3")
        assertEquals(DetectionOutcome.QUEUED_FOR_REVIEW, r3.outcome)
    }

    @Test
    fun diagnosticTestCenterCoversFailureStatusesAndRejectsOtpPromo() = runBlocking {
        val uid = "uid_diag_${System.nanoTime()}"
        val pkg = "lk.combank.digital"

        // Access disabled gate
        val disabled = detectedRepo.analyzeDiagnosticTest(
            userId = uid,
            packageName = pkg,
            title = "ComBank",
            body = "LKR 1000.00 debited",
            listenerAccessEnabled = false,
            requireAccessForLive = true
        )
        assertEquals(NotificationRecognitionStatus.NOTIFICATION_ACCESS_DISABLED, disabled.status)

        // Source not configured
        val noSource = detectedRepo.analyzeDiagnosticTest(
            userId = uid,
            packageName = "com.unknown.wallet",
            title = "Alert",
            body = "LKR 1000.00 debited",
            listenerAccessEnabled = true
        )
        assertEquals(NotificationRecognitionStatus.SOURCE_NOT_CONFIGURED, noSource.status)

        // Configure source
        detectedRepo.saveNotificationSource(
            NotificationSourceConfigEntity(
                id = "$uid|$pkg",
                userId = uid,
                packageName = pkg,
                displayName = "ComBank Digital",
                categoryHint = "Bank",
                enabled = true,
                expectedCurrency = "LKR"
            )
        )

        // OTP rejection
        val otp = detectedRepo.analyzeDiagnosticTest(
            userId = uid,
            packageName = pkg,
            title = "ComBank Security",
            body = "Your OTP verification code is 849210. Do not share.",
            listenerAccessEnabled = true
        )
        assertFalse(otp.transactionDetected)
        assertEquals(NotificationRecognitionStatus.NO_FINANCIAL_TRANSACTION_DETECTED, otp.status)

        // Promo rejection
        val promo = detectedRepo.analyzeDiagnosticTest(
            userId = uid,
            packageName = pkg,
            title = "Special Offer",
            body = "Enjoy 20% discount cashback offer on dining this weekend!",
            listenerAccessEnabled = true
        )
        assertFalse(promo.transactionDetected)

        // Valid transaction dry-run does NOT insert into DB
        val valid = detectedRepo.analyzeDiagnosticTest(
            userId = uid,
            packageName = pkg,
            title = "ComBank Alert",
            body = "LKR 3,500.00 debited at Arpico Supercentre Ref: AR990",
            listenerAccessEnabled = true
        )
        assertTrue(valid.transactionDetected)
        assertEquals(NotificationRecognitionStatus.ADDED_TO_REVIEW, valid.status)
        assertEquals(3500.0, valid.amountExtracted ?: 0.0, 0.01)
        assertEquals(0, db.spendWiseDao().getDetectedTransactionsSync(uid).size)
    }

    // --- Priority 8: Financial Intelligence Engine ---

    @Test
    fun reconciliationRecurringAndSpendingInsightsWork() {
        val recon = FinancialIntelligenceEngine.calculateReconciliation(
            accountId = "acc_1",
            currency = "LKR",
            ledgerBalance = 12000.0,
            statementBalance = 11500.0
        )
        assertFalse(recon.isBalanced)
        assertEquals(-500.0, recon.difference, 0.0)
        assertEquals(TransactionType.EXPENSE, recon.adjustmentType)
        assertEquals(500.0, recon.adjustmentAmount, 0.0)

        val day = 86_400_000L
        val now = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 15)
            set(Calendar.HOUR_OF_DAY, 12)
        }.timeInMillis
        val lastMonth = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.MONTH, -1)
        }.timeInMillis

        val txs = listOf(
            TransactionEntity(
                id = "r1", userId = "u", type = TransactionType.EXPENSE.value,
                amount = 1500.0, currency = "LKR", categoryId = "exp_bills", categoryName = "Bills",
                note = "Fiber Internet", paymentMethod = "Card", receiptUri = null,
                transactionDateMillis = lastMonth, recurringId = null, deleted = false,
                syncStatus = SyncStatus.SYNCED.name, clientUpdatedAtMillis = now
            ),
            TransactionEntity(
                id = "r2", userId = "u", type = TransactionType.EXPENSE.value,
                amount = 1500.0, currency = "LKR", categoryId = "exp_bills", categoryName = "Bills",
                note = "Fiber Internet", paymentMethod = "Card", receiptUri = null,
                transactionDateMillis = now, recurringId = null, deleted = false,
                syncStatus = SyncStatus.SYNCED.name, clientUpdatedAtMillis = now
            ),
            TransactionEntity(
                id = "s1", userId = "u", type = TransactionType.EXPENSE.value,
                amount = 10000.0, currency = "LKR", categoryId = "exp_food", categoryName = "Food",
                note = "Groceries", paymentMethod = "Card", receiptUri = null,
                transactionDateMillis = lastMonth, recurringId = null, deleted = false,
                syncStatus = SyncStatus.SYNCED.name, clientUpdatedAtMillis = now
            ),
            TransactionEntity(
                id = "s2", userId = "u", type = TransactionType.EXPENSE.value,
                amount = 15000.0, currency = "LKR", categoryId = "exp_food", categoryName = "Food",
                note = "Groceries", paymentMethod = "Card", receiptUri = null,
                transactionDateMillis = now, recurringId = null, deleted = false,
                syncStatus = SyncStatus.SYNCED.name, clientUpdatedAtMillis = now
            )
        )

        val candidates = FinancialIntelligenceEngine.detectRecurringCandidates(txs)
        assertTrue(candidates.any { it.label == "Fiber Internet" && it.suggestedFrequency == RecurrenceFrequency.MONTHLY })

        val insights = FinancialIntelligenceEngine.computeSpendingPatternInsights(
            transactions = txs,
            baseCurrency = "LKR",
            convertToBase = { it.amount },
            nowMillis = now
        )
        assertTrue(insights.any { it.categoryName == "Food" && it.changePercent == 50 && it.isIncrease })
    }

    // --- Priority 10: Safe Non-Destructive Room MIGRATION_5_6 ---

    @Test
    fun migration5To6PreservesExistingSourceAndDetectionRows() {
        val migFile = File(context.cacheDir, "mig56_${System.nanoTime()}.db")
        val callback = object : SupportSQLiteOpenHelper.Callback(5) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS notification_source_configs (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        packageName TEXT NOT NULL,
                        displayName TEXT NOT NULL,
                        categoryHint TEXT NOT NULL,
                        enabled INTEGER NOT NULL,
                        defaultAccountId TEXT,
                        autoEntryAllowed INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS detected_transactions (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        sourcePackage TEXT NOT NULL,
                        sourceAppName TEXT NOT NULL,
                        type TEXT NOT NULL,
                        amount REAL NOT NULL,
                        currency TEXT NOT NULL,
                        merchant TEXT NOT NULL,
                        suggestedAccountId TEXT NOT NULL,
                        suggestedCategoryId TEXT NOT NULL,
                        suggestedCategoryName TEXT NOT NULL,
                        paymentMethod TEXT NOT NULL,
                        confidenceScore REAL NOT NULL,
                        confidenceLevel TEXT NOT NULL,
                        status TEXT NOT NULL,
                        fingerprint TEXT NOT NULL,
                        sanitizedSummary TEXT NOT NULL,
                        linkedTransactionId TEXT,
                        notificationTimestampMillis INTEGER NOT NULL,
                        detectedAtMillis INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "INSERT INTO notification_source_configs VALUES ('u1|lk.combank.digital','u1','lk.combank.digital','ComBank Digital','Bank',1,'acc1',0,1000)"
                )
                db.execSQL(
                    "INSERT INTO detected_transactions VALUES ('d1','u1','lk.combank.digital','ComBank Digital','expense',2500.0,'LKR','Keells','acc1','exp_food','Food','Card',0.9,'HIGH','PENDING_REVIEW','fp1','summary',NULL,1000,1000,1000)"
                )
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(migFile.absolutePath)
                .callback(callback)
                .build()
        )
        val rawDb = helper.writableDatabase
        SpendWiseDatabase.MIGRATION_5_6.migrate(rawDb)

        rawDb.query("SELECT packageName, expectedCurrency, detectedCount FROM notification_source_configs WHERE id='u1|lk.combank.digital'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("lk.combank.digital", c.getString(0))
            assertEquals("LKR", c.getString(1))
            assertEquals(0, c.getInt(2))
        }
        rawDb.query("SELECT merchant, notificationKey, referenceId FROM detected_transactions WHERE id='d1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Keells", c.getString(0))
            assertTrue(c.isNull(1))
            assertTrue(c.isNull(2))
        }
        rawDb.close()
        helper.close()
        migFile.delete()
    }
}

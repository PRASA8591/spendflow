package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        UserProfileEntity::class,
        FinanceProfileEntity::class,
        FinancialAccountEntity::class,
        TransactionEntity::class,
        TransferEntity::class,
        BudgetEntity::class,
        SavingsGoalEntity::class,
        CategoryEntity::class,
        RecurringTransactionEntity::class,
        SubscriptionEntity::class,
        DebtEntity::class,
        DebtPaymentEntity::class,
        NetWorthItemEntity::class,
        ExchangeRateEntity::class,
        NotificationSettingsEntity::class,
        NotificationLogEntity::class,
        PendingSyncOpEntity::class,
        DetectedTransactionEntity::class,
        NotificationFingerprintEntity::class,
        NotificationSourceConfigEntity::class,
        BankParserTemplateEntity::class,
        SmsSenderMappingEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class SpendWiseDatabase : RoomDatabase() {
    abstract fun spendWiseDao(): SpendWiseDao

    companion object {
        @Volatile
        private var INSTANCE: SpendWiseDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN accountId TEXT NOT NULL DEFAULT 'acc_default_cash'"
                )
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN exchangeRate REAL NOT NULL DEFAULT 1.0"
                )
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN convertedAmount REAL NOT NULL DEFAULT 0.0"
                )
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN baseCurrency TEXT NOT NULL DEFAULT 'USD'"
                )
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN exchangeRateTimestampMillis INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN transferId TEXT"
                )

                db.execSQL(
                    "ALTER TABLE recurring_transactions ADD COLUMN accountId TEXT NOT NULL DEFAULT 'acc_default_cash'"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS financial_accounts (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        type TEXT NOT NULL,
                        initialBalance REAL NOT NULL,
                        currency TEXT NOT NULL,
                        iconKey TEXT NOT NULL,
                        colorHex TEXT NOT NULL,
                        institutionName TEXT,
                        description TEXT,
                        lowBalanceThreshold REAL,
                        archived INTEGER NOT NULL,
                        deleted INTEGER NOT NULL,
                        syncStatus TEXT NOT NULL,
                        clientUpdatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS transfers (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        fromAccountId TEXT NOT NULL,
                        toAccountId TEXT NOT NULL,
                        fromAccountName TEXT NOT NULL,
                        toAccountName TEXT NOT NULL,
                        amount REAL NOT NULL,
                        fromCurrency TEXT NOT NULL,
                        toCurrency TEXT NOT NULL,
                        exchangeRate REAL NOT NULL,
                        convertedAmount REAL NOT NULL,
                        transferDateMillis INTEGER NOT NULL,
                        note TEXT,
                        deleted INTEGER NOT NULL,
                        syncStatus TEXT NOT NULL,
                        clientUpdatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS exchange_rates (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        baseCurrency TEXT NOT NULL,
                        targetCurrency TEXT NOT NULL,
                        rate REAL NOT NULL,
                        manualOverride INTEGER NOT NULL,
                        rateTimestampMillis INTEGER NOT NULL,
                        syncStatus TEXT NOT NULL,
                        clientUpdatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS notification_settings (
                        userId TEXT NOT NULL PRIMARY KEY,
                        budgetAlertsEnabled INTEGER NOT NULL,
                        budgetThresholdPercent INTEGER NOT NULL,
                        lowBalanceAlertsEnabled INTEGER NOT NULL,
                        lowBalanceThreshold REAL NOT NULL,
                        dailySummaryEnabled INTEGER NOT NULL,
                        dailySummaryHour INTEGER NOT NULL,
                        weeklySummaryEnabled INTEGER NOT NULL,
                        paymentRemindersEnabled INTEGER NOT NULL,
                        goalMilestonesEnabled INTEGER NOT NULL,
                        syncAlertsEnabled INTEGER NOT NULL,
                        syncStatus TEXT NOT NULL,
                        clientUpdatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS notification_logs (
                        dedupKey TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        channelId TEXT NOT NULL,
                        title TEXT NOT NULL,
                        message TEXT NOT NULL,
                        sentAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE notification_settings ADD COLUMN smartDetectionEnabled INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE notification_settings ADD COLUMN autoSaveExpenseEnabled INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "ALTER TABLE notification_settings ADD COLUMN autoSaveIncomeEnabled INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "ALTER TABLE notification_settings ADD COLUMN queueUncertainForReview INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "ALTER TABLE notification_settings ADD COLUMN pendingReviewAlertsEnabled INTEGER NOT NULL DEFAULT 1"
                )

                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_financial_accounts_user_deleted_archived ON financial_accounts(userId, deleted, archived)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_transactions_user_deleted_date ON transactions(userId, deleted, transactionDateMillis)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_transactions_user_account_deleted ON transactions(userId, accountId, deleted)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_transactions_transfer ON transactions(transferId)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_transfers_user_deleted_date ON transfers(userId, deleted, transferDateMillis)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_budgets_user_deleted ON budgets(userId, deleted)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_goals_user_deleted ON goals(userId, deleted)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_categories_user_deleted ON categories(userId, deleted)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_recurring_user_deleted_active ON recurring_transactions(userId, deleted, active)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_exchange_rates_user ON exchange_rates(userId)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_notification_logs_user_sent ON notification_logs(userId, sentAtMillis)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_pending_sync_user_queued ON pending_sync_ops(userId, queuedAtMillis)"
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
                        accountHint TEXT,
                        suggestedAccountId TEXT NOT NULL,
                        suggestedCategoryId TEXT NOT NULL,
                        suggestedCategoryName TEXT NOT NULL,
                        paymentMethod TEXT NOT NULL,
                        confidenceScore REAL NOT NULL,
                        confidenceLevel TEXT NOT NULL,
                        status TEXT NOT NULL,
                        linkedTransactionId TEXT,
                        fingerprint TEXT NOT NULL,
                        detectedAtMillis INTEGER NOT NULL,
                        notificationTimestampMillis INTEGER NOT NULL,
                        sanitizedSummary TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_detected_tx_user_status_time ON detected_transactions(userId, status, detectedAtMillis)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_detected_tx_user_fingerprint ON detected_transactions(userId, fingerprint)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS notification_fingerprints (
                        fingerprint TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        sourcePackage TEXT NOT NULL,
                        amount REAL NOT NULL,
                        currency TEXT NOT NULL,
                        type TEXT NOT NULL,
                        merchantNormalized TEXT NOT NULL,
                        timestampBucket INTEGER NOT NULL,
                        linkedTransactionId TEXT,
                        createdAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_notif_fp_user_created ON notification_fingerprints(userId, createdAtMillis)"
                )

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
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_notif_sources_user_enabled ON notification_source_configs(userId, enabled)"
                )
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE financial_accounts ADD COLUMN profileId TEXT NOT NULL DEFAULT 'default_personal'"
                )
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN profileId TEXT NOT NULL DEFAULT 'default_personal'"
                )
                db.execSQL(
                    "ALTER TABLE transfers ADD COLUMN profileId TEXT NOT NULL DEFAULT 'default_personal'"
                )
                db.execSQL(
                    "ALTER TABLE budgets ADD COLUMN profileId TEXT NOT NULL DEFAULT 'default_personal'"
                )
                db.execSQL(
                    "ALTER TABLE goals ADD COLUMN profileId TEXT NOT NULL DEFAULT 'default_personal'"
                )
                db.execSQL(
                    "ALTER TABLE recurring_transactions ADD COLUMN profileId TEXT NOT NULL DEFAULT 'default_personal'"
                )
                db.execSQL(
                    "ALTER TABLE recurring_transactions ADD COLUMN intervalDays INTEGER NOT NULL DEFAULT 30"
                )

                db.execSQL(
                    "ALTER TABLE pending_sync_ops ADD COLUMN status TEXT NOT NULL DEFAULT 'PENDING'"
                )
                db.execSQL(
                    "ALTER TABLE pending_sync_ops ADD COLUMN errorCode TEXT"
                )
                db.execSQL(
                    "ALTER TABLE pending_sync_ops ADD COLUMN lastAttemptAtMillis INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE pending_sync_ops ADD COLUMN nextRetryAtMillis INTEGER NOT NULL DEFAULT 0"
                )

                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_accounts_user_profile_deleted ON financial_accounts(userId, profileId, deleted)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_transactions_user_profile_deleted_date ON transactions(userId, profileId, deleted, transactionDateMillis)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS finance_profiles (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        profileType TEXT NOT NULL,
                        defaultCurrency TEXT NOT NULL,
                        colorHex TEXT NOT NULL,
                        deleted INTEGER NOT NULL,
                        syncStatus TEXT NOT NULL,
                        clientUpdatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_finance_profiles_user_deleted ON finance_profiles(userId, deleted)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS subscriptions (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        profileId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        provider TEXT,
                        amount REAL NOT NULL,
                        currency TEXT NOT NULL,
                        accountId TEXT NOT NULL,
                        categoryId TEXT NOT NULL,
                        categoryName TEXT NOT NULL,
                        billingFrequency TEXT NOT NULL,
                        intervalDays INTEGER NOT NULL,
                        nextRenewalMillis INTEGER NOT NULL,
                        reminderDaysBefore INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        autoLogTransaction INTEGER NOT NULL,
                        note TEXT,
                        deleted INTEGER NOT NULL,
                        syncStatus TEXT NOT NULL,
                        clientUpdatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_subscriptions_user_profile_deleted ON subscriptions(userId, profileId, deleted)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_subscriptions_user_renewal ON subscriptions(userId, deleted, nextRenewalMillis)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS debts (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        profileId TEXT NOT NULL,
                        personName TEXT NOT NULL,
                        direction TEXT NOT NULL,
                        principalAmount REAL NOT NULL,
                        paidAmount REAL NOT NULL,
                        currency TEXT NOT NULL,
                        accountId TEXT,
                        createdDateMillis INTEGER NOT NULL,
                        dueDateMillis INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        note TEXT,
                        deleted INTEGER NOT NULL,
                        syncStatus TEXT NOT NULL,
                        clientUpdatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_debts_user_profile_deleted ON debts(userId, profileId, deleted)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_debts_user_due ON debts(userId, deleted, dueDateMillis)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS debt_payments (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        profileId TEXT NOT NULL,
                        debtId TEXT NOT NULL,
                        amount REAL NOT NULL,
                        currency TEXT NOT NULL,
                        paymentDateMillis INTEGER NOT NULL,
                        accountId TEXT,
                        note TEXT,
                        deleted INTEGER NOT NULL,
                        syncStatus TEXT NOT NULL,
                        clientUpdatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_debt_payments_debt ON debt_payments(debtId, deleted)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_debt_payments_user ON debt_payments(userId, deleted)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS net_worth_items (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        profileId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        itemType TEXT NOT NULL,
                        category TEXT NOT NULL,
                        amount REAL NOT NULL,
                        currency TEXT NOT NULL,
                        note TEXT,
                        deleted INTEGER NOT NULL,
                        syncStatus TEXT NOT NULL,
                        clientUpdatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_net_worth_user_profile_deleted ON net_worth_items(userId, profileId, deleted)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS bank_parser_templates (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        label TEXT NOT NULL,
                        senderOrKeyword TEXT NOT NULL,
                        amountRegex TEXT NOT NULL,
                        merchantRegex TEXT NOT NULL,
                        defaultType TEXT NOT NULL,
                        defaultCurrency TEXT,
                        defaultAccountId TEXT,
                        defaultCategoryId TEXT,
                        enabled INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_bank_templates_user_enabled ON bank_parser_templates(userId, enabled)"
                )
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_transactions_user_deleted_type_date ON transactions(userId, deleted, type, transactionDateMillis)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_transactions_user_profile_deleted_cat_date ON transactions(userId, profileId, deleted, categoryId, transactionDateMillis)"
                )
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Non-destructive column additions for Notification Source Mapping & Activity
                db.execSQL(
                    "ALTER TABLE notification_source_configs ADD COLUMN expectedCurrency TEXT NOT NULL DEFAULT 'LKR'"
                )
                db.execSQL(
                    "ALTER TABLE notification_source_configs ADD COLUMN matchingKeywords TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE notification_source_configs ADD COLUMN amountPattern TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE notification_source_configs ADD COLUMN typeIndicators TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE notification_source_configs ADD COLUMN parserTemplate TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE notification_source_configs ADD COLUMN createdAtMillis INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE notification_source_configs ADD COLUMN lastDetectedAtMillis INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE notification_source_configs ADD COLUMN detectedCount INTEGER NOT NULL DEFAULT 0"
                )

                // Non-destructive column additions for Detected Transactions dedup & source linkage
                db.execSQL(
                    "ALTER TABLE detected_transactions ADD COLUMN notificationKey TEXT"
                )
                db.execSQL(
                    "ALTER TABLE detected_transactions ADD COLUMN sourceConfigId TEXT"
                )
                db.execSQL(
                    "ALTER TABLE detected_transactions ADD COLUMN referenceId TEXT"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_detected_tx_user_notif_key ON detected_transactions(userId, notificationKey)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_detected_tx_user_ref_id ON detected_transactions(userId, referenceId)"
                )
            }
        }

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sms_sender_mappings (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        senderName TEXT NOT NULL,
                        linkedAccountId TEXT NOT NULL,
                        enabled INTEGER NOT NULL,
                        detectedCount INTEGER NOT NULL,
                        lastDetectedAtMillis INTEGER NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_sms_sender_user_enabled ON sms_sender_mappings(userId, enabled)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_sms_sender_user_name ON sms_sender_mappings(userId, senderName)"
                )
            }
        }

        fun getInstance(context: Context): SpendWiseDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SpendWiseDatabase::class.java,
                    "spendwise_offline.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7
                    )
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

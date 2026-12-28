package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class TypeCurrencySumRow(
    val type: String,
    val currency: String,
    val totalAmount: Double,
    val txCount: Int
)

data class CategoryAggregateRow(
    val categoryId: String,
    val categoryName: String,
    val currency: String,
    val totalAmount: Double
)

data class AccountTypeCurrencySumRow(
    val accountId: String,
    val type: String,
    val currency: String,
    val totalAmount: Double,
    val txCount: Int
)

@Dao
interface SpendWiseDao {
    // --- User Profile ---
    @Query("SELECT * FROM user_profiles WHERE userId = :userId LIMIT 1")
    fun observeProfile(userId: String): Flow<UserProfileEntity?>

    @Query("SELECT * FROM user_profiles WHERE userId = :userId LIMIT 1")
    suspend fun getProfile(userId: String): UserProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: UserProfileEntity)

    // --- Finance Profiles ---
    @Query("SELECT * FROM finance_profiles WHERE userId = :userId AND deleted = 0 ORDER BY clientUpdatedAtMillis ASC")
    fun observeFinanceProfiles(userId: String): Flow<List<FinanceProfileEntity>>

    @Query("SELECT * FROM finance_profiles WHERE userId = :userId AND deleted = 0")
    suspend fun getFinanceProfilesSync(userId: String): List<FinanceProfileEntity>

    @Query("SELECT * FROM finance_profiles WHERE userId = :userId")
    suspend fun getAllFinanceProfilesRaw(userId: String): List<FinanceProfileEntity>

    @Query("SELECT * FROM finance_profiles WHERE id = :id LIMIT 1")
    suspend fun getFinanceProfileById(id: String): FinanceProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFinanceProfile(profile: FinanceProfileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFinanceProfiles(profiles: List<FinanceProfileEntity>)

    // --- Financial Accounts ---
    @Query("SELECT * FROM financial_accounts WHERE userId = :userId AND deleted = 0 ORDER BY archived ASC, clientUpdatedAtMillis ASC")
    fun observeAccounts(userId: String): Flow<List<FinancialAccountEntity>>

    @Query("SELECT * FROM financial_accounts WHERE userId = :userId AND deleted = 0")
    suspend fun getActiveAccountsSync(userId: String): List<FinancialAccountEntity>

    @Query("SELECT * FROM financial_accounts WHERE userId = :userId")
    suspend fun getAllAccountsRaw(userId: String): List<FinancialAccountEntity>

    @Query("SELECT * FROM financial_accounts WHERE id = :id LIMIT 1")
    suspend fun getAccountById(id: String): FinancialAccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccount(account: FinancialAccountEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccounts(accounts: List<FinancialAccountEntity>)

    // --- Transactions ---
    @Query("SELECT * FROM transactions WHERE userId = :userId AND deleted = 0 ORDER BY transactionDateMillis DESC, clientUpdatedAtMillis DESC")
    fun observeTransactions(userId: String): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE userId = :userId AND deleted = 0")
    suspend fun getTransactionsSync(userId: String): List<TransactionEntity>

    @Query(
        "SELECT * FROM transactions WHERE userId = :userId AND deleted = 0 " +
            "AND transactionDateMillis BETWEEN :startMillis AND :endMillis " +
            "ORDER BY transactionDateMillis DESC"
    )
    suspend fun getTransactionsInWindow(
        userId: String,
        startMillis: Long,
        endMillis: Long
    ): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE userId = :userId")
    suspend fun getAllTransactionsRaw(userId: String): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getTransactionById(id: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE userId = :userId AND deleted = 0 AND accountId = :accountId ORDER BY transactionDateMillis DESC")
    suspend fun getTransactionsByAccount(userId: String, accountId: String): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions WHERE userId = :userId AND deleted = 0 AND categoryId = :categoryId")
    suspend fun countTransactionsByCategory(userId: String, categoryId: String): Int

    @Query("UPDATE transactions SET categoryName = :newName, syncStatus = CASE WHEN syncStatus = 'PENDING_CREATE' THEN 'PENDING_CREATE' ELSE 'PENDING_UPDATE' END, clientUpdatedAtMillis = :now WHERE userId = :userId AND deleted = 0 AND categoryId = :categoryId")
    suspend fun updateTransactionCategoryName(userId: String, categoryId: String, newName: String, now: Long)

    @Query("UPDATE transactions SET categoryId = :toCategoryId, categoryName = :toCategoryName, syncStatus = CASE WHEN syncStatus = 'PENDING_CREATE' THEN 'PENDING_CREATE' ELSE 'PENDING_UPDATE' END, clientUpdatedAtMillis = :now WHERE userId = :userId AND deleted = 0 AND categoryId = :fromCategoryId")
    suspend fun reassignTransactionCategory(userId: String, fromCategoryId: String, toCategoryId: String, toCategoryName: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransaction(tx: TransactionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransactions(txs: List<TransactionEntity>)

    // --- Indexed Pagination, Search & SQL Aggregation (50k+ Scale) ---
    @Query(
        "SELECT * FROM transactions WHERE userId = :userId AND deleted = 0 " +
            "ORDER BY transactionDateMillis DESC, clientUpdatedAtMillis DESC " +
            "LIMIT :limit OFFSET :offset"
    )
    suspend fun getTransactionsPage(userId: String, limit: Int, offset: Int): List<TransactionEntity>

    @Query(
        "SELECT * FROM transactions WHERE userId = :userId AND deleted = 0 " +
            "AND (:profileId IS NULL OR profileId = :profileId) " +
            "AND (:type IS NULL OR type = :type) " +
            "AND (:categoryId IS NULL OR categoryId = :categoryId) " +
            "AND (:accountId IS NULL OR accountId = :accountId) " +
            "AND (:currency IS NULL OR currency = :currency) " +
            "AND transactionDateMillis BETWEEN :startMillis AND :endMillis " +
            "AND (:query = '' OR categoryName LIKE '%' || :query || '%' OR note LIKE '%' || :query || '%' OR paymentMethod LIKE '%' || :query || '%' OR currency LIKE '%' || :query || '%' OR CAST(amount AS TEXT) LIKE '%' || :query || '%') " +
            "ORDER BY transactionDateMillis DESC, clientUpdatedAtMillis DESC " +
            "LIMIT :limit OFFSET :offset"
    )
    suspend fun getTransactionsFilteredPage(
        userId: String,
        profileId: String?,
        type: String?,
        categoryId: String?,
        accountId: String?,
        currency: String?,
        startMillis: Long,
        endMillis: Long,
        query: String,
        limit: Int,
        offset: Int
    ): List<TransactionEntity>

    @Query(
        "SELECT COUNT(*) FROM transactions WHERE userId = :userId AND deleted = 0 " +
            "AND (:profileId IS NULL OR profileId = :profileId) " +
            "AND (:type IS NULL OR type = :type) " +
            "AND (:categoryId IS NULL OR categoryId = :categoryId) " +
            "AND (:accountId IS NULL OR accountId = :accountId) " +
            "AND (:currency IS NULL OR currency = :currency) " +
            "AND transactionDateMillis BETWEEN :startMillis AND :endMillis " +
            "AND (:query = '' OR categoryName LIKE '%' || :query || '%' OR note LIKE '%' || :query || '%' OR paymentMethod LIKE '%' || :query || '%' OR currency LIKE '%' || :query || '%' OR CAST(amount AS TEXT) LIKE '%' || :query || '%')"
    )
    suspend fun countTransactionsFiltered(
        userId: String,
        profileId: String?,
        type: String?,
        categoryId: String?,
        accountId: String?,
        currency: String?,
        startMillis: Long,
        endMillis: Long,
        query: String
    ): Int

    @Query(
        "SELECT * FROM transactions WHERE userId = :userId AND deleted = 0 " +
            "AND (categoryName LIKE '%' || :query || '%' OR note LIKE '%' || :query || '%' OR paymentMethod LIKE '%' || :query || '%' OR currency LIKE '%' || :query || '%' OR CAST(amount AS TEXT) LIKE '%' || :query || '%') " +
            "ORDER BY transactionDateMillis DESC, clientUpdatedAtMillis DESC " +
            "LIMIT :limit OFFSET :offset"
    )
    suspend fun searchTransactionsPage(
        userId: String,
        query: String,
        limit: Int,
        offset: Int
    ): List<TransactionEntity>

    @Query(
        "SELECT * FROM transactions WHERE userId = :userId AND deleted = 0 " +
            "ORDER BY transactionDateMillis DESC, clientUpdatedAtMillis DESC " +
            "LIMIT :limit"
    )
    suspend fun getRecentTransactions(userId: String, limit: Int): List<TransactionEntity>

    @Query(
        "SELECT type, currency, COALESCE(SUM(amount), 0.0) AS totalAmount, COUNT(*) AS txCount " +
            "FROM transactions WHERE userId = :userId AND deleted = 0 AND transferId IS NULL " +
            "AND (:profileId IS NULL OR profileId = :profileId) " +
            "AND transactionDateMillis BETWEEN :startMillis AND :endMillis " +
            "GROUP BY type, currency"
    )
    suspend fun getTransactionWindowSums(
        userId: String,
        startMillis: Long,
        endMillis: Long,
        profileId: String? = null
    ): List<TypeCurrencySumRow>

    @Query(
        "SELECT categoryId, categoryName, currency, COALESCE(SUM(amount), 0.0) AS totalAmount " +
            "FROM transactions WHERE userId = :userId AND deleted = 0 AND transferId IS NULL " +
            "AND type = :type " +
            "AND (:profileId IS NULL OR profileId = :profileId) " +
            "AND transactionDateMillis BETWEEN :startMillis AND :endMillis " +
            "GROUP BY categoryId, categoryName, currency"
    )
    suspend fun getCategoryBreakdownAggregates(
        userId: String,
        type: String,
        startMillis: Long,
        endMillis: Long,
        profileId: String? = null
    ): List<CategoryAggregateRow>

    @Query(
        "SELECT accountId, type, currency, COALESCE(SUM(amount), 0.0) AS totalAmount, COUNT(*) AS txCount " +
            "FROM transactions WHERE userId = :userId AND deleted = 0 AND transferId IS NULL " +
            "AND (:profileId IS NULL OR profileId = :profileId) " +
            "GROUP BY accountId, type, currency"
    )
    suspend fun getAccountTransactionSums(
        userId: String,
        profileId: String? = null
    ): List<AccountTypeCurrencySumRow>

    @Query("SELECT DISTINCT currency FROM transactions WHERE userId = :userId AND deleted = 0")
    suspend fun getDistinctTransactionCurrencies(userId: String): List<String>

    // --- Account Transfers ---
    @Query("SELECT * FROM transfers WHERE userId = :userId AND deleted = 0 ORDER BY transferDateMillis DESC, clientUpdatedAtMillis DESC")
    fun observeTransfers(userId: String): Flow<List<TransferEntity>>

    @Query("SELECT * FROM transfers WHERE userId = :userId AND deleted = 0")
    suspend fun getTransfersSync(userId: String): List<TransferEntity>

    @Query("SELECT * FROM transfers WHERE userId = :userId")
    suspend fun getAllTransfersRaw(userId: String): List<TransferEntity>

    @Query("SELECT * FROM transfers WHERE id = :id LIMIT 1")
    suspend fun getTransferById(id: String): TransferEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransfer(transfer: TransferEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransfers(transfers: List<TransferEntity>)

    // --- Budgets ---
    @Query("SELECT * FROM budgets WHERE userId = :userId AND deleted = 0 ORDER BY startDateMillis DESC")
    fun observeBudgets(userId: String): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets WHERE userId = :userId AND deleted = 0")
    suspend fun getBudgetsSync(userId: String): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE userId = :userId")
    suspend fun getAllBudgetsRaw(userId: String): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE id = :id LIMIT 1")
    suspend fun getBudgetById(id: String): BudgetEntity?

    @Query("SELECT COUNT(*) FROM budgets WHERE userId = :userId AND deleted = 0 AND categoryId = :categoryId")
    suspend fun countBudgetsByCategory(userId: String, categoryId: String): Int

    @Query("UPDATE budgets SET categoryName = :newName, clientUpdatedAtMillis = :now WHERE userId = :userId AND deleted = 0 AND categoryId = :categoryId")
    suspend fun updateBudgetCategoryName(userId: String, categoryId: String, newName: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBudget(budget: BudgetEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBudgets(budgets: List<BudgetEntity>)

    // --- Savings Goals ---
    @Query("SELECT * FROM goals WHERE userId = :userId AND deleted = 0 ORDER BY deadlineMillis ASC")
    fun observeGoals(userId: String): Flow<List<SavingsGoalEntity>>

    @Query("SELECT * FROM goals WHERE userId = :userId AND deleted = 0")
    suspend fun getGoalsSync(userId: String): List<SavingsGoalEntity>

    @Query("SELECT * FROM goals WHERE userId = :userId")
    suspend fun getAllGoalsRaw(userId: String): List<SavingsGoalEntity>

    @Query("SELECT * FROM goals WHERE id = :id LIMIT 1")
    suspend fun getGoalById(id: String): SavingsGoalEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGoal(goal: SavingsGoalEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGoals(goals: List<SavingsGoalEntity>)

    // --- Categories ---
    @Query("SELECT * FROM categories WHERE userId = :userId AND deleted = 0 ORDER BY name ASC")
    fun observeCustomCategories(userId: String): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE userId = :userId AND deleted = 0")
    suspend fun getCustomCategoriesSync(userId: String): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE userId = :userId")
    suspend fun getAllCategoriesRaw(userId: String): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id LIMIT 1")
    suspend fun getCategoryById(id: String): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCategory(category: CategoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCategories(categories: List<CategoryEntity>)

    // --- Recurring Transactions ---
    @Query("SELECT * FROM recurring_transactions WHERE userId = :userId AND deleted = 0 ORDER BY nextDueDateMillis ASC")
    fun observeRecurring(userId: String): Flow<List<RecurringTransactionEntity>>

    @Query("SELECT * FROM recurring_transactions WHERE userId = :userId")
    suspend fun getAllRecurringRaw(userId: String): List<RecurringTransactionEntity>

    @Query("SELECT * FROM recurring_transactions WHERE userId = :userId AND deleted = 0")
    suspend fun getRecurringSync(userId: String): List<RecurringTransactionEntity>

    @Query("SELECT * FROM recurring_transactions WHERE userId = :userId AND deleted = 0 AND active = 1")
    suspend fun getActiveRecurring(userId: String): List<RecurringTransactionEntity>

    @Query("SELECT * FROM recurring_transactions WHERE id = :id LIMIT 1")
    suspend fun getRecurringById(id: String): RecurringTransactionEntity?

    @Query("SELECT COUNT(*) FROM recurring_transactions WHERE userId = :userId AND deleted = 0 AND categoryId = :categoryId")
    suspend fun countRecurringByCategory(userId: String, categoryId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecurring(item: RecurringTransactionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecurringList(items: List<RecurringTransactionEntity>)

    // --- Subscriptions ---
    @Query("SELECT * FROM subscriptions WHERE userId = :userId AND deleted = 0 ORDER BY nextRenewalMillis ASC")
    fun observeSubscriptions(userId: String): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions WHERE userId = :userId AND deleted = 0")
    suspend fun getSubscriptionsSync(userId: String): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE userId = :userId")
    suspend fun getAllSubscriptionsRaw(userId: String): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE id = :id LIMIT 1")
    suspend fun getSubscriptionById(id: String): SubscriptionEntity?

    @Query("SELECT COUNT(*) FROM subscriptions WHERE userId = :userId AND deleted = 0 AND categoryId = :categoryId")
    suspend fun countSubscriptionsByCategory(userId: String, categoryId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscription(sub: SubscriptionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscriptions(subs: List<SubscriptionEntity>)

    // --- Debts & Debt Payments ---
    @Query("SELECT * FROM debts WHERE userId = :userId AND deleted = 0 ORDER BY dueDateMillis ASC")
    fun observeDebts(userId: String): Flow<List<DebtEntity>>

    @Query("SELECT * FROM debts WHERE userId = :userId AND deleted = 0")
    suspend fun getDebtsSync(userId: String): List<DebtEntity>

    @Query("SELECT * FROM debts WHERE userId = :userId")
    suspend fun getAllDebtsRaw(userId: String): List<DebtEntity>

    @Query("SELECT * FROM debts WHERE id = :id LIMIT 1")
    suspend fun getDebtById(id: String): DebtEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDebt(debt: DebtEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDebts(debts: List<DebtEntity>)

    @Query("SELECT * FROM debt_payments WHERE userId = :userId AND deleted = 0 ORDER BY paymentDateMillis DESC")
    fun observeDebtPayments(userId: String): Flow<List<DebtPaymentEntity>>

    @Query("SELECT * FROM debt_payments WHERE debtId = :debtId AND deleted = 0 ORDER BY paymentDateMillis DESC")
    suspend fun getPaymentsForDebtSync(debtId: String): List<DebtPaymentEntity>

    @Query("SELECT * FROM debt_payments WHERE userId = :userId")
    suspend fun getAllDebtPaymentsRaw(userId: String): List<DebtPaymentEntity>

    @Query("SELECT * FROM debt_payments WHERE id = :id LIMIT 1")
    suspend fun getDebtPaymentById(id: String): DebtPaymentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDebtPayment(payment: DebtPaymentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDebtPayments(payments: List<DebtPaymentEntity>)

    // --- Net Worth Items ---
    @Query("SELECT * FROM net_worth_items WHERE userId = :userId AND deleted = 0 ORDER BY itemType ASC, amount DESC")
    fun observeNetWorthItems(userId: String): Flow<List<NetWorthItemEntity>>

    @Query("SELECT * FROM net_worth_items WHERE userId = :userId AND deleted = 0")
    suspend fun getNetWorthItemsSync(userId: String): List<NetWorthItemEntity>

    @Query("SELECT * FROM net_worth_items WHERE userId = :userId")
    suspend fun getAllNetWorthItemsRaw(userId: String): List<NetWorthItemEntity>

    @Query("SELECT * FROM net_worth_items WHERE id = :id LIMIT 1")
    suspend fun getNetWorthItemById(id: String): NetWorthItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNetWorthItem(item: NetWorthItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNetWorthItems(items: List<NetWorthItemEntity>)

    // --- Exchange Rates ---
    @Query("SELECT * FROM exchange_rates WHERE userId = :userId")
    fun observeExchangeRates(userId: String): Flow<List<ExchangeRateEntity>>

    @Query("SELECT * FROM exchange_rates WHERE userId = :userId")
    suspend fun getExchangeRatesSync(userId: String): List<ExchangeRateEntity>

    @Query("SELECT * FROM exchange_rates WHERE id = :id LIMIT 1")
    suspend fun getExchangeRateById(id: String): ExchangeRateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExchangeRate(rate: ExchangeRateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExchangeRates(rates: List<ExchangeRateEntity>)

    @Query("DELETE FROM exchange_rates WHERE id = :id")
    suspend fun deleteExchangeRateById(id: String)

    // --- Notification Settings & Logs ---
    @Query("SELECT * FROM notification_settings WHERE userId = :userId LIMIT 1")
    fun observeNotificationSettings(userId: String): Flow<NotificationSettingsEntity?>

    @Query("SELECT * FROM notification_settings WHERE userId = :userId LIMIT 1")
    suspend fun getNotificationSettings(userId: String): NotificationSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotificationSettings(settings: NotificationSettingsEntity)

    @Query("SELECT * FROM notification_logs WHERE dedupKey = :dedupKey LIMIT 1")
    suspend fun getNotificationLog(dedupKey: String): NotificationLogEntity?

    @Query("SELECT * FROM notification_logs WHERE userId = :userId ORDER BY sentAtMillis DESC LIMIT 50")
    fun observeNotificationLogs(userId: String): Flow<List<NotificationLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotificationLog(log: NotificationLogEntity)

    // --- Pending Sync Queue ---
    @Query("SELECT * FROM pending_sync_ops WHERE userId = :userId ORDER BY queuedAtMillis ASC")
    fun observePendingSyncOps(userId: String): Flow<List<PendingSyncOpEntity>>

    @Query("SELECT * FROM pending_sync_ops WHERE userId = :userId ORDER BY queuedAtMillis ASC")
    suspend fun getPendingSyncOps(userId: String): List<PendingSyncOpEntity>

    @Query("SELECT * FROM pending_sync_ops WHERE opKey = :opKey LIMIT 1")
    suspend fun getPendingSyncOp(opKey: String): PendingSyncOpEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingSyncOp(op: PendingSyncOpEntity)

    @Query("UPDATE pending_sync_ops SET status = 'PENDING', nextRetryAtMillis = 0 WHERE userId = :userId")
    suspend fun resetAllPendingSyncOpsToReady(userId: String)

    @Query("DELETE FROM pending_sync_ops WHERE opKey = :opKey")
    suspend fun deletePendingSyncOp(opKey: String)

    // --- Smart Bank Reader (Local-Only) ---
    @Query("SELECT * FROM detected_transactions WHERE userId = :userId ORDER BY detectedAtMillis DESC LIMIT 200")
    fun observeDetectedTransactions(userId: String): Flow<List<DetectedTransactionEntity>>

    @Query("SELECT * FROM detected_transactions WHERE userId = :userId ORDER BY detectedAtMillis DESC")
    suspend fun getDetectedTransactionsSync(userId: String): List<DetectedTransactionEntity>

    @Query("SELECT * FROM detected_transactions WHERE userId = :userId AND sourcePackage = :packageName ORDER BY detectedAtMillis DESC LIMIT 100")
    suspend fun getDetectedBySourcePackage(userId: String, packageName: String): List<DetectedTransactionEntity>

    @Query("SELECT COUNT(*) FROM detected_transactions WHERE userId = :userId AND status = 'PENDING_REVIEW'")
    fun observePendingReviewCount(userId: String): Flow<Int>

    @Query("SELECT * FROM detected_transactions WHERE id = :id LIMIT 1")
    suspend fun getDetectedTransactionById(id: String): DetectedTransactionEntity?

    @Query("SELECT * FROM detected_transactions WHERE userId = :userId AND fingerprint = :fingerprint LIMIT 1")
    suspend fun getDetectedByFingerprint(userId: String, fingerprint: String): DetectedTransactionEntity?

    @Query("SELECT * FROM detected_transactions WHERE userId = :userId AND notificationKey = :notificationKey LIMIT 1")
    suspend fun getDetectedByNotificationKey(userId: String, notificationKey: String): DetectedTransactionEntity?

    @Query("SELECT * FROM detected_transactions WHERE userId = :userId AND referenceId = :referenceId AND amount = :amount AND currency = :currency LIMIT 1")
    suspend fun getDetectedByReferenceId(userId: String, referenceId: String, amount: Double, currency: String): DetectedTransactionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDetectedTransaction(item: DetectedTransactionEntity)

    @Query("DELETE FROM detected_transactions WHERE id = :id")
    suspend fun deleteDetectedTransactionById(id: String)

    @Query("SELECT * FROM notification_fingerprints WHERE fingerprint = :fingerprint LIMIT 1")
    suspend fun getNotificationFingerprint(fingerprint: String): NotificationFingerprintEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotificationFingerprint(fp: NotificationFingerprintEntity)

    @Query("SELECT * FROM notification_source_configs WHERE userId = :userId ORDER BY displayName ASC")
    fun observeNotificationSources(userId: String): Flow<List<NotificationSourceConfigEntity>>

    @Query("SELECT * FROM notification_source_configs WHERE userId = :userId ORDER BY displayName ASC")
    suspend fun getNotificationSourcesSync(userId: String): List<NotificationSourceConfigEntity>

    @Query("SELECT * FROM notification_source_configs WHERE id = :id LIMIT 1")
    suspend fun getNotificationSourceById(id: String): NotificationSourceConfigEntity?

    @Query("SELECT * FROM notification_source_configs WHERE userId = :userId AND packageName = :packageName LIMIT 1")
    suspend fun getNotificationSourceByPackage(userId: String, packageName: String): NotificationSourceConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotificationSource(source: NotificationSourceConfigEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotificationSources(sources: List<NotificationSourceConfigEntity>)

    @Query("DELETE FROM notification_source_configs WHERE id = :id")
    suspend fun deleteNotificationSourceById(id: String)

    @Query("UPDATE notification_source_configs SET lastDetectedAtMillis = :timestampMillis, detectedCount = detectedCount + 1, updatedAtMillis = :timestampMillis WHERE id = :sourceId")
    suspend fun recordSourceDetection(sourceId: String, timestampMillis: Long)

    @Query("SELECT * FROM bank_parser_templates WHERE userId = :userId ORDER BY label ASC")
    fun observeBankParserTemplates(userId: String): Flow<List<BankParserTemplateEntity>>

    @Query("SELECT * FROM bank_parser_templates WHERE userId = :userId AND enabled = 1")
    suspend fun getEnabledBankParserTemplatesSync(userId: String): List<BankParserTemplateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBankParserTemplate(template: BankParserTemplateEntity)

    @Query("DELETE FROM bank_parser_templates WHERE id = :id")
    suspend fun deleteBankParserTemplateById(id: String)

    // --- Simple SMS Sender Name Mappings (Local-Only) ---
    @Query("SELECT * FROM sms_sender_mappings WHERE userId = :userId ORDER BY senderName ASC")
    fun observeSmsSenderMappings(userId: String): Flow<List<SmsSenderMappingEntity>>

    @Query("SELECT * FROM sms_sender_mappings WHERE userId = :userId ORDER BY senderName ASC")
    suspend fun getSmsSenderMappingsSync(userId: String): List<SmsSenderMappingEntity>

    @Query("SELECT * FROM sms_sender_mappings WHERE userId = :userId AND enabled = 1 ORDER BY senderName ASC")
    suspend fun getEnabledSmsSenderMappingsSync(userId: String): List<SmsSenderMappingEntity>

    @Query("SELECT * FROM sms_sender_mappings WHERE userId = :userId AND senderName = :senderName LIMIT 1")
    suspend fun getSmsSenderMappingByName(userId: String, senderName: String): SmsSenderMappingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSmsSenderMapping(mapping: SmsSenderMappingEntity)

    @Query("UPDATE sms_sender_mappings SET enabled = :enabled, updatedAtMillis = :updatedAtMillis WHERE id = :id")
    suspend fun setSmsSenderMappingEnabled(id: String, enabled: Boolean, updatedAtMillis: Long)

    @Query("UPDATE sms_sender_mappings SET lastDetectedAtMillis = :timestampMillis, detectedCount = detectedCount + 1, updatedAtMillis = :timestampMillis WHERE id = :id")
    suspend fun recordSmsSenderDetection(id: String, timestampMillis: Long)

    @Query("DELETE FROM sms_sender_mappings WHERE id = :id")
    suspend fun deleteSmsSenderMappingById(id: String)

    // --- Account Wipe ---
    @Query("DELETE FROM finance_profiles WHERE userId = :userId")
    suspend fun deleteFinanceProfilesForUser(userId: String)

    @Query("DELETE FROM financial_accounts WHERE userId = :userId")
    suspend fun deleteAccountsForUser(userId: String)

    @Query("DELETE FROM transfers WHERE userId = :userId")
    suspend fun deleteTransfersForUser(userId: String)

    @Query("DELETE FROM transactions WHERE userId = :userId")
    suspend fun deleteTransactionsForUser(userId: String)

    @Query("DELETE FROM budgets WHERE userId = :userId")
    suspend fun deleteBudgetsForUser(userId: String)

    @Query("DELETE FROM goals WHERE userId = :userId")
    suspend fun deleteGoalsForUser(userId: String)

    @Query("DELETE FROM categories WHERE userId = :userId")
    suspend fun deleteCategoriesForUser(userId: String)

    @Query("DELETE FROM recurring_transactions WHERE userId = :userId")
    suspend fun deleteRecurringForUser(userId: String)

    @Query("DELETE FROM subscriptions WHERE userId = :userId")
    suspend fun deleteSubscriptionsForUser(userId: String)

    @Query("DELETE FROM debts WHERE userId = :userId")
    suspend fun deleteDebtsForUser(userId: String)

    @Query("DELETE FROM debt_payments WHERE userId = :userId")
    suspend fun deleteDebtPaymentsForUser(userId: String)

    @Query("DELETE FROM net_worth_items WHERE userId = :userId")
    suspend fun deleteNetWorthItemsForUser(userId: String)

    @Query("DELETE FROM exchange_rates WHERE userId = :userId")
    suspend fun deleteExchangeRatesForUser(userId: String)

    @Query("DELETE FROM notification_settings WHERE userId = :userId")
    suspend fun deleteNotificationSettingsForUser(userId: String)

    @Query("DELETE FROM notification_logs WHERE userId = :userId")
    suspend fun deleteNotificationLogsForUser(userId: String)

    @Query("DELETE FROM user_profiles WHERE userId = :userId")
    suspend fun deleteProfileForUser(userId: String)

    @Query("DELETE FROM pending_sync_ops WHERE userId = :userId")
    suspend fun deletePendingSyncOpsForUser(userId: String)

    @Query("DELETE FROM detected_transactions WHERE userId = :userId")
    suspend fun deleteDetectedTransactionsForUser(userId: String)

    @Query("DELETE FROM notification_fingerprints WHERE userId = :userId")
    suspend fun deleteNotificationFingerprintsForUser(userId: String)

    @Query("DELETE FROM notification_source_configs WHERE userId = :userId")
    suspend fun deleteNotificationSourcesForUser(userId: String)

    @Query("DELETE FROM bank_parser_templates WHERE userId = :userId")
    suspend fun deleteBankParserTemplatesForUser(userId: String)

    @Query("DELETE FROM sms_sender_mappings WHERE userId = :userId")
    suspend fun deleteSmsSenderMappingsForUser(userId: String)
}

package com.example.data.remote

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.first
import com.example.data.currency.CurrencyManager
import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.BudgetEntity
import com.example.data.local.CategoryEntity
import com.example.data.local.DebtEntity
import com.example.data.local.DebtPaymentEntity
import com.example.data.local.DetectedTransactionEntity
import com.example.data.local.ExchangeRateEntity
import com.example.data.local.FinanceProfileEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NetWorthItemEntity
import com.example.data.local.NotificationLogEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.PreferencesStore
import com.example.data.local.RecurringTransactionEntity
import com.example.data.local.SavingsGoalEntity
import com.example.data.local.SpendWiseDao
import com.example.data.local.SubscriptionEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import com.example.data.local.UserProfileEntity
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.LedgerCalculator
import com.example.data.model.SyncOpStatus
import com.example.widget.SpendWiseBalanceWidgetProvider
import com.example.notifications.reader.NotificationSourceCatalog
import com.example.data.model.AccountType
import com.example.data.model.BudgetDto
import com.example.data.model.BudgetPeriod
import com.example.data.model.CategoryDto
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.ExchangeRateDto
import com.example.data.model.FinancialAccountDto
import com.example.data.model.NotificationSettingsDto
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.RecurringTransactionDto
import com.example.data.model.SavingsGoalDto
import com.example.data.model.SupportedCurrency
import com.example.data.model.SyncStatus
import com.example.data.model.ThemeMode
import com.example.data.model.TransactionDto
import com.example.data.model.TransactionType
import com.example.data.model.TransferDto
import com.example.data.model.UserProfileDto
import com.example.notifications.NotificationEvaluator
import com.example.notifications.NotificationScheduler
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.UUID

sealed interface SyncState {
    data object Idle : SyncState
    data object Syncing : SyncState
    data class Synced(val syncedAtMillis: Long) : SyncState
    data class Error(val message: String) : SyncState
}

class AccountHasHistoryException(
    val transactionCount: Int,
    val transferCount: Int
) : IllegalStateException(
    "This account has $transactionCount transaction(s) and $transferCount transfer(s). Archive it or migrate history first."
)

/**
 * Offline-first repository backed by local Room SQLite storage and Cloud Firestore synchronization.
 */
class SpendWiseRepository(
    private val db: FirebaseFirestore,
    private val dao: SpendWiseDao,
    private val preferencesStore: PreferencesStore,
    private val networkMonitor: NetworkMonitor,
    private val auth: FirebaseAuth = Firebase.auth,
    private val currencyManager: CurrencyManager? = null,
    private val appContext: Context? = null
) {
    private val syncMutex = Mutex()
    private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    val upgrades: SpendWiseUpgradeRepository by lazy {
        SpendWiseUpgradeRepository(
            db = db,
            dao = dao,
            appContext = appContext,
            onTriggerSync = { uid -> triggerSyncIfOnline(uid) },
            onSaveTransaction = { uid, existingId, type, amount, cur, catId, catName, note, method, dateMs, accId, profId ->
                saveTransaction(
                    userId = uid,
                    existingId = existingId,
                    type = type,
                    amount = amount,
                    currency = cur,
                    categoryId = catId,
                    categoryName = catName,
                    note = note,
                    paymentMethod = method,
                    receiptUri = null,
                    transactionDateMillis = dateMs,
                    recurringId = null,
                    accountId = accId,
                    explicitExchangeRate = null,
                    profileId = profId
                )
            },
            onListenerError = { err, op, path, uid -> handleListenerError(err, op, path, uid) }
        )
    }

    private fun requireUserId(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in before accessing cloud sync.")
        check(uid == expectedUserId) { "Authenticated user mismatch; refusing cross-user operation." }
        return uid
    }

    fun localDao(): SpendWiseDao = dao

    // --- Reactive Local Streams ---
    fun observeProfile(userId: String): Flow<UserProfileEntity?> = dao.observeProfile(userId)
    fun observeFinanceProfiles(userId: String): Flow<List<FinanceProfileEntity>> = dao.observeFinanceProfiles(userId)
    fun observeAccounts(userId: String): Flow<List<FinancialAccountEntity>> = dao.observeAccounts(userId)
    fun observeTransactions(userId: String): Flow<List<TransactionEntity>> = dao.observeTransactions(userId)
    fun observeTransfers(userId: String): Flow<List<TransferEntity>> = dao.observeTransfers(userId)
    fun observeBudgets(userId: String): Flow<List<BudgetEntity>> = dao.observeBudgets(userId)
    fun observeGoals(userId: String): Flow<List<SavingsGoalEntity>> = dao.observeGoals(userId)
    fun observeCustomCategories(userId: String): Flow<List<CategoryEntity>> = dao.observeCustomCategories(userId)
    fun observeRecurring(userId: String): Flow<List<RecurringTransactionEntity>> = dao.observeRecurring(userId)
    fun observeSubscriptions(userId: String): Flow<List<SubscriptionEntity>> = dao.observeSubscriptions(userId)
    fun observeDebts(userId: String): Flow<List<DebtEntity>> = dao.observeDebts(userId)
    fun observeDebtPayments(userId: String): Flow<List<DebtPaymentEntity>> = dao.observeDebtPayments(userId)
    fun observeNetWorthItems(userId: String): Flow<List<NetWorthItemEntity>> = dao.observeNetWorthItems(userId)
    fun observeExchangeRates(userId: String): Flow<List<ExchangeRateEntity>> = dao.observeExchangeRates(userId)
    fun observeNotificationSettings(userId: String): Flow<NotificationSettingsEntity?> = dao.observeNotificationSettings(userId)
    fun observeNotificationLogs(userId: String): Flow<List<NotificationLogEntity>> = dao.observeNotificationLogs(userId)
    fun observePendingSyncOps(userId: String): Flow<List<PendingSyncOpEntity>> = dao.observePendingSyncOps(userId)
    fun observeDetectedTransactions(userId: String): Flow<List<DetectedTransactionEntity>> = dao.observeDetectedTransactions(userId)
    fun observePendingReviewCount(userId: String): Flow<Int> = dao.observePendingReviewCount(userId)
    fun observeNotificationSources(userId: String): Flow<List<NotificationSourceConfigEntity>> = dao.observeNotificationSources(userId)
    fun observeBankParserTemplates(userId: String): Flow<List<BankParserTemplateEntity>> = dao.observeBankParserTemplates(userId)

    /**
     * Seeds local Room records strictly locally on startup/login without performing an unlocked
     * direct Firestore write (eliminating the startup sync race condition on profile/main).
     * All remote writes are drained deterministically inside `syncMutex` by `syncPendingChanges()`.
     */
    suspend fun ensureLocalProfile(user: FirebaseUser) = withContext(Dispatchers.IO) {
        preferencesStore.setActiveUserId(user.uid)
        val existing = dao.getProfile(user.uid)
        val now = System.currentTimeMillis()
        if (existing == null) {
            val profile = UserProfileEntity(
                userId = user.uid,
                displayName = user.displayName?.takeIf { it.isNotBlank() } ?: "PrasaTek SpendFlow User",
                email = user.email,
                photoUrl = user.photoUrl?.toString(),
                baseCurrency = DEFAULT_BASE_CURRENCY,
                language = "en",
                themeMode = ThemeMode.SYSTEM.value,
                budgetWarningPercent = 80,
                aiConsentGranted = false,
                syncStatus = SyncStatus.PENDING_CREATE.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertProfile(profile)
            preferencesStore.markLkrDefaultMigrated()
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "profile:main",
                    userId = user.uid,
                    collectionName = "profile",
                    documentId = "main",
                    operation = "CREATE",
                    queuedAtMillis = now
                )
            )
        } else {
            val explicitlySet = preferencesStore.baseCurrencyExplicitlySet.first()
            val alreadyMigrated = preferencesStore.lkrDefaultMigrated.first()
            if (!explicitlySet && !alreadyMigrated) {
                if (!existing.baseCurrency.equals(DEFAULT_BASE_CURRENCY, ignoreCase = true)) {
                    val migratedProfile = existing.copy(
                        baseCurrency = DEFAULT_BASE_CURRENCY,
                        syncStatus = SyncStatus.PENDING_UPDATE.value,
                        clientUpdatedAtMillis = now
                    )
                    dao.upsertProfile(migratedProfile)
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "profile:main",
                            userId = user.uid,
                            collectionName = "profile",
                            documentId = "main",
                            operation = "UPDATE",
                            queuedAtMillis = now
                        )
                    )
                }
                preferencesStore.markLkrDefaultMigrated()
            }
        }

        val resolvedBaseCurrency = dao.getProfile(user.uid)?.baseCurrency ?: DEFAULT_BASE_CURRENCY
        upgrades.ensureDefaultFinanceProfile(
            userId = user.uid,
            defaultCurrency = resolvedBaseCurrency
        )
        ensureDefaultAccountExists(user.uid)
        ensureDefaultNotificationSettings(user.uid)
    }

    suspend fun ensureDefaultAccountExists(userId: String) = withContext(Dispatchers.IO) {
        val existingAccounts = dao.getAllAccountsRaw(userId)
        val hasDefault = existingAccounts.any { it.id == DEFAULT_ACCOUNT_ID }
        val hasAnyActive = existingAccounts.any { !it.deleted }
        val hasLegacyOrphanTxs = dao.getTransactionsSync(userId).any { it.accountId == DEFAULT_ACCOUNT_ID }

        if ((!hasAnyActive || hasLegacyOrphanTxs) && !hasDefault) {
            val now = System.currentTimeMillis()
            val baseCur = SupportedCurrency.fromCode(dao.getProfile(userId)?.baseCurrency).code
            val defaultAccount = FinancialAccountEntity(
                id = DEFAULT_ACCOUNT_ID,
                userId = userId,
                name = "Cash Wallet",
                type = AccountType.CASH_WALLET.value,
                initialBalance = 0.0,
                currency = baseCur,
                iconKey = AccountType.CASH_WALLET.defaultIconKey,
                colorHex = "#10B981",
                institutionName = null,
                description = "Primary cash & default ledger wallet",
                lowBalanceThreshold = null,
                archived = false,
                deleted = false,
                syncStatus = SyncStatus.PENDING_CREATE.value,
                clientUpdatedAtMillis = now,
                profileId = DEFAULT_PROFILE_ID
            )
            dao.upsertAccount(defaultAccount)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "accounts:$DEFAULT_ACCOUNT_ID",
                    userId = userId,
                    collectionName = "accounts",
                    documentId = DEFAULT_ACCOUNT_ID,
                    operation = "CREATE",
                    queuedAtMillis = now
                )
            )
        }
    }

    private suspend fun ensureDefaultNotificationSettings(userId: String) {
        val existing = dao.getNotificationSettings(userId)
        val resolved = existing ?: NotificationSettingsEntity(
            userId = userId,
            syncStatus = SyncStatus.PENDING_CREATE.value,
            clientUpdatedAtMillis = System.currentTimeMillis()
        ).also { created ->
            dao.upsertNotificationSettings(created)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "notificationSettings:main",
                    userId = userId,
                    collectionName = "notificationSettings",
                    documentId = "main",
                    operation = "CREATE",
                    queuedAtMillis = created.clientUpdatedAtMillis
                )
            )
        }
        appContext?.let { NotificationScheduler.syncSchedules(it, resolved) }
        NotificationSourceCatalog.ensureDefaultSourcesSeeded(dao, userId)
    }

    suspend fun startCloudSyncListeners(userId: String) {
        if (userId.isBlank() || auth.currentUser?.uid != userId) return
        coroutineScope {
            launch { observeRemoteProfile(userId) }
            launch { upgrades.observeRemoteFinanceProfiles(userId) }
            launch { observeRemoteAccounts(userId) }
            launch { observeRemoteTransactions(userId) }
            launch { observeRemoteTransfers(userId) }
            launch { observeRemoteBudgets(userId) }
            launch { observeRemoteGoals(userId) }
            launch { observeRemoteCategories(userId) }
            launch { observeRemoteRecurring(userId) }
            launch { upgrades.observeRemoteSubscriptions(userId) }
            launch { upgrades.observeRemoteDebts(userId) }
            launch { upgrades.observeRemoteDebtPayments(userId) }
            launch { upgrades.observeRemoteNetWorthItems(userId) }
            launch { observeRemoteExchangeRates(userId) }
            launch { observeRemoteNotificationSettings(userId) }
        }
    }

    private suspend fun observeRemoteProfile(userId: String) {
        val docRef = db.collection("users").document(userId).collection("profile").document("main")
        docRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.GET, docRef.path, userId) }
            .collect { snap ->
                if (!snap.exists()) return@collect
                val dto = snap.toObject(UserProfileDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: return@collect
                val remoteUpdated = dto.updatedAt?.toDate()?.time ?: System.currentTimeMillis()
                val local = dao.getProfile(userId)
                if (local != null && local.syncStatus != SyncStatus.SYNCED.value && local.clientUpdatedAtMillis >= remoteUpdated) {
                    return@collect
                }
                val resolved = UserProfileEntity(
                    userId = userId,
                    displayName = dto.displayName.ifBlank { "PrasaTek SpendFlow User" },
                    email = dto.email,
                    photoUrl = dto.photoUrl,
                    baseCurrency = SupportedCurrency.fromCode(dto.baseCurrency).code,
                    language = dto.language.ifBlank { "en" },
                    themeMode = ThemeMode.fromRaw(dto.themeMode).value,
                    budgetWarningPercent = dto.budgetWarningPercent.coerceIn(1, 100),
                    aiConsentGranted = dto.aiConsentGranted,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = remoteUpdated
                )
                dao.upsertProfile(resolved)
                preferencesStore.setThemeMode(ThemeMode.fromRaw(resolved.themeMode))
            }
    }

    private suspend fun observeRemoteAccounts(userId: String) {
        val colRef = db.collection("users").document(userId).collection("accounts")
        colRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    FinancialAccountDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllAccountsRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<FinancialAccountEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            FinancialAccountEntity(
                                id = dto.id,
                                userId = userId,
                                name = dto.name.ifBlank { "Account" },
                                type = AccountType.fromRaw(dto.type).value,
                                initialBalance = dto.initialBalance,
                                currency = SupportedCurrency.fromCode(dto.currency).code,
                                iconKey = dto.iconKey.ifBlank { "bank" },
                                colorHex = dto.colorHex.ifBlank { "#10B981" },
                                institutionName = dto.institutionName,
                                description = dto.description,
                                lowBalanceThreshold = dto.lowBalanceThreshold,
                                archived = dto.archived,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis,
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID }
                            )
                        )
                        dao.deletePendingSyncOp("accounts:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertAccounts(toUpsert)
                }
            }
    }

    private suspend fun observeRemoteTransactions(userId: String) {
        val colRef = db.collection("users").document(userId).collection("transactions")
        colRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    TransactionDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllTransactionsRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<TransactionEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            TransactionEntity(
                                id = dto.id,
                                userId = userId,
                                type = TransactionType.fromRaw(dto.type).value,
                                amount = dto.amount,
                                currency = SupportedCurrency.fromCode(dto.currency).code,
                                categoryId = dto.categoryId,
                                categoryName = dto.categoryName,
                                note = dto.note,
                                paymentMethod = dto.paymentMethod,
                                receiptUri = dto.receiptUri,
                                transactionDateMillis = dto.transactionDateMillis,
                                recurringId = dto.recurringId,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis,
                                accountId = dto.accountId.ifBlank { DEFAULT_ACCOUNT_ID },
                                exchangeRate = if (dto.exchangeRate > 0.0) dto.exchangeRate else 1.0,
                                convertedAmount = if (dto.convertedAmount > 0.0) dto.convertedAmount else dto.amount,
                                baseCurrency = SupportedCurrency.fromCode(dto.baseCurrency).code,
                                exchangeRateTimestampMillis = dto.exchangeRateTimestampMillis,
                                transferId = dto.transferId,
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID }
                            )
                        )
                        dao.deletePendingSyncOp("transactions:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertTransactions(toUpsert)
                }
            }
    }

    private suspend fun observeRemoteTransfers(userId: String) {
        val colRef = db.collection("users").document(userId).collection("transfers")
        colRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    TransferDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllTransfersRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<TransferEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            TransferEntity(
                                id = dto.id,
                                userId = userId,
                                fromAccountId = dto.fromAccountId,
                                toAccountId = dto.toAccountId,
                                fromAccountName = dto.fromAccountName,
                                toAccountName = dto.toAccountName,
                                amount = dto.amount,
                                fromCurrency = SupportedCurrency.fromCode(dto.fromCurrency).code,
                                toCurrency = SupportedCurrency.fromCode(dto.toCurrency).code,
                                exchangeRate = if (dto.exchangeRate > 0.0) dto.exchangeRate else 1.0,
                                convertedAmount = dto.convertedAmount,
                                transferDateMillis = dto.transferDateMillis,
                                note = dto.note,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis,
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID }
                            )
                        )
                        dao.deletePendingSyncOp("transfers:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertTransfers(toUpsert)
                }
            }
    }

    private suspend fun observeRemoteBudgets(userId: String) {
        val colRef = db.collection("users").document(userId).collection("budgets")
        colRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    BudgetDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllBudgetsRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<BudgetEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            BudgetEntity(
                                id = dto.id,
                                userId = userId,
                                name = dto.name,
                                categoryId = dto.categoryId,
                                categoryName = dto.categoryName,
                                amount = dto.amount,
                                currency = SupportedCurrency.fromCode(dto.currency).code,
                                period = BudgetPeriod.fromRaw(dto.period).value,
                                alertThresholdPercent = dto.alertThresholdPercent,
                                startDateMillis = dto.startDateMillis,
                                endDateMillis = dto.endDateMillis,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis,
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID }
                            )
                        )
                        dao.deletePendingSyncOp("budgets:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertBudgets(toUpsert)
                }
            }
    }

    private suspend fun observeRemoteGoals(userId: String) {
        val colRef = db.collection("users").document(userId).collection("goals")
        colRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    SavingsGoalDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllGoalsRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<SavingsGoalEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            SavingsGoalEntity(
                                id = dto.id,
                                userId = userId,
                                name = dto.name,
                                targetAmount = dto.targetAmount,
                                currentAmount = dto.currentAmount,
                                currency = SupportedCurrency.fromCode(dto.currency).code,
                                deadlineMillis = dto.deadlineMillis,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis,
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID }
                            )
                        )
                        dao.deletePendingSyncOp("goals:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertGoals(toUpsert)
                }
            }
    }

    private suspend fun observeRemoteCategories(userId: String) {
        val colRef = db.collection("users").document(userId).collection("categories")
        colRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    CategoryDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllCategoriesRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<CategoryEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            CategoryEntity(
                                id = dto.id,
                                userId = userId,
                                name = dto.name,
                                type = TransactionType.fromRaw(dto.type).value,
                                iconKey = dto.iconKey,
                                colorHex = dto.colorHex,
                                custom = dto.custom,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis
                            )
                        )
                        dao.deletePendingSyncOp("categories:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertCategories(toUpsert)
                }
            }
    }

    private suspend fun observeRemoteRecurring(userId: String) {
        val colRef = db.collection("users").document(userId).collection("recurringTransactions")
        colRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    RecurringTransactionDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllRecurringRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<RecurringTransactionEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            RecurringTransactionEntity(
                                id = dto.id,
                                userId = userId,
                                type = TransactionType.fromRaw(dto.type).value,
                                amount = dto.amount,
                                currency = SupportedCurrency.fromCode(dto.currency).code,
                                categoryId = dto.categoryId,
                                categoryName = dto.categoryName,
                                note = dto.note,
                                paymentMethod = dto.paymentMethod,
                                frequency = RecurrenceFrequency.fromRaw(dto.frequency).value,
                                nextDueDateMillis = dto.nextDueDateMillis,
                                active = dto.active,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis,
                                accountId = dto.accountId.ifBlank { DEFAULT_ACCOUNT_ID },
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID },
                                intervalDays = dto.intervalDays.coerceIn(1, 3650)
                            )
                        )
                        dao.deletePendingSyncOp("recurringTransactions:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertRecurringList(toUpsert)
                }
            }
    }

    private suspend fun observeRemoteExchangeRates(userId: String) {
        val colRef = db.collection("users").document(userId).collection("exchangeRates")
        colRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    ExchangeRateDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val toUpsert = mutableListOf<ExchangeRateEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = dao.getExchangeRateById(dto.id)
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            ExchangeRateEntity(
                                id = dto.id,
                                userId = userId,
                                baseCurrency = SupportedCurrency.fromCode(dto.baseCurrency).code,
                                targetCurrency = SupportedCurrency.fromCode(dto.targetCurrency).code,
                                rate = dto.rate,
                                manualOverride = dto.manualOverride,
                                rateTimestampMillis = dto.rateTimestampMillis,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis
                            )
                        )
                        if (dto.manualOverride && currencyManager != null) {
                            currencyManager.setManualPairRate(dto.baseCurrency, dto.targetCurrency, dto.rate)
                        }
                        dao.deletePendingSyncOp("exchangeRates:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertExchangeRates(toUpsert)
                }
            }
    }

    private suspend fun observeRemoteNotificationSettings(userId: String) {
        val docRef = db.collection("users").document(userId).collection("notificationSettings").document("main")
        docRef.snapshots()
            .catch { error -> handleListenerError(error, OperationType.GET, docRef.path, userId) }
            .collect { snap ->
                if (!snap.exists()) return@collect
                val dto = snap.toObject(
                    NotificationSettingsDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ) ?: return@collect
                val local = dao.getNotificationSettings(userId)
                if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                    local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                ) return@collect
                val resolved = NotificationSettingsEntity(
                    userId = userId,
                    budgetAlertsEnabled = dto.budgetAlertsEnabled,
                    budgetThresholdPercent = dto.budgetThresholdPercent.coerceIn(1, 100),
                    lowBalanceAlertsEnabled = dto.lowBalanceAlertsEnabled,
                    lowBalanceThreshold = dto.lowBalanceThreshold.coerceAtLeast(0.0),
                    dailySummaryEnabled = dto.dailySummaryEnabled,
                    dailySummaryHour = dto.dailySummaryHour.coerceIn(0, 23),
                    weeklySummaryEnabled = dto.weeklySummaryEnabled,
                    paymentRemindersEnabled = dto.paymentRemindersEnabled,
                    goalMilestonesEnabled = dto.goalMilestonesEnabled,
                    syncAlertsEnabled = dto.syncAlertsEnabled,
                    syncStatus = SyncStatus.SYNCED.value,
                    clientUpdatedAtMillis = dto.clientUpdatedAtMillis,
                    // Always preserve local-only Smart Notification Reader flags
                    smartDetectionEnabled = local?.smartDetectionEnabled ?: false,
                    autoSaveExpenseEnabled = local?.autoSaveExpenseEnabled ?: true,
                    autoSaveIncomeEnabled = local?.autoSaveIncomeEnabled ?: true,
                    queueUncertainForReview = local?.queueUncertainForReview ?: true,
                    pendingReviewAlertsEnabled = local?.pendingReviewAlertsEnabled ?: true
                )
                dao.upsertNotificationSettings(resolved)
                appContext?.let { NotificationScheduler.syncSchedules(it, resolved) }
                dao.deletePendingSyncOp("notificationSettings:main")
            }
    }

    private fun handleListenerError(error: Throwable, op: OperationType, path: String, userId: String) {
        val fsError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        if (fsError == null && error is CancellationException) throw error
        if (auth.currentUser?.uid == userId) {
            handleFirestoreError(fsError ?: error, op, path)
        }
    }

    // --- OFFLINE-FIRST ACCOUNT CRUD ---

    suspend fun saveAccount(
        userId: String,
        existingId: String?,
        name: String,
        type: AccountType,
        initialBalance: Double,
        currency: String,
        iconKey: String,
        colorHex: String,
        institutionName: String? = null,
        description: String? = null,
        lowBalanceThreshold: Double? = null,
        profileId: String = DEFAULT_PROFILE_ID
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(name.isNotBlank()) { "Account name is required." }
            require(!initialBalance.isNaN() && !initialBalance.isInfinite() && initialBalance >= -1_000_000_000.0 && initialBalance <= 1_000_000_000.0) {
                "Initial balance is out of range."
            }
            val now = System.currentTimeMillis()
            val id = existingId?.takeIf { it.isNotBlank() } ?: "acc_${UUID.randomUUID()}"
            val prior = existingId?.let { dao.getAccountById(it) }
            val nextStatus = if (prior == null || prior.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            val entity = FinancialAccountEntity(
                id = id,
                userId = userId,
                name = name.trim().take(80),
                type = type.value,
                initialBalance = initialBalance,
                currency = SupportedCurrency.fromCode(currency).code,
                iconKey = iconKey.ifBlank { type.defaultIconKey }.take(40),
                colorHex = colorHex.ifBlank { "#10B981" }.take(12),
                institutionName = institutionName?.trim()?.takeIf { it.isNotBlank() }?.take(80),
                description = description?.trim()?.takeIf { it.isNotBlank() }?.take(300),
                lowBalanceThreshold = lowBalanceThreshold?.takeIf { it >= 0.0 },
                archived = prior?.archived ?: false,
                deleted = false,
                syncStatus = nextStatus.value,
                clientUpdatedAtMillis = now,
                profileId = prior?.profileId ?: profileId.ifBlank { DEFAULT_PROFILE_ID }
            )
            dao.upsertAccount(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "accounts:$id",
                    userId = userId,
                    collectionName = "accounts",
                    documentId = id,
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            evaluateAlertsSafe(userId)
            refreshWidgetsSafe()
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setAccountArchived(userId: String, accountId: String, archived: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getAccountById(accountId) ?: error("Account not found.")
                val now = System.currentTimeMillis()
                val nextStatus = if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    SyncStatus.PENDING_CREATE
                } else {
                    SyncStatus.PENDING_UPDATE
                }
                dao.upsertAccount(
                    existing.copy(
                        archived = archived,
                        syncStatus = nextStatus.value,
                        clientUpdatedAtMillis = now
                    )
                )
                dao.upsertPendingSyncOp(
                    PendingSyncOpEntity(
                        opKey = "accounts:$accountId",
                        userId = userId,
                        collectionName = "accounts",
                        documentId = accountId,
                        operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                        queuedAtMillis = now
                    )
                )
                triggerSyncIfOnline(userId)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteAccountSafely(
        userId: String,
        accountId: String,
        reassignToAccountId: String? = null,
        forceDeleteLinked: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val existing = dao.getAccountById(accountId) ?: return@withContext Result.success(Unit)
            val linkedTxs = dao.getTransactionsSync(userId).filter { it.accountId == accountId }
            val linkedTransfers = dao.getTransfersSync(userId).filter {
                it.fromAccountId == accountId || it.toAccountId == accountId
            }

            if ((linkedTxs.isNotEmpty() || linkedTransfers.isNotEmpty()) &&
                reassignToAccountId == null && !forceDeleteLinked
            ) {
                return@withContext Result.failure(AccountHasHistoryException(linkedTxs.size, linkedTransfers.size))
            }

            val now = System.currentTimeMillis()

            if (reassignToAccountId != null) {
                require(reassignToAccountId != accountId) { "Target account must be different." }
                val target = dao.getAccountById(reassignToAccountId) ?: error("Target account not found.")
                require(!target.deleted) { "Target account is unavailable." }
                for (tx in linkedTxs) {
                    val status = if (tx.syncStatus == SyncStatus.PENDING_CREATE.value) {
                        SyncStatus.PENDING_CREATE.value
                    } else {
                        SyncStatus.PENDING_UPDATE.value
                    }
                    dao.upsertTransaction(
                        tx.copy(
                            accountId = target.id,
                            syncStatus = status,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "transactions:${tx.id}",
                            userId = userId,
                            collectionName = "transactions",
                            documentId = tx.id,
                            operation = if (status == SyncStatus.PENDING_CREATE.value) "CREATE" else "UPDATE",
                            queuedAtMillis = now
                        )
                    )
                }
                for (tr in linkedTransfers) {
                    deleteTransfer(userId, tr.id).getOrThrow()
                }
            } else if (forceDeleteLinked) {
                for (tx in linkedTxs) {
                    deleteTransaction(userId, tx.id).getOrThrow()
                }
                for (tr in linkedTransfers) {
                    deleteTransfer(userId, tr.id).getOrThrow()
                }
            }

            if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                dao.upsertAccount(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                dao.deletePendingSyncOp("accounts:$accountId")
            } else {
                dao.upsertAccount(
                    existing.copy(
                        deleted = true,
                        syncStatus = SyncStatus.PENDING_DELETE.value,
                        clientUpdatedAtMillis = now
                    )
                )
                dao.upsertPendingSyncOp(
                    PendingSyncOpEntity(
                        opKey = "accounts:$accountId",
                        userId = userId,
                        collectionName = "accounts",
                        documentId = accountId,
                        operation = "DELETE",
                        queuedAtMillis = now
                    )
                )
                triggerSyncIfOnline(userId)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- OFFLINE-FIRST TRANSFERS ---

    suspend fun createTransfer(
        userId: String,
        fromAccountId: String,
        toAccountId: String,
        amount: Double,
        manualExchangeRate: Double? = null,
        transferDateMillis: Long = System.currentTimeMillis(),
        note: String? = null,
        profileId: String = DEFAULT_PROFILE_ID
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(fromAccountId.isNotBlank() && toAccountId.isNotBlank()) { "Both accounts are required." }
            require(fromAccountId != toAccountId) { "Source and destination accounts must be different." }
            require(!amount.isNaN() && !amount.isInfinite() && amount > 0.0 && amount <= 1_000_000_000.0) {
                "Transfer amount must be positive."
            }
            val fromAcc = dao.getAccountById(fromAccountId) ?: error("Source account not found.")
            val toAcc = dao.getAccountById(toAccountId) ?: error("Destination account not found.")
            require(!fromAcc.deleted && !toAcc.deleted) { "Selected accounts must be active." }

            val rate = when {
                fromAcc.currency.equals(toAcc.currency, ignoreCase = true) -> 1.0
                manualExchangeRate != null && manualExchangeRate > 0.0 -> manualExchangeRate
                currencyManager != null -> currencyManager.getExchangeRate(fromAcc.currency, toAcc.currency).rate
                else -> 1.0
            }
            require(!rate.isNaN() && !rate.isInfinite() && rate > 0.0) { "Exchange rate must be positive." }

            val toDecimals = SupportedCurrency.fromCode(toAcc.currency).decimals
            val convertedAmount = CurrencyManager.roundCurrency(amount * rate, toDecimals).coerceAtLeast(0.01)

            val now = System.currentTimeMillis()
            val id = "tr_${UUID.randomUUID()}"
            val entity = TransferEntity(
                id = id,
                userId = userId,
                fromAccountId = fromAcc.id,
                toAccountId = toAcc.id,
                fromAccountName = fromAcc.name,
                toAccountName = toAcc.name,
                amount = amount,
                fromCurrency = fromAcc.currency,
                toCurrency = toAcc.currency,
                exchangeRate = rate,
                convertedAmount = convertedAmount,
                transferDateMillis = transferDateMillis.coerceAtLeast(1L),
                note = note?.trim()?.takeIf { it.isNotBlank() }?.take(300),
                deleted = false,
                syncStatus = SyncStatus.PENDING_CREATE.value,
                clientUpdatedAtMillis = now,
                profileId = fromAcc.profileId.ifBlank { profileId }
            )

            dao.upsertTransfer(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "transfers:$id",
                    userId = userId,
                    collectionName = "transfers",
                    documentId = id,
                    operation = "CREATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            evaluateAlertsSafe(userId)
            refreshWidgetsSafe()
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteTransfer(userId: String, transferId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getTransferById(transferId) ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    dao.upsertTransfer(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                    dao.deletePendingSyncOp("transfers:$transferId")
                } else {
                    dao.upsertTransfer(
                        existing.copy(
                            deleted = true,
                            syncStatus = SyncStatus.PENDING_DELETE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "transfers:$transferId",
                            userId = userId,
                            collectionName = "transfers",
                            documentId = transferId,
                            operation = "DELETE",
                            queuedAtMillis = now
                        )
                    )
                    triggerSyncIfOnline(userId)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // --- OFFLINE-FIRST TRANSACTIONS (WITH HISTORICAL FX SNAPSHOTS) ---

    suspend fun saveTransaction(
        userId: String,
        existingId: String?,
        type: TransactionType,
        amount: Double,
        currency: String,
        categoryId: String,
        categoryName: String,
        note: String?,
        paymentMethod: String,
        receiptUri: String?,
        transactionDateMillis: Long,
        recurringId: String? = null,
        accountId: String = DEFAULT_ACCOUNT_ID,
        explicitExchangeRate: Double? = null,
        profileId: String = DEFAULT_PROFILE_ID
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(!amount.isNaN() && !amount.isInfinite() && amount > 0.0 && amount <= 1_000_000_000.0) {
                "Amount must be between 0 and 1,000,000,000."
            }
            require(categoryId.isNotBlank() && categoryName.isNotBlank()) { "Category is required." }
            ensureDefaultAccountExists(userId)

            val resolvedAccountId = accountId.ifBlank { DEFAULT_ACCOUNT_ID }.take(128)
            val resolvedProfileId = dao.getAccountById(resolvedAccountId)?.profileId?.ifBlank { profileId }
                ?: profileId.ifBlank { DEFAULT_PROFILE_ID }
            val safeCurrency = SupportedCurrency.fromCode(currency).code
            val profileBase = SupportedCurrency.fromCode(dao.getProfile(userId)?.baseCurrency).code
            val now = System.currentTimeMillis()
            val id = existingId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val prior = existingId?.let { dao.getTransactionById(it) }

            val preservePriorRate = prior != null &&
                prior.currency.equals(safeCurrency, ignoreCase = true) &&
                prior.baseCurrency.equals(profileBase, ignoreCase = true) &&
                explicitExchangeRate == null

            val rateQuote = currencyManager?.getExchangeRate(safeCurrency, profileBase)
            val resolvedRate = when {
                safeCurrency.equals(profileBase, ignoreCase = true) -> 1.0
                explicitExchangeRate != null && explicitExchangeRate > 0.0 -> explicitExchangeRate
                preservePriorRate -> prior!!.exchangeRate
                rateQuote != null && rateQuote.rate > 0.0 -> rateQuote.rate
                else -> 1.0
            }
            val resolvedConverted = CurrencyManager.roundCurrency(
                amount * resolvedRate,
                SupportedCurrency.fromCode(profileBase).decimals
            )
            val resolvedRateTs = when {
                preservePriorRate && prior!!.exchangeRateTimestampMillis > 0L -> prior.exchangeRateTimestampMillis
                rateQuote != null && rateQuote.updatedAtMillis > 0L -> rateQuote.updatedAtMillis
                else -> now
            }

            val nextSyncStatus = when {
                prior == null -> SyncStatus.PENDING_CREATE
                prior.syncStatus == SyncStatus.PENDING_CREATE.value -> SyncStatus.PENDING_CREATE
                else -> SyncStatus.PENDING_UPDATE
            }

            val entity = TransactionEntity(
                id = id,
                userId = userId,
                type = type.value,
                amount = amount,
                currency = safeCurrency,
                categoryId = categoryId.take(128),
                categoryName = categoryName.trim().take(60),
                note = note?.trim()?.takeIf { it.isNotBlank() }?.take(500),
                paymentMethod = paymentMethod.trim().ifBlank { "Card" }.take(40),
                receiptUri = receiptUri?.takeIf { it.isNotBlank() }?.take(600),
                transactionDateMillis = transactionDateMillis.coerceAtLeast(1L),
                recurringId = recurringId,
                deleted = false,
                syncStatus = nextStatusValue(nextSyncStatus),
                clientUpdatedAtMillis = now,
                accountId = resolvedAccountId,
                exchangeRate = resolvedRate,
                convertedAmount = resolvedConverted,
                baseCurrency = profileBase,
                exchangeRateTimestampMillis = resolvedRateTs,
                transferId = prior?.transferId,
                profileId = prior?.profileId ?: resolvedProfileId
            )
            dao.upsertTransaction(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "transactions:$id",
                    userId = userId,
                    collectionName = "transactions",
                    documentId = id,
                    operation = if (nextSyncStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            evaluateAlertsSafe(userId)
            refreshWidgetsSafe()
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun nextStatusValue(status: SyncStatus): String = status.value

    suspend fun deleteTransaction(userId: String, transactionId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getTransactionById(transactionId)
                    ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    dao.upsertTransaction(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                    dao.deletePendingSyncOp("transactions:$transactionId")
                } else {
                    dao.upsertTransaction(
                        existing.copy(
                            deleted = true,
                            syncStatus = SyncStatus.PENDING_DELETE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "transactions:$transactionId",
                            userId = userId,
                            collectionName = "transactions",
                            documentId = transactionId,
                            operation = "DELETE",
                            queuedAtMillis = now
                        )
                    )
                    triggerSyncIfOnline(userId)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // --- BUDGETS, GOALS, CATEGORIES, RECURRING ---

    suspend fun saveBudget(
        userId: String,
        existingId: String?,
        name: String,
        categoryId: String,
        categoryName: String,
        amount: Double,
        currency: String,
        period: BudgetPeriod,
        alertThresholdPercent: Int,
        startDateMillis: Long,
        endDateMillis: Long,
        profileId: String = DEFAULT_PROFILE_ID
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(name.isNotBlank()) { "Budget name is required." }
            require(amount > 0.0 && amount <= 1_000_000_000.0) { "Budget amount must be positive." }
            require(endDateMillis >= startDateMillis) { "End date must be after start date." }
            val now = System.currentTimeMillis()
            val id = existingId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val prior = existingId?.let { dao.getBudgetById(it) }
            val nextStatus = if (prior == null || prior.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            val entity = BudgetEntity(
                id = id,
                userId = userId,
                name = name.trim().take(80),
                categoryId = categoryId,
                categoryName = categoryName.trim().take(60),
                amount = amount,
                currency = SupportedCurrency.fromCode(currency).code,
                period = period.value,
                alertThresholdPercent = alertThresholdPercent.coerceIn(1, 100),
                startDateMillis = startDateMillis,
                endDateMillis = endDateMillis,
                deleted = false,
                syncStatus = nextStatus.value,
                clientUpdatedAtMillis = now,
                profileId = prior?.profileId ?: profileId.ifBlank { DEFAULT_PROFILE_ID }
            )
            dao.upsertBudget(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "budgets:$id",
                    userId = userId,
                    collectionName = "budgets",
                    documentId = id,
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            evaluateAlertsSafe(userId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteBudget(userId: String, budgetId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getBudgetById(budgetId) ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    dao.upsertBudget(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                    dao.deletePendingSyncOp("budgets:$budgetId")
                } else {
                    dao.upsertBudget(
                        existing.copy(
                            deleted = true,
                            syncStatus = SyncStatus.PENDING_DELETE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "budgets:$budgetId",
                            userId = userId,
                            collectionName = "budgets",
                            documentId = budgetId,
                            operation = "DELETE",
                            queuedAtMillis = now
                        )
                    )
                    triggerSyncIfOnline(userId)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun saveGoal(
        userId: String,
        existingId: String?,
        name: String,
        targetAmount: Double,
        currentAmount: Double,
        currency: String,
        deadlineMillis: Long,
        profileId: String = DEFAULT_PROFILE_ID
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(name.isNotBlank()) { "Goal name is required." }
            require(!targetAmount.isNaN() && !targetAmount.isInfinite() && targetAmount > 0.0 && targetAmount <= 1_000_000_000.0) {
                "Target amount must be between 0 and 1,000,000,000."
            }
            require(!currentAmount.isNaN() && !currentAmount.isInfinite() && currentAmount >= 0.0 && currentAmount <= 1_000_000_000.0) {
                "Current amount must be between 0 and 1,000,000,000."
            }
            val now = System.currentTimeMillis()
            val id = existingId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val prior = existingId?.let { dao.getGoalById(it) }
            val nextStatus = if (prior == null || prior.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            val entity = SavingsGoalEntity(
                id = id,
                userId = userId,
                name = name.trim().take(80),
                targetAmount = targetAmount,
                currentAmount = currentAmount,
                currency = SupportedCurrency.fromCode(currency).code,
                deadlineMillis = deadlineMillis,
                deleted = false,
                syncStatus = nextStatus.value,
                clientUpdatedAtMillis = now,
                profileId = prior?.profileId ?: profileId.ifBlank { DEFAULT_PROFILE_ID }
            )
            dao.upsertGoal(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "goals:$id",
                    userId = userId,
                    collectionName = "goals",
                    documentId = id,
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            evaluateAlertsSafe(userId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun contributeToGoal(userId: String, goalId: String, deltaAmount: Double): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val goal = dao.getGoalById(goalId) ?: error("Goal not found.")
                val updated = (goal.currentAmount + deltaAmount).coerceAtLeast(0.0)
                saveGoal(
                    userId = userId,
                    existingId = goal.id,
                    name = goal.name,
                    targetAmount = goal.targetAmount,
                    currentAmount = updated,
                    currency = goal.currency,
                    deadlineMillis = goal.deadlineMillis,
                    profileId = goal.profileId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteGoal(userId: String, goalId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getGoalById(goalId) ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    dao.upsertGoal(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                    dao.deletePendingSyncOp("goals:$goalId")
                } else {
                    dao.upsertGoal(
                        existing.copy(
                            deleted = true,
                            syncStatus = SyncStatus.PENDING_DELETE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "goals:$goalId",
                            userId = userId,
                            collectionName = "goals",
                            documentId = goalId,
                            operation = "DELETE",
                            queuedAtMillis = now
                        )
                    )
                    triggerSyncIfOnline(userId)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun saveCustomCategory(
        userId: String,
        name: String,
        type: TransactionType,
        iconKey: String = "label",
        colorHex: String = "#10B981"
    ): Result<CategoryEntity> = withContext(Dispatchers.IO) {
        try {
            require(name.isNotBlank()) { "Category name is required." }
            val now = System.currentTimeMillis()
            val id = "cat_${UUID.randomUUID()}"
            val entity = CategoryEntity(
                id = id,
                userId = userId,
                name = name.trim().take(60),
                type = type.value,
                iconKey = iconKey,
                colorHex = colorHex,
                custom = true,
                deleted = false,
                syncStatus = SyncStatus.PENDING_CREATE.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertCategory(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "categories:$id",
                    userId = userId,
                    collectionName = "categories",
                    documentId = id,
                    operation = "CREATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            Result.success(entity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveRecurringTransaction(
        userId: String,
        type: TransactionType,
        amount: Double,
        currency: String,
        categoryId: String,
        categoryName: String,
        note: String?,
        paymentMethod: String,
        frequency: RecurrenceFrequency,
        startDateMillis: Long,
        accountId: String = DEFAULT_ACCOUNT_ID,
        existingId: String? = null,
        intervalDays: Int = 30,
        profileId: String = DEFAULT_PROFILE_ID
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(!amount.isNaN() && !amount.isInfinite() && amount > 0.0 && amount <= 1_000_000_000.0) {
                "Amount must be between 0 and 1,000,000,000."
            }
            require(categoryId.isNotBlank() && categoryName.isNotBlank()) { "Category is required." }
            val now = System.currentTimeMillis()
            val id = existingId?.takeIf { it.isNotBlank() } ?: "rec_${UUID.randomUUID()}"
            val prior = existingId?.let { dao.getRecurringById(it) }
            val safeInterval = intervalDays.coerceIn(1, 3650)
            val nextDue = if (prior != null && prior.frequency == frequency.value && prior.intervalDays == safeInterval) {
                startDateMillis.coerceAtLeast(1L)
            } else {
                computeNextDueMillis(startDateMillis.coerceAtLeast(1L), frequency, safeInterval)
            }
            val nextStatus = if (prior == null || prior.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            val entity = RecurringTransactionEntity(
                id = id,
                userId = userId,
                type = type.value,
                amount = amount,
                currency = SupportedCurrency.fromCode(currency).code,
                categoryId = categoryId.take(128),
                categoryName = categoryName.trim().take(60),
                note = note?.trim()?.takeIf { it.isNotBlank() }?.take(500),
                paymentMethod = paymentMethod.trim().ifBlank { "Card" }.take(40),
                frequency = frequency.value,
                nextDueDateMillis = nextDue.coerceAtLeast(1L),
                active = prior?.active ?: true,
                deleted = false,
                syncStatus = nextStatus.value,
                clientUpdatedAtMillis = now,
                accountId = accountId.ifBlank { DEFAULT_ACCOUNT_ID }.take(128),
                profileId = prior?.profileId ?: profileId.ifBlank { DEFAULT_PROFILE_ID },
                intervalDays = safeInterval
            )
            dao.upsertRecurring(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "recurringTransactions:$id",
                    userId = userId,
                    collectionName = "recurringTransactions",
                    documentId = id,
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun toggleRecurringActive(userId: String, recurringId: String, active: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getRecurringById(recurringId) ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                val nextStatus = if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    SyncStatus.PENDING_CREATE.value
                } else {
                    SyncStatus.PENDING_UPDATE.value
                }
                dao.upsertRecurring(
                    existing.copy(
                        active = active,
                        syncStatus = nextStatus,
                        clientUpdatedAtMillis = now
                    )
                )
                dao.upsertPendingSyncOp(
                    PendingSyncOpEntity(
                        opKey = "recurringTransactions:$recurringId",
                        userId = userId,
                        collectionName = "recurringTransactions",
                        documentId = recurringId,
                        operation = if (nextStatus == SyncStatus.PENDING_CREATE.value) "CREATE" else "UPDATE",
                        queuedAtMillis = now
                    )
                )
                triggerSyncIfOnline(userId)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteRecurringTransaction(userId: String, recurringId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getRecurringById(recurringId) ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    dao.upsertRecurring(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                    dao.deletePendingSyncOp("recurringTransactions:$recurringId")
                } else {
                    dao.upsertRecurring(
                        existing.copy(
                            deleted = true,
                            syncStatus = SyncStatus.PENDING_DELETE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "recurringTransactions:$recurringId",
                            userId = userId,
                            collectionName = "recurringTransactions",
                            documentId = recurringId,
                            operation = "DELETE",
                            queuedAtMillis = now
                        )
                    )
                    triggerSyncIfOnline(userId)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun processDueRecurringTransactions(userId: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val activeList = dao.getActiveRecurring(userId)
        for (rec in activeList) {
            var nextDue = rec.nextDueDateMillis
            var generatedAny = false
            var safetyCounter = 0
            while (nextDue <= now && safetyCounter < 12) {
                safetyCounter++
                generatedAny = true
                val deterministicTxId = "rec_tx_${rec.id}_$nextDue".take(128)
                if (dao.getTransactionById(deterministicTxId) == null) {
                    saveTransaction(
                        userId = userId,
                        existingId = deterministicTxId,
                        type = TransactionType.fromRaw(rec.type),
                        amount = rec.amount,
                        currency = rec.currency,
                        categoryId = rec.categoryId,
                        categoryName = rec.categoryName,
                        note = rec.note ?: "Recurring ${rec.categoryName}",
                        paymentMethod = rec.paymentMethod,
                        receiptUri = null,
                        transactionDateMillis = nextDue,
                        recurringId = rec.id,
                        accountId = rec.accountId,
                        profileId = rec.profileId
                    )
                }
                nextDue = computeNextDueMillis(
                    nextDue,
                    RecurrenceFrequency.fromRaw(rec.frequency),
                    rec.intervalDays
                )
            }
            if (generatedAny) {
                val nextStatus = if (rec.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    SyncStatus.PENDING_CREATE.value
                } else {
                    SyncStatus.PENDING_UPDATE.value
                }
                dao.upsertRecurring(
                    rec.copy(
                        nextDueDateMillis = nextDue,
                        syncStatus = nextStatus,
                        clientUpdatedAtMillis = now
                    )
                )
                dao.upsertPendingSyncOp(
                    PendingSyncOpEntity(
                        opKey = "recurringTransactions:${rec.id}",
                        userId = userId,
                        collectionName = "recurringTransactions",
                        documentId = rec.id,
                        operation = if (nextStatus == SyncStatus.PENDING_CREATE.value) "CREATE" else "UPDATE",
                        queuedAtMillis = now
                    )
                )
            }
        }
        upgrades.processDueSubscriptions(userId)
    }

    // --- EXCHANGE RATE OVERRIDES & NOTIFICATION SETTINGS ---

    suspend fun saveManualExchangeRate(
        userId: String,
        baseCurrency: String,
        targetCurrency: String,
        rate: Double
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(!rate.isNaN() && !rate.isInfinite() && rate > 0.0 && rate <= 1_000_000_000.0) {
                "Exchange rate must be greater than 0."
            }
            val base = SupportedCurrency.fromCode(baseCurrency).code
            val target = SupportedCurrency.fromCode(targetCurrency).code
            require(base != target) { "Currencies must be different." }

            currencyManager?.setManualPairRate(base, target, rate)
            val now = System.currentTimeMillis()
            val rateId = "${base}_$target"
            val existing = dao.getExchangeRateById(rateId)
            val nextStatus = if (existing == null || existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            dao.upsertExchangeRate(
                ExchangeRateEntity(
                    id = rateId,
                    userId = userId,
                    baseCurrency = base,
                    targetCurrency = target,
                    rate = rate,
                    manualOverride = true,
                    rateTimestampMillis = now,
                    syncStatus = nextStatus.value,
                    clientUpdatedAtMillis = now
                )
            )
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "exchangeRates:$rateId",
                    userId = userId,
                    collectionName = "exchangeRates",
                    documentId = rateId,
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun clearManualExchangeRate(userId: String, currencyCode: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                currencyManager?.clearManualRate(currencyCode)
                val profileBase = SupportedCurrency.fromCode(dao.getProfile(userId)?.baseCurrency).code
                val rateId = "${profileBase}_${SupportedCurrency.fromCode(currencyCode).code}"
                dao.deleteExchangeRateById(rateId)
                dao.deleteExchangeRateById("USD_${SupportedCurrency.fromCode(currencyCode).code}")
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun updateNotificationSettings(
        userId: String,
        transform: (NotificationSettingsEntity) -> NotificationSettingsEntity
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val current = dao.getNotificationSettings(userId) ?: NotificationSettingsEntity(userId = userId)
            val now = System.currentTimeMillis()
            val nextStatus = if (current.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            val updated = transform(current).copy(
                userId = userId,
                syncStatus = nextStatus.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertNotificationSettings(updated)
            appContext?.let { NotificationScheduler.syncSchedules(it, updated) }
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "notificationSettings:main",
                    userId = userId,
                    collectionName = "notificationSettings",
                    documentId = "main",
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun evaluateAlertsNow(userId: String): Int = withContext(Dispatchers.IO) {
        val cm = currencyManager ?: return@withContext 0
        val baseCurrency = SupportedCurrency.fromCode(dao.getProfile(userId)?.baseCurrency).code
        NotificationEvaluator(dao, cm).evaluateAndDispatch(
            context = appContext,
            userId = userId,
            baseCurrency = baseCurrency
        ).size
    }

    private suspend fun evaluateAlertsSafe(userId: String) {
        runCatching { evaluateAlertsNow(userId) }
    }

    suspend fun updateProfilePreferences(
        userId: String,
        baseCurrency: String? = null,
        language: String? = null,
        themeMode: ThemeMode? = null,
        budgetWarningPercent: Int? = null,
        aiConsentGranted: Boolean? = null,
        displayName: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val current = dao.getProfile(userId) ?: return@withContext Result.failure(
                IllegalStateException("Profile not initialized")
            )
            val now = System.currentTimeMillis()
            val updated = current.copy(
                displayName = displayName?.trim()?.takeIf { it.isNotBlank() }?.take(80) ?: current.displayName,
                baseCurrency = baseCurrency?.let { SupportedCurrency.fromCode(it).code } ?: current.baseCurrency,
                language = language ?: current.language,
                themeMode = themeMode?.value ?: current.themeMode,
                budgetWarningPercent = budgetWarningPercent?.coerceIn(1, 100) ?: current.budgetWarningPercent,
                aiConsentGranted = aiConsentGranted ?: current.aiConsentGranted,
                syncStatus = SyncStatus.PENDING_UPDATE.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertProfile(updated)
            if (baseCurrency != null) {
                preferencesStore.markBaseCurrencyExplicitlySet()
            }
            themeMode?.let { preferencesStore.setThemeMode(it) }
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "profile:main",
                    userId = userId,
                    collectionName = "profile",
                    documentId = "main",
                    operation = "UPDATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateProfileFromAuth(
        userId: String,
        displayName: String?,
        email: String?,
        photoUrl: String?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val current = dao.getProfile(userId) ?: return@withContext Result.success(Unit)
            val now = System.currentTimeMillis()
            val updated = current.copy(
                displayName = displayName?.trim()?.takeIf { it.isNotBlank() }?.take(80) ?: current.displayName,
                email = email?.trim()?.takeIf { it.isNotBlank() } ?: current.email,
                photoUrl = photoUrl?.trim()?.takeIf { it.isNotBlank() } ?: current.photoUrl,
                syncStatus = SyncStatus.PENDING_UPDATE.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertProfile(updated)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "profile:main",
                    userId = userId,
                    collectionName = "profile",
                    documentId = "main",
                    operation = "UPDATE",
                    queuedAtMillis = now
                )
            )
            triggerSyncIfOnline(userId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateNotificationSourceConfig(
        userId: String,
        packageName: String,
        enabled: Boolean? = null,
        defaultAccountId: String? = null,
        clearDefaultAccount: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val id = "$userId|$packageName"
        val existing = dao.getNotificationSourceById(id) ?: return@withContext
        dao.upsertNotificationSource(
            existing.copy(
                enabled = enabled ?: existing.enabled,
                defaultAccountId = if (clearDefaultAccount) null else (defaultAccountId ?: existing.defaultAccountId),
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun addCustomNotificationSource(
        userId: String,
        packageName: String,
        displayName: String,
        defaultAccountId: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cleanPkg = packageName.trim()
            val cleanName = displayName.trim()
            require(cleanPkg.contains('.') && !cleanPkg.contains(' ')) {
                "Enter a valid Android app package name (e.g. com.example.bank)."
            }
            require(cleanName.length >= 2) { "Enter a valid source name." }
            dao.upsertNotificationSource(
                NotificationSourceConfigEntity(
                    id = "$userId|$cleanPkg",
                    userId = userId,
                    packageName = cleanPkg,
                    displayName = cleanName.take(60),
                    categoryHint = "Custom",
                    enabled = true,
                    defaultAccountId = defaultAccountId,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun triggerSyncIfOnline(userId: String) {
        if (networkMonitor.isOnline.value) {
            syncPendingChanges(userId)
        }
    }

    suspend fun retryFailedSyncOps(userId: String): Result<Int> = withContext(Dispatchers.IO) {
        dao.resetAllPendingSyncOpsToReady(userId)
        syncPendingChanges(userId, includeFailed = true)
    }

    /**
     * Drains the pending sync queue sequentially to Cloud Firestore using existence checks
     * before `.set()` vs `.update()`, Auth token verification, error classification, and
     * exponential backoff for transient errors.
     */
    suspend fun syncPendingChanges(userId: String, includeFailed: Boolean = false): Result<Int> =
        withContext(Dispatchers.IO) {
            syncMutex.withLock {
                val attemptStartedAt = System.currentTimeMillis()
                if (!networkMonitor.isOnline.value) {
                    val offlineMsg = "Device is offline — pending changes remain queued safely."
                    preferencesStore.setLastSyncAttempt(attemptStartedAt, offlineMsg)
                    return@withLock Result.failure(IllegalStateException("Device is offline"))
                }
                val uid = try {
                    requireUserId(userId)
                } catch (e: Exception) {
                    preferencesStore.setLastSyncAttempt(attemptStartedAt, e.localizedMessage)
                    return@withLock Result.failure(e)
                }

                // Ensure Firebase Auth token is valid before pushing writes
                try {
                    auth.currentUser?.getIdToken(false)?.await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val analysis = SyncErrorClassifier.analyze(e)
                    preferencesStore.setLastSyncAttempt(attemptStartedAt, analysis.userFriendlyMessage)
                    _syncState.value = SyncState.Error(analysis.userFriendlyMessage)
                    return@withLock Result.failure(e)
                }

                val now = System.currentTimeMillis()
                val allQueueOps = dao.getPendingSyncOps(uid)
                val readyOps = allQueueOps.filter { op ->
                    includeFailed || (op.status != SyncOpStatus.FAILED.value && op.nextRetryAtMillis <= now)
                }

                if (allQueueOps.isEmpty()) {
                    preferencesStore.setLastSyncMillis(now)
                    _syncState.value = SyncState.Synced(now)
                    return@withLock Result.success(0)
                }

                if (readyOps.isEmpty()) {
                    val failedOp = allQueueOps.firstOrNull { it.status == SyncOpStatus.FAILED.value }
                    val msg = failedOp?.lastError ?: "${allQueueOps.size} operation(s) awaiting retry"
                    preferencesStore.setLastSyncAttempt(now, msg)
                    _syncState.value = SyncState.Error(msg)
                    return@withLock Result.failure(IllegalStateException(msg))
                }

                _syncState.value = SyncState.Syncing
                SyncErrorClassifier.logSafeSyncDiagnostic(
                    "SpendWiseSync",
                    "Starting sync batch size=${readyOps.size} uidPrefix=${uid.take(6)}"
                )

                var syncedCount = 0
                var failedCount = 0
                var lastFailure: Exception? = null
                var lastFailureContext: String? = null

                for (op in readyOps) {
                    val docPath = "users/$uid/${op.collectionName}/${op.documentId}"
                    try {
                        val docRef = db.collection("users").document(uid)
                            .collection(op.collectionName).document(op.documentId)

                        var stillHasNewerLocalEdit = false
                        when (op.collectionName) {
                            "profile" -> {
                                val entity = dao.getProfile(uid)
                                if (entity != null) {
                                    val dto = UserProfileDto(
                                        userId = uid,
                                        displayName = entity.displayName,
                                        email = entity.email,
                                        photoUrl = entity.photoUrl,
                                        baseCurrency = entity.baseCurrency,
                                        language = entity.language,
                                        themeMode = entity.themeMode,
                                        budgetWarningPercent = entity.budgetWarningPercent,
                                        aiConsentGranted = entity.aiConsentGranted
                                    )
                                    SyncErrorClassifier.pushIdempotent(
                                        docRef = docRef,
                                        createMap = dto.toCreateMap(),
                                        updateMap = dto.toUpdateMap()
                                    )
                                    val latest = dao.getProfile(uid)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertProfile(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "financeProfiles" -> {
                                val entity = dao.getFinanceProfileById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getFinanceProfileById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertFinanceProfile(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "accounts" -> {
                                val entity = dao.getAccountById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getAccountById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertAccount(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "transactions" -> {
                                val entity = dao.getTransactionById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getTransactionById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertTransaction(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "transfers" -> {
                                val entity = dao.getTransferById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getTransferById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertTransfer(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "budgets" -> {
                                val entity = dao.getBudgetById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getBudgetById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertBudget(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "goals" -> {
                                val entity = dao.getGoalById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getGoalById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertGoal(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "categories" -> {
                                val entity = dao.getCategoryById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getCategoryById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertCategory(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "recurringTransactions" -> {
                                val entity = dao.getRecurringById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getRecurringById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertRecurring(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "subscriptions" -> {
                                val entity = dao.getSubscriptionById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getSubscriptionById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertSubscription(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "debts" -> {
                                val entity = dao.getDebtById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getDebtById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertDebt(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "debtPayments" -> {
                                val entity = dao.getDebtPaymentById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getDebtPaymentById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertDebtPayment(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "netWorthItems" -> {
                                val entity = dao.getNetWorthItemById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getNetWorthItemById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertNetWorthItem(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "exchangeRates" -> {
                                val entity = dao.getExchangeRateById(op.documentId)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getExchangeRateById(op.documentId)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertExchangeRate(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }

                            "notificationSettings" -> {
                                val entity = dao.getNotificationSettings(uid)
                                if (entity != null) {
                                    SyncErrorClassifier.pushIdempotent(docRef, entity.toCreateMap(), entity.toUpdateMap())
                                    val latest = dao.getNotificationSettings(uid)
                                    if (latest != null && latest.clientUpdatedAtMillis == entity.clientUpdatedAtMillis) {
                                        dao.upsertNotificationSettings(latest.copy(syncStatus = SyncStatus.SYNCED.value))
                                    } else stillHasNewerLocalEdit = latest != null
                                }
                            }
                        }

                        if (!stillHasNewerLocalEdit) {
                            dao.deletePendingSyncOp(op.opKey)
                        }
                        syncedCount++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failedCount++
                        lastFailure = e
                        handleFirestoreError(e, OperationType.WRITE, docPath)
                        val updatedOp = SyncErrorClassifier.nextOpStateOnFailure(op, e)
                        lastFailureContext = updatedOp.lastError
                        dao.upsertPendingSyncOp(updatedOp)
                        Log.w(
                            "SpendWiseSync",
                            "Failed op=${op.opKey} code=${updatedOp.errorCode} status=${updatedOp.status} retries=${updatedOp.retryCount}"
                        )
                    }
                }

                val remaining = dao.getPendingSyncOps(uid)
                val endNow = System.currentTimeMillis()
                return@withLock if (remaining.isEmpty()) {
                    preferencesStore.setLastSyncMillis(endNow)
                    _syncState.value = SyncState.Synced(endNow)
                    Result.success(syncedCount)
                } else {
                    val errMsg = lastFailureContext
                        ?: lastFailure?.let { SyncErrorClassifier.analyze(it).userFriendlyMessage }
                        ?: remaining.firstOrNull { !it.lastError.isNullOrBlank() }?.lastError
                        ?: "${remaining.size} item(s) still queued"
                    preferencesStore.setLastSyncAttempt(endNow, errMsg)
                    if (failedCount > 0) {
                        currencyManager?.let { cm ->
                            NotificationEvaluator(dao, cm).recordSyncAlertIfEnabled(appContext, uid, failedCount)
                        }
                    }
                    _syncState.value = SyncState.Error(errMsg)
                    Result.failure(lastFailure ?: IllegalStateException(errMsg))
                }
            }
        }

    suspend fun deleteAllUserDataAndAccount(userId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = requireUserId(userId)
            val subcollections = listOf(
                "financeProfiles",
                "accounts",
                "transfers",
                "transactions",
                "budgets",
                "goals",
                "categories",
                "recurringTransactions",
                "subscriptions",
                "debts",
                "debtPayments",
                "netWorthItems",
                "exchangeRates",
                "notificationSettings",
                "settings",
                "profile"
            )
            for (col in subcollections) {
                val snap = db.collection("users").document(uid).collection(col).get().await()
                for (doc in snap.documents) {
                    doc.reference.delete().await()
                }
            }
            clearLocalUserData(uid)
            auth.currentUser?.delete()?.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "users/$userId")
            Result.failure(e)
        }
    }

    suspend fun clearLocalUserData(userId: String) = withContext(Dispatchers.IO) {
        dao.deleteFinanceProfilesForUser(userId)
        dao.deleteAccountsForUser(userId)
        dao.deleteTransfersForUser(userId)
        dao.deleteTransactionsForUser(userId)
        dao.deleteBudgetsForUser(userId)
        dao.deleteGoalsForUser(userId)
        dao.deleteCategoriesForUser(userId)
        dao.deleteRecurringForUser(userId)
        dao.deleteSubscriptionsForUser(userId)
        dao.deleteDebtsForUser(userId)
        dao.deleteDebtPaymentsForUser(userId)
        dao.deleteNetWorthItemsForUser(userId)
        dao.deleteExchangeRatesForUser(userId)
        dao.deleteNotificationSettingsForUser(userId)
        dao.deleteNotificationLogsForUser(userId)
        dao.deleteProfileForUser(userId)
        dao.deletePendingSyncOpsForUser(userId)
        dao.deleteDetectedTransactionsForUser(userId)
        dao.deleteNotificationFingerprintsForUser(userId)
        dao.deleteNotificationSourcesForUser(userId)
        dao.deleteBankParserTemplatesForUser(userId)
        dao.deleteSmsSenderMappingsForUser(userId)
    }

    private fun refreshWidgetsSafe() {
        appContext?.let { runCatching { SpendWiseBalanceWidgetProvider.refreshWidgets(it) } }
    }

    private fun computeNextDueMillis(
        fromMillis: Long,
        frequency: RecurrenceFrequency,
        intervalDays: Int = 30
    ): Long = LedgerCalculator.advanceDueDateMillis(fromMillis, frequency.value, intervalDays)
}

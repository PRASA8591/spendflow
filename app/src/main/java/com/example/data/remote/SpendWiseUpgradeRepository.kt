package com.example.data.remote

import android.content.Context
import com.example.data.local.DebtEntity
import com.example.data.local.DebtPaymentEntity
import com.example.data.local.FinanceProfileEntity
import com.example.data.local.NetWorthItemEntity
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.SpendWiseDao
import com.example.data.local.SubscriptionEntity
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.DebtDirection
import com.example.data.model.DebtDto
import com.example.data.model.DebtPaymentDto
import com.example.data.model.DebtStatus
import com.example.data.model.FinanceProfileDto
import com.example.data.model.LedgerCalculator
import com.example.data.model.NetWorthCategory
import com.example.data.model.NetWorthItemDto
import com.example.data.model.ProfileType
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.SubscriptionDto
import com.example.data.model.SubscriptionStatus
import com.example.data.model.SupportedCurrency
import com.example.data.model.SyncStatus
import com.example.data.model.TransactionType
import com.example.widget.SpendWiseBalanceWidgetProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext
import java.util.UUID

class CategoryInUseException(
    val transactionCount: Int,
    val budgetCount: Int,
    val recurringCount: Int,
    val subscriptionCount: Int
) : IllegalStateException(
    "Category is referenced by $transactionCount transaction(s), $budgetCount budget(s), $recurringCount recurring rule(s), and $subscriptionCount subscription(s)."
)

/**
 * Modular extension repository handling Multi-Profile workspaces, Subscriptions,
 * Debts & Repayments, Net Worth Assets/Liabilities, and Safe Category Edit/Delete.
 */
class SpendWiseUpgradeRepository(
    private val db: FirebaseFirestore,
    private val dao: SpendWiseDao,
    private val appContext: Context?,
    private val onTriggerSync: suspend (String) -> Unit,
    private val onSaveTransaction: suspend (
        userId: String,
        existingId: String?,
        type: TransactionType,
        amount: Double,
        currency: String,
        categoryId: String,
        categoryName: String,
        note: String?,
        paymentMethod: String,
        transactionDateMillis: Long,
        accountId: String,
        profileId: String
    ) -> Result<String>,
    private val onListenerError: (Throwable, OperationType, String, String) -> Unit
) {
    fun observeFinanceProfiles(userId: String): Flow<List<FinanceProfileEntity>> =
        dao.observeFinanceProfiles(userId)

    fun observeSubscriptions(userId: String): Flow<List<SubscriptionEntity>> =
        dao.observeSubscriptions(userId)

    fun observeDebts(userId: String): Flow<List<DebtEntity>> =
        dao.observeDebts(userId)

    fun observeDebtPayments(userId: String): Flow<List<DebtPaymentEntity>> =
        dao.observeDebtPayments(userId)

    fun observeNetWorthItems(userId: String): Flow<List<NetWorthItemEntity>> =
        dao.observeNetWorthItems(userId)

    suspend fun ensureDefaultFinanceProfile(userId: String, defaultCurrency: String) =
        withContext(Dispatchers.IO) {
            val existing = dao.getFinanceProfileById(DEFAULT_PROFILE_ID)
            if (existing == null || existing.userId != userId) {
                val now = System.currentTimeMillis()
                val personal = FinanceProfileEntity(
                    id = DEFAULT_PROFILE_ID,
                    userId = userId,
                    name = "Personal",
                    profileType = ProfileType.PERSONAL.value,
                    defaultCurrency = SupportedCurrency.fromCode(defaultCurrency).code,
                    colorHex = "#0D9488",
                    deleted = false,
                    syncStatus = SyncStatus.PENDING_CREATE.value,
                    clientUpdatedAtMillis = now
                )
                dao.upsertFinanceProfile(personal)
                dao.upsertPendingSyncOp(
                    PendingSyncOpEntity(
                        opKey = "financeProfiles:$DEFAULT_PROFILE_ID",
                        userId = userId,
                        collectionName = "financeProfiles",
                        documentId = DEFAULT_PROFILE_ID,
                        operation = "CREATE",
                        queuedAtMillis = now
                    )
                )
            }
        }

    // --- REMOTE LISTENERS ---

    suspend fun observeRemoteFinanceProfiles(userId: String) {
        val colRef = db.collection("users").document(userId).collection("financeProfiles")
        colRef.snapshots()
            .catch { error -> onListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    FinanceProfileDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllFinanceProfilesRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<FinanceProfileEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            FinanceProfileEntity(
                                id = dto.id,
                                userId = userId,
                                name = dto.name.ifBlank { "Personal" },
                                profileType = ProfileType.fromRaw(dto.profileType).value,
                                defaultCurrency = SupportedCurrency.fromCode(dto.defaultCurrency).code,
                                colorHex = dto.colorHex.ifBlank { "#0D9488" },
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis
                            )
                        )
                        dao.deletePendingSyncOp("financeProfiles:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertFinanceProfiles(toUpsert)
                }
            }
    }

    suspend fun observeRemoteSubscriptions(userId: String) {
        val colRef = db.collection("users").document(userId).collection("subscriptions")
        colRef.snapshots()
            .catch { error -> onListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    SubscriptionDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllSubscriptionsRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<SubscriptionEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            SubscriptionEntity(
                                id = dto.id,
                                userId = userId,
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID },
                                name = dto.name,
                                provider = dto.provider,
                                amount = dto.amount,
                                currency = SupportedCurrency.fromCode(dto.currency).code,
                                accountId = dto.accountId.ifBlank { DEFAULT_ACCOUNT_ID },
                                categoryId = dto.categoryId,
                                categoryName = dto.categoryName,
                                billingFrequency = RecurrenceFrequency.fromRaw(dto.billingFrequency).value,
                                intervalDays = dto.intervalDays.coerceIn(1, 3650),
                                nextRenewalMillis = dto.nextRenewalMillis,
                                reminderDaysBefore = dto.reminderDaysBefore.coerceIn(0, 60),
                                status = SubscriptionStatus.fromRaw(dto.status).value,
                                autoLogTransaction = dto.autoLogTransaction,
                                note = dto.note,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis
                            )
                        )
                        dao.deletePendingSyncOp("subscriptions:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertSubscriptions(toUpsert)
                }
            }
    }

    suspend fun observeRemoteDebts(userId: String) {
        val colRef = db.collection("users").document(userId).collection("debts")
        colRef.snapshots()
            .catch { error -> onListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    DebtDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllDebtsRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<DebtEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            DebtEntity(
                                id = dto.id,
                                userId = userId,
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID },
                                personName = dto.personName,
                                direction = DebtDirection.fromRaw(dto.direction).value,
                                principalAmount = dto.principalAmount,
                                paidAmount = dto.paidAmount,
                                currency = SupportedCurrency.fromCode(dto.currency).code,
                                accountId = dto.accountId,
                                createdDateMillis = dto.createdDateMillis,
                                dueDateMillis = dto.dueDateMillis,
                                status = DebtStatus.fromRaw(dto.status).value,
                                note = dto.note,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis
                            )
                        )
                        dao.deletePendingSyncOp("debts:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertDebts(toUpsert)
                }
            }
    }

    suspend fun observeRemoteDebtPayments(userId: String) {
        val colRef = db.collection("users").document(userId).collection("debtPayments")
        colRef.snapshots()
            .catch { error -> onListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    DebtPaymentDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllDebtPaymentsRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<DebtPaymentEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            DebtPaymentEntity(
                                id = dto.id,
                                userId = userId,
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID },
                                debtId = dto.debtId,
                                amount = dto.amount,
                                currency = SupportedCurrency.fromCode(dto.currency).code,
                                paymentDateMillis = dto.paymentDateMillis,
                                accountId = dto.accountId,
                                note = dto.note,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis
                            )
                        )
                        dao.deletePendingSyncOp("debtPayments:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertDebtPayments(toUpsert)
                }
            }
    }

    suspend fun observeRemoteNetWorthItems(userId: String) {
        val colRef = db.collection("users").document(userId).collection("netWorthItems")
        colRef.snapshots()
            .catch { error -> onListenerError(error, OperationType.LIST, colRef.path, userId) }
            .collect { snapshot ->
                val remoteList = snapshot.toObjects(
                    NetWorthItemDto::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                withContext(Dispatchers.IO) {
                    val localMap = dao.getAllNetWorthItemsRaw(userId).associateBy { it.id }
                    val toUpsert = mutableListOf<NetWorthItemEntity>()
                    for (dto in remoteList) {
                        if (dto.id.isBlank()) continue
                        val local = localMap[dto.id]
                        if (local != null && local.syncStatus != SyncStatus.SYNCED.value &&
                            local.clientUpdatedAtMillis >= dto.clientUpdatedAtMillis
                        ) continue
                        toUpsert.add(
                            NetWorthItemEntity(
                                id = dto.id,
                                userId = userId,
                                profileId = dto.profileId.ifBlank { DEFAULT_PROFILE_ID },
                                name = dto.name,
                                itemType = if (dto.itemType.equals("liability", ignoreCase = true)) "liability" else "asset",
                                category = dto.category,
                                amount = dto.amount,
                                currency = SupportedCurrency.fromCode(dto.currency).code,
                                note = dto.note,
                                deleted = dto.deleted,
                                syncStatus = SyncStatus.SYNCED.value,
                                clientUpdatedAtMillis = dto.clientUpdatedAtMillis
                            )
                        )
                        dao.deletePendingSyncOp("netWorthItems:${dto.id}")
                    }
                    if (toUpsert.isNotEmpty()) dao.upsertNetWorthItems(toUpsert)
                }
            }
    }

    // --- FINANCE PROFILES ---

    suspend fun saveFinanceProfile(
        userId: String,
        existingId: String?,
        name: String,
        profileType: ProfileType,
        defaultCurrency: String,
        colorHex: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(name.isNotBlank()) { "Profile name is required." }
            val now = System.currentTimeMillis()
            val id = existingId?.takeIf { it.isNotBlank() } ?: "prof_${UUID.randomUUID()}"
            val prior = existingId?.let { dao.getFinanceProfileById(it) }
            val nextStatus = if (prior == null || prior.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            val entity = FinanceProfileEntity(
                id = id,
                userId = userId,
                name = name.trim().take(60),
                profileType = profileType.value,
                defaultCurrency = SupportedCurrency.fromCode(defaultCurrency).code,
                colorHex = colorHex.ifBlank { "#0D9488" }.take(12),
                deleted = false,
                syncStatus = nextStatus.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertFinanceProfile(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "financeProfiles:$id",
                    userId = userId,
                    collectionName = "financeProfiles",
                    documentId = id,
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            onTriggerSync(userId)
            refreshWidgetSafe()
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteFinanceProfile(userId: String, profileId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                require(profileId != DEFAULT_PROFILE_ID) { "Default Personal profile cannot be deleted." }
                val existing = dao.getFinanceProfileById(profileId) ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    dao.upsertFinanceProfile(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                    dao.deletePendingSyncOp("financeProfiles:$profileId")
                } else {
                    dao.upsertFinanceProfile(
                        existing.copy(
                            deleted = true,
                            syncStatus = SyncStatus.PENDING_DELETE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "financeProfiles:$profileId",
                            userId = userId,
                            collectionName = "financeProfiles",
                            documentId = profileId,
                            operation = "DELETE",
                            queuedAtMillis = now
                        )
                    )
                    onTriggerSync(userId)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // --- SUBSCRIPTIONS ---

    suspend fun saveSubscription(
        userId: String,
        existingId: String?,
        profileId: String,
        name: String,
        provider: String?,
        amount: Double,
        currency: String,
        accountId: String,
        categoryId: String,
        categoryName: String,
        billingFrequency: RecurrenceFrequency,
        intervalDays: Int,
        nextRenewalMillis: Long,
        reminderDaysBefore: Int,
        status: SubscriptionStatus,
        autoLogTransaction: Boolean,
        note: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(name.isNotBlank()) { "Subscription name is required." }
            require(!amount.isNaN() && !amount.isInfinite() && amount > 0.0 && amount <= 1_000_000_000.0) {
                "Amount must be between 0 and 1,000,000,000."
            }
            val now = System.currentTimeMillis()
            val id = existingId?.takeIf { it.isNotBlank() } ?: "sub_${UUID.randomUUID()}"
            val prior = existingId?.let { dao.getSubscriptionById(it) }
            val nextStatus = if (prior == null || prior.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            val entity = SubscriptionEntity(
                id = id,
                userId = userId,
                profileId = profileId.ifBlank { DEFAULT_PROFILE_ID },
                name = name.trim().take(80),
                provider = provider?.trim()?.takeIf { it.isNotBlank() }?.take(80),
                amount = amount,
                currency = SupportedCurrency.fromCode(currency).code,
                accountId = accountId.ifBlank { DEFAULT_ACCOUNT_ID }.take(128),
                categoryId = categoryId.ifBlank { "bills" }.take(64),
                categoryName = categoryName.ifBlank { "Bills & Utilities" }.take(60),
                billingFrequency = billingFrequency.value,
                intervalDays = intervalDays.coerceIn(1, 3650),
                nextRenewalMillis = nextRenewalMillis.coerceAtLeast(1L),
                reminderDaysBefore = reminderDaysBefore.coerceIn(0, 60),
                status = status.value,
                autoLogTransaction = autoLogTransaction,
                note = note?.trim()?.takeIf { it.isNotBlank() }?.take(300),
                deleted = false,
                syncStatus = nextStatus.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertSubscription(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "subscriptions:$id",
                    userId = userId,
                    collectionName = "subscriptions",
                    documentId = id,
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            onTriggerSync(userId)
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setSubscriptionStatus(
        userId: String,
        subscriptionId: String,
        status: SubscriptionStatus
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val existing = dao.getSubscriptionById(subscriptionId) ?: error("Subscription not found.")
            val now = System.currentTimeMillis()
            val nextSync = if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE.value
            } else {
                SyncStatus.PENDING_UPDATE.value
            }
            dao.upsertSubscription(
                existing.copy(
                    status = status.value,
                    syncStatus = nextSync,
                    clientUpdatedAtMillis = now
                )
            )
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "subscriptions:$subscriptionId",
                    userId = userId,
                    collectionName = "subscriptions",
                    documentId = subscriptionId,
                    operation = if (nextSync == SyncStatus.PENDING_CREATE.value) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            onTriggerSync(userId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteSubscription(userId: String, subscriptionId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getSubscriptionById(subscriptionId) ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    dao.upsertSubscription(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                    dao.deletePendingSyncOp("subscriptions:$subscriptionId")
                } else {
                    dao.upsertSubscription(
                        existing.copy(
                            deleted = true,
                            syncStatus = SyncStatus.PENDING_DELETE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "subscriptions:$subscriptionId",
                            userId = userId,
                            collectionName = "subscriptions",
                            documentId = subscriptionId,
                            operation = "DELETE",
                            queuedAtMillis = now
                        )
                    )
                    onTriggerSync(userId)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun processDueSubscriptions(userId: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val subs = dao.getSubscriptionsSync(userId)
            .filter { SubscriptionStatus.fromRaw(it.status) == SubscriptionStatus.ACTIVE }
        for (sub in subs) {
            var nextRenewal = sub.nextRenewalMillis
            var advanced = false
            var safety = 0
            while (nextRenewal <= now && safety < 12) {
                safety++
                advanced = true
                if (sub.autoLogTransaction) {
                    val txId = "sub_tx_${sub.id}_$nextRenewal".take(128)
                    if (dao.getTransactionById(txId) == null) {
                        onSaveTransaction(
                            userId,
                            txId,
                            TransactionType.EXPENSE,
                            sub.amount,
                            sub.currency,
                            sub.categoryId,
                            sub.categoryName,
                            "Subscription: ${sub.name}",
                            "Card",
                            nextRenewal,
                            sub.accountId,
                            sub.profileId
                        )
                    }
                }
                nextRenewal = LedgerCalculator.advanceDueDateMillis(
                    nextRenewal,
                    sub.billingFrequency,
                    sub.intervalDays
                )
            }
            if (advanced) {
                val nextSync = if (sub.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    SyncStatus.PENDING_CREATE.value
                } else {
                    SyncStatus.PENDING_UPDATE.value
                }
                dao.upsertSubscription(
                    sub.copy(
                        nextRenewalMillis = nextRenewal,
                        syncStatus = nextSync,
                        clientUpdatedAtMillis = now
                    )
                )
                dao.upsertPendingSyncOp(
                    PendingSyncOpEntity(
                        opKey = "subscriptions:${sub.id}",
                        userId = userId,
                        collectionName = "subscriptions",
                        documentId = sub.id,
                        operation = if (nextSync == SyncStatus.PENDING_CREATE.value) "CREATE" else "UPDATE",
                        queuedAtMillis = now
                    )
                )
            }
        }
    }

    // --- DEBTS & PARTIAL REPAYMENTS ---

    suspend fun saveDebt(
        userId: String,
        existingId: String?,
        profileId: String,
        personName: String,
        direction: DebtDirection,
        principalAmount: Double,
        currency: String,
        accountId: String?,
        dueDateMillis: Long,
        note: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(personName.isNotBlank()) { "Person or counterparty name is required." }
            require(!principalAmount.isNaN() && !principalAmount.isInfinite() && principalAmount > 0.0 && principalAmount <= 1_000_000_000.0) {
                "Principal amount must be positive."
            }
            val now = System.currentTimeMillis()
            val id = existingId?.takeIf { it.isNotBlank() } ?: "debt_${UUID.randomUUID()}"
            val prior = existingId?.let { dao.getDebtById(it) }
            val paidAmount = prior?.paidAmount ?: 0.0
            val nextStatus = if (paidAmount + 0.001 >= principalAmount) {
                DebtStatus.SETTLED
            } else {
                DebtStatus.ACTIVE
            }
            val syncStatus = if (prior == null || prior.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            val entity = DebtEntity(
                id = id,
                userId = userId,
                profileId = profileId.ifBlank { DEFAULT_PROFILE_ID },
                personName = personName.trim().take(80),
                direction = direction.value,
                principalAmount = principalAmount,
                paidAmount = paidAmount,
                currency = SupportedCurrency.fromCode(currency).code,
                accountId = accountId?.takeIf { it.isNotBlank() },
                createdDateMillis = prior?.createdDateMillis ?: now,
                dueDateMillis = dueDateMillis.coerceAtLeast(0L),
                status = nextStatus.value,
                note = note?.trim()?.takeIf { it.isNotBlank() }?.take(300),
                deleted = false,
                syncStatus = syncStatus.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertDebt(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "debts:$id",
                    userId = userId,
                    collectionName = "debts",
                    documentId = id,
                    operation = if (syncStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            onTriggerSync(userId)
            refreshWidgetSafe()
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun recordDebtPayment(
        userId: String,
        debtId: String,
        amount: Double,
        accountId: String?,
        note: String?,
        paymentDateMillis: Long = System.currentTimeMillis()
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val debt = dao.getDebtById(debtId) ?: error("Debt record not found.")
            require(!amount.isNaN() && !amount.isInfinite() && amount > 0.0 && amount <= 1_000_000_000.0) {
                "Repayment amount must be positive."
            }
            val now = System.currentTimeMillis()
            val paymentId = "dpay_${UUID.randomUUID()}"
            val payment = DebtPaymentEntity(
                id = paymentId,
                userId = userId,
                profileId = debt.profileId,
                debtId = debtId,
                amount = amount,
                currency = debt.currency,
                paymentDateMillis = paymentDateMillis.coerceAtLeast(1L),
                accountId = accountId?.takeIf { it.isNotBlank() } ?: debt.accountId,
                note = note?.trim()?.takeIf { it.isNotBlank() }?.take(300),
                deleted = false,
                syncStatus = SyncStatus.PENDING_CREATE.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertDebtPayment(payment)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "debtPayments:$paymentId",
                    userId = userId,
                    collectionName = "debtPayments",
                    documentId = paymentId,
                    operation = "CREATE",
                    queuedAtMillis = now
                )
            )

            val newPaid = (debt.paidAmount + amount).coerceAtLeast(0.0)
            val newStatus = if (newPaid + 0.001 >= debt.principalAmount) {
                DebtStatus.SETTLED.value
            } else {
                DebtStatus.ACTIVE.value
            }
            val debtSync = if (debt.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE.value
            } else {
                SyncStatus.PENDING_UPDATE.value
            }
            dao.upsertDebt(
                debt.copy(
                    paidAmount = newPaid,
                    status = newStatus,
                    syncStatus = debtSync,
                    clientUpdatedAtMillis = now
                )
            )
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "debts:$debtId",
                    userId = userId,
                    collectionName = "debts",
                    documentId = debtId,
                    operation = if (debtSync == SyncStatus.PENDING_CREATE.value) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            onTriggerSync(userId)
            Result.success(paymentId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteDebt(userId: String, debtId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getDebtById(debtId) ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    dao.upsertDebt(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                    dao.deletePendingSyncOp("debts:$debtId")
                } else {
                    dao.upsertDebt(
                        existing.copy(
                            deleted = true,
                            syncStatus = SyncStatus.PENDING_DELETE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "debts:$debtId",
                            userId = userId,
                            collectionName = "debts",
                            documentId = debtId,
                            operation = "DELETE",
                            queuedAtMillis = now
                        )
                    )
                    onTriggerSync(userId)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // --- NET WORTH ASSETS & LIABILITIES ---

    suspend fun saveNetWorthItem(
        userId: String,
        existingId: String?,
        profileId: String,
        name: String,
        category: NetWorthCategory,
        amount: Double,
        currency: String,
        note: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(name.isNotBlank()) { "Item name is required." }
            require(!amount.isNaN() && !amount.isInfinite() && amount >= 0.0 && amount <= 1_000_000_000.0) {
                "Amount must be between 0 and 1,000,000,000."
            }
            val now = System.currentTimeMillis()
            val id = existingId?.takeIf { it.isNotBlank() } ?: "nw_${UUID.randomUUID()}"
            val prior = existingId?.let { dao.getNetWorthItemById(it) }
            val nextStatus = if (prior == null || prior.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            val entity = NetWorthItemEntity(
                id = id,
                userId = userId,
                profileId = profileId.ifBlank { DEFAULT_PROFILE_ID },
                name = name.trim().take(80),
                itemType = if (category.isAsset) "asset" else "liability",
                category = category.value,
                amount = amount,
                currency = SupportedCurrency.fromCode(currency).code,
                note = note?.trim()?.takeIf { it.isNotBlank() }?.take(300),
                deleted = false,
                syncStatus = nextStatus.value,
                clientUpdatedAtMillis = now
            )
            dao.upsertNetWorthItem(entity)
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "netWorthItems:$id",
                    userId = userId,
                    collectionName = "netWorthItems",
                    documentId = id,
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            onTriggerSync(userId)
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteNetWorthItem(userId: String, itemId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.getNetWorthItemById(itemId) ?: return@withContext Result.success(Unit)
                val now = System.currentTimeMillis()
                if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                    dao.upsertNetWorthItem(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                    dao.deletePendingSyncOp("netWorthItems:$itemId")
                } else {
                    dao.upsertNetWorthItem(
                        existing.copy(
                            deleted = true,
                            syncStatus = SyncStatus.PENDING_DELETE.value,
                            clientUpdatedAtMillis = now
                        )
                    )
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "netWorthItems:$itemId",
                            userId = userId,
                            collectionName = "netWorthItems",
                            documentId = itemId,
                            operation = "DELETE",
                            queuedAtMillis = now
                        )
                    )
                    onTriggerSync(userId)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // --- CATEGORY EDIT & SAFE DELETE ---

    suspend fun updateCustomCategory(
        userId: String,
        categoryId: String,
        newName: String,
        iconKey: String,
        colorHex: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(newName.isNotBlank()) { "Category name cannot be empty." }
            val existing = dao.getCategoryById(categoryId) ?: error("Custom category not found.")
            val now = System.currentTimeMillis()
            val cleanName = newName.trim().take(60)
            val nextStatus = if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                SyncStatus.PENDING_CREATE
            } else {
                SyncStatus.PENDING_UPDATE
            }
            dao.upsertCategory(
                existing.copy(
                    name = cleanName,
                    iconKey = iconKey.ifBlank { existing.iconKey }.take(40),
                    colorHex = colorHex.ifBlank { existing.colorHex }.take(12),
                    syncStatus = nextStatus.value,
                    clientUpdatedAtMillis = now
                )
            )
            dao.upsertPendingSyncOp(
                PendingSyncOpEntity(
                    opKey = "categories:$categoryId",
                    userId = userId,
                    collectionName = "categories",
                    documentId = categoryId,
                    operation = if (nextStatus == SyncStatus.PENDING_CREATE) "CREATE" else "UPDATE",
                    queuedAtMillis = now
                )
            )
            // Keep historical display labels consistent
            dao.updateTransactionCategoryName(userId, categoryId, cleanName, now)
            dao.updateBudgetCategoryName(userId, categoryId, cleanName, now)
            onTriggerSync(userId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteCustomCategorySafely(
        userId: String,
        categoryId: String,
        reassignToCategoryId: String? = null,
        reassignToCategoryName: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val existing = dao.getCategoryById(categoryId) ?: return@withContext Result.success(Unit)
            val txCount = dao.countTransactionsByCategory(userId, categoryId)
            val budgetCount = dao.countBudgetsByCategory(userId, categoryId)
            val recCount = dao.countRecurringByCategory(userId, categoryId)
            val subCount = dao.countSubscriptionsByCategory(userId, categoryId)

            if ((txCount > 0 || budgetCount > 0 || recCount > 0 || subCount > 0) && reassignToCategoryId == null) {
                return@withContext Result.failure(
                    CategoryInUseException(txCount, budgetCount, recCount, subCount)
                )
            }

            val now = System.currentTimeMillis()
            if (reassignToCategoryId != null && reassignToCategoryName != null) {
                require(reassignToCategoryId != categoryId) { "Replacement category must be different." }
                dao.reassignTransactionCategory(userId, categoryId, reassignToCategoryId, reassignToCategoryName, now)
                for (tx in dao.getTransactionsSync(userId).filter { it.categoryId == reassignToCategoryId && it.clientUpdatedAtMillis == now }) {
                    dao.upsertPendingSyncOp(
                        PendingSyncOpEntity(
                            opKey = "transactions:${tx.id}",
                            userId = userId,
                            collectionName = "transactions",
                            documentId = tx.id,
                            operation = if (tx.syncStatus == SyncStatus.PENDING_CREATE.value) "CREATE" else "UPDATE",
                            queuedAtMillis = now
                        )
                    )
                }
            }

            if (existing.syncStatus == SyncStatus.PENDING_CREATE.value) {
                dao.upsertCategory(existing.copy(deleted = true, syncStatus = SyncStatus.SYNCED.value))
                dao.deletePendingSyncOp("categories:$categoryId")
            } else {
                dao.upsertCategory(
                    existing.copy(
                        deleted = true,
                        syncStatus = SyncStatus.PENDING_DELETE.value,
                        clientUpdatedAtMillis = now
                    )
                )
                dao.upsertPendingSyncOp(
                    PendingSyncOpEntity(
                        opKey = "categories:$categoryId",
                        userId = userId,
                        collectionName = "categories",
                        documentId = categoryId,
                        operation = "DELETE",
                        queuedAtMillis = now
                    )
                )
                onTriggerSync(userId)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun refreshWidgetSafe() {
        appContext?.let { runCatching { SpendWiseBalanceWidgetProvider.refreshWidgets(it) } }
    }
}

package com.example.data.local

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.DEFAULT_PROFILE_ID
import com.google.firebase.firestore.FieldValue

@Immutable
@Entity(tableName = "user_profiles")
data class UserProfileEntity(
    @PrimaryKey val userId: String,
    val displayName: String,
    val email: String?,
    val photoUrl: String?,
    val baseCurrency: String,
    val language: String,
    val themeMode: String,
    val budgetWarningPercent: Int,
    val aiConsentGranted: Boolean,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long
)

@Immutable
@Entity(
    tableName = "financial_accounts",
    indices = [
        Index(
            name = "idx_financial_accounts_user_deleted_archived",
            value = ["userId", "deleted", "archived"]
        ),
        Index(
            name = "idx_accounts_user_profile_deleted",
            value = ["userId", "profileId", "deleted"]
        )
    ]
)
data class FinancialAccountEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val type: String,
    val initialBalance: Double,
    val currency: String,
    val iconKey: String,
    val colorHex: String,
    val institutionName: String? = null,
    val description: String? = null,
    val lowBalanceThreshold: Double? = null,
    val archived: Boolean = false,
    val deleted: Boolean = false,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long,
    val profileId: String = DEFAULT_PROFILE_ID
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("name", name.ifBlank { "Account" }.take(80))
        put("type", type.ifBlank { "bank" })
        put("initialBalance", initialBalance)
        put("currency", currency.ifBlank { DEFAULT_BASE_CURRENCY })
        put("iconKey", iconKey.ifBlank { "wallet" }.take(40))
        put("colorHex", colorHex.ifBlank { "#10B981" }.take(12))
        institutionName?.takeIf { it.isNotBlank() }?.let { put("institutionName", it.take(80)) }
        description?.takeIf { it.isNotBlank() }?.let { put("description", it.take(300)) }
        lowBalanceThreshold?.let { put("lowBalanceThreshold", it.coerceAtLeast(0.0)) }
        put("archived", archived)
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis.coerceAtLeast(1L))
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("name", name.ifBlank { "Account" }.take(80))
        put("type", type.ifBlank { "bank" })
        put("initialBalance", initialBalance)
        put("currency", currency.ifBlank { DEFAULT_BASE_CURRENCY })
        put("iconKey", iconKey.ifBlank { "wallet" }.take(40))
        put("colorHex", colorHex.ifBlank { "#10B981" }.take(12))
        if (!institutionName.isNullOrBlank()) {
            put("institutionName", institutionName.take(80))
        } else {
            put("institutionName", FieldValue.delete())
        }
        if (!description.isNullOrBlank()) {
            put("description", description.take(300))
        } else {
            put("description", FieldValue.delete())
        }
        if (lowBalanceThreshold != null) {
            put("lowBalanceThreshold", lowBalanceThreshold.coerceAtLeast(0.0))
        } else {
            put("lowBalanceThreshold", FieldValue.delete())
        }
        put("archived", archived)
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis.coerceAtLeast(1L))
        put("updatedAt", FieldValue.serverTimestamp())
    }
}

@Immutable
@Entity(
    tableName = "transactions",
    indices = [
        Index(
            name = "idx_transactions_user_deleted_date",
            value = ["userId", "deleted", "transactionDateMillis"]
        ),
        Index(
            name = "idx_transactions_user_account_deleted",
            value = ["userId", "accountId", "deleted"]
        ),
        Index(
            name = "idx_transactions_transfer",
            value = ["transferId"]
        ),
        Index(
            name = "idx_transactions_user_profile_deleted_date",
            value = ["userId", "profileId", "deleted", "transactionDateMillis"]
        ),
        Index(
            name = "idx_transactions_user_deleted_type_date",
            value = ["userId", "deleted", "type", "transactionDateMillis"]
        ),
        Index(
            name = "idx_transactions_user_profile_deleted_cat_date",
            value = ["userId", "profileId", "deleted", "categoryId", "transactionDateMillis"]
        )
    ]
)
data class TransactionEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val type: String,
    val amount: Double,
    val currency: String,
    val categoryId: String,
    val categoryName: String,
    val note: String?,
    val paymentMethod: String,
    val receiptUri: String?,
    val transactionDateMillis: Long,
    val recurringId: String?,
    val deleted: Boolean,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long,
    val accountId: String = DEFAULT_ACCOUNT_ID,
    val exchangeRate: Double = 1.0,
    val convertedAmount: Double = 0.0,
    val baseCurrency: String = DEFAULT_BASE_CURRENCY,
    val exchangeRateTimestampMillis: Long = 0L,
    val transferId: String? = null,
    val profileId: String = DEFAULT_PROFILE_ID
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("type", type)
        put("amount", amount)
        put("currency", currency.ifBlank { DEFAULT_BASE_CURRENCY })
        put("accountId", accountId.ifBlank { DEFAULT_ACCOUNT_ID }.take(128))
        put("exchangeRate", if (exchangeRate > 0.0) exchangeRate else 1.0)
        put("convertedAmount", convertedAmount.coerceAtLeast(0.0))
        put("baseCurrency", baseCurrency.ifBlank { currency.ifBlank { DEFAULT_BASE_CURRENCY } })
        put("exchangeRateTimestampMillis", exchangeRateTimestampMillis.coerceAtLeast(0L))
        transferId?.takeIf { it.isNotBlank() }?.let { put("transferId", it.take(128)) }
        put("categoryId", categoryId.ifBlank { "exp_other" })
        put("categoryName", categoryName.ifBlank { "Other" }.take(60))
        note?.takeIf { it.isNotBlank() }?.let { put("note", it.take(500)) }
        put("paymentMethod", paymentMethod.ifBlank { "Cash" }.take(40))
        receiptUri?.takeIf { it.isNotBlank() }?.let { put("receiptUri", it.take(600)) }
        put("transactionDateMillis", transactionDateMillis.coerceAtLeast(1L))
        recurringId?.takeIf { it.isNotBlank() }?.let { put("recurringId", it.take(128)) }
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis.coerceAtLeast(1L))
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("type", type)
        put("amount", amount)
        put("currency", currency.ifBlank { DEFAULT_BASE_CURRENCY })
        put("accountId", accountId.ifBlank { DEFAULT_ACCOUNT_ID }.take(128))
        put("exchangeRate", if (exchangeRate > 0.0) exchangeRate else 1.0)
        put("convertedAmount", convertedAmount.coerceAtLeast(0.0))
        put("baseCurrency", baseCurrency.ifBlank { currency.ifBlank { DEFAULT_BASE_CURRENCY } })
        put("exchangeRateTimestampMillis", exchangeRateTimestampMillis.coerceAtLeast(0L))
        if (!transferId.isNullOrBlank()) {
            put("transferId", transferId.take(128))
        } else {
            put("transferId", FieldValue.delete())
        }
        put("categoryId", categoryId.ifBlank { "exp_other" })
        put("categoryName", categoryName.ifBlank { "Other" }.take(60))
        if (!note.isNullOrBlank()) {
            put("note", note.take(500))
        } else {
            put("note", FieldValue.delete())
        }
        put("paymentMethod", paymentMethod.ifBlank { "Cash" }.take(40))
        if (!receiptUri.isNullOrBlank()) {
            put("receiptUri", receiptUri.take(600))
        } else {
            put("receiptUri", FieldValue.delete())
        }
        put("transactionDateMillis", transactionDateMillis.coerceAtLeast(1L))
        recurringId?.takeIf { it.isNotBlank() }?.let { put("recurringId", it.take(128)) }
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis.coerceAtLeast(1L))
        put("updatedAt", FieldValue.serverTimestamp())
    }
}

@Immutable
@Entity(
    tableName = "transfers",
    indices = [
        Index(
            name = "idx_transfers_user_deleted_date",
            value = ["userId", "deleted", "transferDateMillis"]
        )
    ]
)
data class TransferEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val fromAccountId: String,
    val toAccountId: String,
    val fromAccountName: String,
    val toAccountName: String,
    val amount: Double,
    val fromCurrency: String,
    val toCurrency: String,
    val exchangeRate: Double,
    val convertedAmount: Double,
    val transferDateMillis: Long,
    val note: String? = null,
    val deleted: Boolean = false,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long,
    val profileId: String = DEFAULT_PROFILE_ID
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("fromAccountId", fromAccountId.take(128))
        put("toAccountId", toAccountId.take(128))
        put("fromAccountName", fromAccountName.take(80))
        put("toAccountName", toAccountName.take(80))
        put("amount", amount)
        put("fromCurrency", fromCurrency)
        put("toCurrency", toCurrency)
        put("exchangeRate", exchangeRate)
        put("convertedAmount", convertedAmount)
        put("transferDateMillis", transferDateMillis)
        note?.takeIf { it.isNotBlank() }?.let { put("note", it.take(300)) }
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("fromAccountId", fromAccountId.take(128))
        put("toAccountId", toAccountId.take(128))
        put("fromAccountName", fromAccountName.take(80))
        put("toAccountName", toAccountName.take(80))
        put("amount", amount)
        put("fromCurrency", fromCurrency)
        put("toCurrency", toCurrency)
        put("exchangeRate", exchangeRate)
        put("convertedAmount", convertedAmount)
        put("transferDateMillis", transferDateMillis)
        if (!note.isNullOrBlank()) {
            put("note", note.take(300))
        } else {
            put("note", FieldValue.delete())
        }
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis)
        put("updatedAt", FieldValue.serverTimestamp())
    }
}

@Immutable
@Entity(
    tableName = "budgets",
    indices = [
        Index(name = "idx_budgets_user_deleted", value = ["userId", "deleted"])
    ]
)
data class BudgetEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val categoryId: String,
    val categoryName: String,
    val amount: Double,
    val currency: String,
    val period: String,
    val alertThresholdPercent: Int,
    val startDateMillis: Long,
    val endDateMillis: Long,
    val deleted: Boolean,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long,
    val profileId: String = DEFAULT_PROFILE_ID
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "profileId" to profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64),
        "name" to name.take(80),
        "categoryId" to categoryId,
        "categoryName" to categoryName.take(60),
        "amount" to amount,
        "currency" to currency,
        "period" to period,
        "alertThresholdPercent" to alertThresholdPercent.coerceIn(1, 100),
        "startDateMillis" to startDateMillis,
        "endDateMillis" to endDateMillis,
        "deleted" to deleted,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "profileId" to profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64),
        "name" to name.take(80),
        "categoryId" to categoryId,
        "categoryName" to categoryName.take(60),
        "amount" to amount,
        "currency" to currency,
        "period" to period,
        "alertThresholdPercent" to alertThresholdPercent.coerceIn(1, 100),
        "startDateMillis" to startDateMillis,
        "endDateMillis" to endDateMillis,
        "deleted" to deleted,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Immutable
@Entity(
    tableName = "goals",
    indices = [
        Index(name = "idx_goals_user_deleted", value = ["userId", "deleted"])
    ]
)
data class SavingsGoalEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val targetAmount: Double,
    val currentAmount: Double,
    val currency: String,
    val deadlineMillis: Long,
    val deleted: Boolean,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long,
    val profileId: String = DEFAULT_PROFILE_ID
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "profileId" to profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64),
        "name" to name.take(80),
        "targetAmount" to targetAmount,
        "currentAmount" to currentAmount,
        "currency" to currency,
        "deadlineMillis" to deadlineMillis,
        "deleted" to deleted,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "profileId" to profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64),
        "name" to name.take(80),
        "targetAmount" to targetAmount,
        "currentAmount" to currentAmount,
        "currency" to currency,
        "deadlineMillis" to deadlineMillis,
        "deleted" to deleted,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Immutable
@Entity(
    tableName = "categories",
    indices = [
        Index(name = "idx_categories_user_deleted", value = ["userId", "deleted"])
    ]
)
data class CategoryEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val type: String,
    val iconKey: String,
    val colorHex: String,
    val custom: Boolean,
    val deleted: Boolean,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "name" to name.take(60),
        "type" to type,
        "iconKey" to iconKey.take(40),
        "colorHex" to colorHex.take(12),
        "custom" to custom,
        "deleted" to deleted,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "name" to name.take(60),
        "type" to type,
        "iconKey" to iconKey.take(40),
        "colorHex" to colorHex.take(12),
        "custom" to custom,
        "deleted" to deleted,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Immutable
@Entity(
    tableName = "recurring_transactions",
    indices = [
        Index(name = "idx_recurring_user_deleted_active", value = ["userId", "deleted", "active"])
    ]
)
data class RecurringTransactionEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val type: String,
    val amount: Double,
    val currency: String,
    val categoryId: String,
    val categoryName: String,
    val note: String?,
    val paymentMethod: String,
    val frequency: String,
    val nextDueDateMillis: Long,
    val active: Boolean,
    val deleted: Boolean,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long,
    val accountId: String = DEFAULT_ACCOUNT_ID,
    val profileId: String = DEFAULT_PROFILE_ID,
    val intervalDays: Int = 30
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("type", type)
        put("amount", amount)
        put("currency", currency)
        put("accountId", accountId.ifBlank { DEFAULT_ACCOUNT_ID }.take(128))
        put("categoryId", categoryId)
        put("categoryName", categoryName.take(60))
        note?.takeIf { it.isNotBlank() }?.let { put("note", it.take(500)) }
        put("paymentMethod", paymentMethod.take(40))
        put("frequency", frequency)
        put("intervalDays", intervalDays.coerceIn(1, 3650))
        put("nextDueDateMillis", nextDueDateMillis)
        put("active", active)
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("type", type)
        put("amount", amount)
        put("currency", currency)
        put("accountId", accountId.ifBlank { DEFAULT_ACCOUNT_ID }.take(128))
        put("categoryId", categoryId)
        put("categoryName", categoryName.take(60))
        if (!note.isNullOrBlank()) {
            put("note", note.take(500))
        } else {
            put("note", FieldValue.delete())
        }
        put("paymentMethod", paymentMethod.take(40))
        put("frequency", frequency)
        put("intervalDays", intervalDays.coerceIn(1, 3650))
        put("nextDueDateMillis", nextDueDateMillis)
        put("active", active)
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis)
        put("updatedAt", FieldValue.serverTimestamp())
    }
}

@Immutable
@Entity(
    tableName = "exchange_rates",
    indices = [
        Index(name = "idx_exchange_rates_user", value = ["userId"])
    ]
)
data class ExchangeRateEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val baseCurrency: String,
    val targetCurrency: String,
    val rate: Double,
    val manualOverride: Boolean,
    val rateTimestampMillis: Long,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "baseCurrency" to baseCurrency,
        "targetCurrency" to targetCurrency,
        "rate" to rate,
        "manualOverride" to manualOverride,
        "rateTimestampMillis" to rateTimestampMillis,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "baseCurrency" to baseCurrency,
        "targetCurrency" to targetCurrency,
        "rate" to rate,
        "manualOverride" to manualOverride,
        "rateTimestampMillis" to rateTimestampMillis,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Immutable
@Entity(tableName = "notification_settings")
data class NotificationSettingsEntity(
    @PrimaryKey val userId: String,
    val budgetAlertsEnabled: Boolean = true,
    val budgetThresholdPercent: Int = 80,
    val lowBalanceAlertsEnabled: Boolean = true,
    val lowBalanceThreshold: Double = 100.0,
    val dailySummaryEnabled: Boolean = true,
    val dailySummaryHour: Int = 20,
    val weeklySummaryEnabled: Boolean = true,
    val paymentRemindersEnabled: Boolean = true,
    val goalMilestonesEnabled: Boolean = true,
    val syncAlertsEnabled: Boolean = true,
    val syncStatus: String = "SYNCED",
    val clientUpdatedAtMillis: Long = 0L,
    val smartDetectionEnabled: Boolean = false,
    val autoSaveExpenseEnabled: Boolean = true,
    val autoSaveIncomeEnabled: Boolean = true,
    val queueUncertainForReview: Boolean = true,
    val pendingReviewAlertsEnabled: Boolean = true
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "budgetAlertsEnabled" to budgetAlertsEnabled,
        "budgetThresholdPercent" to budgetThresholdPercent.coerceIn(1, 100),
        "lowBalanceAlertsEnabled" to lowBalanceAlertsEnabled,
        "lowBalanceThreshold" to lowBalanceThreshold.coerceAtLeast(0.0),
        "dailySummaryEnabled" to dailySummaryEnabled,
        "dailySummaryHour" to dailySummaryHour.coerceIn(0, 23),
        "weeklySummaryEnabled" to weeklySummaryEnabled,
        "paymentRemindersEnabled" to paymentRemindersEnabled,
        "goalMilestonesEnabled" to goalMilestonesEnabled,
        "syncAlertsEnabled" to syncAlertsEnabled,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "budgetAlertsEnabled" to budgetAlertsEnabled,
        "budgetThresholdPercent" to budgetThresholdPercent.coerceIn(1, 100),
        "lowBalanceAlertsEnabled" to lowBalanceAlertsEnabled,
        "lowBalanceThreshold" to lowBalanceThreshold.coerceAtLeast(0.0),
        "dailySummaryEnabled" to dailySummaryEnabled,
        "dailySummaryHour" to dailySummaryHour.coerceIn(0, 23),
        "weeklySummaryEnabled" to weeklySummaryEnabled,
        "paymentRemindersEnabled" to paymentRemindersEnabled,
        "goalMilestonesEnabled" to goalMilestonesEnabled,
        "syncAlertsEnabled" to syncAlertsEnabled,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis,
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Immutable
@Entity(
    tableName = "notification_logs",
    indices = [
        Index(name = "idx_notification_logs_user_sent", value = ["userId", "sentAtMillis"])
    ]
)
data class NotificationLogEntity(
    @PrimaryKey val dedupKey: String,
    val userId: String,
    val channelId: String,
    val title: String,
    val message: String,
    val sentAtMillis: Long
)

@Immutable
@Entity(
    tableName = "pending_sync_ops",
    indices = [
        Index(name = "idx_pending_sync_user_queued", value = ["userId", "queuedAtMillis"])
    ]
)
data class PendingSyncOpEntity(
    @PrimaryKey val opKey: String,
    val userId: String,
    val collectionName: String,
    val documentId: String,
    val operation: String,
    val retryCount: Int = 0,
    val lastError: String? = null,
    val queuedAtMillis: Long = System.currentTimeMillis(),
    val status: String = "PENDING", // "PENDING" or "FAILED"
    val errorCode: String? = null,
    val lastAttemptAtMillis: Long = 0L,
    val nextRetryAtMillis: Long = 0L
)

// --- LOCAL-ONLY SMART BANK READER TABLES (NEVER UPLOADED RAW TO FIRESTORE OR AI) ---

@Immutable
@Entity(
    tableName = "detected_transactions",
    indices = [
        Index(
            name = "idx_detected_tx_user_status_time",
            value = ["userId", "status", "detectedAtMillis"]
        ),
        Index(
            name = "idx_detected_tx_user_fingerprint",
            value = ["userId", "fingerprint"]
        ),
        Index(
            name = "idx_detected_tx_user_notif_key",
            value = ["userId", "notificationKey"]
        ),
        Index(
            name = "idx_detected_tx_user_ref_id",
            value = ["userId", "referenceId"]
        )
    ]
)
data class DetectedTransactionEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val sourcePackage: String,
    val sourceAppName: String,
    val type: String, // "expense" or "income"
    val amount: Double,
    val currency: String,
    val merchant: String,
    val accountHint: String?,
    val suggestedAccountId: String,
    val suggestedCategoryId: String,
    val suggestedCategoryName: String,
    val paymentMethod: String,
    val confidenceScore: Float,
    val confidenceLevel: String, // "HIGH", "MEDIUM", "LOW"
    val status: String, // "PENDING_REVIEW", "AUTO_SAVED", "APPROVED", "REJECTED", "DUPLICATE"
    val linkedTransactionId: String?,
    val fingerprint: String,
    val detectedAtMillis: Long,
    val notificationTimestampMillis: Long,
    val sanitizedSummary: String,
    val notificationKey: String? = null,
    val sourceConfigId: String? = null,
    val referenceId: String? = null
)

@Immutable
@Entity(
    tableName = "notification_fingerprints",
    indices = [
        Index(name = "idx_notif_fp_user_created", value = ["userId", "createdAtMillis"])
    ]
)
data class NotificationFingerprintEntity(
    @PrimaryKey val fingerprint: String,
    val userId: String,
    val sourcePackage: String,
    val amount: Double,
    val currency: String,
    val type: String,
    val merchantNormalized: String,
    val timestampBucket: Long,
    val linkedTransactionId: String?,
    val createdAtMillis: Long
)

@Immutable
@Entity(
    tableName = "notification_source_configs",
    indices = [
        Index(name = "idx_notif_sources_user_enabled", value = ["userId", "enabled"])
    ]
)
data class NotificationSourceConfigEntity(
    @PrimaryKey val id: String, // "<userId>|<packageName>"
    val userId: String,
    val packageName: String,
    val displayName: String,
    val categoryHint: String, // "Bank", "Wallet", "Payments", "SMS", "Custom"
    val enabled: Boolean = true,
    val defaultAccountId: String? = null,
    val updatedAtMillis: Long = 0L,
    val expectedCurrency: String = DEFAULT_BASE_CURRENCY,
    val matchingKeywords: String = "",
    val amountPattern: String = "",
    val typeIndicators: String = "",
    val parserTemplate: String = "",
    val createdAtMillis: Long = 0L,
    val lastDetectedAtMillis: Long = 0L,
    val detectedCount: Int = 0
)

package com.example.data.local

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.SupportedCurrency
import com.google.firebase.firestore.FieldValue

@Immutable
@Entity(
    tableName = "finance_profiles",
    indices = [
        Index(name = "idx_finance_profiles_user_deleted", value = ["userId", "deleted"])
    ]
)
data class FinanceProfileEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val profileType: String = "personal",
    val defaultCurrency: String = DEFAULT_BASE_CURRENCY,
    val colorHex: String = "#0D9488",
    val deleted: Boolean = false,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "name" to name.ifBlank { "Personal" }.take(60),
        "profileType" to profileType.ifBlank { "personal" },
        "defaultCurrency" to SupportedCurrency.fromCode(defaultCurrency).code,
        "colorHex" to colorHex.ifBlank { "#0D9488" }.take(12),
        "deleted" to deleted,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis.coerceAtLeast(1L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "name" to name.ifBlank { "Personal" }.take(60),
        "profileType" to profileType.ifBlank { "personal" },
        "defaultCurrency" to SupportedCurrency.fromCode(defaultCurrency).code,
        "colorHex" to colorHex.ifBlank { "#0D9488" }.take(12),
        "deleted" to deleted,
        "clientUpdatedAtMillis" to clientUpdatedAtMillis.coerceAtLeast(1L),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Immutable
@Entity(
    tableName = "subscriptions",
    indices = [
        Index(
            name = "idx_subscriptions_user_profile_deleted",
            value = ["userId", "profileId", "deleted"]
        ),
        Index(
            name = "idx_subscriptions_user_renewal",
            value = ["userId", "deleted", "nextRenewalMillis"]
        )
    ]
)
data class SubscriptionEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val profileId: String = DEFAULT_PROFILE_ID,
    val name: String,
    val provider: String? = null,
    val amount: Double,
    val currency: String,
    val accountId: String = DEFAULT_ACCOUNT_ID,
    val categoryId: String = "bills",
    val categoryName: String = "Bills & Utilities",
    val billingFrequency: String = "monthly",
    val intervalDays: Int = 30,
    val nextRenewalMillis: Long,
    val reminderDaysBefore: Int = 3,
    val status: String = "active",
    val autoLogTransaction: Boolean = false,
    val note: String? = null,
    val deleted: Boolean = false,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("name", name.take(80))
        provider?.takeIf { it.isNotBlank() }?.let { put("provider", it.take(80)) }
        put("amount", amount)
        put("currency", currency)
        put("accountId", accountId.ifBlank { DEFAULT_ACCOUNT_ID }.take(128))
        put("categoryId", categoryId.take(64))
        put("categoryName", categoryName.take(60))
        put("billingFrequency", billingFrequency)
        put("intervalDays", intervalDays.coerceIn(1, 3650))
        put("nextRenewalMillis", nextRenewalMillis)
        put("reminderDaysBefore", reminderDaysBefore.coerceIn(0, 60))
        put("status", status)
        put("autoLogTransaction", autoLogTransaction)
        note?.takeIf { it.isNotBlank() }?.let { put("note", it.take(300)) }
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("name", name.take(80))
        if (!provider.isNullOrBlank()) {
            put("provider", provider.take(80))
        } else {
            put("provider", FieldValue.delete())
        }
        put("amount", amount)
        put("currency", currency)
        put("accountId", accountId.ifBlank { DEFAULT_ACCOUNT_ID }.take(128))
        put("categoryId", categoryId.take(64))
        put("categoryName", categoryName.take(60))
        put("billingFrequency", billingFrequency)
        put("intervalDays", intervalDays.coerceIn(1, 3650))
        put("nextRenewalMillis", nextRenewalMillis)
        put("reminderDaysBefore", reminderDaysBefore.coerceIn(0, 60))
        put("status", status)
        put("autoLogTransaction", autoLogTransaction)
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
    tableName = "debts",
    indices = [
        Index(
            name = "idx_debts_user_profile_deleted",
            value = ["userId", "profileId", "deleted"]
        ),
        Index(
            name = "idx_debts_user_due",
            value = ["userId", "deleted", "dueDateMillis"]
        )
    ]
)
data class DebtEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val profileId: String = DEFAULT_PROFILE_ID,
    val personName: String,
    val direction: String, // "lent" or "borrowed"
    val principalAmount: Double,
    val paidAmount: Double = 0.0,
    val currency: String,
    val accountId: String? = null,
    val createdDateMillis: Long,
    val dueDateMillis: Long,
    val status: String = "active", // "active" or "settled"
    val note: String? = null,
    val deleted: Boolean = false,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long
) {
    val remainingAmount: Double
        get() = (principalAmount - paidAmount).coerceAtLeast(0.0)

    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("personName", personName.take(80))
        put("direction", direction)
        put("principalAmount", principalAmount)
        put("paidAmount", paidAmount.coerceAtLeast(0.0))
        put("currency", currency)
        accountId?.takeIf { it.isNotBlank() }?.let { put("accountId", it.take(128)) }
        put("createdDateMillis", createdDateMillis)
        put("dueDateMillis", dueDateMillis)
        put("status", status)
        note?.takeIf { it.isNotBlank() }?.let { put("note", it.take(300)) }
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("personName", personName.take(80))
        put("direction", direction)
        put("principalAmount", principalAmount)
        put("paidAmount", paidAmount.coerceAtLeast(0.0))
        put("currency", currency)
        if (!accountId.isNullOrBlank()) {
            put("accountId", accountId.take(128))
        } else {
            put("accountId", FieldValue.delete())
        }
        put("createdDateMillis", createdDateMillis)
        put("dueDateMillis", dueDateMillis)
        put("status", status)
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
    tableName = "debt_payments",
    indices = [
        Index(name = "idx_debt_payments_debt", value = ["debtId", "deleted"]),
        Index(name = "idx_debt_payments_user", value = ["userId", "deleted"])
    ]
)
data class DebtPaymentEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val profileId: String = DEFAULT_PROFILE_ID,
    val debtId: String,
    val amount: Double,
    val currency: String,
    val paymentDateMillis: Long,
    val accountId: String? = null,
    val note: String? = null,
    val deleted: Boolean = false,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("debtId", debtId.take(128))
        put("amount", amount)
        put("currency", currency)
        put("paymentDateMillis", paymentDateMillis)
        accountId?.takeIf { it.isNotBlank() }?.let { put("accountId", it.take(128)) }
        note?.takeIf { it.isNotBlank() }?.let { put("note", it.take(300)) }
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("debtId", debtId.take(128))
        put("amount", amount)
        put("currency", currency)
        put("paymentDateMillis", paymentDateMillis)
        if (!accountId.isNullOrBlank()) {
            put("accountId", accountId.take(128))
        } else {
            put("accountId", FieldValue.delete())
        }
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
    tableName = "net_worth_items",
    indices = [
        Index(
            name = "idx_net_worth_user_profile_deleted",
            value = ["userId", "profileId", "deleted"]
        )
    ]
)
data class NetWorthItemEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val profileId: String = DEFAULT_PROFILE_ID,
    val name: String,
    val itemType: String, // "asset" or "liability"
    val category: String,
    val amount: Double,
    val currency: String,
    val note: String? = null,
    val deleted: Boolean = false,
    val syncStatus: String,
    val clientUpdatedAtMillis: Long
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("name", name.take(80))
        put("itemType", itemType)
        put("category", category.take(40))
        put("amount", amount)
        put("currency", currency)
        note?.takeIf { it.isNotBlank() }?.let { put("note", it.take(300)) }
        put("deleted", deleted)
        put("clientUpdatedAtMillis", clientUpdatedAtMillis)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("profileId", profileId.ifBlank { DEFAULT_PROFILE_ID }.take(64))
        put("name", name.take(80))
        put("itemType", itemType)
        put("category", category.take(40))
        put("amount", amount)
        put("currency", currency)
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
    tableName = "bank_parser_templates",
    indices = [
        Index(name = "idx_bank_templates_user_enabled", value = ["userId", "enabled"])
    ]
)
data class BankParserTemplateEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val label: String,
    val senderOrKeyword: String,
    val amountRegex: String = "",
    val merchantRegex: String = "",
    val defaultType: String = "expense", // "expense", "income", or "auto"
    val defaultCurrency: String? = null,
    val defaultAccountId: String? = null,
    val defaultCategoryId: String? = null,
    val enabled: Boolean = true,
    val updatedAtMillis: Long = 0L
)

/**
 * Local-only mapping of an SMS sender ID (e.g. COMBANK, BOC, HNB) to a linked financial account.
 * Intentionally stores only the sender name, account link, enable toggle, and basic counters —
 * never raw SMS text or OTP content.
 */
@Immutable
@Entity(
    tableName = "sms_sender_mappings",
    indices = [
        Index(name = "idx_sms_sender_user_enabled", value = ["userId", "enabled"]),
        Index(name = "idx_sms_sender_user_name", value = ["userId", "senderName"], unique = true)
    ]
)
data class SmsSenderMappingEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val senderName: String, // normalized uppercase (e.g., "COMBANK", "BOC", "HNB")
    val linkedAccountId: String,
    val enabled: Boolean = true,
    val detectedCount: Int = 0,
    val lastDetectedAtMillis: Long = 0L,
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L
)


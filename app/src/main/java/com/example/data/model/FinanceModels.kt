package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

const val DEFAULT_ACCOUNT_ID = "acc_default_cash"
const val DEFAULT_PROFILE_ID = "default_personal"
const val DEFAULT_BASE_CURRENCY = "LKR"

enum class TransactionType(val value: String, val label: String) {
    INCOME("income", "Income"),
    EXPENSE("expense", "Expense");

    companion object {
        fun fromRaw(raw: String?): TransactionType =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: EXPENSE
    }
}

enum class BudgetPeriod(val value: String, val label: String) {
    WEEKLY("weekly", "Weekly"),
    MONTHLY("monthly", "Monthly"),
    CUSTOM("custom", "Custom");

    companion object {
        fun fromRaw(raw: String?): BudgetPeriod =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: MONTHLY
    }
}

enum class RecurrenceFrequency(val value: String, val label: String) {
    DAILY("daily", "Daily"),
    WEEKLY("weekly", "Weekly"),
    MONTHLY("monthly", "Monthly"),
    YEARLY("yearly", "Yearly"),
    CUSTOM("custom", "Custom Days");

    companion object {
        fun fromRaw(raw: String?): RecurrenceFrequency =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: MONTHLY
    }
}

enum class SubscriptionStatus(val value: String, val label: String) {
    ACTIVE("active", "Active"),
    PAUSED("paused", "Paused"),
    CANCELLED("cancelled", "Cancelled");

    companion object {
        fun fromRaw(raw: String?): SubscriptionStatus =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: ACTIVE
    }
}

enum class DebtDirection(val value: String, val label: String) {
    LENT("lent", "Money Lent"),
    BORROWED("borrowed", "Money Borrowed");

    companion object {
        fun fromRaw(raw: String?): DebtDirection =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: LENT
    }
}

enum class DebtStatus(val value: String, val label: String) {
    ACTIVE("active", "Open"),
    SETTLED("settled", "Settled");

    companion object {
        fun fromRaw(raw: String?): DebtStatus =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: ACTIVE
    }
}

enum class NetWorthCategory(
    val value: String,
    val label: String,
    val isAsset: Boolean
) {
    CASH_BANK("cash_bank", "Cash & Bank", true),
    INVESTMENT("investment", "Investments", true),
    PROPERTY("property", "Property & Vehicles", true),
    RECEIVABLE("receivable", "Receivables", true),
    OTHER_ASSET("other_asset", "Other Assets", true),
    LOAN("loan", "Loans & Mortgage", false),
    CREDIT_DEBT("credit_debt", "Credit Card Balances", false),
    OTHER_LIABILITY("other_liability", "Other Liabilities", false);

    companion object {
        fun fromRaw(raw: String?, fallbackAsset: Boolean = true): NetWorthCategory =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) }
                ?: if (fallbackAsset) OTHER_ASSET else OTHER_LIABILITY
    }
}

enum class ProfileType(val value: String, val label: String) {
    PERSONAL("personal", "Personal"),
    BUSINESS("business", "Business"),
    FAMILY("family", "Family"),
    SIDE_PROJECT("side_project", "Side Project");

    companion object {
        fun fromRaw(raw: String?): ProfileType =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: PERSONAL
    }
}

enum class SyncOpStatus(val value: String) {
    PENDING("PENDING"),
    FAILED("FAILED");

    companion object {
        fun fromRaw(raw: String?): SyncOpStatus =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: PENDING
    }
}

enum class SyncStatus(val value: String) {
    SYNCED("SYNCED"),
    PENDING_CREATE("PENDING_CREATE"),
    PENDING_UPDATE("PENDING_UPDATE"),
    PENDING_DELETE("PENDING_DELETE"),
    FAILED("FAILED");

    companion object {
        fun fromRaw(raw: String?): SyncStatus =
            entries.firstOrNull { it.value == raw } ?: PENDING_CREATE
    }
}

enum class ThemeMode(val value: String, val label: String) {
    SYSTEM("system", "System Default"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromRaw(raw: String?): ThemeMode =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: SYSTEM
    }
}

enum class AccountType(val value: String, val label: String, val defaultIconKey: String) {
    BANK("bank", "Bank Account", "bank"),
    SAVINGS("savings", "Savings Account", "savings"),
    CURRENT("current", "Current Account", "current"),
    CASH_WALLET("cash_wallet", "Cash Wallet", "cash"),
    DIGITAL_WALLET("digital_wallet", "Digital Wallet", "wallet"),
    PAYPAL("paypal", "PayPal", "paypal"),
    CREDIT_CARD("credit_card", "Credit Card", "card"),
    CUSTOM("custom", "Custom Account", "custom");

    companion object {
        fun fromRaw(raw: String?): AccountType =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: BANK
    }
}

enum class SupportedCurrency(
    val code: String,
    val displayName: String,
    val symbol: String,
    val fallbackRatePerUsd: Double,
    val decimals: Int = 2,
    val region: String = "Global"
) {
    USD("USD", "US Dollar", "$", 1.0, 2, "United States"),
    EUR("EUR", "Euro", "€", 0.92, 2, "Eurozone"),
    GBP("GBP", "British Pound", "£", 0.79, 2, "United Kingdom"),
    LKR("LKR", "Sri Lankan Rupee", "Rs.", 295.0, 2, "Sri Lanka"),
    INR("INR", "Indian Rupee", "₹", 84.5, 2, "India"),
    AUD("AUD", "Australian Dollar", "A$", 1.54, 2, "Australia"),
    CAD("CAD", "Canadian Dollar", "C$", 1.40, 2, "Canada"),
    JPY("JPY", "Japanese Yen", "¥", 150.0, 0, "Japan"),
    SGD("SGD", "Singapore Dollar", "S$", 1.34, 2, "Singapore"),
    AED("AED", "UAE Dirham", "AED", 3.67, 2, "United Arab Emirates"),
    CHF("CHF", "Swiss Franc", "CHF", 0.88, 2, "Switzerland"),
    NZD("NZD", "New Zealand Dollar", "NZ$", 1.69, 2, "New Zealand"),
    CNY("CNY", "Chinese Yuan", "¥", 7.24, 2, "China"),
    HKD("HKD", "Hong Kong Dollar", "HK$", 7.78, 2, "Hong Kong"),
    KRW("KRW", "South Korean Won", "₩", 1395.0, 0, "South Korea"),
    MYR("MYR", "Malaysian Ringgit", "RM", 4.46, 2, "Malaysia"),
    THB("THB", "Thai Baht", "฿", 34.4, 2, "Thailand"),
    PHP("PHP", "Philippine Peso", "₱", 58.6, 2, "Philippines"),
    IDR("IDR", "Indonesian Rupiah", "Rp", 15850.0, 0, "Indonesia"),
    ZAR("ZAR", "South African Rand", "R", 18.1, 2, "South Africa"),
    BRL("BRL", "Brazilian Real", "R$", 5.82, 2, "Brazil"),
    MXN("MXN", "Mexican Peso", "MX$", 20.3, 2, "Mexico"),
    SEK("SEK", "Swedish Krona", "kr", 10.9, 2, "Sweden"),
    NOK("NOK", "Norwegian Krone", "kr", 11.1, 2, "Norway"),
    DKK("DKK", "Danish Krone", "kr", 6.89, 2, "Denmark"),
    PLN("PLN", "Polish Zloty", "zł", 4.06, 2, "Poland"),
    TRY("TRY", "Turkish Lira", "₺", 34.6, 2, "Turkey"),
    SAR("SAR", "Saudi Riyal", "SAR", 3.75, 2, "Saudi Arabia"),
    QAR("QAR", "Qatari Riyal", "QAR", 3.64, 2, "Qatar"),
    BDT("BDT", "Bangladeshi Taka", "৳", 119.5, 2, "Bangladesh"),
    PKR("PKR", "Pakistani Rupee", "Rs", 278.0, 2, "Pakistan");

    companion object {
        fun fromCode(code: String?): SupportedCurrency =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: LKR

        fun isSupported(code: String?): Boolean =
            entries.any { it.code.equals(code?.trim(), ignoreCase = true) }
    }
}

enum class DateRangePreset(val label: String) {
    THIS_WEEK("7D"),
    THIS_MONTH("This Month"),
    LAST_MONTH("Last Month"),
    THIS_YEAR("1Y"),
    ALL_TIME("All")
}

enum class AnalyticsGranularity(val label: String) {
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly")
}

// --- FIRESTORE DTOs ---

@Keep
@IgnoreExtraProperties
data class UserProfileDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "PrasaTek SpendFlow User",
    val email: String? = null,
    val photoUrl: String? = null,
    val baseCurrency: String = DEFAULT_BASE_CURRENCY,
    val language: String = "en",
    val themeMode: String = "system",
    val budgetWarningPercent: Int = 80,
    val aiConsentGranted: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("displayName", displayName.ifBlank { "PrasaTek SpendFlow User" }.take(80))
        email?.takeIf { it.isNotBlank() }?.let { put("email", it.take(160)) }
        photoUrl?.takeIf { it.isNotBlank() }?.let { put("photoUrl", it.take(500)) }
        put("baseCurrency", SupportedCurrency.fromCode(baseCurrency).code)
        put("language", language.ifBlank { "en" }.take(12))
        put("themeMode", ThemeMode.fromRaw(themeMode).value)
        put("budgetWarningPercent", budgetWarningPercent.coerceIn(1, 100))
        put("aiConsentGranted", aiConsentGranted)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toUpdateMap(): Map<String, Any> = buildMap {
        put("displayName", displayName.ifBlank { "PrasaTek SpendFlow User" }.take(80))
        email?.takeIf { it.isNotBlank() }?.let { put("email", it.take(160)) }
        photoUrl?.takeIf { it.isNotBlank() }?.let { put("photoUrl", it.take(500)) }
        put("baseCurrency", SupportedCurrency.fromCode(baseCurrency).code)
        put("language", language.ifBlank { "en" }.take(12))
        put("themeMode", ThemeMode.fromRaw(themeMode).value)
        put("budgetWarningPercent", budgetWarningPercent.coerceIn(1, 100))
        put("aiConsentGranted", aiConsentGranted)
        put("updatedAt", FieldValue.serverTimestamp())
    }
}

@Keep
@IgnoreExtraProperties
data class FinancialAccountDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val name: String = "",
    val type: String = "bank",
    val initialBalance: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val iconKey: String = "bank",
    val colorHex: String = "#10B981",
    val institutionName: String? = null,
    val description: String? = null,
    val lowBalanceThreshold: Double? = null,
    val archived: Boolean = false,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TransactionDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val type: String = "expense",
    val amount: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val accountId: String = DEFAULT_ACCOUNT_ID,
    val exchangeRate: Double = 1.0,
    val convertedAmount: Double = 0.0,
    val baseCurrency: String = DEFAULT_BASE_CURRENCY,
    val exchangeRateTimestampMillis: Long = 0L,
    val transferId: String? = null,
    val categoryId: String = "other",
    val categoryName: String = "Other",
    val note: String? = null,
    val paymentMethod: String = "Card",
    val receiptUri: String? = null,
    val transactionDateMillis: Long = 0L,
    val recurringId: String? = null,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TransferDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val fromAccountId: String = "",
    val toAccountId: String = "",
    val fromAccountName: String = "",
    val toAccountName: String = "",
    val amount: Double = 0.0,
    val fromCurrency: String = DEFAULT_BASE_CURRENCY,
    val toCurrency: String = DEFAULT_BASE_CURRENCY,
    val exchangeRate: Double = 1.0,
    val convertedAmount: Double = 0.0,
    val transferDateMillis: Long = 0L,
    val note: String? = null,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class BudgetDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val name: String = "",
    val categoryId: String = "all",
    val categoryName: String = "All Expenses",
    val amount: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val period: String = "monthly",
    val alertThresholdPercent: Int = 80,
    val startDateMillis: Long = 0L,
    val endDateMillis: Long = 0L,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SavingsGoalDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val name: String = "",
    val targetAmount: Double = 0.0,
    val currentAmount: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val deadlineMillis: Long = 0L,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CategoryDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val type: String = "expense",
    val iconKey: String = "category",
    val colorHex: String = "#10B981",
    val custom: Boolean = true,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RecurringTransactionDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val type: String = "expense",
    val amount: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val accountId: String = DEFAULT_ACCOUNT_ID,
    val categoryId: String = "other",
    val categoryName: String = "Other",
    val note: String? = null,
    val paymentMethod: String = "Card",
    val frequency: String = "monthly",
    val intervalDays: Int = 30,
    val nextDueDateMillis: Long = 0L,
    val active: Boolean = true,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ExchangeRateDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val baseCurrency: String = DEFAULT_BASE_CURRENCY,
    val targetCurrency: String = DEFAULT_BASE_CURRENCY,
    val rate: Double = 1.0,
    val manualOverride: Boolean = false,
    val rateTimestampMillis: Long = 0L,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class NotificationSettingsDto(
    @DocumentId val id: String = "",
    val userId: String = "",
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
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FinanceProfileDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "Personal",
    val profileType: String = "personal",
    val defaultCurrency: String = DEFAULT_BASE_CURRENCY,
    val colorHex: String = "#0D9488",
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SubscriptionDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val name: String = "",
    val provider: String? = null,
    val amount: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val accountId: String = DEFAULT_ACCOUNT_ID,
    val categoryId: String = "bills",
    val categoryName: String = "Bills & Utilities",
    val billingFrequency: String = "monthly",
    val intervalDays: Int = 30,
    val nextRenewalMillis: Long = 0L,
    val reminderDaysBefore: Int = 3,
    val status: String = "active",
    val autoLogTransaction: Boolean = false,
    val note: String? = null,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DebtDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val personName: String = "",
    val direction: String = "lent",
    val principalAmount: Double = 0.0,
    val paidAmount: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val accountId: String? = null,
    val createdDateMillis: Long = 0L,
    val dueDateMillis: Long = 0L,
    val status: String = "active",
    val note: String? = null,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DebtPaymentDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val debtId: String = "",
    val amount: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val paymentDateMillis: Long = 0L,
    val accountId: String? = null,
    val note: String? = null,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class NetWorthItemDto(
    @DocumentId val id: String = "",
    val userId: String = "",
    val profileId: String = DEFAULT_PROFILE_ID,
    val name: String = "",
    val itemType: String = "asset",
    val category: String = "investment",
    val amount: Double = 0.0,
    val currency: String = DEFAULT_BASE_CURRENCY,
    val note: String? = null,
    val deleted: Boolean = false,
    val clientUpdatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

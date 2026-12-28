package com.example.ui.viewmodel

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiChatMessage
import com.example.data.ai.SpendWiseAiRepository
import com.example.data.currency.CurrencyManager
import com.example.data.currency.ExchangeRatesSnapshot
import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.BudgetEntity
import com.example.data.local.CategoryEntity
import com.example.data.local.DashboardVisibilityPrefs
import com.example.data.local.DebtEntity
import com.example.data.local.DebtPaymentEntity
import com.example.data.local.DetectedTransactionEntity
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
import com.example.data.local.SecurityPrefs
import com.example.data.local.SmsSenderMappingEntity
import com.example.data.local.SubscriptionEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import com.example.data.local.UserProfileEntity
import com.example.data.model.AccountLedgerSummary
import com.example.data.model.AccountType
import com.example.data.model.AnalyticsGranularity
import com.example.data.model.BudgetPeriod
import com.example.data.model.CategoryItem
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.DateFormatters
import com.example.data.model.DateRangePreset
import com.example.data.model.DebtDirection
import com.example.data.model.DebtOverviewSummary
import com.example.data.model.DefaultCategories
import com.example.data.model.LedgerCalculator
import com.example.data.model.NetWorthCategory
import com.example.data.model.NetWorthSummary
import com.example.data.model.ProfileType
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.SubscriptionStatus
import com.example.data.model.SupportedCurrency
import com.example.data.model.SyncOpStatus
import com.example.data.local.SanitizedReaderDiagnostics
import com.example.data.model.FinancialIntelligenceEngine
import com.example.data.model.RecurringCandidate
import com.example.data.model.SpendingPatternInsight
import com.example.data.model.ThemeMode
import com.example.data.model.TransactionType
import com.example.data.ocr.ParsedReceiptData
import com.example.data.ocr.ReceiptOcrEngine
import com.example.data.remote.AccountHasHistoryException
import com.example.data.remote.AdminAnnouncement
import com.example.data.remote.AdminAuditLog
import com.example.data.remote.AdminClaimInfo
import com.example.data.remote.AdminEmailDeliveryLog
import com.example.data.remote.AdminRepository
import com.example.data.remote.CategoryInUseException
import com.example.data.remote.CsvImportExportManager
import com.example.data.remote.DirectoryUser
import com.example.data.remote.ExportFilterCriteria
import com.example.data.remote.NetworkMonitor
import com.example.data.remote.ParsedCsvRow
import com.example.data.remote.ReportExporter
import com.example.data.remote.SpendWiseRepository
import com.example.data.remote.SyncState
import com.example.data.remote.SystemConfigData
import com.example.data.security.PinSecurityHelper
import com.example.notifications.reader.DetectedTransactionRepository
import com.example.notifications.reader.DetectionOutcome
import com.example.notifications.reader.NotificationRecognitionDiagnostic
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.UUID

@Immutable
data class CategoryBreakdownSlice(
    val categoryName: String,
    val totalInBaseCurrency: Double,
    val percentage: Float
)

@Immutable
data class PeriodChartPoint(
    val label: String,
    val income: Double,
    val expense: Double
)

@Immutable
data class BudgetProgressUi(
    val budget: BudgetEntity,
    val spentInBudgetCurrency: Double,
    val spentInBaseCurrency: Double,
    val limitInBaseCurrency: Double,
    val progressRatio: Float,
    val isWarningTriggered: Boolean,
    val isOverBudget: Boolean
)

@Immutable
data class DashboardMetrics(
    val baseCurrency: String = "LKR",
    val totalBalance: Double = 0.0,
    val totalIncome: Double = 0.0,
    val totalExpenses: Double = 0.0,
    val totalSavings: Double = 0.0,
    val totalGoalSavings: Double = 0.0,
    val totalTransferVolume: Double = 0.0,
    val monthlyBudgetLimit: Double = 0.0,
    val monthlyBudgetUsed: Double = 0.0,
    val budgetUsageRatio: Float = 0f,
    val expenseBreakdown: List<CategoryBreakdownSlice> = emptyList(),
    val trendPoints: List<PeriodChartPoint> = emptyList(),
    val recentTransactions: List<TransactionEntity> = emptyList(),
    val budgetProgressList: List<BudgetProgressUi> = emptyList(),
    val activeWarnings: List<BudgetProgressUi> = emptyList()
)

@Immutable
data class AiChatUiState(
    val messages: List<AiChatMessage> = emptyList(),
    val isGenerating: Boolean = false,
    val streamingText: String = "",
    val errorMessage: String? = null
)

@OptIn(FlowPreview::class)
class SpendWiseViewModel(
    private val repository: SpendWiseRepository,
    private val aiRepository: SpendWiseAiRepository,
    val currencyManager: CurrencyManager,
    private val preferencesStore: PreferencesStore,
    private val networkMonitor: NetworkMonitor,
    val currentUserId: String,
    private val appContext: Context? = null,
    private val adminRepository: AdminRepository? = null
) : ViewModel() {

    companion object {
        const val TRANSACTIONS_PAGE_SIZE = 50
    }

    private val detectedTxRepository = DetectedTransactionRepository(
        dao = repository.localDao(),
        spendWiseRepository = repository,
        currencyManager = currencyManager,
        appContext = appContext
    )

    private val _events = MutableSharedFlow<String>()
    val events: SharedFlow<String> = _events.asSharedFlow()

    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline
    val syncState: StateFlow<SyncState> = repository.syncState
    val exchangeRates: StateFlow<ExchangeRatesSnapshot> = currencyManager.ratesState

    val lastSyncMillis: StateFlow<Long> = preferencesStore.lastSyncMillis
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0L)

    val lastAttemptedSyncMillis: StateFlow<Long> = preferencesStore.lastAttemptedSyncMillis
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0L)

    val lastSyncError: StateFlow<String?> = preferencesStore.lastSyncError
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val profile: StateFlow<UserProfileEntity?> = repository.observeProfile(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val financeProfiles: StateFlow<List<FinanceProfileEntity>> = repository.observeFinanceProfiles(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val activeProfileId: StateFlow<String> = preferencesStore.activeProfileId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DEFAULT_PROFILE_ID)

    val dashboardVisibility: StateFlow<DashboardVisibilityPrefs> = preferencesStore.dashboardVisibility
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DashboardVisibilityPrefs())

    val securityPrefs: StateFlow<SecurityPrefs> = preferencesStore.securityPrefs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), SecurityPrefs())

    private val _isAppLocked = MutableStateFlow(false)
    val isAppLocked: StateFlow<Boolean> = _isAppLocked.asStateFlow()

    val bankParserTemplates: StateFlow<List<BankParserTemplateEntity>> = detectedTxRepository
        .observeBankParserTemplates(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val allAccounts: StateFlow<List<FinancialAccountEntity>> = repository.observeAccounts(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val allTransactions: StateFlow<List<TransactionEntity>> = repository.observeTransactions(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val allTransfers: StateFlow<List<TransferEntity>> = repository.observeTransfers(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val allBudgets: StateFlow<List<BudgetEntity>> = repository.observeBudgets(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val allGoals: StateFlow<List<SavingsGoalEntity>> = repository.observeGoals(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val allRecurring: StateFlow<List<RecurringTransactionEntity>> = repository.observeRecurring(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val allSubscriptions: StateFlow<List<SubscriptionEntity>> = repository.observeSubscriptions(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val allDebts: StateFlow<List<DebtEntity>> = repository.observeDebts(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val debtPayments: StateFlow<List<DebtPaymentEntity>> = repository.observeDebtPayments(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val allNetWorthItems: StateFlow<List<NetWorthItemEntity>> = repository.observeNetWorthItems(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // Profile-scoped reactive ledger flows
    val accounts: StateFlow<List<FinancialAccountEntity>> = combine(allAccounts, activeProfileId) { list, pId ->
        if (pId == "all") list else list.filter { it.profileId == pId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val transactions: StateFlow<List<TransactionEntity>> = combine(allTransactions, activeProfileId) { list, pId ->
        if (pId == "all") list else list.filter { it.profileId == pId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val transfers: StateFlow<List<TransferEntity>> = combine(allTransfers, activeProfileId) { list, pId ->
        if (pId == "all") list else list.filter { it.profileId == pId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val budgets: StateFlow<List<BudgetEntity>> = combine(allBudgets, activeProfileId) { list, pId ->
        if (pId == "all") list else list.filter { it.profileId == pId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val goals: StateFlow<List<SavingsGoalEntity>> = combine(allGoals, activeProfileId) { list, pId ->
        if (pId == "all") list else list.filter { it.profileId == pId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val customCategories: StateFlow<List<CategoryEntity>> = repository.observeCustomCategories(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val recurringTransactions: StateFlow<List<RecurringTransactionEntity>> = combine(allRecurring, activeProfileId) { list, pId ->
        if (pId == "all") list else list.filter { it.profileId == pId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val subscriptions: StateFlow<List<SubscriptionEntity>> = combine(allSubscriptions, activeProfileId) { list, pId ->
        if (pId == "all") list else list.filter { it.profileId == pId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val debts: StateFlow<List<DebtEntity>> = combine(allDebts, activeProfileId) { list, pId ->
        if (pId == "all") list else list.filter { it.profileId == pId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val netWorthItems: StateFlow<List<NetWorthItemEntity>> = combine(allNetWorthItems, activeProfileId) { list, pId ->
        if (pId == "all") list else list.filter { it.profileId == pId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val notificationSettings: StateFlow<NotificationSettingsEntity?> = repository.observeNotificationSettings(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val notificationLogs: StateFlow<List<NotificationLogEntity>> = repository.observeNotificationLogs(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val pendingSyncOps: StateFlow<List<PendingSyncOpEntity>> = repository.observePendingSyncOps(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val failedSyncOpsCount: StateFlow<Int> = combine(pendingSyncOps, MutableStateFlow(0)) { ops, _ ->
        ops.count { it.status == SyncOpStatus.FAILED.value }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    val detectedTransactions: StateFlow<List<DetectedTransactionEntity>> = repository.observeDetectedTransactions(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val pendingReviewCount: StateFlow<Int> = repository.observePendingReviewCount(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    val notificationSources: StateFlow<List<NotificationSourceConfigEntity>> = repository.observeNotificationSources(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val smsSenderMappings: StateFlow<List<SmsSenderMappingEntity>> = detectedTxRepository.observeSmsSenderMappings(currentUserId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // --- Admin & Platform State (Verified via Firebase Custom Claims & Protected users/{uid} Doc) ---
    private val _adminClaimInfo = MutableStateFlow(
        AdminClaimInfo(
            isVerifying = adminRepository != null,
            verified = adminRepository == null
        )
    )
    val adminClaimInfo: StateFlow<AdminClaimInfo> = _adminClaimInfo.asStateFlow()

    private val _ownDirectoryEntry = MutableStateFlow<DirectoryUser?>(null)
    val ownDirectoryEntry: StateFlow<DirectoryUser?> = _ownDirectoryEntry.asStateFlow()

    private val _systemConfig = MutableStateFlow(SystemConfigData())
    val systemConfig: StateFlow<SystemConfigData> = _systemConfig.asStateFlow()

    private val _announcements = MutableStateFlow<List<AdminAnnouncement>>(emptyList())
    val announcements: StateFlow<List<AdminAnnouncement>> = _announcements.asStateFlow()

    private val _adminUsers = MutableStateFlow<List<DirectoryUser>>(emptyList())
    val adminUsers: StateFlow<List<DirectoryUser>> = _adminUsers.asStateFlow()

    private val _adminAuditLogs = MutableStateFlow<List<AdminAuditLog>>(emptyList())
    val adminAuditLogs: StateFlow<List<AdminAuditLog>> = _adminAuditLogs.asStateFlow()

    private val _emailDeliveryLogs = MutableStateFlow<List<AdminEmailDeliveryLog>>(emptyList())
    val emailDeliveryLogs: StateFlow<List<AdminEmailDeliveryLog>> = _emailDeliveryLogs.asStateFlow()

    private var adminListenersStarted = false
    private var platformListenersStarted = false

    val readerDiagnostics: StateFlow<SanitizedReaderDiagnostics> = preferencesStore.notificationDiagnostics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), SanitizedReaderDiagnostics())

    private val _lastDiagnosticTestResult = MutableStateFlow<NotificationRecognitionDiagnostic?>(null)
    val lastDiagnosticTestResult: StateFlow<NotificationRecognitionDiagnostic?> = _lastDiagnosticTestResult.asStateFlow()

    val recurringCandidates: StateFlow<List<RecurringCandidate>> = combine(
        transactions,
        recurringTransactions
    ) { txs, existing ->
        FinancialIntelligenceEngine.detectRecurringCandidates(
            transactions = txs,
            existingRecurringNotes = existing.mapNotNull { it.note }.toSet()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val spendingInsights: StateFlow<List<SpendingPatternInsight>> = combine(
        transactions,
        profile,
        currencyManager.ratesState
    ) { txs, prof, _ ->
        val base = SupportedCurrency.fromCode(prof?.baseCurrency).code
        FinancialIntelligenceEngine.computeSpendingPatternInsights(
            transactions = txs,
            baseCurrency = base,
            convertToBase = { tx ->
                currencyManager.resolveHistoricalAmount(
                    originalAmount = tx.amount,
                    originalCurrency = tx.currency,
                    storedExchangeRate = tx.exchangeRate,
                    storedConvertedAmount = tx.convertedAmount,
                    storedBaseCurrency = tx.baseCurrency,
                    targetBaseCurrency = base
                )
            }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val allCategories: StateFlow<List<CategoryItem>> = customCategories
        .combine(MutableStateFlow(DefaultCategories.allDefaults)) { custom, defaults ->
            val mappedCustom = custom.map {
                CategoryItem(
                    id = it.id,
                    name = it.name,
                    type = TransactionType.fromRaw(it.type),
                    iconKey = it.iconKey,
                    colorHex = it.colorHex,
                    custom = true
                )
            }
            defaults + mappedCustom
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DefaultCategories.allDefaults)

    // Filter state
    private val _dateRangePreset = MutableStateFlow(DateRangePreset.THIS_MONTH)
    val dateRangePreset: StateFlow<DateRangePreset> = _dateRangePreset.asStateFlow()

    private val _customDateRange = MutableStateFlow<Pair<Long, Long>?>(null)
    val customDateRange: StateFlow<Pair<Long, Long>?> = _customDateRange.asStateFlow()

    private val _analyticsGranularity = MutableStateFlow(AnalyticsGranularity.MONTHLY)
    val analyticsGranularity: StateFlow<AnalyticsGranularity> = _analyticsGranularity.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val debouncedSearchQuery = _searchQuery
        .debounce(200L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "")

    private val _visibleTransactionLimit = MutableStateFlow(TRANSACTIONS_PAGE_SIZE)

    private val _typeFilter = MutableStateFlow<TransactionType?>(null)
    val typeFilter: StateFlow<TransactionType?> = _typeFilter.asStateFlow()

    private val _categoryFilterId = MutableStateFlow<String?>(null)
    val categoryFilterId: StateFlow<String?> = _categoryFilterId.asStateFlow()

    private val _accountFilterId = MutableStateFlow<String?>(null)
    val accountFilterId: StateFlow<String?> = _accountFilterId.asStateFlow()

    private val _currencyFilter = MutableStateFlow<String?>(null)
    val currencyFilter: StateFlow<String?> = _currencyFilter.asStateFlow()

    private val _aiState = MutableStateFlow(AiChatUiState())
    val aiState: StateFlow<AiChatUiState> = _aiState.asStateFlow()

    val netWorthSummary: StateFlow<NetWorthSummary> = combine(
        listOf(accounts, transactions, transfers, debts, netWorthItems, profile, exchangeRates)
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val accs = values[0] as List<FinancialAccountEntity>
        @Suppress("UNCHECKED_CAST")
        val txs = values[1] as List<TransactionEntity>
        @Suppress("UNCHECKED_CAST")
        val trs = values[2] as List<TransferEntity>
        @Suppress("UNCHECKED_CAST")
        val dbs = values[3] as List<DebtEntity>
        @Suppress("UNCHECKED_CAST")
        val nws = values[4] as List<NetWorthItemEntity>
        val prof = values[5] as UserProfileEntity?
        val base = SupportedCurrency.fromCode(prof?.baseCurrency).code
        LedgerCalculator.computeNetWorthSummary(
            accounts = accs,
            transactions = txs,
            transfers = trs,
            debts = dbs,
            netWorthItems = nws,
            baseCurrency = base,
            currencyManager = currencyManager
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), NetWorthSummary())

    val subscriptionMonthlySpend: StateFlow<Double> = combine(subscriptions, profile, exchangeRates) { subs, prof, _ ->
        LedgerCalculator.computeSubscriptionMonthlySpendInBase(
            subscriptions = subs,
            baseCurrency = SupportedCurrency.fromCode(prof?.baseCurrency).code,
            currencyManager = currencyManager
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0.0)

    val debtOverviewSummary: StateFlow<DebtOverviewSummary> = combine(debts, profile, exchangeRates) { dbs, prof, _ ->
        LedgerCalculator.computeDebtOverview(
            debts = dbs,
            baseCurrency = SupportedCurrency.fromCode(prof?.baseCurrency).code,
            currencyManager = currencyManager
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DebtOverviewSummary())

    init {
        viewModelScope.launch {
            val sec = preferencesStore.getSecuritySnapshot()
            if (sec.isAppLockEnabled) {
                _isAppLocked.value = true
            }
        }
        viewModelScope.launch {
            Firebase.auth.currentUser?.let { user ->
                if (user.uid == currentUserId) {
                    repository.ensureLocalProfile(user)
                    repository.processDueRecurringTransactions(currentUserId)
                    repository.upgrades.processDueSubscriptions(currentUserId)
                    repository.evaluateAlertsNow(currentUserId)
                }
            }
        }
        viewModelScope.launch {
            repository.startCloudSyncListeners(currentUserId)
        }
        viewModelScope.launch {
            networkMonitor.isOnline
                .collect { online ->
                    if (online) {
                        currencyManager.refreshRates()
                        repository.syncPendingChanges(currentUserId)
                    }
                }
        }
    }

    val accountSummaries: StateFlow<List<AccountLedgerSummary>> = combine(
        accounts,
        transactions,
        transfers,
        profile,
        exchangeRates
    ) { accs, txs, trs, userProfile, _ ->
        val baseCurrency = SupportedCurrency.fromCode(userProfile?.baseCurrency).code
        LedgerCalculator.computeAllAccountSummaries(
            accounts = accs,
            transactions = txs,
            transfers = trs,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val filteredTransactions: StateFlow<List<TransactionEntity>> = combine(
        listOf(
            transactions,
            debouncedSearchQuery,
            _typeFilter,
            _categoryFilterId,
            _dateRangePreset,
            _customDateRange,
            _accountFilterId,
            _currencyFilter
        )
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val list = values[0] as List<TransactionEntity>
        val query = (values[1] as String).trim()
        val type = values[2] as TransactionType?
        val catId = values[3] as String?
        val preset = values[4] as DateRangePreset
        @Suppress("UNCHECKED_CAST")
        val customRange = values[5] as Pair<Long, Long>?
        val accountIdFilter = values[6] as String?
        val curFilter = values[7] as String?

        val (startMillis, endMillis) = customRange ?: resolvePresetRange(preset)
        list.filter { tx ->
            tx.transactionDateMillis in startMillis..endMillis &&
                (type == null || TransactionType.fromRaw(tx.type) == type) &&
                (catId == null || tx.categoryId == catId) &&
                (accountIdFilter == null || tx.accountId == accountIdFilter) &&
                (curFilter == null || tx.currency.equals(curFilter, ignoreCase = true)) &&
                (query.isEmpty() ||
                    tx.categoryName.contains(query, ignoreCase = true) ||
                    (tx.note?.contains(query, ignoreCase = true) == true) ||
                    tx.paymentMethod.contains(query, ignoreCase = true) ||
                    tx.currency.contains(query, ignoreCase = true))
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val pagedTransactions: StateFlow<List<TransactionEntity>> = combine(
        filteredTransactions,
        _visibleTransactionLimit
    ) { filtered, limit ->
        if (filtered.size <= limit) filtered else filtered.subList(0, limit)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val availableCurrencies: StateFlow<List<String>> = combine(
        transactions,
        accounts,
        profile
    ) { txs, accs, userProfile ->
        val set = LinkedHashSet<String>()
        set.add(SupportedCurrency.fromCode(userProfile?.baseCurrency).code)
        accs.forEach { if (!it.deleted) set.add(it.currency) }
        txs.forEach { if (!it.deleted) set.add(it.currency) }
        set.toList()
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val dashboardMetrics: StateFlow<DashboardMetrics> = combine(
        listOf(
            transactions,
            transfers,
            accounts,
            budgets,
            goals,
            profile,
            _dateRangePreset,
            _customDateRange,
            _analyticsGranularity,
            _accountFilterId,
            _currencyFilter,
            exchangeRates
        )
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val rawTxs = values[0] as List<TransactionEntity>
        @Suppress("UNCHECKED_CAST")
        val allTransfers = (values[1] as List<TransferEntity>).filter { !it.deleted }
        @Suppress("UNCHECKED_CAST")
        val allAccounts = (values[2] as List<FinancialAccountEntity>).filter { !it.deleted }
        @Suppress("UNCHECKED_CAST")
        val allBudgets = values[3] as List<BudgetEntity>
        @Suppress("UNCHECKED_CAST")
        val allGoals = values[4] as List<SavingsGoalEntity>
        val userProfile = values[5] as UserProfileEntity?
        val preset = values[6] as DateRangePreset
        @Suppress("UNCHECKED_CAST")
        val customRange = values[7] as Pair<Long, Long>?
        val granularity = values[8] as AnalyticsGranularity
        val accountIdFilter = values[9] as String?
        val curFilter = values[10] as String?

        val baseCurrency = SupportedCurrency.fromCode(userProfile?.baseCurrency).code
        val (startMillis, endMillis) = customRange ?: resolvePresetRange(preset)

        val allTxs = rawTxs.filter { !it.deleted && it.transferId.isNullOrBlank() }

        // Pre-grouped O(N) account summaries
        val filteredAccountEntities = if (accountIdFilter != null) {
            allAccounts.filter { it.id == accountIdFilter }
        } else {
            allAccounts.filter { !it.archived }
        }
        val computedAccountSummaries = LedgerCalculator.computeAllAccountSummaries(
            accounts = filteredAccountEntities,
            transactions = rawTxs,
            transfers = allTransfers,
            baseCurrency = baseCurrency,
            currencyManager = currencyManager
        )

        // Single-pass accumulation for net balance, selected range stats, category breakdown,
        // recent transactions, and budget utilization (eliminates O(B*N) & O(K*N) loops)
        var netBalanceFromTxs = 0.0
        var rangeIncome = 0.0
        var rangeExpense = 0.0
        val categoryTotals = HashMap<String, Double>()
        val recentTop6 = ArrayList<TransactionEntity>(6)

        val budgetSpentInCurrency = DoubleArray(allBudgets.size)
        val budgetSpentInBase = DoubleArray(allBudgets.size)
        val budgetsByCategory = HashMap<String, MutableList<Int>>()
        val wildcardBudgetIndices = ArrayList<Int>()
        allBudgets.forEachIndexed { idx, budget ->
            if (budget.categoryId == "all") {
                wildcardBudgetIndices.add(idx)
            } else {
                budgetsByCategory.getOrPut(budget.categoryId) { ArrayList(2) }.add(idx)
            }
        }

        val trendBuckets = buildTrendBuckets(granularity)
        val trendMinStart = trendBuckets.firstOrNull()?.second ?: Long.MAX_VALUE
        val trendMaxEnd = trendBuckets.lastOrNull()?.third ?: Long.MIN_VALUE
        val trendIncome = DoubleArray(trendBuckets.size)
        val trendExpense = DoubleArray(trendBuckets.size)

        for (tx in allTxs) {
            val isIncome = TransactionType.fromRaw(tx.type) == TransactionType.INCOME
            val amountInBase = LedgerCalculator.resolveTransactionInBase(tx, baseCurrency, currencyManager)

            // 1. Budgets (all active ledger transactions regardless of UI account/currency chip)
            if (!isIncome && allBudgets.isNotEmpty()) {
                for (bIdx in wildcardBudgetIndices) {
                    val b = allBudgets[bIdx]
                    if (tx.transactionDateMillis in b.startDateMillis..b.endDateMillis) {
                        budgetSpentInBase[bIdx] += amountInBase
                        budgetSpentInCurrency[bIdx] += if (b.currency.equals(baseCurrency, true)) {
                            amountInBase
                        } else {
                            currencyManager.resolveHistoricalAmount(
                                originalAmount = tx.amount,
                                originalCurrency = tx.currency,
                                storedExchangeRate = tx.exchangeRate,
                                storedConvertedAmount = tx.convertedAmount,
                                storedBaseCurrency = tx.baseCurrency,
                                targetBaseCurrency = b.currency
                            )
                        }
                    }
                }
                budgetsByCategory[tx.categoryId]?.forEach { bIdx ->
                    val b = allBudgets[bIdx]
                    if (tx.transactionDateMillis in b.startDateMillis..b.endDateMillis) {
                        budgetSpentInBase[bIdx] += amountInBase
                        budgetSpentInCurrency[bIdx] += if (b.currency.equals(baseCurrency, true)) {
                            amountInBase
                        } else {
                            currencyManager.resolveHistoricalAmount(
                                originalAmount = tx.amount,
                                originalCurrency = tx.currency,
                                storedExchangeRate = tx.exchangeRate,
                                storedConvertedAmount = tx.convertedAmount,
                                storedBaseCurrency = tx.baseCurrency,
                                targetBaseCurrency = b.currency
                            )
                        }
                    }
                }
            }

            // 2. Account / currency scoped metrics
            val matchesScope = (accountIdFilter == null || tx.accountId == accountIdFilter) &&
                (curFilter == null || tx.currency.equals(curFilter, ignoreCase = true))
            if (!matchesScope) continue

            netBalanceFromTxs += if (isIncome) amountInBase else -amountInBase

            if (tx.transactionDateMillis in startMillis..endMillis) {
                if (isIncome) {
                    rangeIncome += amountInBase
                } else {
                    rangeExpense += amountInBase
                    categoryTotals[tx.categoryName] = (categoryTotals[tx.categoryName] ?: 0.0) + amountInBase
                }
                if (recentTop6.size < 6) {
                    recentTop6.add(tx)
                }
            }

            if (tx.transactionDateMillis in trendMinStart..trendMaxEnd) {
                for (i in trendBuckets.indices) {
                    val (_, bStart, bEnd) = trendBuckets[i]
                    if (tx.transactionDateMillis in bStart..bEnd) {
                        if (isIncome) trendIncome[i] += amountInBase else trendExpense[i] += amountInBase
                        break
                    }
                }
            }
        }

        val totalBalance = if (computedAccountSummaries.isNotEmpty() && curFilter == null) {
            computedAccountSummaries.sumOf { it.currentBalanceInBase }
        } else {
            netBalanceFromTxs
        }

        val rangeTransferVolume = allTransfers
            .filter { tr ->
                tr.transferDateMillis in startMillis..endMillis &&
                    (accountIdFilter == null || tr.fromAccountId == accountIdFilter || tr.toAccountId == accountIdFilter) &&
                    (curFilter == null || tr.fromCurrency.equals(curFilter, true) || tr.toCurrency.equals(curFilter, true))
            }
            .sumOf { tr -> currencyManager.convert(tr.amount, tr.fromCurrency, baseCurrency) }

        val breakdown = if (rangeExpense > 0.0) {
            categoryTotals.entries
                .sortedByDescending { it.value }
                .map { (name, total) ->
                    CategoryBreakdownSlice(
                        categoryName = name,
                        totalInBaseCurrency = total,
                        percentage = (total / rangeExpense).toFloat().coerceIn(0f, 1f)
                    )
                }
        } else {
            emptyList()
        }

        val goalSavings = allGoals.sumOf {
            currencyManager.convert(it.currentAmount, it.currency, baseCurrency)
        }
        val netSavings = rangeIncome - rangeExpense
        val nowMillis = System.currentTimeMillis()

        val budgetProgress = allBudgets.mapIndexed { idx, budget ->
            val spentInBudgetCurrency = budgetSpentInCurrency[idx]
            val matchingSpentInBase = budgetSpentInBase[idx]
            val limitInBase = currencyManager.convert(budget.amount, budget.currency, baseCurrency)
            val ratio = if (budget.amount > 0.0) (spentInBudgetCurrency / budget.amount).toFloat() else 0f
            val threshold = budget.alertThresholdPercent / 100f
            BudgetProgressUi(
                budget = budget,
                spentInBudgetCurrency = spentInBudgetCurrency,
                spentInBaseCurrency = matchingSpentInBase,
                limitInBaseCurrency = limitInBase,
                progressRatio = ratio,
                isWarningTriggered = ratio >= threshold,
                isOverBudget = ratio >= 1f
            )
        }

        val trendPoints = trendBuckets.mapIndexed { idx, (label, _, _) ->
            PeriodChartPoint(label = label, income = trendIncome[idx], expense = trendExpense[idx])
        }

        val activeBudgets = budgetProgress.filter { it.budget.endDateMillis >= nowMillis }
        val monthlyLimit = activeBudgets.sumOf { it.limitInBaseCurrency }
        val monthlyUsed = activeBudgets.sumOf { it.spentInBaseCurrency }
        val overallRatio = if (monthlyLimit > 0.0) (monthlyUsed / monthlyLimit).toFloat().coerceIn(0f, 1.5f) else 0f

        DashboardMetrics(
            baseCurrency = baseCurrency,
            totalBalance = totalBalance,
            totalIncome = rangeIncome,
            totalExpenses = rangeExpense,
            totalSavings = netSavings,
            totalGoalSavings = goalSavings,
            totalTransferVolume = rangeTransferVolume,
            monthlyBudgetLimit = monthlyLimit,
            monthlyBudgetUsed = monthlyUsed,
            budgetUsageRatio = overallRatio,
            expenseBreakdown = breakdown,
            trendPoints = trendPoints,
            recentTransactions = recentTop6,
            budgetProgressList = budgetProgress,
            activeWarnings = activeBudgets.filter { it.isWarningTriggered }
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DashboardMetrics())

    fun loadMoreTransactions() {
        _visibleTransactionLimit.value += TRANSACTIONS_PAGE_SIZE
    }

    fun resetTransactionPagination() {
        _visibleTransactionLimit.value = TRANSACTIONS_PAGE_SIZE
    }

    fun setDateRangePreset(preset: DateRangePreset) {
        _customDateRange.value = null
        _dateRangePreset.value = preset
        _visibleTransactionLimit.value = TRANSACTIONS_PAGE_SIZE
    }

    fun setCustomDateRange(startMillis: Long, endMillis: Long) {
        _customDateRange.value = startMillis to endMillis
        _visibleTransactionLimit.value = TRANSACTIONS_PAGE_SIZE
    }

    fun setAnalyticsGranularity(granularity: AnalyticsGranularity) {
        _analyticsGranularity.value = granularity
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        _visibleTransactionLimit.value = TRANSACTIONS_PAGE_SIZE
    }

    fun setTypeFilter(type: TransactionType?) {
        _typeFilter.value = type
        _visibleTransactionLimit.value = TRANSACTIONS_PAGE_SIZE
    }

    fun setCategoryFilter(categoryId: String?) {
        _categoryFilterId.value = categoryId
        _visibleTransactionLimit.value = TRANSACTIONS_PAGE_SIZE
    }

    fun setAccountFilter(accountId: String?) {
        _accountFilterId.value = accountId
        _visibleTransactionLimit.value = TRANSACTIONS_PAGE_SIZE
    }

    fun setCurrencyFilter(currency: String?) {
        _currencyFilter.value = currency
        _visibleTransactionLimit.value = TRANSACTIONS_PAGE_SIZE
    }

    private fun effectiveProfileId(): String =
        activeProfileId.value.takeIf { it.isNotBlank() && it != "all" } ?: DEFAULT_PROFILE_ID

    // --- Finance Profiles ---
    fun selectFinanceProfile(profileId: String) {
        viewModelScope.launch {
            preferencesStore.setActiveProfileId(profileId)
            _accountFilterId.value = null
            _visibleTransactionLimit.value = TRANSACTIONS_PAGE_SIZE
        }
    }

    fun saveFinanceProfile(
        existingId: String?,
        name: String,
        type: ProfileType,
        defaultCurrency: String
    ) {
        viewModelScope.launch {
            repository.upgrades.saveFinanceProfile(
                userId = currentUserId,
                existingId = existingId,
                name = name,
                profileType = type,
                defaultCurrency = defaultCurrency,
                colorHex = if (type == ProfileType.BUSINESS) "#0369A1" else "#0D9488"
            ).fold(
                onSuccess = { createdId ->
                    preferencesStore.setActiveProfileId(createdId)
                    _events.emit("Profile '$name' saved")
                },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to save profile") }
            )
        }
    }

    fun deleteFinanceProfile(profileId: String) {
        viewModelScope.launch {
            repository.upgrades.deleteFinanceProfile(currentUserId, profileId).fold(
                onSuccess = {
                    if (activeProfileId.value == profileId) {
                        preferencesStore.setActiveProfileId(DEFAULT_PROFILE_ID)
                    }
                    _events.emit("Profile deleted")
                },
                onFailure = { _events.emit(it.localizedMessage ?: "Cannot delete profile") }
            )
        }
    }

    fun updateDashboardVisibility(prefs: DashboardVisibilityPrefs) {
        viewModelScope.launch {
            preferencesStore.setDashboardVisibility(prefs)
        }
    }

    // --- Accounts ---
    fun saveAccount(
        existingId: String?,
        name: String,
        type: AccountType,
        initialBalance: Double,
        currency: String,
        iconKey: String,
        colorHex: String,
        institutionName: String?,
        description: String?,
        lowBalanceThreshold: Double?,
        onSaved: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            repository.saveAccount(
                userId = currentUserId,
                existingId = existingId,
                name = name,
                type = type,
                initialBalance = initialBalance,
                currency = currency,
                iconKey = iconKey,
                colorHex = colorHex,
                institutionName = institutionName,
                description = description,
                lowBalanceThreshold = lowBalanceThreshold,
                profileId = effectiveProfileId()
            ).fold(
                onSuccess = { id ->
                    _events.emit(if (existingId == null) "Account created" else "Account updated")
                    onSaved(id)
                },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to save account") }
            )
        }
    }

    fun setAccountArchived(accountId: String, archived: Boolean) {
        viewModelScope.launch {
            repository.setAccountArchived(currentUserId, accountId, archived).fold(
                onSuccess = { _events.emit(if (archived) "Account archived" else "Account restored") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to update account") }
            )
        }
    }

    fun deleteAccountSafely(
        accountId: String,
        reassignToAccountId: String? = null,
        forceDeleteLinked: Boolean = false,
        onHistoryConflict: (Int, Int) -> Unit = { _, _ -> },
        onDeleted: () -> Unit = {}
    ) {
        viewModelScope.launch {
            repository.deleteAccountSafely(
                userId = currentUserId,
                accountId = accountId,
                reassignToAccountId = reassignToAccountId,
                forceDeleteLinked = forceDeleteLinked
            ).fold(
                onSuccess = {
                    _events.emit("Account deleted")
                    onDeleted()
                },
                onFailure = { err ->
                    if (err is AccountHasHistoryException) {
                        onHistoryConflict(err.transactionCount, err.transferCount)
                    } else {
                        _events.emit(err.localizedMessage ?: "Unable to delete account")
                    }
                }
            )
        }
    }

    // --- Transfers ---
    fun createTransfer(
        fromAccountId: String,
        toAccountId: String,
        amount: Double,
        manualExchangeRate: Double?,
        transferDateMillis: Long,
        note: String?,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch {
            repository.createTransfer(
                userId = currentUserId,
                fromAccountId = fromAccountId,
                toAccountId = toAccountId,
                amount = amount,
                manualExchangeRate = manualExchangeRate,
                transferDateMillis = transferDateMillis,
                note = note,
                profileId = effectiveProfileId()
            ).fold(
                onSuccess = {
                    _events.emit("Transfer recorded")
                    onSuccess()
                },
                onFailure = { _events.emit(it.localizedMessage ?: "Transfer failed") }
            )
        }
    }

    fun deleteTransfer(transferId: String) {
        viewModelScope.launch {
            repository.deleteTransfer(currentUserId, transferId).fold(
                onSuccess = { _events.emit("Transfer removed") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to delete transfer") }
            )
        }
    }

    // --- Transactions ---
    fun saveTransaction(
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
        isRecurring: Boolean = false,
        recurrenceFrequency: RecurrenceFrequency = RecurrenceFrequency.MONTHLY,
        accountId: String = DEFAULT_ACCOUNT_ID,
        explicitExchangeRate: Double? = null,
        customIntervalDays: Int = 30
    ) {
        viewModelScope.launch {
            val resolvedAccountId = accountId.ifBlank {
                accounts.value.firstOrNull { !it.archived }?.id ?: DEFAULT_ACCOUNT_ID
            }
            val profId = effectiveProfileId()
            val result = repository.saveTransaction(
                userId = currentUserId,
                existingId = existingId,
                type = type,
                amount = amount,
                currency = currency,
                categoryId = categoryId,
                categoryName = categoryName,
                note = note,
                paymentMethod = paymentMethod,
                receiptUri = receiptUri,
                transactionDateMillis = transactionDateMillis,
                accountId = resolvedAccountId,
                explicitExchangeRate = explicitExchangeRate,
                profileId = profId
            )
            if (result.isSuccess && isRecurring && existingId == null) {
                repository.saveRecurringTransaction(
                    userId = currentUserId,
                    type = type,
                    amount = amount,
                    currency = currency,
                    categoryId = categoryId,
                    categoryName = categoryName,
                    note = note,
                    paymentMethod = paymentMethod,
                    frequency = recurrenceFrequency,
                    startDateMillis = transactionDateMillis,
                    accountId = resolvedAccountId,
                    intervalDays = customIntervalDays,
                    profileId = profId
                )
            }
            result.fold(
                onSuccess = {
                    _events.emit(if (existingId == null) "Transaction saved" else "Transaction updated")
                },
                onFailure = {
                    _events.emit(it.localizedMessage ?: "Failed to save transaction")
                }
            )
        }
    }

    fun deleteTransaction(id: String) {
        viewModelScope.launch {
            repository.deleteTransaction(currentUserId, id).fold(
                onSuccess = { _events.emit("Transaction removed") },
                onFailure = { _events.emit(it.localizedMessage ?: "Delete failed") }
            )
        }
    }

    fun saveBudget(
        existingId: String?,
        name: String,
        categoryId: String,
        categoryName: String,
        amount: Double,
        currency: String,
        period: BudgetPeriod,
        alertThresholdPercent: Int,
        startDateMillis: Long,
        endDateMillis: Long
    ) {
        viewModelScope.launch {
            repository.saveBudget(
                userId = currentUserId,
                existingId = existingId,
                name = name,
                categoryId = categoryId,
                categoryName = categoryName,
                amount = amount,
                currency = currency,
                period = period,
                alertThresholdPercent = alertThresholdPercent,
                startDateMillis = startDateMillis,
                endDateMillis = endDateMillis,
                profileId = effectiveProfileId()
            ).fold(
                onSuccess = { _events.emit("Budget saved") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to save budget") }
            )
        }
    }

    fun deleteBudget(budgetId: String) {
        viewModelScope.launch {
            repository.deleteBudget(currentUserId, budgetId).fold(
                onSuccess = { _events.emit("Budget removed") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to delete budget") }
            )
        }
    }

    fun saveGoal(
        existingId: String?,
        name: String,
        targetAmount: Double,
        currentAmount: Double,
        currency: String,
        deadlineMillis: Long
    ) {
        viewModelScope.launch {
            repository.saveGoal(
                userId = currentUserId,
                existingId = existingId,
                name = name,
                targetAmount = targetAmount,
                currentAmount = currentAmount,
                currency = currency,
                deadlineMillis = deadlineMillis,
                profileId = effectiveProfileId()
            ).fold(
                onSuccess = { _events.emit("Savings goal saved") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to save goal") }
            )
        }
    }

    fun contributeToGoal(goalId: String, amount: Double) {
        viewModelScope.launch {
            repository.contributeToGoal(currentUserId, goalId, amount).fold(
                onSuccess = { _events.emit("Goal updated") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to update goal") }
            )
        }
    }

    fun deleteGoal(goalId: String) {
        viewModelScope.launch {
            repository.deleteGoal(currentUserId, goalId).fold(
                onSuccess = { _events.emit("Goal removed") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to delete goal") }
            )
        }
    }

    fun addCustomCategory(name: String, type: TransactionType) {
        viewModelScope.launch {
            repository.saveCustomCategory(currentUserId, name, type).fold(
                onSuccess = { _events.emit("Category '${it.name}' added") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to add category") }
            )
        }
    }

    fun updateCustomCategory(categoryId: String, newName: String) {
        viewModelScope.launch {
            repository.upgrades.updateCustomCategory(
                userId = currentUserId,
                categoryId = categoryId,
                newName = newName,
                iconKey = "label",
                colorHex = "#10B981"
            ).fold(
                onSuccess = { _events.emit("Category updated") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to update category") }
            )
        }
    }

    fun deleteCustomCategorySafely(
        categoryId: String,
        reassignToCategoryId: String?,
        reassignToCategoryName: String?,
        onConflict: (Int, Int, Int, Int) -> Unit
    ) {
        viewModelScope.launch {
            repository.upgrades.deleteCustomCategorySafely(
                userId = currentUserId,
                categoryId = categoryId,
                reassignToCategoryId = reassignToCategoryId,
                reassignToCategoryName = reassignToCategoryName
            ).fold(
                onSuccess = { _events.emit("Category deleted") },
                onFailure = { err ->
                    if (err is CategoryInUseException) {
                        onConflict(err.transactionCount, err.budgetCount, err.recurringCount, err.subscriptionCount)
                    } else {
                        _events.emit(err.localizedMessage ?: "Cannot delete category")
                    }
                }
            )
        }
    }

    fun saveRecurringRule(
        existingId: String?,
        type: TransactionType,
        amount: Double,
        currency: String,
        categoryId: String,
        categoryName: String,
        note: String?,
        frequency: RecurrenceFrequency,
        intervalDays: Int,
        nextDueDateMillis: Long,
        accountId: String
    ) {
        viewModelScope.launch {
            repository.saveRecurringTransaction(
                userId = currentUserId,
                type = type,
                amount = amount,
                currency = currency,
                categoryId = categoryId,
                categoryName = categoryName,
                note = note,
                paymentMethod = "Bank Transfer",
                frequency = frequency,
                startDateMillis = nextDueDateMillis,
                accountId = accountId,
                existingId = existingId,
                intervalDays = intervalDays,
                profileId = effectiveProfileId()
            ).fold(
                onSuccess = { _events.emit("Recurring schedule saved") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to save schedule") }
            )
        }
    }

    fun toggleRecurring(recurringId: String, active: Boolean) {
        viewModelScope.launch {
            repository.toggleRecurringActive(currentUserId, recurringId, active)
        }
    }

    fun deleteRecurringRule(recurringId: String) {
        viewModelScope.launch {
            repository.deleteRecurringTransaction(currentUserId, recurringId).fold(
                onSuccess = { _events.emit("Recurring schedule deleted") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to delete schedule") }
            )
        }
    }

    // --- Subscriptions ---
    fun saveSubscription(
        existingId: String?,
        name: String,
        provider: String?,
        amount: Double,
        currency: String,
        accountId: String,
        categoryId: String,
        categoryName: String,
        frequency: RecurrenceFrequency,
        intervalDays: Int,
        nextRenewalMillis: Long,
        reminderDaysBefore: Int,
        status: SubscriptionStatus,
        autoLog: Boolean,
        note: String?
    ) {
        viewModelScope.launch {
            repository.upgrades.saveSubscription(
                userId = currentUserId,
                existingId = existingId,
                profileId = effectiveProfileId(),
                name = name,
                provider = provider,
                amount = amount,
                currency = currency,
                accountId = accountId,
                categoryId = categoryId,
                categoryName = categoryName,
                billingFrequency = frequency,
                intervalDays = intervalDays,
                nextRenewalMillis = nextRenewalMillis,
                reminderDaysBefore = reminderDaysBefore,
                status = status,
                autoLogTransaction = autoLog,
                note = note
            ).fold(
                onSuccess = { _events.emit("Subscription saved") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to save subscription") }
            )
        }
    }

    fun setSubscriptionStatus(subscriptionId: String, status: SubscriptionStatus) {
        viewModelScope.launch {
            repository.upgrades.setSubscriptionStatus(currentUserId, subscriptionId, status).fold(
                onSuccess = { _events.emit("Subscription ${status.label.lowercase()}") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to update subscription") }
            )
        }
    }

    fun deleteSubscription(subscriptionId: String) {
        viewModelScope.launch {
            repository.upgrades.deleteSubscription(currentUserId, subscriptionId).fold(
                onSuccess = { _events.emit("Subscription removed") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to remove subscription") }
            )
        }
    }

    // --- Debts & Partial Repayments ---
    fun saveDebt(
        existingId: String?,
        personName: String,
        direction: DebtDirection,
        principalAmount: Double,
        currency: String,
        accountId: String?,
        dueDateMillis: Long,
        note: String?
    ) {
        viewModelScope.launch {
            repository.upgrades.saveDebt(
                userId = currentUserId,
                existingId = existingId,
                profileId = effectiveProfileId(),
                personName = personName,
                direction = direction,
                principalAmount = principalAmount,
                currency = currency,
                accountId = accountId,
                dueDateMillis = dueDateMillis,
                note = note
            ).fold(
                onSuccess = { _events.emit("Debt record saved") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to save debt") }
            )
        }
    }

    fun recordDebtPayment(debtId: String, amount: Double, accountId: String?, note: String?) {
        viewModelScope.launch {
            repository.upgrades.recordDebtPayment(
                userId = currentUserId,
                debtId = debtId,
                amount = amount,
                accountId = accountId,
                note = note
            ).fold(
                onSuccess = { _events.emit("Repayment recorded") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to record repayment") }
            )
        }
    }

    fun deleteDebt(debtId: String) {
        viewModelScope.launch {
            repository.upgrades.deleteDebt(currentUserId, debtId).fold(
                onSuccess = { _events.emit("Debt record deleted") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to delete debt") }
            )
        }
    }

    // --- Net Worth Items ---
    fun saveNetWorthItem(
        existingId: String?,
        name: String,
        category: NetWorthCategory,
        amount: Double,
        currency: String,
        note: String?
    ) {
        viewModelScope.launch {
            repository.upgrades.saveNetWorthItem(
                userId = currentUserId,
                existingId = existingId,
                profileId = effectiveProfileId(),
                name = name,
                category = category,
                amount = amount,
                currency = currency,
                note = note
            ).fold(
                onSuccess = { _events.emit("Net worth item saved") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to save item") }
            )
        }
    }

    fun deleteNetWorthItem(itemId: String) {
        viewModelScope.launch {
            repository.upgrades.deleteNetWorthItem(currentUserId, itemId).fold(
                onSuccess = { _events.emit("Item deleted") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to delete item") }
            )
        }
    }

    // --- Security Lock ---
    fun setupPinLock(pin: String) {
        if (!PinSecurityHelper.isValidPinFormat(pin)) {
            viewModelScope.launch { _events.emit("PIN must be 4 to 8 digits") }
            return
        }
        viewModelScope.launch {
            val salt = PinSecurityHelper.generateSalt()
            val hash = PinSecurityHelper.hashPin(pin, salt)
            preferencesStore.savePin(hash, salt)
            _events.emit("App PIN lock updated")
        }
    }

    fun disableAppLock() {
        viewModelScope.launch {
            preferencesStore.clearPinAndLock()
            _isAppLocked.value = false
            _events.emit("App PIN lock disabled")
        }
    }

    fun verifyPinAndUnlock(pin: String): Boolean {
        val sec = securityPrefs.value
        val ok = PinSecurityHelper.verifyPin(pin, sec.pinHash, sec.pinSalt)
        if (ok) {
            _isAppLocked.value = false
        }
        return ok
    }

    fun unlockViaBiometric() {
        _isAppLocked.value = false
    }

    fun lockNow() {
        if (securityPrefs.value.isAppLockEnabled) {
            _isAppLocked.value = true
        }
    }

    fun setBiometricEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesStore.setBiometricEnabled(enabled)
        }
    }

    fun setAutoLockTimeout(seconds: Int) {
        viewModelScope.launch {
            preferencesStore.setAutoLockTimeoutSeconds(seconds)
        }
    }

    // --- Receipt OCR & Import/Export/Backup ---
    fun scanReceiptUri(uri: Uri, onParsed: (ParsedReceiptData) -> Unit) {
        val ctx = appContext ?: return
        val baseCur = SupportedCurrency.fromCode(profile.value?.baseCurrency).code
        viewModelScope.launch {
            ReceiptOcrEngine.recognizeTextFromUri(ctx, uri, baseCur).fold(
                onSuccess = { parsed ->
                    onParsed(parsed)
                    _events.emit(parsed.confidenceHint)
                },
                onFailure = {
                    _events.emit("Could not read receipt text: ${it.localizedMessage ?: "try clearer lighting"}")
                }
            )
        }
    }

    fun buildFilteredCsvIntent(criteria: ExportFilterCriteria): Intent {
        val ctx = requireNotNull(appContext)
        val base = SupportedCurrency.fromCode(profile.value?.baseCurrency).code
        return ReportExporter.exportTransactionsCsv(
            context = ctx,
            transactions = CsvImportExportManager.filterTransactions(transactions.value, criteria),
            baseCurrency = base,
            currencyManager = currencyManager,
            accounts = accounts.value,
            transfers = CsvImportExportManager.filterTransfers(transfers.value, criteria)
        )
    }

    fun buildExcelWorkbookString(criteria: ExportFilterCriteria): String {
        val base = SupportedCurrency.fromCode(profile.value?.baseCurrency).code
        return CsvImportExportManager.buildExcelSpreadsheetMl(
            transactions = transactions.value,
            transfers = transfers.value,
            accounts = accounts.value,
            baseCurrency = base,
            currencyManager = currencyManager,
            criteria = criteria
        )
    }

    fun buildFilteredPdfIntent(criteria: ExportFilterCriteria): Intent {
        val ctx = requireNotNull(appContext)
        val base = SupportedCurrency.fromCode(profile.value?.baseCurrency).code
        return ReportExporter.exportTransactionsPdf(
            context = ctx,
            transactions = CsvImportExportManager.filterTransactions(transactions.value, criteria),
            baseCurrency = base,
            currencyManager = currencyManager,
            accounts = accounts.value,
            transfers = CsvImportExportManager.filterTransfers(transfers.value, criteria)
        )
    }

    fun buildFullJsonBackupString(): String {
        val base = SupportedCurrency.fromCode(profile.value?.baseCurrency).code
        return CsvImportExportManager.buildFullJsonBackup(
            baseCurrency = base,
            profiles = financeProfiles.value,
            accounts = allAccounts.value,
            transactions = allTransactions.value,
            transfers = allTransfers.value,
            budgets = allBudgets.value,
            goals = allGoals.value,
            categories = customCategories.value,
            recurring = allRecurring.value,
            subscriptions = allSubscriptions.value,
            debts = allDebts.value,
            debtPayments = debtPayments.value,
            netWorthItems = allNetWorthItems.value
        )
    }

    fun parseCsvImportPreview(csvText: String): List<ParsedCsvRow> {
        val base = SupportedCurrency.fromCode(profile.value?.baseCurrency).code
        return CsvImportExportManager.parseCsvForImport(csvText, allTransactions.value, base)
    }

    fun commitCsvImportRows(rows: List<ParsedCsvRow>, targetAccountId: String) {
        viewModelScope.launch {
            var count = 0
            val profId = effectiveProfileId()
            rows.filter { it.error == null && !it.isDuplicate }.forEach { row ->
                val cat = allCategories.value.firstOrNull {
                    it.name.equals(row.categoryName, ignoreCase = true) && it.type == row.type
                } ?: allCategories.value.first { it.type == row.type }
                val res = repository.saveTransaction(
                    userId = currentUserId,
                    existingId = null,
                    type = row.type,
                    amount = row.amount,
                    currency = row.currency,
                    categoryId = cat.id,
                    categoryName = cat.name,
                    note = row.note,
                    paymentMethod = row.paymentMethod,
                    receiptUri = null,
                    transactionDateMillis = row.dateMillis,
                    accountId = targetAccountId,
                    profileId = profId
                )
                if (res.isSuccess) count++
            }
            _events.emit("Imported $count transaction(s) safely")
        }
    }

    fun restoreFullJsonBackup(rawJson: String) {
        viewModelScope.launch {
            CsvImportExportManager.parseAndValidateJsonBackup(rawJson).fold(
                onSuccess = { payload ->
                    var restored = 0
                    val profId = effectiveProfileId()
                    val txs = payload.transactions
                    for (i in 0 until txs.length()) {
                        val obj = txs.optJSONObject(i) ?: continue
                        val amt = obj.optDouble("amount", 0.0)
                        if (amt <= 0.0) continue
                        val type = TransactionType.fromRaw(obj.optString("type"))
                        val res = repository.saveTransaction(
                            userId = currentUserId,
                            existingId = obj.optString("id").takeIf { it.isNotBlank() },
                            type = type,
                            amount = amt,
                            currency = obj.optString("currency", payload.baseCurrency),
                            categoryId = obj.optString("categoryId").ifBlank { if (type == TransactionType.INCOME) "inc_other" else "exp_other" },
                            categoryName = obj.optString("categoryName").ifBlank { "Other" },
                            note = obj.optString("note").takeIf { it.isNotBlank() },
                            paymentMethod = obj.optString("paymentMethod").ifBlank { "Bank Transfer" },
                            receiptUri = null,
                            transactionDateMillis = obj.optLong("transactionDateMillis", System.currentTimeMillis()),
                            accountId = obj.optString("accountId").ifBlank { DEFAULT_ACCOUNT_ID },
                            profileId = obj.optString("profileId").ifBlank { profId }
                        )
                        if (res.isSuccess) restored++
                    }
                    val subs = payload.subscriptions
                    for (i in 0 until subs.length()) {
                        val obj = subs.optJSONObject(i) ?: continue
                        val amt = obj.optDouble("amount", 0.0)
                        val name = obj.optString("name")
                        if (name.isBlank() || amt <= 0.0) continue
                        repository.upgrades.saveSubscription(
                            userId = currentUserId,
                            existingId = obj.optString("id").takeIf { it.isNotBlank() },
                            profileId = obj.optString("profileId").ifBlank { profId },
                            name = name,
                            provider = obj.optString("provider").takeIf { it.isNotBlank() },
                            amount = amt,
                            currency = obj.optString("currency", payload.baseCurrency),
                            accountId = obj.optString("accountId").ifBlank { DEFAULT_ACCOUNT_ID },
                            categoryId = obj.optString("categoryId").ifBlank { "exp_subscriptions" },
                            categoryName = obj.optString("categoryName").ifBlank { "Subscriptions" },
                            billingFrequency = RecurrenceFrequency.fromRaw(obj.optString("billingFrequency")),
                            intervalDays = obj.optInt("intervalDays", 30),
                            nextRenewalMillis = obj.optLong("nextRenewalMillis", System.currentTimeMillis()),
                            reminderDaysBefore = obj.optInt("reminderDaysBefore", 3),
                            status = SubscriptionStatus.fromRaw(obj.optString("status")),
                            autoLogTransaction = obj.optBoolean("autoLogTransaction", false),
                            note = obj.optString("note").takeIf { it.isNotBlank() }
                        )
                    }
                    _events.emit("Backup validated & restored ($restored transactions synced)")
                },
                onFailure = {
                    _events.emit(it.localizedMessage ?: "Invalid backup JSON file")
                }
            )
        }
    }

    // --- Currencies & Manual FX Rates ---
    fun setManualExchangeRate(baseCurrency: String, targetCurrency: String, rate: Double) {
        viewModelScope.launch {
            repository.saveManualExchangeRate(currentUserId, baseCurrency, targetCurrency, rate).fold(
                onSuccess = { _events.emit("Manual rate saved: 1 $baseCurrency = $rate $targetCurrency") },
                onFailure = { _events.emit(it.localizedMessage ?: "Invalid exchange rate") }
            )
        }
    }

    fun clearManualExchangeRate(currencyCode: String) {
        viewModelScope.launch {
            repository.clearManualExchangeRate(currentUserId, currencyCode).fold(
                onSuccess = { _events.emit("Restored automatic FX rate for $currencyCode") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to reset rate") }
            )
        }
    }

    // --- Notification Settings ---
    fun updateNotificationSettings(transform: (NotificationSettingsEntity) -> NotificationSettingsEntity) {
        viewModelScope.launch {
            repository.updateNotificationSettings(currentUserId, transform).fold(
                onSuccess = {},
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to save notification settings") }
            )
        }
    }

    fun checkSmartAlertsNow() {
        viewModelScope.launch {
            val count = repository.evaluateAlertsNow(currentUserId)
            _events.emit(
                if (count > 0) "Dispatched $count alert(s)" else "All alert checks are up to date"
            )
        }
    }

    // --- Smart Bank Notification Reader & Review ---
    fun approveDetectedTransaction(
        detectionId: String,
        accountId: String,
        categoryId: String,
        categoryName: String,
        type: TransactionType? = null,
        amount: Double? = null,
        merchantNote: String? = null,
        currency: String? = null,
        transactionDateMillis: Long? = null,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            detectedTxRepository.approveDetection(
                userId = currentUserId,
                detectionId = detectionId,
                accountId = accountId,
                categoryId = categoryId,
                categoryName = categoryName,
                type = type,
                amount = amount,
                currency = currency,
                merchantNote = merchantNote,
                transactionDateMillis = transactionDateMillis
            ).fold(
                onSuccess = {
                    _events.emit("Transaction approved & added to ledger")
                    onDone()
                },
                onFailure = {
                    _events.emit(it.localizedMessage ?: "Failed to approve detected transaction")
                }
            )
        }
    }

    fun rejectDetectedTransaction(detectionId: String) {
        viewModelScope.launch {
            detectedTxRepository.rejectDetection(detectionId)
            _events.emit("Detected entry rejected")
        }
    }

    fun markDetectedDuplicate(detectionId: String) {
        viewModelScope.launch {
            detectedTxRepository.markAsDuplicate(detectionId)
            _events.emit("Marked as duplicate")
        }
    }

    fun deleteDetectedTransaction(detectionId: String) {
        viewModelScope.launch {
            detectedTxRepository.deleteDetection(detectionId)
        }
    }

    fun toggleNotificationSource(packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.updateNotificationSourceConfig(
                userId = currentUserId,
                packageName = packageName,
                enabled = enabled
            )
        }
    }

    fun setSourceDefaultAccount(packageName: String, accountId: String?) {
        viewModelScope.launch {
            repository.updateNotificationSourceConfig(
                userId = currentUserId,
                packageName = packageName,
                defaultAccountId = accountId,
                clearDefaultAccount = accountId == null
            )
        }
    }

    fun addCustomNotificationSource(packageName: String, displayName: String, defaultAccountId: String? = null) {
        viewModelScope.launch {
            repository.addCustomNotificationSource(currentUserId, packageName, displayName, defaultAccountId).fold(
                onSuccess = { _events.emit("Added notification source '$displayName'") },
                onFailure = { _events.emit(it.localizedMessage ?: "Invalid notification source") }
            )
        }
    }

    fun ingestBankAlertText(sourceLabel: String, rawText: String, onDone: (DetectionOutcome) -> Unit = {}) {
        viewModelScope.launch {
            val baseCur = SupportedCurrency.fromCode(profile.value?.baseCurrency).code
            val res = detectedTxRepository.ingestSharedOrPastedText(
                userId = currentUserId,
                sourceLabel = sourceLabel,
                rawText = rawText,
                fallbackCurrency = baseCur
            )
            when (res.outcome) {
                DetectionOutcome.QUEUED_FOR_REVIEW -> _events.emit("Bank alert parsed — review & approve in queue")
                DetectionOutcome.DUPLICATE_SKIPPED -> _events.emit("Duplicate bank alert skipped")
                DetectionOutcome.AUTO_SAVED -> _events.emit("Bank alert saved to ledger")
                DetectionOutcome.IGNORED -> _events.emit("Could not detect valid transaction details (OTP/promo/no amount)")
            }
            onDone(res.outcome)
        }
    }

    fun saveBankParserTemplate(
        label: String,
        senderOrKeyword: String,
        amountRegex: String,
        merchantRegex: String,
        defaultType: String,
        defaultCurrency: String?
    ) {
        if (label.isBlank() || senderOrKeyword.isBlank()) return
        viewModelScope.launch {
            detectedTxRepository.saveBankParserTemplate(
                BankParserTemplateEntity(
                    id = "tpl_${UUID.randomUUID()}",
                    userId = currentUserId,
                    label = label.trim(),
                    senderOrKeyword = senderOrKeyword.trim(),
                    amountRegex = amountRegex.trim(),
                    merchantRegex = merchantRegex.trim(),
                    defaultType = defaultType,
                    defaultCurrency = defaultCurrency?.takeIf { it.isNotBlank() },
                    enabled = true,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
            _events.emit("Saved custom bank alert rule '$label'")
        }
    }

    fun deleteBankParserTemplate(templateId: String) {
        viewModelScope.launch {
            detectedTxRepository.deleteBankParserTemplate(templateId)
            _events.emit("Parser rule removed")
        }
    }

    fun wipeLocalBankReaderData() {
        viewModelScope.launch {
            detectedTxRepository.wipeLocalBankReaderData(currentUserId)
            preferencesStore.clearSanitizedDiagnostics()
            _lastDiagnosticTestResult.value = null
            _events.emit("Cleared all locally parsed bank reader entries")
        }
    }

    fun saveNotificationSourceFull(source: NotificationSourceConfigEntity) {
        viewModelScope.launch {
            detectedTxRepository.saveNotificationSource(source.copy(userId = currentUserId))
            _events.emit("Saved source mapping '${source.displayName}'")
        }
    }

    fun deleteNotificationSourceMapping(sourceId: String) {
        viewModelScope.launch {
            detectedTxRepository.deleteNotificationSource(sourceId)
            _events.emit("Source mapping removed")
        }
    }

    // --- Simple SMS Sender Name Auto-Detection Mappings ---
    fun saveSmsSenderMapping(mapping: SmsSenderMappingEntity) {
        viewModelScope.launch {
            detectedTxRepository.saveSmsSenderMapping(mapping.copy(userId = currentUserId))
            _events.emit("Saved SMS sender mapping '${mapping.senderName.uppercase()}'")
        }
    }

    fun toggleSmsSenderMapping(id: String, enabled: Boolean) {
        viewModelScope.launch {
            detectedTxRepository.toggleSmsSenderMapping(id, enabled)
            _events.emit(if (enabled) "SMS sender enabled" else "SMS sender disabled")
        }
    }

    fun deleteSmsSenderMapping(id: String) {
        viewModelScope.launch {
            detectedTxRepository.deleteSmsSenderMapping(id)
            _events.emit("SMS sender mapping removed")
        }
    }

    // --- Role Verification & Admin Operations ---
    fun initializeAdminSession() {
        val repo = adminRepository ?: return
        viewModelScope.launch {
            // Preserve current isAdmin during verification so menu items do not flicker prematurely
            _adminClaimInfo.value = _adminClaimInfo.value.copy(isVerifying = true)
            val info = repo.verifyCurrentClaims(forceRefresh = true)
            _adminClaimInfo.value = info
            runCatching {
                repo.syncCurrentUserDirectory(
                    displayName = profile.value?.displayName.orEmpty(),
                    baseCurrency = SupportedCurrency.fromCode(profile.value?.baseCurrency).code,
                    syncHealth = if (failedSyncOpsCount.value > 0) "degraded" else "healthy"
                )
            }
            if (!platformListenersStarted) {
                platformListenersStarted = true
                launch { repo.observeOwnDirectoryEntry(currentUserId).collect { _ownDirectoryEntry.value = it } }
                launch { repo.observeSystemConfig().collect { _systemConfig.value = it } }
                launch { repo.observeAnnouncements().collect { _announcements.value = it } }
            }
            if (info.isAdmin && !adminListenersStarted) {
                adminListenersStarted = true
                launch { repo.observeAdminDirectory().collect { _adminUsers.value = it } }
                launch { repo.observeAuditLogs().collect { _adminAuditLogs.value = it } }
                launch { repo.observeEmailDeliveryLogs().collect { _emailDeliveryLogs.value = it } }
            }
        }
    }

    fun refreshAdminClaims() {
        val repo = adminRepository ?: return
        viewModelScope.launch {
            _adminClaimInfo.value = _adminClaimInfo.value.copy(isVerifying = true)
            val info = repo.verifyCurrentClaims(forceRefresh = true)
            _adminClaimInfo.value = info
            runCatching {
                repo.syncCurrentUserDirectory(
                    displayName = profile.value?.displayName.orEmpty(),
                    baseCurrency = SupportedCurrency.fromCode(profile.value?.baseCurrency).code,
                    syncHealth = if (failedSyncOpsCount.value > 0) "degraded" else "healthy"
                )
            }
            if (info.isAdmin && !adminListenersStarted) {
                adminListenersStarted = true
                launch { repo.observeAdminDirectory().collect { _adminUsers.value = it } }
                launch { repo.observeAuditLogs().collect { _adminAuditLogs.value = it } }
                launch { repo.observeEmailDeliveryLogs().collect { _emailDeliveryLogs.value = it } }
            }
            val sourceLabel = when (info.authorizationSource) {
                "both" -> "Custom Claim + Firestore users/{uid}"
                "custom_claim" -> "Custom Claim"
                "firestore_user_doc" -> "Firestore users/{uid}"
                else -> "Standard user"
            }
            _events.emit(
                if (info.isAdmin) "Verified Admin (${info.role}) via $sourceLabel"
                else "Standard user account verified"
            )
        }
    }

    fun completeForcedPasswordChange(newPassword: String, onComplete: (Boolean, String?) -> Unit) {
        val repo = adminRepository ?: run {
            onComplete(false, "Admin service unavailable.")
            return
        }
        viewModelScope.launch {
            runCatching {
                repo.completeForcedPasswordChange(newPassword)
                val info = repo.verifyCurrentClaims(forceRefresh = true)
                _adminClaimInfo.value = info
                _ownDirectoryEntry.value = _ownDirectoryEntry.value?.copy(mustChangePassword = false)
            }.onSuccess {
                _events.emit("Password updated successfully")
                onComplete(true, null)
            }.onFailure { err ->
                onComplete(false, err.localizedMessage ?: "Failed to update password. Please sign in again and retry.")
            }
        }
    }

    fun updateAdminUserStatus(target: DirectoryUser, nextStatus: String, reason: String) {
        val repo = adminRepository ?: return
        viewModelScope.launch {
            runCatching { repo.updateUserStatus(target, nextStatus, reason) }
                .onSuccess { _events.emit(if (nextStatus == "suspended") "Account suspended" else "Account restored") }
                .onFailure { _events.emit(it.localizedMessage ?: "Failed to update account status") }
        }
    }

    fun updateAdminUserNote(target: DirectoryUser, note: String) {
        val repo = adminRepository ?: return
        viewModelScope.launch {
            runCatching { repo.updateUserRoleNote(target, note) }
                .onSuccess { _events.emit("Admin label saved") }
                .onFailure { _events.emit(it.localizedMessage ?: "Failed to update label") }
        }
    }

    fun sendAdminPasswordReset(email: String) {
        val repo = adminRepository ?: return
        viewModelScope.launch {
            runCatching { repo.sendPasswordResetInstructions(email) }
                .onSuccess { _events.emit("Password reset email sent to $email") }
                .onFailure { _events.emit(it.localizedMessage ?: "Failed to send reset email") }
        }
    }

    fun deleteAdminDirectoryUser(target: DirectoryUser) {
        val repo = adminRepository ?: return
        viewModelScope.launch {
            runCatching { repo.deleteDirectoryEntry(target) }
                .onSuccess { _events.emit("Directory entry removed") }
                .onFailure { _events.emit(it.localizedMessage ?: "Failed to remove directory entry") }
        }
    }

    fun saveAdminSystemConfig(config: SystemConfigData) {
        val repo = adminRepository ?: return
        viewModelScope.launch {
            runCatching { repo.saveSystemConfig(config) }
                .onSuccess { _events.emit("System configuration saved & audited") }
                .onFailure { _events.emit(it.localizedMessage ?: "Failed to save system config") }
        }
    }

    fun saveAdminAnnouncement(announcement: AdminAnnouncement) {
        val repo = adminRepository ?: return
        viewModelScope.launch {
            runCatching { repo.saveAnnouncement(announcement) }
                .onSuccess { _events.emit("Announcement saved & audited") }
                .onFailure { _events.emit(it.localizedMessage ?: "Failed to save announcement") }
        }
    }

    fun deleteAdminAnnouncement(announcement: AdminAnnouncement) {
        val repo = adminRepository ?: return
        viewModelScope.launch {
            runCatching { repo.deleteAnnouncement(announcement) }
                .onSuccess { _events.emit("Announcement deleted") }
                .onFailure { _events.emit(it.localizedMessage ?: "Failed to delete announcement") }
        }
    }

    fun runReaderDiagnosticTest(
        packageName: String,
        title: String,
        body: String,
        listenerEnabled: Boolean
    ) {
        viewModelScope.launch {
            val baseCur = SupportedCurrency.fromCode(profile.value?.baseCurrency).code
            val diag = detectedTxRepository.analyzeDiagnosticTest(
                userId = currentUserId,
                packageName = packageName,
                title = title,
                body = body,
                listenerAccessEnabled = listenerEnabled,
                fallbackCurrency = baseCur,
                requireAccessForLive = false
            )
            _lastDiagnosticTestResult.value = diag
        }
    }

    fun clearReaderDiagnostics() {
        viewModelScope.launch {
            preferencesStore.clearSanitizedDiagnostics()
            _lastDiagnosticTestResult.value = null
            _events.emit("Cleared sanitized diagnostic logs")
        }
    }

    fun exportReviewHistoryCsv(context: Context) {
        viewModelScope.launch {
            runCatching {
                val csv = detectedTxRepository.exportReviewHistoryCsv(currentUserId)
                val cacheDir = java.io.File(context.cacheDir, "exports").apply { mkdirs() }
                val file = java.io.File(cacheDir, "spendflow_review_history.csv")
                file.writeText(csv, Charsets.UTF_8)
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, "Export Review History").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure {
                _events.emit(it.localizedMessage ?: "Could not export review history")
            }
        }
    }

    fun recordReconciliationAdjustment(
        accountId: String,
        currency: String,
        difference: Double,
        statementBalance: Double
    ) {
        if (kotlin.math.abs(difference) < 0.01) return
        viewModelScope.launch {
            val isIncrease = difference >= 0.0
            val adjType = if (isIncrease) TransactionType.INCOME else TransactionType.EXPENSE
            val adjAmount = kotlin.math.abs(difference)
            repository.saveTransaction(
                userId = currentUserId,
                existingId = null,
                type = adjType,
                amount = adjAmount,
                currency = currency,
                categoryId = if (isIncrease) "inc_other" else "exp_other",
                categoryName = if (isIncrease) "Reconciliation Adjustment" else "Reconciliation Adjustment",
                note = "Balance reconciliation to statement (${com.example.data.currency.CurrencyFormatter.format(statementBalance, currency)})",
                paymentMethod = "Adjustment",
                receiptUri = null,
                transactionDateMillis = System.currentTimeMillis(),
                accountId = accountId
            ).fold(
                onSuccess = { _events.emit("Reconciliation adjustment saved") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to record adjustment") }
            )
        }
    }

    fun confirmRecurringCandidate(candidate: RecurringCandidate) {
        saveRecurringRule(
            existingId = null,
            type = candidate.type,
            amount = candidate.estimatedAmount,
            currency = candidate.currency,
            accountId = candidate.accountId,
            categoryId = candidate.categoryId,
            categoryName = candidate.categoryName,
            note = candidate.label,
            frequency = candidate.suggestedFrequency,
            nextDueDateMillis = candidate.nextSuggestedDueMillis,
            intervalDays = candidate.detectedIntervalDays
        )
    }

    fun retryFailedSync() {
        viewModelScope.launch {
            repository.retryFailedSyncOps(currentUserId).fold(
                onSuccess = { _events.emit("Retried failed operations ($it synced)") },
                onFailure = { _events.emit(it.localizedMessage ?: "Retry unavailable right now") }
            )
        }
    }

    fun syncAuthProfileAfterLink(displayName: String?, email: String?, photoUrl: String?, feedbackMessage: String) {
        viewModelScope.launch {
            repository.updateProfileFromAuth(currentUserId, displayName, email, photoUrl)
            _events.emit(feedbackMessage)
        }
    }

    fun emitEvent(message: String) {
        viewModelScope.launch {
            _events.emit(message)
        }
    }

    fun updatePreferences(
        baseCurrency: String? = null,
        language: String? = null,
        themeMode: ThemeMode? = null,
        budgetWarningPercent: Int? = null,
        aiConsentGranted: Boolean? = null,
        displayName: String? = null
    ) {
        viewModelScope.launch {
            repository.updateProfilePreferences(
                userId = currentUserId,
                baseCurrency = baseCurrency,
                language = language,
                themeMode = themeMode,
                budgetWarningPercent = budgetWarningPercent,
                aiConsentGranted = aiConsentGranted,
                displayName = displayName
            ).fold(
                onSuccess = { _events.emit("Preferences saved") },
                onFailure = { _events.emit(it.localizedMessage ?: "Failed to update preferences") }
            )
        }
    }

    fun triggerManualSync() {
        viewModelScope.launch {
            val res = repository.syncPendingChanges(currentUserId)
            res.fold(
                onSuccess = { count ->
                    _events.emit(if (count == 0) "All data is up to date" else "Synced $count pending changes")
                },
                onFailure = {
                    _events.emit(it.localizedMessage ?: "Sync unavailable offline")
                }
            )
        }
    }

    fun refreshExchangeRates() {
        viewModelScope.launch {
            val ok = currencyManager.refreshRates()
            _events.emit(if (ok) "Exchange rates updated" else "Using cached/reference rates")
        }
    }

    fun sendAiMessage(question: String) {
        val trimmed = question.trim()
        if (trimmed.isBlank()) return
        val currentProfile = profile.value
        val baseCurrency = SupportedCurrency.fromCode(currentProfile?.baseCurrency).code

        val userMsg = AiChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = trimmed
        )
        val currentMessages = _aiState.value.messages + userMsg
        _aiState.value = _aiState.value.copy(
            messages = currentMessages,
            isGenerating = true,
            streamingText = "",
            errorMessage = null
        )

        viewModelScope.launch {
            if (!isOnline.value) {
                val offlineAnswer = aiRepository.generateOfflineInsights(
                    question = trimmed,
                    baseCurrency = baseCurrency,
                    transactions = transactions.value,
                    budgets = budgets.value,
                    goals = goals.value,
                    accounts = accounts.value,
                    transfers = transfers.value,
                    subscriptions = subscriptions.value,
                    debts = debts.value,
                    netWorthItems = netWorthItems.value
                )
                val botMsg = AiChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = offlineAnswer,
                    isOfflineRuleBased = true
                )
                _aiState.value = _aiState.value.copy(
                    messages = currentMessages + botMsg,
                    isGenerating = false,
                    streamingText = ""
                )
                return@launch
            }

            if (currentProfile?.aiConsentGranted != true) {
                _aiState.value = _aiState.value.copy(
                    isGenerating = false,
                    errorMessage = "Please enable Financial Context Access above before querying Gemini AI."
                )
                return@launch
            }

            try {
                val contextSummary = aiRepository.buildMinimizedFinancialContext(
                    baseCurrency = baseCurrency,
                    transactions = transactions.value,
                    budgets = budgets.value,
                    goals = goals.value,
                    accounts = accounts.value,
                    transfers = transfers.value,
                    subscriptions = subscriptions.value,
                    debts = debts.value,
                    netWorthItems = netWorthItems.value,
                    recurring = recurringTransactions.value
                )
                val fullReply = aiRepository.streamAnswer(
                    question = trimmed,
                    financialContext = contextSummary,
                    history = currentMessages.dropLast(1),
                    onChunk = { partial ->
                        _aiState.value = _aiState.value.copy(streamingText = partial)
                    }
                )
                if (fullReply.isBlank()) {
                    _aiState.value = _aiState.value.copy(
                        isGenerating = false,
                        streamingText = "",
                        errorMessage = "Gemini returned an empty response. Please try again."
                    )
                } else {
                    val botMsg = AiChatMessage(
                        id = UUID.randomUUID().toString(),
                        isUser = false,
                        text = fullReply,
                        isOfflineRuleBased = false
                    )
                    _aiState.value = _aiState.value.copy(
                        messages = currentMessages + botMsg,
                        isGenerating = false,
                        streamingText = ""
                    )
                }
            } catch (e: TimeoutCancellationException) {
                _aiState.value = _aiState.value.copy(
                    isGenerating = false,
                    streamingText = "",
                    errorMessage = "AI request timed out. Please try again."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiState.value = _aiState.value.copy(
                    isGenerating = false,
                    streamingText = "",
                    errorMessage = e.localizedMessage ?: "AI request failed."
                )
            }
        }
    }

    fun deleteAccount(onDeleted: () -> Unit) {
        viewModelScope.launch {
            repository.deleteAllUserDataAndAccount(currentUserId).fold(
                onSuccess = { onDeleted() },
                onFailure = {
                    _events.emit(it.localizedMessage ?: "Account deletion failed. Re-authenticate and try again.")
                }
            )
        }
    }

    suspend fun clearLocalOnSignOut() {
        _adminClaimInfo.value = AdminClaimInfo(isVerifying = false, verified = false)
        _adminUsers.value = emptyList()
        _adminAuditLogs.value = emptyList()
        _emailDeliveryLogs.value = emptyList()
        preferencesStore.setActiveUserId(null)
    }

    override fun onCleared() {
        super.onCleared()
        networkMonitor.release()
    }

    private fun resolvePresetRange(preset: DateRangePreset): Pair<Long, Long> {
        val now = Calendar.getInstance()
        val end = now.timeInMillis
        val startCal = Calendar.getInstance()
        when (preset) {
            DateRangePreset.THIS_WEEK -> startCal.add(Calendar.DAY_OF_YEAR, -6)
            DateRangePreset.THIS_MONTH -> startCal.set(Calendar.DAY_OF_MONTH, 1)
            DateRangePreset.LAST_MONTH -> {
                startCal.add(Calendar.MONTH, -1)
                startCal.set(Calendar.DAY_OF_MONTH, 1)
                startCal.set(Calendar.HOUR_OF_DAY, 0)
                startCal.set(Calendar.MINUTE, 0)
                startCal.set(Calendar.SECOND, 0)
                startCal.set(Calendar.MILLISECOND, 0)
                val endCal = Calendar.getInstance().apply {
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                return startCal.timeInMillis to (endCal.timeInMillis - 1L)
            }
            DateRangePreset.THIS_YEAR -> startCal.set(Calendar.DAY_OF_YEAR, 1)
            DateRangePreset.ALL_TIME -> return 0L to Long.MAX_VALUE
        }
        startCal.set(Calendar.HOUR_OF_DAY, 0)
        startCal.set(Calendar.MINUTE, 0)
        startCal.set(Calendar.SECOND, 0)
        startCal.set(Calendar.MILLISECOND, 0)
        return startCal.timeInMillis to end
    }

    private fun buildTrendBuckets(
        granularity: AnalyticsGranularity
    ): List<Triple<String, Long, Long>> {
        val cal = Calendar.getInstance()
        val buckets = mutableListOf<Triple<String, Long, Long>>()
        when (granularity) {
            AnalyticsGranularity.DAILY -> {
                for (i in 6 downTo 0) {
                    val c = Calendar.getInstance().apply {
                        add(Calendar.DAY_OF_YEAR, -i)
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    val start = c.timeInMillis
                    c.add(Calendar.DAY_OF_YEAR, 1)
                    buckets.add(Triple(DateFormatters.formatDayOfWeek(start), start, c.timeInMillis - 1))
                }
            }
            AnalyticsGranularity.WEEKLY -> {
                for (i in 5 downTo 0) {
                    val c = Calendar.getInstance().apply {
                        add(Calendar.WEEK_OF_YEAR, -i)
                        set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    val start = c.timeInMillis
                    c.add(Calendar.DAY_OF_YEAR, 7)
                    buckets.add(Triple(DateFormatters.formatMonthDay(start), start, c.timeInMillis - 1))
                }
            }
            AnalyticsGranularity.MONTHLY -> {
                for (i in 5 downTo 0) {
                    val c = Calendar.getInstance().apply {
                        add(Calendar.MONTH, -i)
                        set(Calendar.DAY_OF_MONTH, 1)
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    val start = c.timeInMillis
                    c.add(Calendar.MONTH, 1)
                    buckets.add(Triple(DateFormatters.formatMonthShort(start), start, c.timeInMillis - 1))
                }
            }
            AnalyticsGranularity.YEARLY -> {
                val currentYear = cal.get(Calendar.YEAR)
                for (y in (currentYear - 3)..currentYear) {
                    val c = Calendar.getInstance().apply {
                        set(Calendar.YEAR, y)
                        set(Calendar.DAY_OF_YEAR, 1)
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    val start = c.timeInMillis
                    c.add(Calendar.YEAR, 1)
                    buckets.add(Triple(y.toString(), start, c.timeInMillis - 1))
                }
            }
        }
        return buckets
    }
}

package com.example.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.data.ai.SpendWiseAiRepository
import com.example.data.currency.CurrencyManager
import com.example.data.local.PreferencesStore
import com.example.data.local.SpendWiseDatabase
import com.example.data.local.TransactionEntity
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.SubscriptionStatus
import com.example.data.model.SupportedCurrency
import com.example.data.model.ThemeMode
import com.example.data.model.TransactionType
import com.example.data.remote.AdminRepository
import com.example.data.remote.NetworkMonitor
import com.example.data.remote.SpendWiseRepository
import com.example.notifications.NotificationScheduler
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOutUser
import com.example.ui.components.GlobalSearchDialog
import com.example.ui.screens.AboutSpendWiseScreen
import com.example.ui.screens.AccountDetailsScreen
import com.example.ui.screens.AccountsListScreen
import com.example.ui.screens.AddEditAccountScreen
import com.example.ui.screens.AddEditTransactionSheet
import com.example.ui.screens.AdminPanelScreen
import com.example.ui.screens.AiAssistantScreen
import com.example.ui.screens.AnalyticsScreen
import com.example.ui.screens.AppLockOverlayScreen
import com.example.ui.screens.BudgetsAndGoalsScreen
import com.example.ui.screens.CurrencySelectionScreen
import com.example.ui.screens.DataImportExportScreen
import com.example.ui.screens.DebtManagerScreen
import com.example.ui.screens.DetectedTransactionsReviewScreen
import com.example.ui.screens.FinancialCalendarScreen
import com.example.ui.screens.HomeDashboardScreen
import com.example.ui.screens.NetWorthScreen
import com.example.ui.screens.NotificationSettingsScreen
import com.example.ui.screens.NotificationSourceMappingScreen
import com.example.ui.screens.NotificationTestCenterScreen
import com.example.ui.screens.PrivacyCenterScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.SecuritySettingsScreen
import com.example.ui.screens.SmartDetectionScreen
import com.example.ui.screens.SubscriptionsAndRecurringScreen
import com.example.ui.screens.ToolsHubScreen
import com.example.ui.screens.TransactionsScreen
import com.example.ui.screens.TransferScreen
import com.example.ui.theme.SpendWiseTheme
import com.example.ui.viewmodel.SpendWiseViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

object SpendWiseRoutes {
    const val HOME = "home"
    const val ANALYTICS = "analytics"
    const val BUDGETS = "budgets"
    const val PROFILE = "profile"
    const val TRANSACTIONS = "transactions"
    const val ASSISTANT = "assistant"
    const val ACCOUNTS = "accounts"
    const val ACCOUNT_ADD = "account_add"
    const val ACCOUNT_EDIT = "account_edit/{accountId}"
    const val ACCOUNT_DETAILS = "account_details/{accountId}"
    const val TRANSFER = "transfer"
    const val CURRENCIES = "currencies"
    const val NOTIFICATIONS = "notifications"
    const val SMART_DETECTION = "smart_detection"
    const val DETECTED_REVIEW = "detected_review"
    const val SOURCE_MAPPING = "source_mapping"
    const val READER_TEST_CENTER = "reader_test_center"
    const val PRIVACY_CENTER = "privacy_center"
    const val ABOUT = "about"
    const val TOOLS_HUB = "tools_hub"
    const val SUBSCRIPTIONS = "subscriptions"
    const val DEBTS = "debts"
    const val CALENDAR = "calendar"
    const val NET_WORTH = "net_worth"
    const val IMPORT_EXPORT = "import_export"
    const val SECURITY = "security"
    const val ADMIN_PANEL = "admin_panel"

    fun accountEdit(accountId: String): String = "account_edit/${Uri.encode(accountId)}"
    fun accountDetails(accountId: String): String = "account_details/${Uri.encode(accountId)}"
}

@Composable
fun SpendWiseRootApp(
    incomingSharedBankText: String? = null,
    onConsumeSharedBankText: () -> Unit = {},
    openQuickAddFromWidget: Boolean = false,
    onConsumeQuickAddFromWidget: () -> Unit = {},
    lockRequestedByTimeout: Boolean = false,
    onConsumeLockRequest: () -> Unit = {}
) {
    val context = LocalContext.current
    val preferencesStore = remember(context) { PreferencesStore(context) }
    val cachedTheme by preferencesStore.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    SpendWiseTheme(themeMode = cachedTheme) {
        val user = currentUser
        if (user == null) {
            AuthScreen(
                onAuthSuccess = {
                    currentUser = Firebase.auth.currentUser
                }
            )
        } else {
            val uid = user.uid
            key(uid) {
                AuthenticatedSpendWiseApp(
                    currentUserId = uid,
                    preferencesStore = preferencesStore,
                    incomingSharedBankText = incomingSharedBankText,
                    onConsumeSharedBankText = onConsumeSharedBankText,
                    openQuickAddFromWidget = openQuickAddFromWidget,
                    onConsumeQuickAddFromWidget = onConsumeQuickAddFromWidget,
                    lockRequestedByTimeout = lockRequestedByTimeout,
                    onConsumeLockRequest = onConsumeLockRequest,
                    onSignedOut = { currentUser = null }
                )
            }
        }
    }
}

@Composable
private fun AuthenticatedSpendWiseApp(
    currentUserId: String,
    preferencesStore: PreferencesStore,
    incomingSharedBankText: String?,
    onConsumeSharedBankText: () -> Unit,
    openQuickAddFromWidget: Boolean,
    onConsumeQuickAddFromWidget: () -> Unit,
    lockRequestedByTimeout: Boolean,
    onConsumeLockRequest: () -> Unit,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: SpendWiseViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val dbId = app.getString(R.string.firestore_database_id)
                val firestore = FirebaseFirestore.getInstance(dbId)
                val roomDb = SpendWiseDatabase.getInstance(app)
                val networkMonitor = NetworkMonitor(app)
                val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val currencyManager = CurrencyManager(preferencesStore, appScope)
                val repo = SpendWiseRepository(
                    db = firestore,
                    dao = roomDb.spendWiseDao(),
                    preferencesStore = preferencesStore,
                    networkMonitor = networkMonitor,
                    currencyManager = currencyManager,
                    appContext = app.applicationContext
                )
                val aiRepo = SpendWiseAiRepository(currencyManager)
                val adminRepo = AdminRepository(
                    db = firestore,
                    auth = Firebase.auth
                )
                SpendWiseViewModel(
                    repository = repo,
                    aiRepository = aiRepo,
                    currencyManager = currencyManager,
                    preferencesStore = preferencesStore,
                    networkMonitor = networkMonitor,
                    currentUserId = currentUserId,
                    appContext = app.applicationContext,
                    adminRepository = adminRepo
                )
            }
        }
    )

    val adminClaimInfo by viewModel.adminClaimInfo.collectAsStateWithLifecycle()
    val ownDirectoryEntry by viewModel.ownDirectoryEntry.collectAsStateWithLifecycle()
    val systemConfig by viewModel.systemConfig.collectAsStateWithLifecycle()
    val announcements by viewModel.announcements.collectAsStateWithLifecycle()
    val adminUsers by viewModel.adminUsers.collectAsStateWithLifecycle()
    val adminAuditLogs by viewModel.adminAuditLogs.collectAsStateWithLifecycle()
    val emailDeliveryLogs by viewModel.emailDeliveryLogs.collectAsStateWithLifecycle()

    LaunchedEffect(currentUserId) {
        viewModel.initializeAdminSession()
    }

    // Root-shared state only; screen-specific flows stay scoped inside their NavHost destinations
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val financeProfiles by viewModel.financeProfiles.collectAsStateWithLifecycle()
    val activeProfileId by viewModel.activeProfileId.collectAsStateWithLifecycle()
    val dashboardVisibility by viewModel.dashboardVisibility.collectAsStateWithLifecycle()
    val securityPrefs by viewModel.securityPrefs.collectAsStateWithLifecycle()
    val isAppLocked by viewModel.isAppLocked.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val categories by viewModel.allCategories.collectAsStateWithLifecycle()
    val notificationSettings by viewModel.notificationSettings.collectAsStateWithLifecycle()
    val pendingOps by viewModel.pendingSyncOps.collectAsStateWithLifecycle()
    val failedSyncCount by viewModel.failedSyncOpsCount.collectAsStateWithLifecycle()
    val pendingReviewCount by viewModel.pendingReviewCount.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()

    val baseCurrency = SupportedCurrency.fromCode(profile?.baseCurrency).code
    val themeMode = ThemeMode.fromRaw(profile?.themeMode)
    val activeProfileName = remember(financeProfiles, activeProfileId) {
        when (activeProfileId) {
            "all" -> "All Profiles"
            DEFAULT_PROFILE_ID -> financeProfiles.firstOrNull { it.id == DEFAULT_PROFILE_ID }?.name ?: "Personal"
            else -> financeProfiles.firstOrNull { it.id == activeProfileId }?.name ?: "Workspace"
        }
    }

    val navController = rememberNavController()
    val navBackStack by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStack?.destination?.route ?: SpendWiseRoutes.HOME
    val snackbarHostState = remember { SnackbarHostState() }

    var showTxSheet by remember { mutableStateOf(false) }
    var editingTx by remember { mutableStateOf<TransactionEntity?>(null) }
    var sheetDefaultType by remember { mutableStateOf(TransactionType.EXPENSE) }
    var sheetDefaultAccountId by remember { mutableStateOf(DEFAULT_ACCOUNT_ID) }
    var showGlobalSearch by remember { mutableStateOf(false) }

    LaunchedEffect(lockRequestedByTimeout) {
        if (lockRequestedByTimeout) {
            viewModel.lockNow()
            onConsumeLockRequest()
        }
    }

    LaunchedEffect(openQuickAddFromWidget) {
        if (openQuickAddFromWidget) {
            editingTx = null
            sheetDefaultType = TransactionType.EXPENSE
            sheetDefaultAccountId = accounts.firstOrNull { !it.archived }?.id ?: DEFAULT_ACCOUNT_ID
            showTxSheet = true
            onConsumeQuickAddFromWidget()
        }
    }

    LaunchedEffect(incomingSharedBankText) {
        if (!incomingSharedBankText.isNullOrBlank()) {
            navController.navigate(SpendWiseRoutes.SMART_DETECTION) { launchSingleTop = true }
        }
    }

    LaunchedEffect(currentUserId, notificationSettings) {
        NotificationScheduler.syncSchedules(
            context = context.applicationContext,
            settings = notificationSettings ?: com.example.data.local.NotificationSettingsEntity(userId = currentUserId)
        )
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val isExpandedScreen = LocalConfiguration.current.screenWidthDp >= 600
    val showMainChrome = currentRoute in setOf(
        SpendWiseRoutes.HOME,
        SpendWiseRoutes.ANALYTICS,
        SpendWiseRoutes.BUDGETS,
        SpendWiseRoutes.PROFILE
    )

    SpendWiseTheme(themeMode = themeMode) {
        Box(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxSize()) {
            if (isExpandedScreen && showMainChrome) {
                NavigationRail(
                    header = {
                        FloatingActionButton(
                            onClick = {
                                editingTx = null
                                sheetDefaultType = TransactionType.EXPENSE
                                sheetDefaultAccountId = accounts.firstOrNull { !it.archived }?.id ?: DEFAULT_ACCOUNT_ID
                                showTxSheet = true
                            },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .testTag("rail_add_tx_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add Transaction")
                        }
                    }
                ) {
                    NavigationRailItem(
                        selected = currentRoute == SpendWiseRoutes.HOME,
                        onClick = { navController.navigate(SpendWiseRoutes.HOME) { launchSingleTop = true } },
                        icon = { Icon(Icons.Rounded.Home, contentDescription = "Home") },
                        label = { Text(stringResource(R.string.nav_home)) }
                    )
                    NavigationRailItem(
                        selected = currentRoute == SpendWiseRoutes.ANALYTICS,
                        onClick = { navController.navigate(SpendWiseRoutes.ANALYTICS) { launchSingleTop = true } },
                        icon = { Icon(Icons.Rounded.Analytics, contentDescription = "Analytics") },
                        label = { Text(stringResource(R.string.nav_analytics)) }
                    )
                    NavigationRailItem(
                        selected = currentRoute == SpendWiseRoutes.BUDGETS,
                        onClick = { navController.navigate(SpendWiseRoutes.BUDGETS) { launchSingleTop = true } },
                        icon = { Icon(Icons.Rounded.AccountBalanceWallet, contentDescription = "Budgets") },
                        label = { Text(stringResource(R.string.nav_budgets)) }
                    )
                    NavigationRailItem(
                        selected = currentRoute == SpendWiseRoutes.PROFILE,
                        onClick = { navController.navigate(SpendWiseRoutes.PROFILE) { launchSingleTop = true } },
                        icon = { Icon(Icons.Rounded.Person, contentDescription = "Profile") },
                        label = { Text(stringResource(R.string.nav_profile)) }
                    )
                    if (adminClaimInfo.isAdmin) {
                        NavigationRailItem(
                            selected = currentRoute == SpendWiseRoutes.ADMIN_PANEL,
                            onClick = { navController.navigate(SpendWiseRoutes.ADMIN_PANEL) { launchSingleTop = true } },
                            icon = { Icon(Icons.Rounded.AdminPanelSettings, contentDescription = "Admin Panel") },
                            label = { Text("Admin") },
                            modifier = Modifier.testTag("rail_admin_panel_button")
                        )
                    }
                }
            }

            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!isExpandedScreen && showMainChrome) {
                        NavigationBar(modifier = Modifier.navigationBarsPadding()) {
                            NavigationBarItem(
                                selected = currentRoute == SpendWiseRoutes.HOME,
                                onClick = {
                                    navController.navigate(SpendWiseRoutes.HOME) {
                                        popUpTo(SpendWiseRoutes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (currentRoute == SpendWiseRoutes.HOME) Icons.Rounded.Home else Icons.Outlined.Home,
                                        contentDescription = "Home"
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_home)) }
                            )
                            NavigationBarItem(
                                selected = currentRoute == SpendWiseRoutes.ANALYTICS,
                                onClick = {
                                    navController.navigate(SpendWiseRoutes.ANALYTICS) {
                                        popUpTo(SpendWiseRoutes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (currentRoute == SpendWiseRoutes.ANALYTICS) Icons.Rounded.Analytics else Icons.Outlined.Analytics,
                                        contentDescription = "Analytics"
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_analytics)) }
                            )

                            Box(modifier = Modifier.padding(horizontal = 4.dp)) {
                                FloatingActionButton(
                                    onClick = {
                                        editingTx = null
                                        sheetDefaultType = TransactionType.EXPENSE
                                        sheetDefaultAccountId = accounts.firstOrNull { !it.archived }?.id ?: DEFAULT_ACCOUNT_ID
                                        showTxSheet = true
                                    },
                                    shape = CircleShape,
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
                                    modifier = Modifier
                                        .size(52.dp)
                                        .testTag("bottom_nav_add_button")
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = "Add Transaction")
                                }
                            }

                            NavigationBarItem(
                                selected = currentRoute == SpendWiseRoutes.BUDGETS,
                                onClick = {
                                    navController.navigate(SpendWiseRoutes.BUDGETS) {
                                        popUpTo(SpendWiseRoutes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (currentRoute == SpendWiseRoutes.BUDGETS) Icons.Rounded.AccountBalanceWallet else Icons.Outlined.AccountBalanceWallet,
                                        contentDescription = "Budgets"
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_budgets)) }
                            )
                            NavigationBarItem(
                                selected = currentRoute == SpendWiseRoutes.PROFILE,
                                onClick = {
                                    navController.navigate(SpendWiseRoutes.PROFILE) {
                                        popUpTo(SpendWiseRoutes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (currentRoute == SpendWiseRoutes.PROFILE) Icons.Rounded.Person else Icons.Outlined.Person,
                                        contentDescription = "Profile"
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_profile)) }
                            )
                        }
                    }
                }
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = SpendWiseRoutes.HOME,
                    modifier = Modifier.padding(innerPadding)
                ) {
                    composable(SpendWiseRoutes.HOME) {
                        val metrics by viewModel.dashboardMetrics.collectAsStateWithLifecycle()
                        val accountSummaries by viewModel.accountSummaries.collectAsStateWithLifecycle()
                        val selectedPreset by viewModel.dateRangePreset.collectAsStateWithLifecycle()
                        val netWorthSummary by viewModel.netWorthSummary.collectAsStateWithLifecycle()
                        val subscriptionMonthlySpend by viewModel.subscriptionMonthlySpend.collectAsStateWithLifecycle()
                        val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
                        val recurring by viewModel.recurringTransactions.collectAsStateWithLifecycle()
                        val debtSummary by viewModel.debtOverviewSummary.collectAsStateWithLifecycle()
                        val upcomingBillsCount = remember(subscriptions, recurring) {
                            val horizon = System.currentTimeMillis() + 7L * 86_400_000L
                            subscriptions.count { !it.deleted && it.status == SubscriptionStatus.ACTIVE.value && it.nextRenewalMillis <= horizon } +
                                recurring.count { !it.deleted && it.active && it.nextDueDateMillis <= horizon }
                        }
                        HomeDashboardScreen(
                            displayName = profile?.displayName ?: "PrasaTek SpendFlow User",
                            metrics = metrics,
                            accountSummaries = accountSummaries,
                            selectedPreset = selectedPreset,
                            isOnline = isOnline,
                            pendingSyncCount = pendingOps.size,
                            syncState = syncState,
                            currencyManager = viewModel.currencyManager,
                            onSelectPreset = viewModel::setDateRangePreset,
                            onSyncClick = viewModel::triggerManualSync,
                            onOpenAiAssistant = { navController.navigate(SpendWiseRoutes.ASSISTANT) },
                            onOpenAllTransactions = { navController.navigate(SpendWiseRoutes.TRANSACTIONS) },
                            onAddTransaction = { type ->
                                editingTx = null
                                sheetDefaultType = type
                                sheetDefaultAccountId = accounts.firstOrNull { !it.archived }?.id ?: DEFAULT_ACCOUNT_ID
                                showTxSheet = true
                            },
                            onEditTransaction = { tx ->
                                editingTx = tx
                                showTxSheet = true
                            },
                            onOpenBudgets = { navController.navigate(SpendWiseRoutes.BUDGETS) },
                            onOpenAccounts = { navController.navigate(SpendWiseRoutes.ACCOUNTS) },
                            onOpenAccountDetails = { id -> navController.navigate(SpendWiseRoutes.accountDetails(id)) },
                            onOpenAddAccount = { navController.navigate(SpendWiseRoutes.ACCOUNT_ADD) },
                            onOpenTransfer = { navController.navigate(SpendWiseRoutes.TRANSFER) },
                            onOpenCurrencies = { navController.navigate(SpendWiseRoutes.CURRENCIES) },
                            onOpenNotifications = { navController.navigate(SpendWiseRoutes.NOTIFICATIONS) },
                            pendingReviewCount = pendingReviewCount,
                            onOpenDetectedReview = { navController.navigate(SpendWiseRoutes.DETECTED_REVIEW) },
                            activeProfileName = activeProfileName,
                            dashboardVisibility = dashboardVisibility,
                            netWorthTotal = netWorthSummary.netWorthInBase,
                            subscriptionMonthlySpend = subscriptionMonthlySpend,
                            upcomingBillsCount = upcomingBillsCount,
                            debtSummary = debtSummary,
                            onOpenGlobalSearch = { showGlobalSearch = true },
                            onOpenToolsHub = { navController.navigate(SpendWiseRoutes.TOOLS_HUB) },
                            onOpenNetWorth = { navController.navigate(SpendWiseRoutes.NET_WORTH) },
                            onOpenSubscriptions = { navController.navigate(SpendWiseRoutes.SUBSCRIPTIONS) },
                            onOpenDebts = { navController.navigate(SpendWiseRoutes.DEBTS) }
                        )
                    }

                    composable(SpendWiseRoutes.ANALYTICS) {
                        val metrics by viewModel.dashboardMetrics.collectAsStateWithLifecycle()
                        val granularity by viewModel.analyticsGranularity.collectAsStateWithLifecycle()
                        val customRange by viewModel.customDateRange.collectAsStateWithLifecycle()
                        val selectedPreset by viewModel.dateRangePreset.collectAsStateWithLifecycle()
                        val filteredTxs by viewModel.filteredTransactions.collectAsStateWithLifecycle()
                        val transfers by viewModel.transfers.collectAsStateWithLifecycle()
                        val accountFilterId by viewModel.accountFilterId.collectAsStateWithLifecycle()
                        val currencyFilter by viewModel.currencyFilter.collectAsStateWithLifecycle()
                        val spendingInsights by viewModel.spendingInsights.collectAsStateWithLifecycle()
                        AnalyticsScreen(
                            metrics = metrics,
                            granularity = granularity,
                            customDateRange = customRange,
                            filteredTransactions = filteredTxs,
                            accounts = accounts,
                            transfers = transfers,
                            accountFilterId = accountFilterId,
                            currencyFilter = currencyFilter,
                            currencyManager = viewModel.currencyManager,
                            onSelectGranularity = viewModel::setAnalyticsGranularity,
                            onSelectCustomRange = viewModel::setCustomDateRange,
                            onClearCustomRange = { viewModel.setDateRangePreset(selectedPreset) },
                            onAccountFilterChange = viewModel::setAccountFilter,
                            onCurrencyFilterChange = viewModel::setCurrencyFilter,
                            onOpenAiAssistant = { navController.navigate(SpendWiseRoutes.ASSISTANT) },
                            spendingInsights = spendingInsights
                        )
                    }

                    composable(SpendWiseRoutes.BUDGETS) {
                        val metrics by viewModel.dashboardMetrics.collectAsStateWithLifecycle()
                        val goals by viewModel.goals.collectAsStateWithLifecycle()
                        BudgetsAndGoalsScreen(
                            budgetProgressList = metrics.budgetProgressList,
                            goals = goals,
                            categories = categories,
                            baseCurrency = baseCurrency,
                            defaultWarningPercent = profile?.budgetWarningPercent ?: 80,
                            currencyManager = viewModel.currencyManager,
                            onSaveBudget = viewModel::saveBudget,
                            onDeleteBudget = viewModel::deleteBudget,
                            onSaveGoal = viewModel::saveGoal,
                            onContributeGoal = viewModel::contributeToGoal,
                            onDeleteGoal = viewModel::deleteGoal
                        )
                    }

                    composable(SpendWiseRoutes.PROFILE) {
                        val lastSyncMillis by viewModel.lastSyncMillis.collectAsStateWithLifecycle()
                        val lastAttemptedSyncMillis by viewModel.lastAttemptedSyncMillis.collectAsStateWithLifecycle()
                        val lastSyncError by viewModel.lastSyncError.collectAsStateWithLifecycle()
                        val exchangeRates by viewModel.exchangeRates.collectAsStateWithLifecycle()
                        ProfileScreen(
                            profile = profile,
                            isOnline = isOnline,
                            pendingOps = pendingOps,
                            syncState = syncState,
                            lastSyncMillis = lastSyncMillis,
                            lastAttemptedSyncMillis = lastAttemptedSyncMillis,
                            lastSyncErrorMessage = lastSyncError,
                            exchangeRates = exchangeRates,
                            activeAccountsCount = accounts.count { !it.archived && !it.deleted },
                            pendingReviewCount = pendingReviewCount,
                            failedSyncCount = failedSyncCount,
                            onSelectCurrency = { code -> viewModel.updatePreferences(baseCurrency = code) },
                            onSelectTheme = { mode -> viewModel.updatePreferences(themeMode = mode) },
                            onSelectLanguage = { lang -> viewModel.updatePreferences(language = lang) },
                            onUpdateWarningThreshold = { pct -> viewModel.updatePreferences(budgetWarningPercent = pct) },
                            onToggleAiConsent = { granted -> viewModel.updatePreferences(aiConsentGranted = granted) },
                            onOpenAiAssistant = { navController.navigate(SpendWiseRoutes.ASSISTANT) },
                            onOpenAccounts = { navController.navigate(SpendWiseRoutes.ACCOUNTS) },
                            onOpenTransfer = { navController.navigate(SpendWiseRoutes.TRANSFER) },
                            onOpenCurrencies = { navController.navigate(SpendWiseRoutes.CURRENCIES) },
                            onOpenNotifications = { navController.navigate(SpendWiseRoutes.NOTIFICATIONS) },
                            onOpenSmartReader = { navController.navigate(SpendWiseRoutes.SMART_DETECTION) },
                            onOpenDetectedReview = { navController.navigate(SpendWiseRoutes.DETECTED_REVIEW) },
                            onOpenToolsHub = { navController.navigate(SpendWiseRoutes.TOOLS_HUB) },
                            onOpenSecurity = { navController.navigate(SpendWiseRoutes.SECURITY) },
                            onOpenImportExport = { navController.navigate(SpendWiseRoutes.IMPORT_EXPORT) },
                            onOpenAbout = { navController.navigate(SpendWiseRoutes.ABOUT) },
                            onSyncLinkedProfile = viewModel::syncAuthProfileAfterLink,
                            onShowMessage = viewModel::emitEvent,
                            onSyncNow = viewModel::triggerManualSync,
                            onRetryFailedSync = viewModel::retryFailedSync,
                            onRefreshRates = viewModel::refreshExchangeRates,
                            onSignOut = {
                                signOutUser(
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    beforeSignOut = { viewModel.clearLocalOnSignOut() },
                                    onSignOutComplete = onSignedOut
                                )
                            },
                            onDeleteAccount = {
                                viewModel.deleteAccount(onDeleted = onSignedOut)
                            },
                            isAdmin = adminClaimInfo.isAdmin,
                            isAdminVerifying = adminClaimInfo.isVerifying || !adminClaimInfo.verified,
                            userRoleLabel = if (adminClaimInfo.isAdmin) "Super Admin" else "Standard User",
                            onOpenAdminPanel = { navController.navigate(SpendWiseRoutes.ADMIN_PANEL) },
                            onRefreshClaims = viewModel::refreshAdminClaims
                        )
                    }

                    composable(SpendWiseRoutes.TRANSACTIONS) {
                        val pagedTxs by viewModel.pagedTransactions.collectAsStateWithLifecycle()
                        val filteredTxs by viewModel.filteredTransactions.collectAsStateWithLifecycle()
                        val availableCurrencies by viewModel.availableCurrencies.collectAsStateWithLifecycle()
                        val recurringList by viewModel.recurringTransactions.collectAsStateWithLifecycle()
                        val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
                        val typeFilter by viewModel.typeFilter.collectAsStateWithLifecycle()
                        val categoryFilterId by viewModel.categoryFilterId.collectAsStateWithLifecycle()
                        val accountFilterId by viewModel.accountFilterId.collectAsStateWithLifecycle()
                        val currencyFilter by viewModel.currencyFilter.collectAsStateWithLifecycle()
                        TransactionsScreen(
                            transactions = pagedTxs,
                            recurringList = recurringList,
                            categories = categories,
                            accounts = accounts,
                            baseCurrency = baseCurrency,
                            searchQuery = searchQuery,
                            typeFilter = typeFilter,
                            categoryFilterId = categoryFilterId,
                            accountFilterId = accountFilterId,
                            currencyFilter = currencyFilter,
                            currencyManager = viewModel.currencyManager,
                            onSearchChange = viewModel::setSearchQuery,
                            onTypeFilterChange = viewModel::setTypeFilter,
                            onCategoryFilterChange = viewModel::setCategoryFilter,
                            onAccountFilterChange = viewModel::setAccountFilter,
                            onCurrencyFilterChange = viewModel::setCurrencyFilter,
                            onEditTransaction = { tx ->
                                editingTx = tx
                                showTxSheet = true
                            },
                            onAddTransaction = {
                                editingTx = null
                                sheetDefaultType = TransactionType.EXPENSE
                                sheetDefaultAccountId = accountFilterId
                                    ?: accounts.firstOrNull { !it.archived }?.id
                                    ?: DEFAULT_ACCOUNT_ID
                                showTxSheet = true
                            },
                            onToggleRecurring = viewModel::toggleRecurring,
                            onBack = { navController.popBackStack() },
                            totalTransactionCount = filteredTxs.size,
                            hasMoreTransactions = pagedTxs.size < filteredTxs.size,
                            availableCurrencies = availableCurrencies,
                            onLoadMore = viewModel::loadMoreTransactions
                        )
                    }

                    composable(SpendWiseRoutes.ASSISTANT) {
                        val aiState by viewModel.aiState.collectAsStateWithLifecycle()
                        AiAssistantScreen(
                            aiState = aiState,
                            isOnline = isOnline,
                            consentGranted = profile?.aiConsentGranted == true,
                            onToggleConsent = { granted -> viewModel.updatePreferences(aiConsentGranted = granted) },
                            onSendQuestion = viewModel::sendAiMessage,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.ACCOUNTS) {
                        val accountSummaries by viewModel.accountSummaries.collectAsStateWithLifecycle()
                        AccountsListScreen(
                            accountSummaries = accountSummaries,
                            baseCurrency = baseCurrency,
                            currencyManager = viewModel.currencyManager,
                            onOpenAccountDetails = { id -> navController.navigate(SpendWiseRoutes.accountDetails(id)) },
                            onAddAccount = { navController.navigate(SpendWiseRoutes.ACCOUNT_ADD) },
                            onOpenTransfer = { navController.navigate(SpendWiseRoutes.TRANSFER) },
                            onToggleArchive = viewModel::setAccountArchived,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.ACCOUNT_ADD) {
                        AddEditAccountScreen(
                            existingAccount = null,
                            defaultCurrency = baseCurrency,
                            onSave = { existingId, name, type, initBal, cur, icon, color, inst, desc, lowThresh ->
                                viewModel.saveAccount(
                                    existingId = existingId,
                                    name = name,
                                    type = type,
                                    initialBalance = initBal,
                                    currency = cur,
                                    iconKey = icon,
                                    colorHex = color,
                                    institutionName = inst,
                                    description = desc,
                                    lowBalanceThreshold = lowThresh
                                ) {
                                    navController.popBackStack()
                                }
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(
                        route = SpendWiseRoutes.ACCOUNT_EDIT,
                        arguments = listOf(navArgument("accountId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val accId = backStackEntry.arguments?.getString("accountId").orEmpty()
                        val existing = accounts.firstOrNull { it.id == accId }
                        AddEditAccountScreen(
                            existingAccount = existing,
                            defaultCurrency = baseCurrency,
                            onSave = { existingId, name, type, initBal, cur, icon, color, inst, desc, lowThresh ->
                                viewModel.saveAccount(
                                    existingId = existingId,
                                    name = name,
                                    type = type,
                                    initialBalance = initBal,
                                    currency = cur,
                                    iconKey = icon,
                                    colorHex = color,
                                    institutionName = inst,
                                    description = desc,
                                    lowBalanceThreshold = lowThresh
                                ) {
                                    navController.popBackStack()
                                }
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(
                        route = SpendWiseRoutes.ACCOUNT_DETAILS,
                        arguments = listOf(navArgument("accountId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val accountSummaries by viewModel.accountSummaries.collectAsStateWithLifecycle()
                        val allTransactions by viewModel.transactions.collectAsStateWithLifecycle()
                        val transfers by viewModel.transfers.collectAsStateWithLifecycle()
                        val accId = backStackEntry.arguments?.getString("accountId").orEmpty()
                        val summary = accountSummaries.firstOrNull { it.account.id == accId }
                        val accTxs = remember(allTransactions, accId) {
                            allTransactions.filter { !it.deleted && it.accountId == accId }
                        }
                        val accTransfers = remember(transfers, accId) {
                            transfers.filter { !it.deleted && (it.fromAccountId == accId || it.toAccountId == accId) }
                        }
                        AccountDetailsScreen(
                            summary = summary,
                            allAccounts = accounts,
                            accountTransactions = accTxs,
                            accountTransfers = accTransfers,
                            baseCurrency = baseCurrency,
                            currencyManager = viewModel.currencyManager,
                            onAddTransaction = { targetAccId ->
                                editingTx = null
                                sheetDefaultType = TransactionType.EXPENSE
                                sheetDefaultAccountId = targetAccId
                                showTxSheet = true
                            },
                            onTransfer = { navController.navigate(SpendWiseRoutes.TRANSFER) },
                            onEditAccount = { targetId -> navController.navigate(SpendWiseRoutes.accountEdit(targetId)) },
                            onToggleArchive = viewModel::setAccountArchived,
                            onDeleteAccountSafely = viewModel::deleteAccountSafely,
                            onEditTransaction = { tx ->
                                editingTx = tx
                                showTxSheet = true
                            },
                            onDeleteTransfer = viewModel::deleteTransfer,
                            onReconcileAdjustment = viewModel::recordReconciliationAdjustment,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.TRANSFER) {
                        val accountSummaries by viewModel.accountSummaries.collectAsStateWithLifecycle()
                        val transfers by viewModel.transfers.collectAsStateWithLifecycle()
                        TransferScreen(
                            accountSummaries = accountSummaries,
                            transfers = transfers,
                            currencyManager = viewModel.currencyManager,
                            onCreateTransfer = viewModel::createTransfer,
                            onDeleteTransfer = viewModel::deleteTransfer,
                            onAddAccount = { navController.navigate(SpendWiseRoutes.ACCOUNT_ADD) },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.CURRENCIES) {
                        val exchangeRates by viewModel.exchangeRates.collectAsStateWithLifecycle()
                        CurrencySelectionScreen(
                            baseCurrency = baseCurrency,
                            exchangeRates = exchangeRates,
                            currencyManager = viewModel.currencyManager,
                            onSelectBaseCurrency = { code -> viewModel.updatePreferences(baseCurrency = code) },
                            onSetManualRate = viewModel::setManualExchangeRate,
                            onClearManualRate = viewModel::clearManualExchangeRate,
                            onRefreshRates = viewModel::refreshExchangeRates,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.NOTIFICATIONS) {
                        val notificationLogs by viewModel.notificationLogs.collectAsStateWithLifecycle()
                        NotificationSettingsScreen(
                            settings = notificationSettings,
                            logs = notificationLogs,
                            baseCurrency = baseCurrency,
                            pendingReviewCount = pendingReviewCount,
                            onOpenSmartReader = { navController.navigate(SpendWiseRoutes.SMART_DETECTION) },
                            onOpenDetectedReview = { navController.navigate(SpendWiseRoutes.DETECTED_REVIEW) },
                            onUpdateSettings = viewModel::updateNotificationSettings,
                            onCheckAlertsNow = viewModel::checkSmartAlertsNow,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.SMART_DETECTION) {
                        val sources by viewModel.notificationSources.collectAsStateWithLifecycle()
                        val templates by viewModel.bankParserTemplates.collectAsStateWithLifecycle()
                        SmartDetectionScreen(
                            settings = notificationSettings,
                            sources = sources,
                            accounts = accounts,
                            pendingReviewCount = pendingReviewCount,
                            bankParserTemplates = templates,
                            prefillSharedText = incomingSharedBankText,
                            onConsumePrefillSharedText = onConsumeSharedBankText,
                            onIngestAlertText = viewModel::ingestBankAlertText,
                            onSaveTemplate = viewModel::saveBankParserTemplate,
                            onDeleteTemplate = viewModel::deleteBankParserTemplate,
                            onWipeLocalReaderData = viewModel::wipeLocalBankReaderData,
                            onUpdateSettings = viewModel::updateNotificationSettings,
                            onToggleSource = viewModel::toggleNotificationSource,
                            onSetSourceDefaultAccount = viewModel::setSourceDefaultAccount,
                            onAddCustomSource = viewModel::addCustomNotificationSource,
                            onOpenReviewScreen = { navController.navigate(SpendWiseRoutes.DETECTED_REVIEW) },
                            onOpenPostNotificationsSettings = { navController.navigate(SpendWiseRoutes.NOTIFICATIONS) },
                            onOpenSourceMapping = { navController.navigate(SpendWiseRoutes.SOURCE_MAPPING) },
                            onOpenTestCenter = { navController.navigate(SpendWiseRoutes.READER_TEST_CENTER) },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.DETECTED_REVIEW) {
                        val detected by viewModel.detectedTransactions.collectAsStateWithLifecycle()
                        val ctx = LocalContext.current
                        DetectedTransactionsReviewScreen(
                            detectedItems = detected,
                            accounts = accounts,
                            categories = categories,
                            currencyManager = viewModel.currencyManager,
                            onApprove = viewModel::approveDetectedTransaction,
                            onReject = viewModel::rejectDetectedTransaction,
                            onMarkDuplicate = viewModel::markDetectedDuplicate,
                            onDelete = viewModel::deleteDetectedTransaction,
                            onOpenReaderSettings = { navController.navigate(SpendWiseRoutes.SMART_DETECTION) },
                            onExportReviewHistory = { viewModel.exportReviewHistoryCsv(ctx) },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.SOURCE_MAPPING) {
                        val sources by viewModel.notificationSources.collectAsStateWithLifecycle()
                        val detected by viewModel.detectedTransactions.collectAsStateWithLifecycle()
                        val smsMappings by viewModel.smsSenderMappings.collectAsStateWithLifecycle()
                        NotificationSourceMappingScreen(
                            sources = sources,
                            accounts = accounts,
                            detectedTransactions = detected,
                            smsSenderMappings = smsMappings,
                            onBack = { navController.popBackStack() },
                            onSaveSource = viewModel::saveNotificationSourceFull,
                            onToggleSource = { src, enabled -> viewModel.toggleNotificationSource(src.packageName, enabled) },
                            onDeleteSource = viewModel::deleteNotificationSourceMapping,
                            onSaveSmsMapping = viewModel::saveSmsSenderMapping,
                            onToggleSmsMapping = { mapping, enabled -> viewModel.toggleSmsSenderMapping(mapping.id, enabled) },
                            onDeleteSmsMapping = viewModel::deleteSmsSenderMapping,
                            onOpenTestCenter = { navController.navigate(SpendWiseRoutes.READER_TEST_CENTER) }
                        )
                    }

                    composable(SpendWiseRoutes.ADMIN_PANEL) {
                        AdminPanelScreen(
                            currentUid = currentUserId,
                            currentEmail = profile?.email ?: Firebase.auth.currentUser?.email.orEmpty(),
                            claimInfo = adminClaimInfo,
                            users = adminUsers,
                            systemConfig = systemConfig,
                            announcements = announcements,
                            auditLogs = adminAuditLogs,
                            emailDeliveryLogs = emailDeliveryLogs,
                            onBack = { navController.popBackStack() },
                            onRefreshClaims = viewModel::refreshAdminClaims,
                            onShowMessage = viewModel::emitEvent,
                            onUpdateUserStatus = viewModel::updateAdminUserStatus,
                            onUpdateUserNote = viewModel::updateAdminUserNote,
                            onSendPasswordReset = viewModel::sendAdminPasswordReset,
                            onDeleteDirectoryUser = viewModel::deleteAdminDirectoryUser,
                            onSaveSystemConfig = viewModel::saveAdminSystemConfig,
                            onSaveAnnouncement = viewModel::saveAdminAnnouncement,
                            onDeleteAnnouncement = viewModel::deleteAdminAnnouncement
                        )
                    }

                    composable(SpendWiseRoutes.READER_TEST_CENTER) {
                        val sources by viewModel.notificationSources.collectAsStateWithLifecycle()
                        val diagnostics by viewModel.readerDiagnostics.collectAsStateWithLifecycle()
                        val lastTest by viewModel.lastDiagnosticTestResult.collectAsStateWithLifecycle()
                        NotificationTestCenterScreen(
                            sources = sources,
                            diagnostics = diagnostics,
                            lastTestResult = lastTest,
                            onBack = { navController.popBackStack() },
                            onRunDiagnosticTest = viewModel::runReaderDiagnosticTest,
                            onOpenSourceMapping = { navController.navigate(SpendWiseRoutes.SOURCE_MAPPING) },
                            onClearDiagnostics = viewModel::clearReaderDiagnostics
                        )
                    }

                    composable(SpendWiseRoutes.PRIVACY_CENTER) {
                        val sources by viewModel.notificationSources.collectAsStateWithLifecycle()
                        val ctx = LocalContext.current
                        PrivacyCenterScreen(
                            sources = sources,
                            smartDetectionEnabled = notificationSettings?.smartDetectionEnabled ?: false,
                            aiConsentGranted = profile?.aiConsentGranted ?: false,
                            onBack = { navController.popBackStack() },
                            onToggleSmartDetection = { enabled ->
                                viewModel.updateNotificationSettings { it.copy(smartDetectionEnabled = enabled) }
                            },
                            onToggleAiConsent = { granted ->
                                viewModel.updatePreferences(aiConsentGranted = granted)
                            },
                            onOpenSourceMapping = { navController.navigate(SpendWiseRoutes.SOURCE_MAPPING) },
                            onOpenTestCenter = { navController.navigate(SpendWiseRoutes.READER_TEST_CENTER) },
                            onExportReviewHistory = { viewModel.exportReviewHistoryCsv(ctx) },
                            onWipeReaderHistory = viewModel::wipeLocalBankReaderData
                        )
                    }

                    composable(SpendWiseRoutes.TOOLS_HUB) {
                        val customCategories by viewModel.customCategories.collectAsStateWithLifecycle()
                        ToolsHubScreen(
                            financeProfiles = financeProfiles,
                            activeProfileId = activeProfileId,
                            customCategories = customCategories,
                            allCategories = categories,
                            dashboardVisibility = dashboardVisibility,
                            baseCurrency = baseCurrency,
                            onSelectProfile = viewModel::selectFinanceProfile,
                            onSaveProfile = viewModel::saveFinanceProfile,
                            onDeleteProfile = viewModel::deleteFinanceProfile,
                            onUpdateCategory = viewModel::updateCustomCategory,
                            onDeleteCategorySafely = viewModel::deleteCustomCategorySafely,
                            onUpdateDashboardVisibility = viewModel::updateDashboardVisibility,
                            onOpenSubscriptions = { navController.navigate(SpendWiseRoutes.SUBSCRIPTIONS) },
                            onOpenDebts = { navController.navigate(SpendWiseRoutes.DEBTS) },
                            onOpenCalendar = { navController.navigate(SpendWiseRoutes.CALENDAR) },
                            onOpenNetWorth = { navController.navigate(SpendWiseRoutes.NET_WORTH) },
                            onOpenImportExport = { navController.navigate(SpendWiseRoutes.IMPORT_EXPORT) },
                            onOpenSecurity = { navController.navigate(SpendWiseRoutes.SECURITY) },
                            onOpenBankReader = { navController.navigate(SpendWiseRoutes.SMART_DETECTION) },
                            onOpenAccounts = { navController.navigate(SpendWiseRoutes.ACCOUNTS) },
                            onOpenSourceMapping = { navController.navigate(SpendWiseRoutes.SOURCE_MAPPING) },
                            onOpenTestCenter = { navController.navigate(SpendWiseRoutes.READER_TEST_CENTER) },
                            onOpenPrivacyCenter = { navController.navigate(SpendWiseRoutes.PRIVACY_CENTER) },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.SUBSCRIPTIONS) {
                        val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
                        val recurringList by viewModel.recurringTransactions.collectAsStateWithLifecycle()
                        val recurringCandidates by viewModel.recurringCandidates.collectAsStateWithLifecycle()
                        SubscriptionsAndRecurringScreen(
                            subscriptions = subscriptions,
                            recurringList = recurringList,
                            accounts = accounts,
                            categories = categories,
                            baseCurrency = baseCurrency,
                            currencyManager = viewModel.currencyManager,
                            onSaveSubscription = viewModel::saveSubscription,
                            onSetSubscriptionStatus = viewModel::setSubscriptionStatus,
                            onDeleteSubscription = viewModel::deleteSubscription,
                            onSaveRecurring = viewModel::saveRecurringRule,
                            onToggleRecurring = viewModel::toggleRecurring,
                            onDeleteRecurring = viewModel::deleteRecurringRule,
                            recurringCandidates = recurringCandidates,
                            onConfirmRecurringCandidate = viewModel::confirmRecurringCandidate,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.DEBTS) {
                        val debts by viewModel.debts.collectAsStateWithLifecycle()
                        val debtPayments by viewModel.debtPayments.collectAsStateWithLifecycle()
                        DebtManagerScreen(
                            debts = debts,
                            debtPayments = debtPayments,
                            accounts = accounts,
                            baseCurrency = baseCurrency,
                            currencyManager = viewModel.currencyManager,
                            onSaveDebt = viewModel::saveDebt,
                            onRecordPayment = viewModel::recordDebtPayment,
                            onDeleteDebt = viewModel::deleteDebt,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.CALENDAR) {
                        val txs by viewModel.transactions.collectAsStateWithLifecycle()
                        val recurringList by viewModel.recurringTransactions.collectAsStateWithLifecycle()
                        val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
                        val debts by viewModel.debts.collectAsStateWithLifecycle()
                        FinancialCalendarScreen(
                            transactions = txs,
                            recurringList = recurringList,
                            subscriptions = subscriptions,
                            debts = debts,
                            baseCurrency = baseCurrency,
                            currencyManager = viewModel.currencyManager,
                            onEditTransaction = { tx ->
                                editingTx = tx
                                showTxSheet = true
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.NET_WORTH) {
                        val netWorthSummary by viewModel.netWorthSummary.collectAsStateWithLifecycle()
                        val netWorthItems by viewModel.netWorthItems.collectAsStateWithLifecycle()
                        NetWorthScreen(
                            summary = netWorthSummary,
                            items = netWorthItems,
                            baseCurrency = baseCurrency,
                            currencyManager = viewModel.currencyManager,
                            onSaveItem = viewModel::saveNetWorthItem,
                            onDeleteItem = viewModel::deleteNetWorthItem,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.IMPORT_EXPORT) {
                        DataImportExportScreen(
                            accounts = accounts,
                            baseCurrency = baseCurrency,
                            currencyManager = viewModel.currencyManager,
                            onExportCsvIntent = viewModel::buildFilteredCsvIntent,
                            onExportExcelContent = viewModel::buildExcelWorkbookString,
                            onExportPdfIntent = viewModel::buildFilteredPdfIntent,
                            onBuildJsonBackup = viewModel::buildFullJsonBackupString,
                            onRestoreJsonBackup = viewModel::restoreFullJsonBackup,
                            onParseCsvPreview = viewModel::parseCsvImportPreview,
                            onCommitCsvImport = viewModel::commitCsvImportRows,
                            onShowMessage = viewModel::emitEvent,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.SECURITY) {
                        SecuritySettingsScreen(
                            securityPrefs = securityPrefs,
                            onSavePin = viewModel::setupPinLock,
                            onDisableAppLock = viewModel::disableAppLock,
                            onToggleBiometric = viewModel::setBiometricEnabled,
                            onSelectAutoLockTimeout = viewModel::setAutoLockTimeout,
                            onLockNow = viewModel::lockNow,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(SpendWiseRoutes.ABOUT) {
                        AboutSpendWiseScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }

        if (showTxSheet) {
            AddEditTransactionSheet(
                initialTransaction = editingTx,
                initialType = sheetDefaultType,
                initialAccountId = sheetDefaultAccountId,
                defaultCurrency = baseCurrency,
                accounts = accounts,
                categories = categories,
                currencyManager = viewModel.currencyManager,
                onDismiss = { showTxSheet = false },
                onSave = { existingId, type, amount, currency, catId, catName, note, method, receipt, dateMillis, isRec, freq, accountId, customDays ->
                    viewModel.saveTransaction(
                        existingId = existingId,
                        type = type,
                        amount = amount,
                        currency = currency,
                        categoryId = catId,
                        categoryName = catName,
                        note = note,
                        paymentMethod = method,
                        receiptUri = receipt,
                        transactionDateMillis = dateMillis,
                        isRecurring = isRec,
                        recurrenceFrequency = freq,
                        accountId = accountId,
                        customIntervalDays = customDays
                    )
                },
                onDelete = viewModel::deleteTransaction,
                onAddCustomCategory = viewModel::addCustomCategory,
                onScanReceipt = viewModel::scanReceiptUri
            )
        }

        if (showGlobalSearch) {
            val txs by viewModel.transactions.collectAsStateWithLifecycle()
            val budgets by viewModel.budgets.collectAsStateWithLifecycle()
            val subs by viewModel.subscriptions.collectAsStateWithLifecycle()
            val debts by viewModel.debts.collectAsStateWithLifecycle()
            GlobalSearchDialog(
                transactions = txs,
                accounts = accounts,
                budgets = budgets,
                subscriptions = subs,
                debts = debts,
                currencyManager = viewModel.currencyManager,
                onOpenAccount = { id -> navController.navigate(SpendWiseRoutes.accountDetails(id)) },
                onEditTransaction = { tx ->
                    editingTx = tx
                    showTxSheet = true
                },
                onOpenSubscriptions = { navController.navigate(SpendWiseRoutes.SUBSCRIPTIONS) },
                onOpenDebts = { navController.navigate(SpendWiseRoutes.DEBTS) },
                onDismiss = { showGlobalSearch = false }
            )
        }

        if (isAppLocked && securityPrefs.isAppLockEnabled) {
            AppLockOverlayScreen(
                securityPrefs = securityPrefs,
                onVerifyPin = viewModel::verifyPinAndUnlock,
                onBiometricUnlocked = viewModel::unlockViaBiometric,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Suspended account gate (never locks out verified administrators)
        if (!adminClaimInfo.isAdmin && ownDirectoryEntry?.accountStatus == "suspended") {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = {},
                title = { androidx.compose.material3.Text("Account Suspended") },
                text = {
                    androidx.compose.material3.Text(
                        ownDirectoryEntry?.suspendedReason?.ifBlank {
                            "Your account has been suspended by an administrator. Contact support for assistance."
                        } ?: "Your account has been suspended by an administrator."
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            signOutUser(
                                credentialManager = credentialManager,
                                scope = scope,
                                beforeSignOut = { viewModel.clearLocalOnSignOut() },
                                onSignOutComplete = onSignedOut
                            )
                        }
                    ) {
                        androidx.compose.material3.Text("Sign Out")
                    }
                }
            )
        }

        // Forced first-login password change gate (e.g. initial bootstrap admin temporary password)
        val mustChangePwd = adminClaimInfo.mustChangePassword || ownDirectoryEntry?.mustChangePassword == true
        if (mustChangePwd && ownDirectoryEntry?.accountStatus != "suspended") {
            var newPwd by remember { mutableStateOf("") }
            var confirmPwd by remember { mutableStateOf("") }
            var pwdErr by remember { mutableStateOf<String?>(null) }
            var savingPwd by remember { mutableStateOf(false) }

            androidx.compose.material3.AlertDialog(
                onDismissRequest = {},
                title = { androidx.compose.material3.Text("Password Change Required") },
                text = {
                    androidx.compose.foundation.layout.Column(
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                    ) {
                        androidx.compose.material3.Text(
                            "For security, please replace your temporary password with a new strong password (at least 10 characters with letters and numbers)."
                        )
                        androidx.compose.material3.OutlinedTextField(
                            value = newPwd,
                            onValueChange = { newPwd = it; pwdErr = null },
                            label = { androidx.compose.material3.Text("New Password") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        androidx.compose.material3.OutlinedTextField(
                            value = confirmPwd,
                            onValueChange = { confirmPwd = it; pwdErr = null },
                            label = { androidx.compose.material3.Text("Confirm New Password") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (pwdErr != null) {
                            androidx.compose.material3.Text(
                                text = pwdErr.orEmpty(),
                                color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.Button(
                        enabled = !savingPwd,
                        onClick = {
                            val hasLetter = newPwd.any { it.isLetter() }
                            val hasDigit = newPwd.any { it.isDigit() }
                            when {
                                newPwd.length < 10 || !hasLetter || !hasDigit ->
                                    pwdErr = "Use 10+ characters including letters and numbers."
                                newPwd != confirmPwd ->
                                    pwdErr = "Passwords do not match."
                                else -> {
                                    savingPwd = true
                                    viewModel.completeForcedPasswordChange(newPwd) { ok, err ->
                                        savingPwd = false
                                        if (!ok) pwdErr = err ?: "Could not update password."
                                    }
                                }
                            }
                        }
                    ) {
                        androidx.compose.material3.Text(if (savingPwd) "Saving..." else "Update Password")
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            signOutUser(
                                credentialManager = credentialManager,
                                scope = scope,
                                beforeSignOut = { viewModel.clearLocalOnSignOut() },
                                onSignOutComplete = onSignedOut
                            )
                        }
                    ) {
                        androidx.compose.material3.Text("Sign Out")
                    }
                }
            )
        }
        }
    }
}

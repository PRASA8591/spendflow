package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.BusinessCenter
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Wallet
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.currency.CurrencyManager
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import com.example.data.model.AccountType
import com.example.data.model.AccountLedgerSummary
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DateFormatters
import com.example.data.model.FinancialIntelligenceEngine
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import com.example.ui.components.EmptyFinanceState
import com.example.ui.components.TransactionRowCard
import com.example.ui.theme.JetBrainsMonoFontFamily

val accountPaletteHexes = listOf(
    "#10B981",
    "#0EA5E9",
    "#F59E0B",
    "#8B5CF6",
    "#EC4899",
    "#EF4444",
    "#14B8A6",
    "#6366F1"
)

val accountIconChoices = listOf(
    "bank" to "Bank",
    "savings" to "Savings",
    "current" to "Checking",
    "cash" to "Cash",
    "wallet" to "Wallet",
    "paypal" to "PayPal",
    "card" to "Card",
    "custom" to "Custom"
)

fun accountIconFor(iconKeyOrType: String): ImageVector = when (iconKeyOrType.lowercase()) {
    "bank" -> Icons.Rounded.AccountBalance
    "savings" -> Icons.Rounded.Savings
    "current", "business" -> Icons.Rounded.BusinessCenter
    "cash", "cash_wallet" -> Icons.Rounded.Payments
    "wallet", "digital_wallet", "paypal" -> Icons.Rounded.AccountBalanceWallet
    "card", "credit_card" -> Icons.Rounded.CreditCard
    else -> Icons.Rounded.Wallet
}

fun parseAccountColor(colorHex: String?, fallback: Color = Color(0xFF10B981)): Color {
    if (colorHex.isNullOrBlank()) return fallback
    return runCatching { Color(android.graphics.Color.parseColor(colorHex)) }.getOrDefault(fallback)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsListScreen(
    accountSummaries: List<AccountLedgerSummary>,
    baseCurrency: String,
    currencyManager: CurrencyManager,
    onOpenAccountDetails: (String) -> Unit,
    onAddAccount: () -> Unit,
    onOpenTransfer: () -> Unit,
    onToggleArchive: (String, Boolean) -> Unit,
    onBack: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var tabIndex by remember { mutableIntStateOf(0) } // 0 = Active, 1 = Archived

    val filtered = remember(accountSummaries, searchQuery, tabIndex) {
        accountSummaries.filter { summary ->
            val matchesArchive = if (tabIndex == 0) !summary.account.archived else summary.account.archived
            val matchesQuery = searchQuery.isBlank() ||
                summary.account.name.contains(searchQuery, ignoreCase = true) ||
                summary.account.currency.contains(searchQuery, ignoreCase = true) ||
                (summary.account.institutionName?.contains(searchQuery, ignoreCase = true) == true)
            matchesArchive && matchesQuery
        }
    }

    val activeTotalInBase = remember(accountSummaries) {
        accountSummaries
            .filter { !it.account.archived }
            .sumOf { it.currentBalanceInBase }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("My Accounts") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenTransfer,
                        modifier = Modifier.testTag("accounts_transfer_button")
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, contentDescription = "Transfer Money")
                    }
                    IconButton(
                        onClick = onAddAccount,
                        modifier = Modifier.testTag("accounts_add_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add Account")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF07231F), Color(0xFF0E453A))
                                )
                            )
                            .padding(18.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Total Active Account Wealth ($baseCurrency)",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color(0xFFA7F3D0)
                            )
                            Text(
                                text = currencyManager.format(activeTotalInBase, baseCurrency),
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.headlineLarge,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = onAddAccount,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF10B981),
                                        contentColor = Color(0xFF061311)
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Add Account", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = onOpenTransfer,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, Color(0xFF34D399)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFA7F3D0)),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Transfer", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search account name, bank, currency…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("accounts_search_input")
                )
            }

            item {
                val activeCount = accountSummaries.count { !it.account.archived }
                val archivedCount = accountSummaries.count { it.account.archived }
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = tabIndex == 0,
                        onClick = { tabIndex = 0 },
                        shape = SegmentedButtonDefaults.itemShape(0, 2)
                    ) { Text("Active ($activeCount)") }
                    SegmentedButton(
                        selected = tabIndex == 1,
                        onClick = { tabIndex = 1 },
                        shape = SegmentedButtonDefaults.itemShape(1, 2)
                    ) { Text("Archived ($archivedCount)") }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyFinanceState(
                        title = if (tabIndex == 0) "No active accounts found" else "No archived accounts",
                        subtitle = if (tabIndex == 0) {
                            "Create your first bank account, cash wallet, or card to track balances cleanly."
                        } else {
                            "Archived accounts preserve transaction history while staying out of active totals."
                        },
                        actionLabel = if (tabIndex == 0) "Add Account" else null,
                        onAction = if (tabIndex == 0) onAddAccount else null
                    )
                }
            } else {
                items(filtered, key = { it.account.id }) { summary ->
                    AccountLedgerCard(
                        summary = summary,
                        baseCurrency = baseCurrency,
                        currencyManager = currencyManager,
                        onClick = { onOpenAccountDetails(summary.account.id) },
                        onToggleArchive = {
                            onToggleArchive(summary.account.id, !summary.account.archived)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountLedgerCard(
    summary: AccountLedgerSummary,
    baseCurrency: String,
    currencyManager: CurrencyManager,
    onClick: () -> Unit,
    onToggleArchive: () -> Unit
) {
    val account = summary.account
    val accent = parseAccountColor(account.colorHex, MaterialTheme.colorScheme.primary)
    val typeLabel = AccountType.fromRaw(account.type).label
    val isLowBalance = account.lowBalanceThreshold != null &&
        summary.currentBalance <= account.lowBalanceThreshold &&
        !account.archived

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("account_card_${account.id}")
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = accountIconFor(account.iconKey),
                    contentDescription = account.name,
                    tint = accent,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = account.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isLowBalance) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = "Low balance warning",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Text(
                    text = buildString {
                        append(typeLabel)
                        append(" • ")
                        append(account.currency)
                        if (!account.institutionName.isNullOrBlank()) {
                            append(" • ")
                            append(account.institutionName)
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = currencyManager.format(summary.currentBalance, account.currency),
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (summary.currentBalance < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                if (!account.currency.equals(baseCurrency, ignoreCase = true)) {
                    Text(
                        text = "≈ ${currencyManager.format(summary.currentBalanceInBase, baseCurrency)}",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = onToggleArchive,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (account.archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                    contentDescription = if (account.archived) "Restore account" else "Archive account",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditAccountScreen(
    existingAccount: FinancialAccountEntity?,
    defaultCurrency: String,
    onSave: (
        existingId: String?,
        name: String,
        type: AccountType,
        initialBalance: Double,
        currency: String,
        iconKey: String,
        colorHex: String,
        institutionName: String?,
        description: String?,
        lowBalanceThreshold: Double?
    ) -> Unit,
    onBack: () -> Unit
) {
    var name by remember { mutableStateOf(existingAccount?.name ?: "") }
    var selectedType by remember {
        mutableStateOf(existingAccount?.let { AccountType.fromRaw(it.type) } ?: AccountType.BANK)
    }
    var balanceText by remember {
        mutableStateOf(existingAccount?.initialBalance?.toString() ?: "0.0")
    }
    var selectedCurrency by remember {
        mutableStateOf(existingAccount?.currency ?: defaultCurrency)
    }
    var selectedIconKey by remember {
        mutableStateOf(existingAccount?.iconKey ?: selectedType.defaultIconKey)
    }
    var selectedColorHex by remember {
        mutableStateOf(existingAccount?.colorHex ?: accountPaletteHexes.first())
    }
    var institutionName by remember { mutableStateOf(existingAccount?.institutionName ?: "") }
    var description by remember { mutableStateOf(existingAccount?.description ?: "") }
    var lowThresholdText by remember {
        mutableStateOf(existingAccount?.lowBalanceThreshold?.toString() ?: "")
    }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (existingAccount == null) "Add Account" else "Edit Account") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Account Name (e.g. BOC Savings)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("account_name_input")
            )

            Text("Account Type", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(AccountType.entries) { type ->
                    FilterChip(
                        selected = selectedType == type,
                        onClick = {
                            selectedType = type
                            if (existingAccount == null) {
                                selectedIconKey = type.defaultIconKey
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = accountIconFor(type.defaultIconKey),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(type.label) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = balanceText,
                    onValueChange = { balanceText = it },
                    label = { Text("Initial Balance") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("account_balance_input")
                )

                ExposedDropdownMenuBox(
                    expanded = showCurrencyMenu,
                    onExpandedChange = { showCurrencyMenu = it },
                    modifier = Modifier.weight(1f)
                ) {
                    OutlinedTextField(
                        value = selectedCurrency,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Currency") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showCurrencyMenu) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(
                        expanded = showCurrencyMenu,
                        onDismissRequest = { showCurrencyMenu = false }
                    ) {
                        SupportedCurrency.entries.forEach { cur ->
                            DropdownMenuItem(
                                text = { Text("${cur.code} (${cur.symbol})") },
                                onClick = {
                                    selectedCurrency = cur.code
                                    showCurrencyMenu = false
                                }
                            )
                        }
                    }
                }
            }

            Text("Account Icon", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(accountIconChoices) { (key, label) ->
                    FilterChip(
                        selected = selectedIconKey == key,
                        onClick = { selectedIconKey = key },
                        leadingIcon = {
                            Icon(accountIconFor(key), contentDescription = label, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(label) }
                    )
                }
            }

            Text("Account Color", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                accountPaletteHexes.forEach { hex ->
                    val swatch = parseAccountColor(hex)
                    val selected = selectedColorHex.equals(hex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .then(
                                if (selected) {
                                    Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                } else {
                                    Modifier
                                }
                            )
                            .clickable { selectedColorHex = hex }
                    )
                }
            }

            OutlinedTextField(
                value = institutionName,
                onValueChange = { institutionName = it },
                label = { Text("Institution / Bank Name (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = lowThresholdText,
                onValueChange = { lowThresholdText = it },
                label = { Text("Low Balance Alert Threshold (optional, in $selectedCurrency)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description / Notes (optional)") },
                maxLines = 3,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (validationError != null) {
                Text(
                    text = validationError ?: "",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Button(
                onClick = {
                    val trimmedName = name.trim()
                    val parsedBalance = balanceText.trim().toDoubleOrNull()
                    val parsedLowThreshold = lowThresholdText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                    when {
                        trimmedName.isBlank() -> validationError = "Account name is required."
                        parsedBalance == null || parsedBalance.isNaN() -> validationError = "Enter a valid initial balance."
                        lowThresholdText.isNotBlank() && (parsedLowThreshold == null || parsedLowThreshold < 0.0) ->
                            validationError = "Low balance alert threshold must be 0 or greater."
                        else -> {
                            onSave(
                                existingAccount?.id,
                                trimmedName,
                                selectedType,
                                parsedBalance,
                                selectedCurrency,
                                selectedIconKey,
                                selectedColorHex,
                                institutionName.trim().takeIf { it.isNotEmpty() },
                                description.trim().takeIf { it.isNotEmpty() },
                                parsedLowThreshold
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("save_account_button")
            ) {
                Text(
                    text = if (existingAccount == null) "Create Account" else "Update Account",
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountDetailsScreen(
    summary: AccountLedgerSummary?,
    allAccounts: List<FinancialAccountEntity>,
    accountTransactions: List<TransactionEntity>,
    accountTransfers: List<TransferEntity>,
    baseCurrency: String,
    currencyManager: CurrencyManager,
    onAddTransaction: (String) -> Unit,
    onTransfer: () -> Unit,
    onEditAccount: (String) -> Unit,
    onToggleArchive: (String, Boolean) -> Unit,
    onDeleteAccountSafely: (
        accountId: String,
        reassignToAccountId: String?,
        forceDeleteLinked: Boolean,
        onHistoryConflict: (Int, Int) -> Unit,
        onDeleted: () -> Unit
    ) -> Unit,
    onEditTransaction: (TransactionEntity) -> Unit,
    onDeleteTransfer: (String) -> Unit,
    onReconcileAdjustment: (accountId: String, currency: String, difference: Double, statementBalance: Double) -> Unit = { _, _, _, _ -> },
    onBack: () -> Unit
) {
    var historyConflict by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var selectedReassignId by remember { mutableStateOf<String?>(null) }
    var showSimpleDeleteConfirm by remember { mutableStateOf(false) }
    var showReconcileDialog by remember { mutableStateOf(false) }
    var statementBalanceInput by remember { mutableStateOf("") }

    if (summary == null) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Account Details") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text("Account not found or removed.")
            }
        }
        return
    }

    val account = summary.account
    val accent = parseAccountColor(account.colorHex, MaterialTheme.colorScheme.primary)
    val alternativeAccounts = allAccounts.filter { it.id != account.id && !it.deleted && !it.archived }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(account.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { onEditAccount(account.id) }) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit account")
                    }
                    if (account.id != DEFAULT_ACCOUNT_ID) {
                        IconButton(
                            onClick = { showSimpleDeleteConfirm = true },
                            modifier = Modifier.testTag("delete_account_trigger")
                        ) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = "Delete account",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(accent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = accountIconFor(account.iconKey),
                                    contentDescription = account.name,
                                    tint = accent,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = AccountType.fromRaw(account.type).label +
                                        (account.institutionName?.let { " • $it" } ?: ""),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = currencyManager.format(summary.currentBalance, account.currency),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                if (!account.currency.equals(baseCurrency, ignoreCase = true)) {
                                    Text(
                                        text = "≈ ${currencyManager.format(summary.currentBalanceInBase, baseCurrency)}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (!account.description.isNullOrBlank()) {
                            Text(
                                text = account.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onAddTransaction(account.id) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Log Entry")
                            }
                            OutlinedButton(
                                onClick = onTransfer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Transfer")
                            }
                            OutlinedButton(
                                onClick = {
                                    statementBalanceInput = String.format(java.util.Locale.US, "%.2f", summary.currentBalance)
                                    showReconcileDialog = true
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).testTag("reconcile_account_button")
                            ) {
                                Text("Reconcile")
                            }
                            OutlinedButton(
                                onClick = { onToggleArchive(account.id, !account.archived) },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (account.archived) "Restore" else "Archive")
                            }
                        }

                        // Account Health Overview
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text("Activity", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${accountTransactions.size} entries", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text("Sync Status", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        text = if (account.syncStatus == "SYNCED") "Synced" else "Pending Sync",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (account.syncStatus == "SYNCED") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showReconcileDialog) {
                val parsedStatement = statementBalanceInput.replace(",", "").toDoubleOrNull()
                val reconciliation = parsedStatement?.let {
                    FinancialIntelligenceEngine.calculateReconciliation(
                        accountId = account.id,
                        currency = account.currency,
                        ledgerBalance = summary.currentBalance,
                        statementBalance = it
                    )
                }
                item {
                    AlertDialog(
                        onDismissRequest = { showReconcileDialog = false },
                        title = { Text("Reconcile ${account.name}") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    "Ledger Balance: ${currencyManager.format(summary.currentBalance, account.currency)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                OutlinedTextField(
                                    value = statementBalanceInput,
                                    onValueChange = { statementBalanceInput = it },
                                    label = { Text("Actual Bank Statement Balance (${account.currency})") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("reconcile_statement_input")
                                )
                                if (reconciliation != null) {
                                    Text(
                                        text = if (reconciliation.isBalanced) {
                                            "Balanced! Ledger matches your bank statement."
                                        } else {
                                            "Difference: ${currencyManager.formatSigned(reconciliation.difference, account.currency)}"
                                        },
                                        color = if (reconciliation.isBalanced) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                enabled = reconciliation != null && !reconciliation.isBalanced,
                                onClick = {
                                    if (reconciliation != null) {
                                        onReconcileAdjustment(
                                            account.id,
                                            account.currency,
                                            reconciliation.difference,
                                            reconciliation.statementBalance
                                        )
                                    }
                                    showReconcileDialog = false
                                },
                                modifier = Modifier.testTag("confirm_reconcile_adjustment_button")
                            ) {
                                Text("Record Adjustment")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showReconcileDialog = false }) { Text("Close") }
                        }
                    )
                }
            }

            // Ledger Formula Breakdown Card
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Ledger Balance Derivation", style = MaterialTheme.typography.titleMedium)
                        LedgerBreakdownRow("Opening Balance", currencyManager.format(summary.openingBalance, account.currency))
                        LedgerBreakdownRow("+ Income", currencyManager.format(summary.totalIncome, account.currency), MaterialTheme.colorScheme.primary)
                        LedgerBreakdownRow("− Expenses", currencyManager.format(summary.totalExpense, account.currency), MaterialTheme.colorScheme.tertiary)
                        LedgerBreakdownRow("+ Transfers In", currencyManager.format(summary.totalTransfersIn, account.currency), Color(0xFF0EA5E9))
                        LedgerBreakdownRow("− Transfers Out", currencyManager.format(summary.totalTransfersOut, account.currency), MaterialTheme.colorScheme.secondary)
                        HorizontalDivider()
                        LedgerBreakdownRow(
                            label = "Derived Current Balance",
                            value = currencyManager.format(summary.currentBalance, account.currency),
                            valueColor = MaterialTheme.colorScheme.onSurface,
                            bold = true
                        )
                    }
                }
            }

            // Account Transfers
            if (accountTransfers.isNotEmpty()) {
                item {
                    Text("Account Transfers (${accountTransfers.size})", style = MaterialTheme.typography.titleMedium)
                }
                items(accountTransfers, key = { it.id }) { tr ->
                    val isOutgoing = tr.fromAccountId == account.id
                    val dateStr = DateFormatters.formatDateShort(tr.transferDateMillis)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.SwapHoriz,
                                contentDescription = "Transfer",
                                tint = Color(0xFF0EA5E9),
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isOutgoing) "To ${tr.toAccountName}" else "From ${tr.fromAccountName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = dateStr + (tr.note?.let { " • $it" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = if (isOutgoing) {
                                    "−${currencyManager.format(tr.amount, tr.fromCurrency)}"
                                } else {
                                    "+${currencyManager.format(tr.convertedAmount, tr.toCurrency)}"
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = if (isOutgoing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                            IconButton(onClick = { onDeleteTransfer(tr.id) }) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = "Delete transfer",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Account Transactions
            item {
                Text("Account Transactions (${accountTransactions.size})", style = MaterialTheme.typography.titleMedium)
            }
            if (accountTransactions.isEmpty()) {
                item {
                    EmptyFinanceState(
                        title = "No transactions in this account yet",
                        subtitle = "Transactions logged to ${account.name} update its ledger balance automatically.",
                        actionLabel = "Log Entry",
                        onAction = { onAddTransaction(account.id) }
                    )
                }
            } else {
                items(accountTransactions, key = { it.id }) { tx ->
                    TransactionRowCard(
                        tx = tx,
                        baseCurrency = baseCurrency,
                        currencyManager = currencyManager,
                        onClick = { onEditTransaction(tx) }
                    )
                }
            }
        }
    }

    if (showSimpleDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showSimpleDeleteConfirm = false },
            title = { Text("Delete ${account.name}?") },
            text = { Text("If this account has transactions or transfers, PrasaTek SpendFlow will let you archive or reassign history safely.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSimpleDeleteConfirm = false
                        onDeleteAccountSafely(
                            account.id,
                            null,
                            false,
                            { txCount, trCount ->
                                selectedReassignId = alternativeAccounts.firstOrNull()?.id
                                historyConflict = txCount to trCount
                            },
                            onBack
                        )
                    }
                ) { Text("Continue", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showSimpleDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    historyConflict?.let { (txCount, trCount) ->
        AlertDialog(
            onDismissRequest = { historyConflict = null },
            title = { Text("Account Has Financial History") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${account.name} has $txCount transaction(s) and $trCount transfer(s). " +
                            "Archiving preserves reports without deleting records."
                    )
                    if (alternativeAccounts.isNotEmpty()) {
                        Text("Or select an account to migrate transactions to:", style = MaterialTheme.typography.labelLarge)
                        alternativeAccounts.take(4).forEach { target ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedReassignId = target.id }
                            ) {
                                RadioButton(
                                    selected = selectedReassignId == target.id,
                                    onClick = { selectedReassignId = target.id }
                                )
                                Text("${target.name} (${target.currency})")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(
                        onClick = {
                            historyConflict = null
                            onToggleArchive(account.id, true)
                            onBack()
                        }
                    ) { Text("Archive Instead (Recommended)") }
                    if (selectedReassignId != null) {
                        TextButton(
                            onClick = {
                                val target = selectedReassignId
                                historyConflict = null
                                onDeleteAccountSafely(account.id, target, false, { _, _ -> }, onBack)
                            }
                        ) { Text("Reassign & Delete") }
                    }
                    TextButton(
                        onClick = {
                            historyConflict = null
                            onDeleteAccountSafely(account.id, null, true, { _, _ -> }, onBack)
                        }
                    ) {
                        Text("Delete All History", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { historyConflict = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun LedgerBreakdownRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    bold: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFontFamily,
            style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            color = valueColor
        )
    }
}

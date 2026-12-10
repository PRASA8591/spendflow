package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.currency.CurrencyManager
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.RecurringTransactionEntity
import com.example.data.local.TransactionEntity
import com.example.data.model.CategoryItem
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DefaultCategories
import com.example.data.model.DateFormatters
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import com.example.data.ocr.ParsedReceiptData
import com.example.ui.components.EmptyFinanceState
import com.example.ui.components.TransactionRowCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(
    transactions: List<TransactionEntity>,
    recurringList: List<RecurringTransactionEntity>,
    categories: List<CategoryItem>,
    accounts: List<FinancialAccountEntity>,
    baseCurrency: String,
    searchQuery: String,
    typeFilter: TransactionType?,
    categoryFilterId: String?,
    accountFilterId: String?,
    currencyFilter: String?,
    currencyManager: CurrencyManager,
    onSearchChange: (String) -> Unit,
    onTypeFilterChange: (TransactionType?) -> Unit,
    onCategoryFilterChange: (String?) -> Unit,
    onAccountFilterChange: (String?) -> Unit,
    onCurrencyFilterChange: (String?) -> Unit,
    onEditTransaction: (TransactionEntity) -> Unit,
    onAddTransaction: () -> Unit,
    onToggleRecurring: (String, Boolean) -> Unit,
    onBack: () -> Unit,
    totalTransactionCount: Int = transactions.size,
    hasMoreTransactions: Boolean = false,
    availableCurrencies: List<String> = emptyList(),
    onLoadMore: () -> Unit = {}
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Transactions") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onAddTransaction) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add transaction")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)
                ) { Text("Ledger ($totalTransactionCount)") }
                SegmentedButton(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)
                ) { Text("Recurring (${recurringList.size})") }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (selectedTab == 0) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text("Search category, note, method…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("transactions_search_input")
                )

                Spacer(modifier = Modifier.height(10.dp))

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = typeFilter == null,
                            onClick = { onTypeFilterChange(null) },
                            label = { Text("All") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = typeFilter == TransactionType.INCOME,
                            onClick = { onTypeFilterChange(TransactionType.INCOME) },
                            label = { Text("Income") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = typeFilter == TransactionType.EXPENSE,
                            onClick = { onTypeFilterChange(TransactionType.EXPENSE) },
                            label = { Text("Expense") }
                        )
                    }
                    items(categories, key = { it.id }) { cat ->
                        FilterChip(
                            selected = categoryFilterId == cat.id,
                            onClick = {
                                onCategoryFilterChange(if (categoryFilterId == cat.id) null else cat.id)
                            },
                            label = { Text(cat.name) }
                        )
                    }
                }

                if (accounts.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = accountFilterId == null,
                                onClick = { onAccountFilterChange(null) },
                                label = { Text("All Accounts") }
                            )
                        }
                        items(accounts.filter { !it.deleted }, key = { "acc_${it.id}" }) { acc ->
                            FilterChip(
                                selected = accountFilterId == acc.id,
                                onClick = {
                                    onAccountFilterChange(if (accountFilterId == acc.id) null else acc.id)
                                },
                                label = { Text("${acc.name} (${acc.currency})") }
                            )
                        }
                    }
                }

                val currenciesPresent = remember(availableCurrencies, accounts, baseCurrency) {
                    if (availableCurrencies.isNotEmpty()) {
                        availableCurrencies
                    } else {
                        (accounts.map { it.currency } + baseCurrency).distinct()
                    }
                }
                if (currenciesPresent.size > 1) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = currencyFilter == null,
                                onClick = { onCurrencyFilterChange(null) },
                                label = { Text("All Currencies") }
                            )
                        }
                        items(currenciesPresent) { code ->
                            FilterChip(
                                selected = currencyFilter.equals(code, true),
                                onClick = {
                                    onCurrencyFilterChange(if (currencyFilter.equals(code, true)) null else code)
                                },
                                label = { Text(code) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (transactions.isEmpty()) {
                    EmptyFinanceState(
                        title = "No matching transactions",
                        subtitle = "Adjust filters or tap + to add an income or expense entry.",
                        actionLabel = "Add Transaction",
                        onAction = onAddTransaction
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(
                            items = transactions,
                            key = { it.id },
                            contentType = { "tx_row" }
                        ) { tx ->
                            TransactionRowCard(
                                tx = tx,
                                baseCurrency = baseCurrency,
                                currencyManager = currencyManager,
                                onClick = { onEditTransaction(tx) }
                            )
                        }
                        if (hasMoreTransactions || totalTransactionCount > transactions.size) {
                            item(key = "load_more_footer", contentType = "footer") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "Showing ${transactions.size} of $totalTransactionCount transactions",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (hasMoreTransactions) {
                                        OutlinedButton(
                                            onClick = onLoadMore,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("load_more_transactions_button")
                                        ) {
                                            Text("Load More (+50)")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (recurringList.isEmpty()) {
                    EmptyFinanceState(
                        title = "No recurring schedules",
                        subtitle = "Enable 'Repeat Transaction' when adding salary, rent, or subscriptions."
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(recurringList, key = { it.id }) { rec ->
                            val nextStr = DateFormatters.formatDateShort(rec.nextDueDateMillis)
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 1.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${rec.categoryName} (${rec.frequency.replaceFirstChar { it.uppercase() }})",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            text = "${currencyManager.format(rec.amount, rec.currency)} • Next: $nextStr",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = rec.active,
                                        onCheckedChange = { onToggleRecurring(rec.id, it) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditTransactionSheet(
    initialTransaction: TransactionEntity?,
    initialType: TransactionType,
    initialAccountId: String = DEFAULT_ACCOUNT_ID,
    defaultCurrency: String,
    accounts: List<FinancialAccountEntity>,
    categories: List<CategoryItem>,
    currencyManager: CurrencyManager,
    onDismiss: () -> Unit,
    onSave: (
        existingId: String?,
        type: TransactionType,
        amount: Double,
        currency: String,
        categoryId: String,
        categoryName: String,
        note: String?,
        paymentMethod: String,
        receiptUri: String?,
        dateMillis: Long,
        isRecurring: Boolean,
        frequency: RecurrenceFrequency,
        accountId: String,
        customIntervalDays: Int
    ) -> Unit,
    onDelete: ((String) -> Unit)? = null,
    onAddCustomCategory: (String, TransactionType) -> Unit,
    onScanReceipt: ((Uri, (ParsedReceiptData) -> Unit) -> Unit)? = null
) {
    val context = LocalContext.current
    val activeAccounts = remember(accounts) {
        accounts.filter { !it.deleted && !it.archived }.ifEmpty { accounts.filter { !it.deleted } }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var txType by remember {
        mutableStateOf(
            initialTransaction?.let { TransactionType.fromRaw(it.type) } ?: initialType
        )
    }
    var selectedAccountId by remember(activeAccounts) {
        val defaultAcc = initialTransaction?.accountId
            ?: activeAccounts.firstOrNull { it.id == initialAccountId }?.id
            ?: activeAccounts.firstOrNull()?.id
            ?: DEFAULT_ACCOUNT_ID
        mutableStateOf(defaultAcc)
    }
    var amountText by remember {
        mutableStateOf(initialTransaction?.amount?.let { if (it > 0) it.toString() else "" } ?: "")
    }
    var selectedCurrency by remember {
        val accCur = activeAccounts.firstOrNull { it.id == selectedAccountId }?.currency
        mutableStateOf(initialTransaction?.currency ?: accCur ?: defaultCurrency)
    }
    val filteredCategories = remember(categories, txType) {
        categories.filter { it.type == txType }
    }
    var selectedCategory by remember(txType, categories) {
        val match = initialTransaction?.let { tx ->
            filteredCategories.firstOrNull { it.id == tx.categoryId }
        } ?: filteredCategories.firstOrNull()
        mutableStateOf(match)
    }
    var note by remember { mutableStateOf(initialTransaction?.note ?: "") }
    var paymentMethod by remember {
        mutableStateOf(initialTransaction?.paymentMethod ?: DefaultCategories.paymentMethods.first())
    }
    var dateMillis by remember {
        mutableLongStateOf(initialTransaction?.transactionDateMillis ?: System.currentTimeMillis())
    }
    var receiptUri by remember { mutableStateOf(initialTransaction?.receiptUri) }
    var ocrHintBanner by remember { mutableStateOf<String?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var showCameraPermissionHint by remember { mutableStateOf(false) }
    var isRecurring by remember { mutableStateOf(false) }
    var recurrenceFreq by remember { mutableStateOf(RecurrenceFrequency.MONTHLY) }
    var customIntervalDaysText by remember { mutableStateOf("30") }

    var showDatePicker by remember { mutableStateOf(false) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var showNewCategoryDialog by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val applyParsedReceipt: (ParsedReceiptData) -> Unit = { parsed ->
        parsed.amount?.let { amt ->
            if (amt > 0.0) amountText = amt.toString()
        }
        if (SupportedCurrency.isSupported(parsed.currency)) {
            selectedCurrency = parsed.currency
        }
        parsed.dateMillis?.let { ts ->
            if (ts > 0L) dateMillis = ts
        }
        if (note.isBlank() && !parsed.merchant.isNullOrBlank()) {
            note = parsed.merchant
        }
        val matchedCat = filteredCategories.firstOrNull { it.id == parsed.suggestedCategoryId }
            ?: filteredCategories.firstOrNull { it.name.equals(parsed.suggestedCategoryName, ignoreCase = true) }
        if (matchedCat != null) {
            selectedCategory = matchedCat
        }
        ocrHintBanner = parsed.confidenceHint
    }

    // Zero-permission Photo Picker for receipt attachment + optional OCR scan
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            receiptUri = uri.toString()
            onScanReceipt?.invoke(uri, applyParsedReceipt)
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val captured = pendingCameraUri
        if (success && captured != null) {
            receiptUri = captured.toString()
            onScanReceipt?.invoke(captured, applyParsedReceipt)
        }
    }

    val launchCameraCapture = {
        val dir = File(context.cacheDir, "receipts").apply { mkdirs() }
        val file = File(dir, "receipt_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingCameraUri = uri
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showCameraPermissionHint = false
            launchCameraCapture()
        } else {
            showCameraPermissionHint = true
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (initialTransaction == null) "New Transaction" else "Edit Transaction",
                    style = MaterialTheme.typography.headlineSmall
                )
                if (initialTransaction != null && onDelete != null) {
                    IconButton(
                        onClick = {
                            onDelete(initialTransaction.id)
                            onDismiss()
                        },
                        modifier = Modifier.testTag("delete_transaction_button")
                    ) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = "Delete transaction",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = txType == TransactionType.EXPENSE,
                    onClick = { txType = TransactionType.EXPENSE },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)
                ) { Text("Expense") }
                SegmentedButton(
                    selected = txType == TransactionType.INCOME,
                    onClick = { txType = TransactionType.INCOME },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)
                ) { Text("Income") }
            }

            // Account Selector
            if (activeAccounts.isNotEmpty()) {
                val chosenAcc = activeAccounts.firstOrNull { it.id == selectedAccountId } ?: activeAccounts.first()
                ExposedDropdownMenuBox(
                    expanded = showAccountMenu,
                    onExpandedChange = { showAccountMenu = it },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = "${chosenAcc.name} (${chosenAcc.currency})",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Account") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showAccountMenu) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .testTag("tx_account_selector")
                    )
                    ExposedDropdownMenu(
                        expanded = showAccountMenu,
                        onDismissRequest = { showAccountMenu = false }
                    ) {
                        activeAccounts.forEach { acc ->
                            DropdownMenuItem(
                                text = { Text("${acc.name} (${acc.currency})") },
                                onClick = {
                                    selectedAccountId = acc.id
                                    if (initialTransaction == null) {
                                        selectedCurrency = acc.currency
                                    }
                                    showAccountMenu = false
                                }
                            )
                        }
                    }
                }
            }

            // Amount + Currency
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1.6f)
                        .testTag("tx_amount_input")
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

            // Live FX Conversion Preview or Historical Rate Preservation Notice
            val parsedPreviewAmt = amountText.trim().toDoubleOrNull() ?: 0.0
            if (!selectedCurrency.equals(defaultCurrency, ignoreCase = true) && parsedPreviewAmt > 0.0) {
                val quote = currencyManager.getExchangeRate(selectedCurrency, defaultCurrency)
                val convertedPreview = if (
                    initialTransaction != null &&
                    initialTransaction.currency.equals(selectedCurrency, true) &&
                    initialTransaction.baseCurrency.equals(defaultCurrency, true) &&
                    initialTransaction.exchangeRate > 0.0
                ) {
                    CurrencyManager.roundCurrency(
                        parsedPreviewAmt * initialTransaction.exchangeRate,
                        SupportedCurrency.fromCode(defaultCurrency).decimals
                    )
                } else {
                    currencyManager.convert(parsedPreviewAmt, selectedCurrency, defaultCurrency)
                }
                val rateUsed = if (
                    initialTransaction != null &&
                    initialTransaction.currency.equals(selectedCurrency, true) &&
                    initialTransaction.baseCurrency.equals(defaultCurrency, true) &&
                    initialTransaction.exchangeRate > 0.0
                ) {
                    initialTransaction.exchangeRate
                } else {
                    quote.rate
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "FX Snapshot: 1 $selectedCurrency = ${String.format(Locale.US, "%.4f", rateUsed)} $defaultCurrency • Base eq: ${
                            currencyManager.format(convertedPreview, defaultCurrency)
                        }",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Category chips + Custom Category button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Category", style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = { showNewCategoryDialog = true }) {
                    Text("+ Custom Category")
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filteredCategories, key = { it.id }) { cat ->
                    FilterChip(
                        selected = selectedCategory?.id == cat.id,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.name) }
                    )
                }
            }

            // Payment Method
            Text("Payment Method", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(DefaultCategories.paymentMethods) { method ->
                    FilterChip(
                        selected = paymentMethod == method,
                        onClick = { paymentMethod = method },
                        label = { Text(method) }
                    )
                }
            }

            // Date Picker row
            val dateText = DateFormatters.formatDatePicker(dateMillis)
            OutlinedButton(
                onClick = { showDatePicker = true },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.CalendarToday, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Date: $dateText")
            }

            // Note
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note (optional)") },
                maxLines = 2,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tx_note_input")
            )

            // Receipt Attachment & ML Kit OCR Scan (Photo Picker + Camera)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ReceiptLong, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (receiptUri == null) "Gallery OCR" else "Replace")
                }
                OutlinedButton(
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            launchCameraCapture()
                        } else {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("tx_camera_scan_button")
                ) {
                    Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Scan Camera")
                }
                if (receiptUri != null) {
                    Box(modifier = Modifier.size(48.dp)) {
                        AsyncImage(
                            model = receiptUri,
                            contentDescription = "Receipt preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val parsedUri = runCatching { Uri.parse(receiptUri) }.getOrNull()
                                    if (parsedUri != null && onScanReceipt != null) {
                                        onScanReceipt(parsedUri, applyParsedReceipt)
                                    } else {
                                        receiptUri = null
                                    }
                                }
                        )
                    }
                }
            }

            if (receiptUri != null && onScanReceipt != null) {
                TextButton(
                    onClick = {
                        runCatching { Uri.parse(receiptUri) }.getOrNull()?.let { uri ->
                            onScanReceipt(uri, applyParsedReceipt)
                        }
                    },
                    modifier = Modifier.testTag("tx_rescan_receipt_button")
                ) {
                    Icon(Icons.Rounded.DocumentScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Re-run On-Device Receipt OCR")
                }
            }

            if (showCameraPermissionHint) {
                Text(
                    text = "Camera permission is required to capture receipts. You can still attach images from the Photo Picker.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (!ocrHintBanner.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = ocrHintBanner ?: "",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Recurring Schedule (new transactions)
            if (initialTransaction == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Repeat Transaction", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "Auto-generate future entries",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = isRecurring, onCheckedChange = { isRecurring = it })
                }
                if (isRecurring) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(RecurrenceFrequency.entries) { freq ->
                            FilterChip(
                                selected = recurrenceFreq == freq,
                                onClick = { recurrenceFreq = freq },
                                label = { Text(freq.label) }
                            )
                        }
                    }
                    if (recurrenceFreq == RecurrenceFrequency.CUSTOM) {
                        OutlinedTextField(
                            value = customIntervalDaysText,
                            onValueChange = { if (it.length <= 3 && it.all(Char::isDigit)) customIntervalDaysText = it },
                            label = { Text("Repeat every N days") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (validationError != null) {
                Text(
                    text = validationError ?: "",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Button(
                onClick = {
                    val parsed = amountText.trim().toDoubleOrNull()
                    val cat = selectedCategory ?: filteredCategories.firstOrNull()
                    val customDays = customIntervalDaysText.toIntOrNull()?.coerceIn(1, 365) ?: 30
                    when {
                        parsed == null || parsed <= 0.0 -> {
                            validationError = "Please enter an amount greater than 0."
                        }
                        cat == null -> {
                            validationError = "Please choose a category."
                        }
                        else -> {
                            onSave(
                                initialTransaction?.id,
                                txType,
                                parsed,
                                selectedCurrency,
                                cat.id,
                                cat.name,
                                note.takeIf { it.isNotBlank() },
                                paymentMethod,
                                receiptUri,
                                dateMillis,
                                isRecurring,
                                recurrenceFreq,
                                selectedAccountId,
                                customDays
                            )
                            onDismiss()
                        }
                    }
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("save_transaction_button")
            ) {
                Text(
                    text = if (initialTransaction == null) "Save Transaction" else "Update Transaction",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = dateMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { dateMillis = it }
                    showDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showNewCategoryDialog) {
        var newCatName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewCategoryDialog = false },
            title = { Text("New ${if (txType == TransactionType.INCOME) "Income" else "Expense"} Category") },
            text = {
                OutlinedTextField(
                    value = newCatName,
                    onValueChange = { newCatName = it },
                    label = { Text("Category Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newCatName.isNotBlank()) {
                            onAddCustomCategory(newCatName.trim(), txType)
                            showNewCategoryDialog = false
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewCategoryDialog = false }) { Text("Cancel") }
            }
        )
    }
}

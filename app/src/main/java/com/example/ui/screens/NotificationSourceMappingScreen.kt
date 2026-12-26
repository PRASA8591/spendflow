package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.DetectedTransactionEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.model.DEFAULT_BASE_CURRENCY
import com.example.data.model.SupportedCurrency
import com.example.notifications.reader.InstalledAppOption
import com.example.notifications.reader.NotificationAccessManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSourceMappingScreen(
    sources: List<NotificationSourceConfigEntity>,
    accounts: List<FinancialAccountEntity>,
    detectedTransactions: List<DetectedTransactionEntity>,
    onBack: () -> Unit,
    onSaveSource: (NotificationSourceConfigEntity) -> Unit,
    onToggleSource: (NotificationSourceConfigEntity, Boolean) -> Unit,
    onDeleteSource: (String) -> Unit,
    onOpenTestCenter: () -> Unit
) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val activeAccounts = remember(accounts) { accounts.filter { !it.deleted && !it.archived } }
    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.US) }

    var editingSource by remember { mutableStateOf<NotificationSourceConfigEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<NotificationSourceConfigEntity?>(null) }
    var historySource by remember { mutableStateOf<NotificationSourceConfigEntity?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    val filteredSources = remember(sources, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.US)
        if (q.isBlank()) sources
        else sources.filter {
            it.displayName.lowercase(Locale.US).contains(q) ||
                it.packageName.lowercase(Locale.US).contains(q) ||
                it.categoryHint.lowercase(Locale.US).contains(q)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notification Source Mapping") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("source_mapping_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenTestCenter,
                        modifier = Modifier.testTag("source_mapping_test_center_button")
                    ) {
                        Icon(Icons.Default.BugReport, contentDescription = "Open Test Center")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                modifier = Modifier.testTag("add_source_mapping_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Notification Source")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Map Banks & Wallets to Accounts",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = "Link multiple apps (e.g. ComBank Digital & Commercial Bank ePassbook) to the same bank account, set expected currency (defaults to LKR), and add optional matching rules.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = onOpenTestCenter,
                                modifier = Modifier.testTag("source_mapping_open_test_button")
                            ) {
                                Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Test Recognition")
                            }
                        }
                    }
                }

                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search sources or package name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("source_mapping_search_input")
                    )
                }

                items(filteredSources, key = { it.id }) { source ->
                    val linkedAcc = activeAccounts.firstOrNull { it.id == source.defaultAccountId }
                    val txCount = remember(detectedTransactions, source.packageName) {
                        maxOf(
                            source.detectedCount,
                            detectedTransactions.count { it.sourcePackage == source.packageName }
                        )
                    }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("source_card_${source.packageName}"),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.AccountBalance,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(8.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = source.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = source.packageName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Switch(
                                    checked = source.enabled,
                                    onCheckedChange = { onToggleSource(source, it) },
                                    modifier = Modifier.testTag("source_toggle_${source.packageName}")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        text = "${source.categoryHint} • ${source.expectedCurrency}",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (linkedAcc != null) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        text = linkedAcc?.name ?: "Auto-match account",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (linkedAcc != null) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = buildString {
                                        append("$txCount detected")
                                        if (source.lastDetectedAtMillis > 0L) {
                                            append(" • Last ${dateFmt.format(Date(source.lastDetectedAtMillis))}")
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row {
                                    if (txCount > 0) {
                                        TextButton(
                                            onClick = { historySource = source },
                                            modifier = Modifier.testTag("source_history_${source.packageName}")
                                        ) {
                                            Text("History")
                                        }
                                    }
                                    IconButton(
                                        onClick = { editingSource = source },
                                        modifier = Modifier.testTag("source_edit_${source.packageName}")
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit Source")
                                    }
                                    IconButton(
                                        onClick = { pendingDelete = source },
                                        modifier = Modifier.testTag("source_delete_${source.packageName}")
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete Source",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }

                            if (source.matchingKeywords.isNotBlank() || source.amountPattern.isNotBlank()) {
                                Text(
                                    text = buildString {
                                        if (source.matchingKeywords.isNotBlank()) append("Keywords: ${source.matchingKeywords}")
                                        if (source.amountPattern.isNotBlank()) {
                                            if (isNotEmpty()) append(" • ")
                                            append("Custom amount regex")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(72.dp)) }
            }
        }
    }

    if (showAddDialog || editingSource != null) {
        val installedApps = remember { NotificationAccessManager.getInstalledCandidateApps(context) }
        SourceMappingEditorDialog(
            initial = editingSource,
            accounts = activeAccounts,
            installedApps = installedApps,
            onDismiss = {
                showAddDialog = false
                editingSource = null
            },
            onSave = { updated ->
                onSaveSource(updated)
                showAddDialog = false
                editingSource = null
            }
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete Source Mapping?") },
            text = { Text("Remove \"${target.displayName}\" (${target.packageName}) from Notification Source Mapping? Existing ledger transactions are never deleted.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSource(target.id)
                        pendingDelete = null
                    },
                    modifier = Modifier.testTag("confirm_delete_source_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }

    historySource?.let { src ->
        val srcItems = remember(detectedTransactions, src.packageName) {
            detectedTransactions.filter { it.sourcePackage == src.packageName }.take(20)
        }
        AlertDialog(
            onDismissRequest = { historySource = null },
            title = { Text("${src.displayName} Activity") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (srcItems.isEmpty()) {
                        Text("No detections recorded for this source yet.")
                    } else {
                        srcItems.forEach { d ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "${d.type.uppercase()} • ${d.currency} ${String.format(Locale.US, "%.2f", d.amount)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "${d.merchant} • ${d.status} • ${dateFmt.format(Date(d.detectedAtMillis))}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { historySource = null }) { Text("Close") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceMappingEditorDialog(
    initial: NotificationSourceConfigEntity?,
    accounts: List<FinancialAccountEntity>,
    installedApps: List<InstalledAppOption>,
    onDismiss: () -> Unit,
    onSave: (NotificationSourceConfigEntity) -> Unit
) {
    var displayName by remember { mutableStateOf(initial?.displayName.orEmpty()) }
    var packageName by remember { mutableStateOf(initial?.packageName.orEmpty()) }
    var categoryHint by remember { mutableStateOf(initial?.categoryHint ?: "Bank") }
    var expectedCurrency by remember { mutableStateOf(initial?.expectedCurrency ?: DEFAULT_BASE_CURRENCY) }
    var selectedAccountId by remember { mutableStateOf(initial?.defaultAccountId.orEmpty()) }
    var keywords by remember { mutableStateOf(initial?.matchingKeywords.orEmpty()) }
    var amountPattern by remember { mutableStateOf(initial?.amountPattern.orEmpty()) }
    var typeIndicators by remember { mutableStateOf(initial?.typeIndicators.orEmpty()) }
    var parserTemplate by remember { mutableStateOf(initial?.parserTemplate.orEmpty()) }
    var enabled by remember { mutableStateOf(initial?.enabled ?: true) }
    var validationError by remember { mutableStateOf<String?>(null) }

    var showAccountMenu by remember { mutableStateOf(false) }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Source Mapping" else "Edit Source Mapping") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { showAppPicker = true },
                    modifier = Modifier.fillMaxWidth().testTag("pick_installed_app_button")
                ) {
                    Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Pick Installed App")
                }
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Source Display Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("source_display_name_input")
                )
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it.trim() },
                    label = { Text("Android Package Name *") },
                    placeholder = { Text("e.g. lk.combank.digital") },
                    singleLine = true,
                    enabled = initial == null,
                    modifier = Modifier.fillMaxWidth().testTag("source_package_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Bank", "Wallet", "Payments", "Custom").forEach { hint ->
                        AssistChip(
                            onClick = { categoryHint = hint },
                            label = { Text(hint) }
                        )
                    }
                }

                // Linked Account Dropdown
                ExposedDropdownMenuBox(
                    expanded = showAccountMenu,
                    onExpandedChange = { showAccountMenu = !showAccountMenu }
                ) {
                    val selectedAccName = accounts.firstOrNull { it.id == selectedAccountId }?.name
                        ?: "Auto-match account"
                    OutlinedTextField(
                        value = selectedAccName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Linked Financial Account") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showAccountMenu) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(
                        expanded = showAccountMenu,
                        onDismissRequest = { showAccountMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Auto-match by currency / digits") },
                            onClick = {
                                selectedAccountId = ""
                                showAccountMenu = false
                            }
                        )
                        accounts.forEach { acc ->
                            DropdownMenuItem(
                                text = { Text("${acc.name} (${acc.currency})") },
                                onClick = {
                                    selectedAccountId = acc.id
                                    showAccountMenu = false
                                }
                            )
                        }
                    }
                }

                // Expected Currency Dropdown
                ExposedDropdownMenuBox(
                    expanded = showCurrencyMenu,
                    onExpandedChange = { showCurrencyMenu = !showCurrencyMenu }
                ) {
                    OutlinedTextField(
                        value = expectedCurrency,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Expected Currency") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showCurrencyMenu) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(
                        expanded = showCurrencyMenu,
                        onDismissRequest = { showCurrencyMenu = false }
                    ) {
                        SupportedCurrency.entries.forEach { cur ->
                            DropdownMenuItem(
                                text = { Text("${cur.code} — ${cur.displayName} (${cur.symbol})") },
                                onClick = {
                                    expectedCurrency = cur.code
                                    showCurrencyMenu = false
                                }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = keywords,
                    onValueChange = { keywords = it },
                    label = { Text("Matching Keywords (optional)") },
                    placeholder = { Text("comma-separated, e.g. combank,card,lkr") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountPattern,
                    onValueChange = { amountPattern = it },
                    label = { Text("Amount Regex Pattern (optional)") },
                    placeholder = { Text("e.g. Rs\\.?\\s*([0-9,]+\\.[0-9]{2})") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = typeIndicators,
                    onValueChange = { typeIndicators = it },
                    label = { Text("Type Indicators (optional)") },
                    placeholder = { Text("debit:paid,spent;credit:credited,received") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = parserTemplate,
                    onValueChange = { parserTemplate = it },
                    label = { Text("Parser Template Label (optional)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Enabled", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                if (validationError != null) {
                    Text(
                        text = validationError!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (packageName.isBlank() || displayName.isBlank()) {
                        validationError = "Please enter both a display name and package name."
                        return@Button
                    }
                    if (amountPattern.isNotBlank() && runCatching { Regex(amountPattern) }.isFailure) {
                        validationError = "Amount regex pattern is invalid."
                        return@Button
                    }
                    val now = System.currentTimeMillis()
                    onSave(
                        NotificationSourceConfigEntity(
                            id = initial?.id.orEmpty(),
                            userId = initial?.userId.orEmpty(),
                            packageName = packageName.trim(),
                            displayName = displayName.trim(),
                            categoryHint = categoryHint,
                            enabled = enabled,
                            defaultAccountId = selectedAccountId.takeIf { it.isNotBlank() },
                            updatedAtMillis = now,
                            expectedCurrency = expectedCurrency,
                            matchingKeywords = keywords.trim(),
                            amountPattern = amountPattern.trim(),
                            typeIndicators = typeIndicators.trim(),
                            parserTemplate = parserTemplate.trim(),
                            createdAtMillis = initial?.createdAtMillis ?: now,
                            lastDetectedAtMillis = initial?.lastDetectedAtMillis ?: 0L,
                            detectedCount = initial?.detectedCount ?: 0
                        )
                    )
                },
                modifier = Modifier.testTag("save_source_mapping_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )

    if (showAppPicker) {
        AlertDialog(
            onDismissRequest = { showAppPicker = false },
            title = { Text("Select Installed App") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    if (installedApps.isEmpty()) {
                        Text("No launchable apps detected on this device. Enter the package name manually.")
                    } else {
                        installedApps.take(80).forEach { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (displayName.isBlank()) displayName = app.appName
                                        packageName = app.packageName
                                        showAppPicker = false
                                    }
                                    .padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.appName, fontWeight = if (app.isLikelyFinancial) FontWeight.SemiBold else FontWeight.Normal)
                                    Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (app.isLikelyFinancial) {
                                    Text("Finance", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppPicker = false }) { Text("Close") }
            }
        )
    }
}

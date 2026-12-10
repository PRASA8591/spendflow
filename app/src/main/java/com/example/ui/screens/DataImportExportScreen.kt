package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.TableView
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.currency.CurrencyManager
import com.example.data.local.FinancialAccountEntity
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DateFormatters
import com.example.data.remote.ExportFilterCriteria
import com.example.data.remote.ParsedCsvRow
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataImportExportScreen(
    accounts: List<FinancialAccountEntity>,
    baseCurrency: String,
    currencyManager: CurrencyManager,
    onExportCsvIntent: (ExportFilterCriteria) -> Intent,
    onExportExcelContent: (ExportFilterCriteria) -> String,
    onExportPdfIntent: (ExportFilterCriteria) -> Intent,
    onBuildJsonBackup: () -> String,
    onRestoreJsonBackup: (String) -> Unit,
    onParseCsvPreview: (String) -> List<ParsedCsvRow>,
    onCommitCsvImport: (List<ParsedCsvRow>, targetAccountId: String) -> Unit,
    onShowMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var selectedAccountId by remember { mutableStateOf<String?>(null) }
    var selectedTypeFilter by remember { mutableStateOf<String?>(null) }
    var csvPreviewRows by remember { mutableStateOf<List<ParsedCsvRow>?>(null) }
    var pendingRestoreJson by remember { mutableStateOf<String?>(null) }
    var targetImportAccountId by remember {
        mutableStateOf(accounts.firstOrNull { !it.archived && !it.deleted }?.id ?: DEFAULT_ACCOUNT_ID)
    }

    val activeAccounts = remember(accounts) { accounts.filter { !it.deleted && !it.archived } }
    val criteria = remember(selectedAccountId, selectedTypeFilter) {
        ExportFilterCriteria(accountId = selectedAccountId, typeFilter = selectedTypeFilter)
    }

    val createExcelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.ms-excel")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(onExportExcelContent(criteria).toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { onShowMessage("Excel workbook exported") }
                .onFailure { onShowMessage(it.localizedMessage ?: "Export failed") }
        }
    }

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(onBuildJsonBackup().toByteArray(Charsets.UTF_8))
                }
            }.onSuccess { onShowMessage("Full PrasaTek SpendFlow JSON backup saved") }
                .onFailure { onShowMessage(it.localizedMessage ?: "Backup failed") }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val content = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (!content.isNullOrBlank()) {
                pendingRestoreJson = content
            } else {
                onShowMessage("Could not read selected backup file")
            }
        }
    }

    val openCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val csvText = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (!csvText.isNullOrBlank()) {
                val parsed = onParseCsvPreview(csvText)
                if (parsed.isEmpty()) {
                    onShowMessage("No importable transaction rows found in CSV.")
                } else {
                    csvPreviewRows = parsed
                }
            } else {
                onShowMessage("Unable to read selected CSV file")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Import, Export & Backup") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Export Filters & Reports", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf(null to "All Types", "expense" to "Expenses", "income" to "Income", "transfer" to "Transfers")) { (key, label) ->
                                FilterChip(
                                    selected = selectedTypeFilter == key,
                                    onClick = { selectedTypeFilter = key },
                                    label = { Text(label) }
                                )
                            }
                        }
                        if (activeAccounts.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    FilterChip(
                                        selected = selectedAccountId == null,
                                        onClick = { selectedAccountId = null },
                                        label = { Text("All Accounts") }
                                    )
                                }
                                items(activeAccounts, key = { it.id }) { acc ->
                                    FilterChip(
                                        selected = selectedAccountId == acc.id,
                                        onClick = { selectedAccountId = acc.id },
                                        label = { Text(acc.name) }
                                    )
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    context.startActivity(Intent.createChooser(onExportCsvIntent(criteria), "Share CSV Report"))
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).testTag("export_csv_button")
                            ) {
                                Icon(Icons.Rounded.FileDownload, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("CSV")
                            }
                            Button(
                                onClick = { createExcelLauncher.launch("spendflow_ledger_${System.currentTimeMillis()}.xls") },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).testTag("export_excel_button")
                            ) {
                                Icon(Icons.Rounded.TableView, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Excel")
                            }
                            Button(
                                onClick = {
                                    context.startActivity(Intent.createChooser(onExportPdfIntent(criteria), "Share PDF Report"))
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).testTag("export_pdf_button")
                            ) {
                                Icon(Icons.Rounded.PictureAsPdf, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("PDF")
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Import Transactions (CSV)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Preview parsed rows and automatically detect potential duplicates before saving.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = { openCsvLauncher.launch(arrayOf("text/*", "application/csv", "text/comma-separated-values")) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().testTag("import_csv_button")
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Select CSV File to Import")
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Full Offline Backup & Restore (JSON)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Includes profiles, accounts, transactions, transfers, budgets, goals, subscriptions, debts, and net worth items.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { createBackupLauncher.launch("spendflow_backup_${System.currentTimeMillis()}.json") },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).testTag("export_json_backup_button")
                            ) {
                                Icon(Icons.Rounded.Backup, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Backup JSON")
                            }
                            OutlinedButton(
                                onClick = { openBackupLauncher.launch(arrayOf("application/json", "text/*")) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).testTag("restore_json_backup_button")
                            ) {
                                Icon(Icons.Rounded.Restore, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Restore")
                            }
                        }
                    }
                }
            }
        }
    }

    csvPreviewRows?.let { rows ->
        val validNew = rows.filter { it.error == null && !it.isDuplicate }
        val dups = rows.count { it.isDuplicate }
        AlertDialog(
            onDismissRequest = { csvPreviewRows = null },
            title = { Text("CSV Import Preview") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Parsed ${rows.size} row(s): ${validNew.size} ready to import, $dups potential duplicate(s) skipped by default.")
                    if (activeAccounts.isNotEmpty()) {
                        Text("Import into account:", style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(activeAccounts, key = { it.id }) { a ->
                                FilterChip(
                                    selected = targetImportAccountId == a.id,
                                    onClick = { targetImportAccountId = a.id },
                                    label = { Text(a.name) }
                                )
                            }
                        }
                    }
                    rows.take(5).forEach { r ->
                        Text(
                            text = "${DateFormatters.formatDateShort(r.dateMillis)} • ${r.categoryName} • ${currencyManager.format(r.amount, r.currency)}${if (r.isDuplicate) " [Duplicate]" else ""}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = validNew.isNotEmpty(),
                    onClick = {
                        onCommitCsvImport(validNew, targetImportAccountId)
                        csvPreviewRows = null
                    }
                ) { Text("Import (${validNew.size})") }
            },
            dismissButton = { TextButton(onClick = { csvPreviewRows = null }) { Text("Cancel") } }
        )
    }

    pendingRestoreJson?.let { raw ->
        AlertDialog(
            onDismissRequest = { pendingRestoreJson = null },
            title = { Text("Restore PrasaTek SpendFlow Backup?") },
            text = { Text("Validates backup integrity and merges your backed-up records into the local ledger and cloud sync queue without wiping unrelated items.") },
            confirmButton = {
                Button(onClick = {
                    onRestoreJsonBackup(raw)
                    pendingRestoreJson = null
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { pendingRestoreJson = null }) { Text("Cancel") } }
        )
    }
}

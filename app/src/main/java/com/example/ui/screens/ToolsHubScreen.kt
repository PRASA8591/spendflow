package com.example.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.GroupWork
import androidx.compose.material.icons.rounded.Handshake
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.SyncAlt
import androidx.compose.material.icons.rounded.TrendingUp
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CategoryEntity
import com.example.data.local.DashboardVisibilityPrefs
import com.example.data.local.FinanceProfileEntity
import com.example.data.model.CategoryItem
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.ProfileType
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsHubScreen(
    financeProfiles: List<FinanceProfileEntity>,
    activeProfileId: String,
    customCategories: List<CategoryEntity>,
    allCategories: List<CategoryItem>,
    dashboardVisibility: DashboardVisibilityPrefs,
    baseCurrency: String,
    onSelectProfile: (String) -> Unit,
    onSaveProfile: (existingId: String?, name: String, type: ProfileType, currency: String) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onUpdateCategory: (categoryId: String, newName: String) -> Unit,
    onDeleteCategorySafely: (categoryId: String, reassignId: String?, reassignName: String?, onConflict: (Int, Int, Int, Int) -> Unit) -> Unit,
    onUpdateDashboardVisibility: (DashboardVisibilityPrefs) -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenDebts: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenNetWorth: () -> Unit,
    onOpenImportExport: () -> Unit,
    onOpenSecurity: () -> Unit,
    onOpenBankReader: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenSourceMapping: () -> Unit = {},
    onOpenTestCenter: () -> Unit = {},
    onOpenPrivacyCenter: () -> Unit = {},
    onBack: () -> Unit
) {
    var showProfileDialog by remember { mutableStateOf(false) }
    var editingCategory by remember { mutableStateOf<CategoryEntity?>(null) }
    var categoryConflictTarget by remember { mutableStateOf<Pair<CategoryEntity, String>?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PrasaTek SpendFlow Tools Hub") },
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.GroupWork, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Finance Workspaces", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                            TextButton(onClick = { showProfileDialog = true }) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("New")
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(financeProfiles, key = { it.id }) { prof ->
                                FilterChip(
                                    selected = activeProfileId == prof.id,
                                    onClick = { onSelectProfile(prof.id) },
                                    label = { Text("${prof.name} (${ProfileType.fromRaw(prof.profileType).label})") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = activeProfileId == "all",
                                    onClick = { onSelectProfile("all") },
                                    label = { Text("All Profiles") }
                                )
                            }
                        }
                        if (activeProfileId != DEFAULT_PROFILE_ID && activeProfileId != "all") {
                            OutlinedButton(
                                onClick = { onDeleteProfile(activeProfileId) },
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("Delete Selected Custom Profile") }
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolGridCard("Subscriptions", "Bills & renewals", Icons.Rounded.Autorenew, onOpenSubscriptions, Modifier.weight(1f), "hub_subscriptions")
                        ToolGridCard("Debts & Loans", "Lent & borrowed", Icons.Rounded.Handshake, onOpenDebts, Modifier.weight(1f), "hub_debts")
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolGridCard("Calendar", "Daily cashflow grid", Icons.Rounded.CalendarMonth, onOpenCalendar, Modifier.weight(1f), "hub_calendar")
                        ToolGridCard("Net Worth", "Assets vs debt", Icons.Rounded.TrendingUp, onOpenNetWorth, Modifier.weight(1f), "hub_net_worth")
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolGridCard("Backup & CSV", "Export & restore", Icons.Rounded.FileDownload, onOpenImportExport, Modifier.weight(1f), "hub_import_export")
                        ToolGridCard("Security Lock", "PIN & Biometrics", Icons.Rounded.Lock, onOpenSecurity, Modifier.weight(1f), "hub_security")
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolGridCard("Bank Reader", "Smart alerts & share", Icons.Rounded.AccountBalance, onOpenBankReader, Modifier.weight(1f), "hub_bank_reader")
                        ToolGridCard("Accounts", "Wallets & banks", Icons.Rounded.AccountBalanceWallet, onOpenAccounts, Modifier.weight(1f), "hub_accounts")
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolGridCard("Source Mapping", "Link banks to accounts", Icons.Rounded.SyncAlt, onOpenSourceMapping, Modifier.weight(1f), "hub_source_mapping")
                        ToolGridCard("Test Center", "Reader diagnostics", Icons.Rounded.BugReport, onOpenTestCenter, Modifier.weight(1f), "hub_test_center")
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolGridCard("Privacy Center", "Permissions & data", Icons.Rounded.PrivacyTip, onOpenPrivacyCenter, Modifier.weight(1f), "hub_privacy_center")
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Dashboard Sections", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        VisibilityRow("Accounts Summary", dashboardVisibility.showAccountsCard) {
                            onUpdateDashboardVisibility(dashboardVisibility.copy(showAccountsCard = it))
                        }
                        VisibilityRow("Net Worth & Subscriptions", dashboardVisibility.showNetWorthCard) {
                            onUpdateDashboardVisibility(dashboardVisibility.copy(showNetWorthCard = it))
                        }
                        VisibilityRow("Upcoming Bills & Renewals", dashboardVisibility.showUpcomingBillsCard) {
                            onUpdateDashboardVisibility(dashboardVisibility.copy(showUpcomingBillsCard = it))
                        }
                        VisibilityRow("Charts & Breakdown", dashboardVisibility.showChartsCard) {
                            onUpdateDashboardVisibility(dashboardVisibility.copy(showChartsCard = it))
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
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Category, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Custom Categories (${customCategories.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        if (customCategories.isEmpty()) {
                            Text(
                                text = "Custom categories created in the transaction sheet appear here for editing or safe reassignment.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            customCategories.forEach { cat ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${cat.name} (${TransactionType.fromRaw(cat.type).label})", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { editingCategory = cat }) {
                                        Icon(Icons.Rounded.Edit, contentDescription = "Rename category")
                                    }
                                    IconButton(onClick = {
                                        onDeleteCategorySafely(cat.id, null, null) { txCount, bCount, rCount, sCount ->
                                            categoryConflictTarget = cat to "Used in $txCount tx(s), $bCount budget(s), $rCount recurring, $sCount subscription(s)."
                                        }
                                    }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete category", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showProfileDialog) {
        var name by remember { mutableStateOf("") }
        var type by remember { mutableStateOf(ProfileType.BUSINESS) }
        AlertDialog(
            onDismissRequest = { showProfileDialog = false },
            title = { Text("Create Finance Profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Profile Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileType.entries.forEach { pt ->
                            FilterChip(selected = type == pt, onClick = { type = pt }, label = { Text(pt.label) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        onSaveProfile(null, name.trim(), type, baseCurrency)
                        showProfileDialog = false
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showProfileDialog = false }) { Text("Cancel") } }
        )
    }

    editingCategory?.let { cat ->
        var newName by remember { mutableStateOf(cat.name) }
        AlertDialog(
            onDismissRequest = { editingCategory = null },
            title = { Text("Edit Category") },
            text = {
                OutlinedTextField(value = newName, onValueChange = { newName = it }, label = { Text("Category Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                Button(onClick = {
                    if (newName.isNotBlank()) {
                        onUpdateCategory(cat.id, newName.trim())
                        editingCategory = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingCategory = null }) { Text("Cancel") } }
        )
    }

    categoryConflictTarget?.let { (cat, info) ->
        val fallbackOptions = allCategories.filter { it.id != cat.id && it.type == TransactionType.fromRaw(cat.type) }
        var targetCat by remember { mutableStateOf(fallbackOptions.firstOrNull()) }
        AlertDialog(
            onDismissRequest = { categoryConflictTarget = null },
            title = { Text("Reassign & Delete '${cat.name}'?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(info)
                    Text("Choose a replacement category for existing transactions:")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(fallbackOptions, key = { it.id }) { opt ->
                            FilterChip(selected = targetCat?.id == opt.id, onClick = { targetCat = opt }, label = { Text(opt.name) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = targetCat != null,
                    onClick = {
                        targetCat?.let { repl ->
                            onDeleteCategorySafely(cat.id, repl.id, repl.name) { _, _, _, _ -> }
                            categoryConflictTarget = null
                        }
                    }
                ) { Text("Reassign & Delete") }
            },
            dismissButton = { TextButton(onClick = { categoryConflictTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ToolGridCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier,
    tag: String
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier
            .height(92.dp)
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(icon, contentDescription = title, tint = MaterialTheme.colorScheme.primary)
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun VisibilityRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

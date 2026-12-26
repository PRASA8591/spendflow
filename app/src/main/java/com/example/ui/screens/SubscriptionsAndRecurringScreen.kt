package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.PlayCircleOutline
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.currency.CurrencyManager
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.RecurringTransactionEntity
import com.example.data.local.SubscriptionEntity
import com.example.data.model.CategoryItem
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DateFormatters
import com.example.data.model.LedgerCalculator
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.RecurringCandidate
import com.example.data.model.SubscriptionStatus
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import com.example.ui.components.EmptyFinanceState
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsAndRecurringScreen(
    subscriptions: List<SubscriptionEntity>,
    recurringList: List<RecurringTransactionEntity>,
    accounts: List<FinancialAccountEntity>,
    categories: List<CategoryItem>,
    baseCurrency: String,
    currencyManager: CurrencyManager,
    onSaveSubscription: (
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
    ) -> Unit,
    onSetSubscriptionStatus: (String, SubscriptionStatus) -> Unit,
    onDeleteSubscription: (String) -> Unit,
    onSaveRecurring: (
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
    ) -> Unit,
    onToggleRecurring: (String, Boolean) -> Unit,
    onDeleteRecurring: (String) -> Unit,
    recurringCandidates: List<RecurringCandidate> = emptyList(),
    onConfirmRecurringCandidate: (RecurringCandidate) -> Unit = {},
    onBack: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showSubDialog by remember { mutableStateOf(false) }
    var editingSub by remember { mutableStateOf<SubscriptionEntity?>(null) }
    var showRecDialog by remember { mutableStateOf(false) }
    var editingRec by remember { mutableStateOf<RecurringTransactionEntity?>(null) }

    val monthlyBurn = remember(subscriptions, baseCurrency) {
        LedgerCalculator.computeSubscriptionMonthlySpendInBase(subscriptions, baseCurrency, currencyManager)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Subscriptions & Bills") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (selectedTab == 0) {
                                editingSub = null
                                showSubDialog = true
                            } else {
                                editingRec = null
                                showRecDialog = true
                            }
                        },
                        modifier = Modifier.testTag("add_subscription_or_recurring_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add")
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
                ) { Text("Subscriptions (${subscriptions.size})") }
                SegmentedButton(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)
                ) { Text("Recurring (${recurringList.size})") }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (selectedTab == 0) {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Monthly Subscription Burn", style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = currencyManager.format(monthlyBurn, baseCurrency),
                                style = MaterialTheme.typography.headlineSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "${currencyManager.format(monthlyBurn * 12.0, baseCurrency)}/yr",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = JetBrainsMonoFontFamily
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                if (subscriptions.isEmpty()) {
                    EmptyFinanceState(
                        title = "No subscriptions tracked",
                        subtitle = "Track streaming, software, gym, or utility plans and get renewal reminders.",
                        actionLabel = "Add Subscription",
                        onAction = { editingSub = null; showSubDialog = true }
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(subscriptions, key = { it.id }) { sub ->
                            val st = SubscriptionStatus.fromRaw(sub.status)
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.Autorenew, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(sub.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                text = "${sub.categoryName} • ${RecurrenceFrequency.fromRaw(sub.billingFrequency).label} • ${st.label}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            text = currencyManager.format(sub.amount, sub.currency),
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Next renewal: ${DateFormatters.formatDateShort(sub.nextRenewalMillis)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row {
                                            IconButton(onClick = {
                                                val next = if (st == SubscriptionStatus.ACTIVE) SubscriptionStatus.PAUSED else SubscriptionStatus.ACTIVE
                                                onSetSubscriptionStatus(sub.id, next)
                                            }) {
                                                Icon(
                                                    if (st == SubscriptionStatus.ACTIVE) Icons.Rounded.PauseCircleOutline else Icons.Rounded.PlayCircleOutline,
                                                    contentDescription = "Pause or resume"
                                                )
                                            }
                                            IconButton(onClick = { editingSub = sub; showSubDialog = true }) {
                                                Icon(Icons.Rounded.Edit, contentDescription = "Edit subscription")
                                            }
                                            IconButton(onClick = { onDeleteSubscription(sub.id) }) {
                                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete subscription", tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (recurringList.isEmpty() && recurringCandidates.isEmpty()) {
                    EmptyFinanceState(
                        title = "No recurring schedules",
                        subtitle = "Create daily, weekly, monthly, yearly, or custom interval rules.",
                        actionLabel = "Add Recurring Rule",
                        onAction = { editingRec = null; showRecDialog = true }
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        if (recurringCandidates.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Suggested Recurring Patterns (${recurringCandidates.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            items(recurringCandidates, key = { "cand_${it.key}" }) { cand ->
                                Card(
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(cand.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                text = "${currencyManager.format(cand.estimatedAmount, cand.currency)} • ${cand.suggestedFrequency.label} • ${cand.occurrences} hits",
                                                fontFamily = JetBrainsMonoFontFamily,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Button(
                                            onClick = { onConfirmRecurringCandidate(cand) },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("confirm_recurring_${cand.key}")
                                        ) {
                                            Text("Add Rule")
                                        }
                                    }
                                }
                            }
                            if (recurringList.isNotEmpty()) {
                                item {
                                    Text(
                                        text = "Active Schedules",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        items(recurringList, key = { it.id }) { rec ->
                            val freq = RecurrenceFrequency.fromRaw(rec.frequency)
                            val freqDesc = if (freq == RecurrenceFrequency.CUSTOM) "Every ${rec.intervalDays}d" else freq.label
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${rec.categoryName} ($freqDesc)", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            text = "${currencyManager.format(rec.amount, rec.currency)} • Next ${DateFormatters.formatDateShort(rec.nextDueDateMillis)}",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    Switch(checked = rec.active, onCheckedChange = { onToggleRecurring(rec.id, it) })
                                    IconButton(onClick = { editingRec = rec; showRecDialog = true }) {
                                        Icon(Icons.Rounded.Edit, contentDescription = "Edit recurring rule")
                                    }
                                    IconButton(onClick = { onDeleteRecurring(rec.id) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete recurring rule", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSubDialog) {
        SubscriptionEditDialog(
            existing = editingSub,
            defaultCurrency = baseCurrency,
            accounts = accounts.filter { !it.deleted && !it.archived },
            categories = categories.filter { it.type == TransactionType.EXPENSE },
            onDismiss = { showSubDialog = false },
            onSave = { name, provider, amt, cur, accId, catId, catName, freq, intDays, nextMs, remDays, status, autoLog, note ->
                onSaveSubscription(
                    editingSub?.id,
                    name,
                    provider,
                    amt,
                    cur,
                    accId,
                    catId,
                    catName,
                    freq,
                    intDays,
                    nextMs,
                    remDays,
                    status,
                    autoLog,
                    note
                )
                showSubDialog = false
            }
        )
    }

    if (showRecDialog) {
        RecurringRuleEditDialog(
            existing = editingRec,
            defaultCurrency = baseCurrency,
            accounts = accounts.filter { !it.deleted && !it.archived },
            categories = categories,
            onDismiss = { showRecDialog = false },
            onSave = { type, amt, cur, catId, catName, note, freq, intDays, nextMs, accId ->
                onSaveRecurring(editingRec?.id, type, amt, cur, catId, catName, note, freq, intDays, nextMs, accId)
                showRecDialog = false
            }
        )
    }
}

@Composable
private fun SubscriptionEditDialog(
    existing: SubscriptionEntity?,
    defaultCurrency: String,
    accounts: List<FinancialAccountEntity>,
    categories: List<CategoryItem>,
    onDismiss: () -> Unit,
    onSave: (
        String, String?, Double, String, String, String, String,
        RecurrenceFrequency, Int, Long, Int, SubscriptionStatus, Boolean, String?
    ) -> Unit
) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var provider by remember { mutableStateOf(existing?.provider.orEmpty()) }
    var amountText by remember { mutableStateOf(existing?.amount?.toString().orEmpty()) }
    var currency by remember { mutableStateOf(existing?.currency ?: defaultCurrency) }
    var selectedAccId by remember { mutableStateOf(existing?.accountId ?: accounts.firstOrNull()?.id ?: DEFAULT_ACCOUNT_ID) }
    var selectedCat by remember {
        mutableStateOf(
            categories.firstOrNull { it.id == existing?.categoryId }
                ?: categories.firstOrNull { it.id == "exp_subscriptions" }
                ?: categories.firstOrNull()
        )
    }
    var freq by remember { mutableStateOf(RecurrenceFrequency.fromRaw(existing?.billingFrequency)) }
    var intervalDaysText by remember { mutableStateOf((existing?.intervalDays ?: 30).toString()) }
    var autoLog by remember { mutableStateOf(existing?.autoLogTransaction ?: false) }
    var note by remember { mutableStateOf(existing?.note.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Subscription" else "Edit Subscription") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Service Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = provider, onValueChange = { provider = it }, label = { Text("Provider (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount ($currency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SupportedCurrency.entries.take(8)) { c ->
                        FilterChip(selected = currency == c.code, onClick = { currency = c.code }, label = { Text(c.code) })
                    }
                }
                Text("Billing Frequency", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(RecurrenceFrequency.entries) { f ->
                        FilterChip(selected = freq == f, onClick = { freq = f }, label = { Text(f.label) })
                    }
                }
                if (freq == RecurrenceFrequency.CUSTOM) {
                    OutlinedTextField(
                        value = intervalDaysText,
                        onValueChange = { if (it.all(Char::isDigit)) intervalDaysText = it },
                        label = { Text("Custom Interval (Days)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (accounts.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(accounts, key = { it.id }) { a ->
                            FilterChip(selected = selectedAccId == a.id, onClick = { selectedAccId = a.id }, label = { Text(a.name) })
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-log expense on renewal", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = autoLog, onCheckedChange = { autoLog = it })
                }
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val amt = amountText.toDoubleOrNull() ?: 0.0
                if (name.isNotBlank() && amt > 0.0) {
                    val intDays = intervalDaysText.toIntOrNull()?.coerceIn(1, 3650) ?: 30
                    val defaultNext = existing?.nextRenewalMillis
                        ?: LedgerCalculator.advanceDueDateMillis(System.currentTimeMillis(), freq.value, intDays)
                    onSave(
                        name.trim(),
                        provider.takeIf { it.isNotBlank() },
                        amt,
                        currency,
                        selectedAccId,
                        selectedCat?.id ?: "exp_subscriptions",
                        selectedCat?.name ?: "Subscriptions",
                        freq,
                        intDays,
                        defaultNext,
                        existing?.reminderDaysBefore ?: 3,
                        SubscriptionStatus.fromRaw(existing?.status),
                        autoLog,
                        note.takeIf { it.isNotBlank() }
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun RecurringRuleEditDialog(
    existing: RecurringTransactionEntity?,
    defaultCurrency: String,
    accounts: List<FinancialAccountEntity>,
    categories: List<CategoryItem>,
    onDismiss: () -> Unit,
    onSave: (TransactionType, Double, String, String, String, String?, RecurrenceFrequency, Int, Long, String) -> Unit
) {
    var txType by remember { mutableStateOf(TransactionType.fromRaw(existing?.type)) }
    var amountText by remember { mutableStateOf(existing?.amount?.toString().orEmpty()) }
    var currency by remember { mutableStateOf(existing?.currency ?: defaultCurrency) }
    val matchingCats = remember(categories, txType) { categories.filter { it.type == txType } }
    var selectedCat by remember(txType) {
        mutableStateOf(matchingCats.firstOrNull { it.id == existing?.categoryId } ?: matchingCats.firstOrNull())
    }
    var freq by remember { mutableStateOf(RecurrenceFrequency.fromRaw(existing?.frequency)) }
    var intervalDaysText by remember { mutableStateOf((existing?.intervalDays ?: 30).toString()) }
    var accountId by remember { mutableStateOf(existing?.accountId ?: accounts.firstOrNull()?.id ?: DEFAULT_ACCOUNT_ID) }
    var note by remember { mutableStateOf(existing?.note.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Recurring Schedule" else "Edit Recurring Schedule") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TransactionType.entries.forEach { t ->
                        FilterChip(selected = txType == t, onClick = { txType = t }, label = { Text(t.label) })
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount ($currency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(matchingCats, key = { it.id }) { c ->
                        FilterChip(selected = selectedCat?.id == c.id, onClick = { selectedCat = c }, label = { Text(c.name) })
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(RecurrenceFrequency.entries) { f ->
                        FilterChip(selected = freq == f, onClick = { freq = f }, label = { Text(f.label) })
                    }
                }
                if (freq == RecurrenceFrequency.CUSTOM) {
                    OutlinedTextField(
                        value = intervalDaysText,
                        onValueChange = { if (it.all(Char::isDigit)) intervalDaysText = it },
                        label = { Text("Every N Days") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val amt = amountText.toDoubleOrNull() ?: 0.0
                val cat = selectedCat
                if (amt > 0.0 && cat != null) {
                    val intDays = intervalDaysText.toIntOrNull()?.coerceIn(1, 3650) ?: 30
                    val nextDue = existing?.nextDueDateMillis
                        ?: LedgerCalculator.advanceDueDateMillis(System.currentTimeMillis(), freq.value, intDays)
                    onSave(txType, amt, currency, cat.id, cat.name, note.takeIf { it.isNotBlank() }, freq, intDays, nextDue, accountId)
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

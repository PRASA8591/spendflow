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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.currency.CurrencyManager
import com.example.data.local.DebtEntity
import com.example.data.local.DebtPaymentEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.model.DateFormatters
import com.example.data.model.DebtDirection
import com.example.data.model.DebtStatus
import com.example.data.model.LedgerCalculator
import com.example.data.model.SupportedCurrency
import com.example.ui.components.EmptyFinanceState
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebtManagerScreen(
    debts: List<DebtEntity>,
    debtPayments: List<DebtPaymentEntity>,
    accounts: List<FinancialAccountEntity>,
    baseCurrency: String,
    currencyManager: CurrencyManager,
    onSaveDebt: (
        existingId: String?,
        personName: String,
        direction: DebtDirection,
        principalAmount: Double,
        currency: String,
        accountId: String?,
        dueDateMillis: Long,
        note: String?
    ) -> Unit,
    onRecordPayment: (debtId: String, amount: Double, accountId: String?, note: String?) -> Unit,
    onDeleteDebt: (String) -> Unit,
    onBack: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = All, 1 = Lent, 2 = Borrowed
    var showAddDialog by remember { mutableStateOf(false) }
    var paymentTarget by remember { mutableStateOf<DebtEntity?>(null) }

    val overview = remember(debts, baseCurrency) {
        LedgerCalculator.computeDebtOverview(debts, baseCurrency, currencyManager)
    }
    val filteredDebts = remember(debts, selectedTab) {
        when (selectedTab) {
            1 -> debts.filter { DebtDirection.fromRaw(it.direction) == DebtDirection.LENT }
            2 -> debts.filter { DebtDirection.fromRaw(it.direction) == DebtDirection.BORROWED }
            else -> debts
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Debts & Lending") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showAddDialog = true },
                        modifier = Modifier.testTag("add_debt_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add debt or loan")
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Owed to You", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = currencyManager.format(overview.totalOwedToUserInBase, baseCurrency),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("You Owe", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = currencyManager.format(overview.totalUserOwesInBase, baseCurrency),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf("All", "Money Lent", "Borrowed").forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        shape = SegmentedButtonDefaults.itemShape(idx, 3)
                    ) { Text(label) }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (filteredDebts.isEmpty()) {
                EmptyFinanceState(
                    title = "No debt or loan entries",
                    subtitle = "Record money you lent or borrowed and log partial repayments.",
                    actionLabel = "Add Debt / Loan",
                    onAction = { showAddDialog = true }
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(filteredDebts, key = { it.id }) { debt ->
                        val isSettled = DebtStatus.fromRaw(debt.status) == DebtStatus.SETTLED
                        val progress = if (debt.principalAmount > 0.0) {
                            (debt.paidAmount / debt.principalAmount).toFloat().coerceIn(0f, 1f)
                        } else 0f
                        val isOverdue = !isSettled && debt.dueDateMillis > 0L && debt.dueDateMillis < System.currentTimeMillis()
                        val itemPayments = debtPayments.filter { it.debtId == debt.id }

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
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(debt.personName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = "${DebtDirection.fromRaw(debt.direction).label} • Due ${DateFormatters.formatDateShort(debt.dueDateMillis)}${if (isOverdue) " (OVERDUE)" else ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (isSettled) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = "Settled", tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                Text(
                                    text = "Remaining: ${currencyManager.format(debt.remainingAmount, debt.currency)} of ${currencyManager.format(debt.principalAmount, debt.currency)}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                )
                                if (itemPayments.isNotEmpty()) {
                                    Text(
                                        text = "${itemPayments.size} repayment(s) recorded • Last ${DateFormatters.formatDateShort(itemPayments.first().paymentDateMillis)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (!isSettled) {
                                        OutlinedButton(
                                            onClick = { paymentTarget = debt },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.testTag("record_debt_payment_${debt.id}")
                                        ) {
                                            Icon(Icons.Rounded.Payments, contentDescription = null, modifier = Modifier.width(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Record Payment")
                                        }
                                    } else {
                                        Text("Settled", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(onClick = { onDeleteDebt(debt.id) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete debt", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddDebtDialog(
            defaultCurrency = baseCurrency,
            accounts = accounts.filter { !it.deleted && !it.archived },
            onDismiss = { showAddDialog = false },
            onSave = { person, dir, amt, cur, accId, dueMs, note ->
                onSaveDebt(null, person, dir, amt, cur, accId, dueMs, note)
                showAddDialog = false
            }
        )
    }

    paymentTarget?.let { target ->
        RecordDebtPaymentDialog(
            debt = target,
            currencyManager = currencyManager,
            onDismiss = { paymentTarget = null },
            onConfirm = { amt, note ->
                onRecordPayment(target.id, amt, target.accountId, note)
                paymentTarget = null
            }
        )
    }
}

@Composable
private fun AddDebtDialog(
    defaultCurrency: String,
    accounts: List<FinancialAccountEntity>,
    onDismiss: () -> Unit,
    onSave: (String, DebtDirection, Double, String, String?, Long, String?) -> Unit
) {
    var personName by remember { mutableStateOf("") }
    var direction by remember { mutableStateOf(DebtDirection.LENT) }
    var amountText by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf(defaultCurrency) }
    var dueDaysText by remember { mutableStateOf("30") }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Debt or Loan") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DebtDirection.entries.forEach { d ->
                        FilterChip(selected = direction == d, onClick = { direction = d }, label = { Text(d.label) })
                    }
                }
                OutlinedTextField(value = personName, onValueChange = { personName = it }, label = { Text("Person / Institution") }, singleLine = true, modifier = Modifier.fillMaxWidth())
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
                OutlinedTextField(
                    value = dueDaysText,
                    onValueChange = { if (it.all(Char::isDigit)) dueDaysText = it },
                    label = { Text("Due in (Days from today)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val amt = amountText.toDoubleOrNull() ?: 0.0
                val days = dueDaysText.toIntOrNull()?.coerceIn(1, 3650) ?: 30
                if (personName.isNotBlank() && amt > 0.0) {
                    val dueMs = System.currentTimeMillis() + days * 86_400_000L
                    onSave(personName.trim(), direction, amt, currency, accounts.firstOrNull()?.id, dueMs, note.takeIf { it.isNotBlank() })
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun RecordDebtPaymentDialog(
    debt: DebtEntity,
    currencyManager: CurrencyManager,
    onDismiss: () -> Unit,
    onConfirm: (Double, String?) -> Unit
) {
    var amountText by remember { mutableStateOf("%.2f".format(debt.remainingAmount)) }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record Payment (${debt.personName})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Remaining balance: ${currencyManager.format(debt.remainingAmount, debt.currency)}")
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Repayment Amount (${debt.currency})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = amountText.toDoubleOrNull() ?: 0.0
                if (amt > 0.0) onConfirm(amt, note.takeIf { it.isNotBlank() })
            }) { Text("Save Payment") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

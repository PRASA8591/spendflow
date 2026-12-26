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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.currency.CurrencyManager
import com.example.data.local.TransferEntity
import com.example.data.model.AccountLedgerSummary
import com.example.data.model.DateFormatters
import com.example.data.model.SupportedCurrency
import com.example.ui.components.EmptyFinanceState
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferScreen(
    accountSummaries: List<AccountLedgerSummary>,
    transfers: List<TransferEntity>,
    currencyManager: CurrencyManager,
    onCreateTransfer: (
        fromAccountId: String,
        toAccountId: String,
        amount: Double,
        manualExchangeRate: Double?,
        transferDateMillis: Long,
        note: String?,
        onSuccess: () -> Unit
    ) -> Unit,
    onDeleteTransfer: (String) -> Unit,
    onAddAccount: () -> Unit,
    onBack: () -> Unit
) {
    val activeAccounts = remember(accountSummaries) {
        accountSummaries.filter { !it.account.archived }
    }

    var fromAccountId by remember(activeAccounts) {
        mutableStateOf(activeAccounts.firstOrNull()?.account?.id ?: "")
    }
    var toAccountId by remember(activeAccounts, fromAccountId) {
        mutableStateOf(
            activeAccounts.firstOrNull { it.account.id != fromAccountId }?.account?.id ?: ""
        )
    }

    val fromSummary = activeAccounts.firstOrNull { it.account.id == fromAccountId }
    val toSummary = activeAccounts.firstOrNull { it.account.id == toAccountId }

    var amountText by remember { mutableStateOf("") }
    var rateText by remember { mutableStateOf("1.0") }
    var note by remember { mutableStateOf("") }
    var dateMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var showFromMenu by remember { mutableStateOf(false) }
    var showToMenu by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val fromCurrency = fromSummary?.account?.currency ?: "LKR"
    val toCurrency = toSummary?.account?.currency ?: "LKR"
    val crossCurrency = fromSummary != null && toSummary != null && !fromCurrency.equals(toCurrency, ignoreCase = true)

    LaunchedEffect(fromCurrency, toCurrency) {
        val quote = currencyManager.getExchangeRate(fromCurrency, toCurrency)
        rateText = if (fromCurrency.equals(toCurrency, ignoreCase = true)) {
            "1.0"
        } else {
            String.format(Locale.US, "%.4f", quote.rate)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Transfer Money") },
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
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (activeAccounts.size < 2) {
                item {
                    EmptyFinanceState(
                        title = "Need at least two accounts to transfer",
                        subtitle = "Create a second account (such as Savings Wallet or Bank Card) to record transfers between accounts.",
                        actionLabel = "Add Account",
                        onAction = onAddAccount
                    )
                }
            } else {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = "Internal transfers adjust account balances without inflating income or expense analytics.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }

                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // From Account
                            ExposedDropdownMenuBox(
                                expanded = showFromMenu,
                                onExpandedChange = { showFromMenu = it },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val fromLabel = fromSummary?.let {
                                    "${it.account.name} (${currencyManager.format(it.currentBalance, it.account.currency)})"
                                } ?: "Select Source Account"
                                OutlinedTextField(
                                    value = fromLabel,
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("From Account") },
                                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showFromMenu) },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                )
                                ExposedDropdownMenu(
                                    expanded = showFromMenu,
                                    onDismissRequest = { showFromMenu = false }
                                ) {
                                    activeAccounts.forEach { acc ->
                                        DropdownMenuItem(
                                            text = {
                                                Text("${acc.account.name} • ${currencyManager.format(acc.currentBalance, acc.account.currency)}")
                                            },
                                            onClick = {
                                                fromAccountId = acc.account.id
                                                if (toAccountId == acc.account.id) {
                                                    toAccountId = activeAccounts.firstOrNull { it.account.id != acc.account.id }?.account?.id ?: ""
                                                }
                                                showFromMenu = false
                                            }
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val prevFrom = fromAccountId
                                        fromAccountId = toAccountId
                                        toAccountId = prevFrom
                                    },
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Icon(Icons.Rounded.SwapHoriz, contentDescription = "Swap accounts")
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Swap")
                                }
                            }

                            // To Account
                            ExposedDropdownMenuBox(
                                expanded = showToMenu,
                                onExpandedChange = { showToMenu = it },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val toLabel = toSummary?.let {
                                    "${it.account.name} (${currencyManager.format(it.currentBalance, it.account.currency)})"
                                } ?: "Select Destination Account"
                                OutlinedTextField(
                                    value = toLabel,
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("To Account") },
                                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showToMenu) },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                )
                                ExposedDropdownMenu(
                                    expanded = showToMenu,
                                    onDismissRequest = { showToMenu = false }
                                ) {
                                    activeAccounts.filter { it.account.id != fromAccountId }.forEach { acc ->
                                        DropdownMenuItem(
                                            text = {
                                                Text("${acc.account.name} • ${currencyManager.format(acc.currentBalance, acc.account.currency)}")
                                            },
                                            onClick = {
                                                toAccountId = acc.account.id
                                                showToMenu = false
                                            }
                                        )
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = amountText,
                                onValueChange = { amountText = it },
                                label = { Text("Amount ($fromCurrency)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("transfer_amount_input")
                            )

                            if (crossCurrency) {
                                val parsedAmount = amountText.toDoubleOrNull() ?: 0.0
                                val parsedRate = rateText.toDoubleOrNull() ?: currencyManager.getExchangeRate(fromCurrency, toCurrency).rate
                                val targetDecimals = SupportedCurrency.fromCode(toCurrency).decimals
                                val convertedPreview = CurrencyManager.roundCurrency(parsedAmount * parsedRate, targetDecimals)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = rateText,
                                        onValueChange = { rateText = it },
                                        label = { Text("FX Rate (1 $fromCurrency = ? $toCurrency)") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = {
                                            val autoRate = currencyManager.getExchangeRate(fromCurrency, toCurrency).rate
                                            rateText = String.format(Locale.US, "%.4f", autoRate)
                                        }
                                    ) {
                                        Text("Auto")
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "${toSummary?.account?.name ?: "Destination"} will receive: ${
                                            currencyManager.format(convertedPreview, toCurrency)
                                        }",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }

                            val dateStr = DateFormatters.formatDatePicker(dateMillis)
                            OutlinedButton(
                                onClick = { showDatePicker = true },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.CalendarToday, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Transfer Date: $dateStr")
                            }

                            OutlinedTextField(
                                value = note,
                                onValueChange = { note = it },
                                label = { Text("Note (optional)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("transfer_note_input")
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
                                    val amt = amountText.trim().toDoubleOrNull()
                                    val manualRate = if (crossCurrency) rateText.trim().toDoubleOrNull() else 1.0
                                    when {
                                        fromAccountId.isBlank() || toAccountId.isBlank() || fromAccountId == toAccountId ->
                                            validationError = "Choose two different accounts."
                                        amt == null || amt <= 0.0 ->
                                            validationError = "Enter a valid positive transfer amount."
                                        crossCurrency && (manualRate == null || manualRate <= 0.0) ->
                                            validationError = "Enter a positive FX exchange rate."
                                        else -> {
                                            validationError = null
                                            onCreateTransfer(
                                                fromAccountId,
                                                toAccountId,
                                                amt,
                                                manualRate,
                                                dateMillis,
                                                note.trim().takeIf { it.isNotEmpty() }
                                            ) {
                                                amountText = ""
                                                note = ""
                                            }
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("submit_transfer_button")
                            ) {
                                Text("Confirm Transfer", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            if (transfers.isNotEmpty()) {
                item {
                    Text("Recent Transfers (${transfers.size})", style = MaterialTheme.typography.titleMedium)
                }
                items(transfers, key = { it.id }) { tr ->
                    val dateStr = DateFormatters.formatDateShort(tr.transferDateMillis)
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
                            Icon(
                                Icons.Rounded.SwapHoriz,
                                contentDescription = "Internal transfer",
                                tint = Color(0xFF0EA5E9),
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${tr.fromAccountName} → ${tr.toAccountName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = buildString {
                                        append(dateStr)
                                        if (!tr.fromCurrency.equals(tr.toCurrency, true)) {
                                            append(" • 1 ${tr.fromCurrency} = ${String.format(Locale.US, "%.4f", tr.exchangeRate)} ${tr.toCurrency}")
                                        }
                                        if (!tr.note.isNullOrBlank()) {
                                            append(" • ${tr.note}")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = currencyManager.format(tr.amount, tr.fromCurrency),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                )
                                if (!tr.fromCurrency.equals(tr.toCurrency, true)) {
                                    Text(
                                        text = "→ ${currencyManager.format(tr.convertedAmount, tr.toCurrency)}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            IconButton(onClick = { onDeleteTransfer(tr.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete transfer")
                            }
                        }
                    }
                }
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
}

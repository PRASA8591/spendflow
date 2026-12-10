package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.currency.CurrencyManager
import com.example.data.currency.ExchangeRatesSnapshot
import com.example.data.model.DateFormatters
import com.example.data.model.SupportedCurrency
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CurrencySelectionScreen(
    baseCurrency: String,
    exchangeRates: ExchangeRatesSnapshot,
    currencyManager: CurrencyManager,
    onSelectBaseCurrency: (String) -> Unit,
    onSetManualRate: (baseCurrency: String, targetCurrency: String, rate: Double) -> Unit,
    onClearManualRate: (String) -> Unit,
    onRefreshRates: () -> Unit,
    onBack: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var editingCurrency by remember { mutableStateOf<SupportedCurrency?>(null) }

    val filteredCurrencies = remember(searchQuery) {
        SupportedCurrency.entries.filter { cur ->
            searchQuery.isBlank() ||
                cur.code.contains(searchQuery, ignoreCase = true) ||
                cur.displayName.contains(searchQuery, ignoreCase = true) ||
                cur.symbol.contains(searchQuery, ignoreCase = true) ||
                cur.region.contains(searchQuery, ignoreCase = true)
        }
    }

    val currentBase = SupportedCurrency.fromCode(baseCurrency)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Currencies & FX Rates") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = onRefreshRates,
                        modifier = Modifier.testTag("refresh_fx_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh exchange rates")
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Base Reporting Currency", style = MaterialTheme.typography.titleMedium)
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (exchangeRates.isLive) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                }
                            ) {
                                Text(
                                    text = if (exchangeRates.isLive) "Live / Cached" else "Offline Cache",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Text(
                            text = "${currentBase.code} • ${currentBase.displayName} (${currentBase.symbol})",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        val stamp = if (exchangeRates.updatedAtMillis > 0L) {
                            DateFormatters.formatDateTimeBullet(exchangeRates.updatedAtMillis)
                        } else {
                            "Bundled reference rates (connect online to sync)"
                        }
                        Text(
                            text = "Historical transactions keep their original capture rate; active conversions use: $stamp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search USD, EUR, LKR, INR, Yen, Rupee…") },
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
                        .testTag("currency_search_input")
                )
            }

            items(filteredCurrencies, key = { it.code }) { cur ->
                val isBase = cur == currentBase
                val quote = currencyManager.getExchangeRate(currentBase.code, cur.code)
                val isManual = exchangeRates.manualRatesPerUsd.containsKey(cur.code)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isBase) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    tonalElevation = 1.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelectBaseCurrency(cur.code) }
                        .testTag("currency_row_${cur.code}")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.size(46.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = cur.symbol,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "${cur.code} — ${cur.displayName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (isManual) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            text = "Manual",
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = if (isBase) {
                                    "${cur.region} • Active Base Currency (${cur.decimals} decimals)"
                                } else {
                                    "1 ${currentBase.code} = ${String.format(Locale.US, "%.4f", quote.rate)} ${cur.code} • ${cur.region}"
                                },
                                fontFamily = if (isBase) null else JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isBase) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Selected base currency",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            IconButton(onClick = { editingCurrency = cur }) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Set manual rate for ${cur.code}"
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingCurrency?.let { target ->
        val currentQuote = currencyManager.getExchangeRate(currentBase.code, target.code)
        var rateInput by remember(target.code) {
            mutableStateOf(String.format(Locale.US, "%.4f", currentQuote.rate))
        }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { editingCurrency = null },
            title = { Text("Manual Exchange Rate (${target.code})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter how many ${target.code} equal 1 ${currentBase.code}. Used for offline and custom rate calculations.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = rateInput,
                        onValueChange = { rateInput = it },
                        label = { Text("1 ${currentBase.code} = ? ${target.code}") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true
                    )
                    if (err != null) {
                        Text(err ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (exchangeRates.manualRatesPerUsd.containsKey(target.code)) {
                        OutlinedButton(
                            onClick = {
                                onClearManualRate(target.code)
                                editingCurrency = null
                            }
                        ) {
                            Text("Reset to Automatic Rate")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = rateInput.trim().toDoubleOrNull()
                        if (parsed == null || parsed <= 0.0) {
                            err = "Enter a positive numeric exchange rate."
                        } else {
                            onSetManualRate(currentBase.code, target.code, parsed)
                            editingCurrency = null
                        }
                    }
                ) { Text("Save Rate") }
            },
            dismissButton = {
                TextButton(onClick = { editingCurrency = null }) { Text("Cancel") }
            }
        )
    }
}

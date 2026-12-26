package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.currency.CurrencyManager
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import com.example.data.model.AnalyticsGranularity
import com.example.data.remote.ReportExporter
import com.example.data.model.DateFormatters
import com.example.ui.components.ExpenseDonutChart
import com.example.ui.components.IncomeVsExpenseBarChart
import com.example.ui.components.SavingsTrendLineChart
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.viewmodel.DashboardMetrics

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(
    metrics: DashboardMetrics,
    granularity: AnalyticsGranularity,
    customDateRange: Pair<Long, Long>?,
    filteredTransactions: List<TransactionEntity>,
    accounts: List<FinancialAccountEntity>,
    transfers: List<TransferEntity>,
    accountFilterId: String?,
    currencyFilter: String?,
    currencyManager: CurrencyManager,
    onSelectGranularity: (AnalyticsGranularity) -> Unit,
    onSelectCustomRange: (Long, Long) -> Unit,
    onClearCustomRange: () -> Unit,
    onAccountFilterChange: (String?) -> Unit,
    onCurrencyFilterChange: (String?) -> Unit,
    onOpenAiAssistant: () -> Unit,
    spendingInsights: List<com.example.data.model.SpendingPatternInsight> = emptyList(),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showDateRangeDialog by remember { mutableStateOf(false) }
    val distinctCurrencies = remember(filteredTransactions, accounts, metrics.baseCurrency) {
        (filteredTransactions.map { it.currency } + accounts.map { it.currency } + metrics.baseCurrency)
            .distinct()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Analytics & Reports", style = MaterialTheme.typography.headlineMedium)
                OutlinedButton(
                    onClick = { showDateRangeDialog = true },
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.DateRange, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (customDateRange != null) {
                            "${DateFormatters.formatMonthDay(customDateRange.first)}–${DateFormatters.formatMonthDay(customDateRange.second)}"
                        } else {
                            "Custom Range"
                        }
                    )
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(AnalyticsGranularity.entries) { g ->
                    FilterChip(
                        selected = granularity == g,
                        onClick = { onSelectGranularity(g) },
                        label = { Text(g.label) }
                    )
                }
                if (customDateRange != null) {
                    item {
                        FilterChip(
                            selected = true,
                            onClick = onClearCustomRange,
                            label = { Text("Reset Dates") }
                        )
                    }
                }
            }
        }

        // Account & Currency Filter Chips
        if (accounts.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = accountFilterId == null,
                                onClick = { onAccountFilterChange(null) },
                                label = { Text("All Accounts") }
                            )
                        }
                        items(accounts.filter { !it.deleted }, key = { it.id }) { acc ->
                            FilterChip(
                                selected = accountFilterId == acc.id,
                                onClick = {
                                    onAccountFilterChange(if (accountFilterId == acc.id) null else acc.id)
                                },
                                label = { Text("${acc.name} (${acc.currency})") }
                            )
                        }
                    }
                    if (distinctCurrencies.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = currencyFilter == null,
                                    onClick = { onCurrencyFilterChange(null) },
                                    label = { Text("All Currencies") }
                                )
                            }
                            items(distinctCurrencies) { code ->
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
                }
            }
        }

        // Income vs Expense
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("${granularity.label} Income vs Expense", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(12.dp))
                    IncomeVsExpenseBarChart(
                        points = metrics.trendPoints,
                        currencyCode = metrics.baseCurrency,
                        currencyManager = currencyManager
                    )
                }
            }
        }

        // Category Breakdown
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("Category Breakdown", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(14.dp))
                    ExpenseDonutChart(
                        slices = metrics.expenseBreakdown,
                        currencyCode = metrics.baseCurrency,
                        currencyManager = currencyManager
                    )
                }
            }
        }

        // Savings Trends
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("Savings Trends", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(12.dp))
                    SavingsTrendLineChart(
                        points = metrics.trendPoints,
                        currencyCode = metrics.baseCurrency,
                        currencyManager = currencyManager
                    )
                }
            }
        }

        // Budget Performance
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Budget Performance", style = MaterialTheme.typography.titleMedium)
                    if (metrics.budgetProgressList.isEmpty()) {
                        Text(
                            text = "No budgets created yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        metrics.budgetProgressList.forEach { bp ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(bp.budget.name, style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        text = "${(bp.progressRatio * 100).toInt()}%",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { bp.progressRatio.coerceIn(0f, 1f) },
                                    color = if (bp.isOverBudget) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(50))
                                )
                            }
                        }
                    }
                }
            }
        }

        // Internal Transfers Volume (Excluded from Income/Expense)
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Internal Transfers Volume", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Excluded from income & expense calculations",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = currencyManager.format(metrics.totalTransferVolume, metrics.baseCurrency),
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }

        // Export & AI Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Export Reports & AI Analysis", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    val intent = ReportExporter.exportTransactionsCsv(
                                        context = context,
                                        transactions = filteredTransactions,
                                        baseCurrency = metrics.baseCurrency,
                                        currencyManager = currencyManager,
                                        accounts = accounts,
                                        transfers = transfers
                                    )
                                    context.startActivity(Intent.createChooser(intent, "Share CSV Report"))
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("export_csv_button")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Export CSV")
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    val intent = ReportExporter.exportTransactionsPdf(
                                        context = context,
                                        transactions = filteredTransactions,
                                        baseCurrency = metrics.baseCurrency,
                                        currencyManager = currencyManager,
                                        accounts = accounts,
                                        transfers = transfers
                                    )
                                    context.startActivity(Intent.createChooser(intent, "Share PDF Report"))
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("export_pdf_button")
                        ) {
                            Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Export PDF")
                        }
                    }
                    Button(
                        onClick = onOpenAiAssistant,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Ask PrasaTek SpendFlow AI About These Numbers")
                    }
                }
            }
        }

        if (spendingInsights.isNotEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Spending Pattern Insights",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        spendingInsights.forEach { insight ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (insight.isIncrease) {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = insight.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = insight.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    if (showDateRangeDialog) {
        val rangeState = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { showDateRangeDialog = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val s = rangeState.selectedStartDateMillis
                        val e = rangeState.selectedEndDateMillis
                        if (s != null && e != null) {
                            onSelectCustomRange(s, e + 86_399_999L)
                        }
                        showDateRangeDialog = false
                    }
                ) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showDateRangeDialog = false }) { Text("Cancel") }
            }
        ) {
            DateRangePicker(state = rangeState, modifier = Modifier.weight(1f))
        }
    }
}

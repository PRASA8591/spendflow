package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.currency.CurrencyManager
import com.example.data.local.DebtEntity
import com.example.data.local.RecurringTransactionEntity
import com.example.data.local.SubscriptionEntity
import com.example.data.local.TransactionEntity
import com.example.data.model.DebtStatus
import com.example.data.model.SubscriptionStatus
import com.example.data.model.TransactionType
import com.example.ui.components.EmptyFinanceState
import com.example.ui.components.TransactionRowCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinancialCalendarScreen(
    transactions: List<TransactionEntity>,
    recurringList: List<RecurringTransactionEntity>,
    subscriptions: List<SubscriptionEntity>,
    debts: List<DebtEntity>,
    baseCurrency: String,
    currencyManager: CurrencyManager,
    onEditTransaction: (TransactionEntity) -> Unit,
    onBack: () -> Unit
) {
    val today = remember { Calendar.getInstance() }
    var visibleYear by remember { mutableIntStateOf(today.get(Calendar.YEAR)) }
    var visibleMonth by remember { mutableIntStateOf(today.get(Calendar.MONTH)) }
    var selectedDay by remember { mutableIntStateOf(today.get(Calendar.DAY_OF_MONTH)) }

    val monthCal = remember(visibleYear, visibleMonth) {
        Calendar.getInstance().apply {
            set(Calendar.YEAR, visibleYear)
            set(Calendar.MONTH, visibleMonth)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }
    val monthTitle = remember(visibleYear, visibleMonth) {
        SimpleDateFormat("MMMM yyyy", Locale.US).format(monthCal.time)
    }
    val daysInMonth = remember(visibleYear, visibleMonth) {
        monthCal.getActualMaximum(Calendar.DAY_OF_MONTH)
    }
    val firstDayOffset = remember(visibleYear, visibleMonth) {
        monthCal.get(Calendar.DAY_OF_WEEK) - 1
    }

    fun dayOfMonthIfSameMonth(millis: Long): Int? {
        if (millis <= 0L) return null
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        return if (c.get(Calendar.YEAR) == visibleYear && c.get(Calendar.MONTH) == visibleMonth) {
            c.get(Calendar.DAY_OF_MONTH)
        } else null
    }

    val txsByDay = remember(transactions, visibleYear, visibleMonth) {
        transactions.filter { !it.deleted && it.transferId.isNullOrBlank() }
            .mapNotNull { tx -> dayOfMonthIfSameMonth(tx.transactionDateMillis)?.let { d -> d to tx } }
            .groupBy({ it.first }, { it.second })
    }
    val subsByDay = remember(subscriptions, visibleYear, visibleMonth) {
        subscriptions.filter { !it.deleted && SubscriptionStatus.fromRaw(it.status) == SubscriptionStatus.ACTIVE }
            .mapNotNull { s -> dayOfMonthIfSameMonth(s.nextRenewalMillis)?.let { d -> d to s } }
            .groupBy({ it.first }, { it.second })
    }
    val recByDay = remember(recurringList, visibleYear, visibleMonth) {
        recurringList.filter { !it.deleted && it.active }
            .mapNotNull { r -> dayOfMonthIfSameMonth(r.nextDueDateMillis)?.let { d -> d to r } }
            .groupBy({ it.first }, { it.second })
    }
    val debtsByDay = remember(debts, visibleYear, visibleMonth) {
        debts.filter { !it.deleted && DebtStatus.fromRaw(it.status) == DebtStatus.ACTIVE }
            .mapNotNull { d -> dayOfMonthIfSameMonth(d.dueDateMillis)?.let { day -> day to d } }
            .groupBy({ it.first }, { it.second })
    }

    val safeSelectedDay = selectedDay.coerceIn(1, daysInMonth)
    val dayTxs = txsByDay[safeSelectedDay].orEmpty()
    val daySubs = subsByDay[safeSelectedDay].orEmpty()
    val dayRecs = recByDay[safeSelectedDay].orEmpty()
    val dayDebts = debtsByDay[safeSelectedDay].orEmpty()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Financial Calendar") },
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = {
                                if (visibleMonth == 0) {
                                    visibleMonth = 11
                                    visibleYear--
                                } else {
                                    visibleMonth--
                                }
                                selectedDay = 1
                            }) {
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Previous month")
                            }
                            Text(monthTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            IconButton(onClick = {
                                if (visibleMonth == 11) {
                                    visibleMonth = 0
                                    visibleYear++
                                } else {
                                    visibleMonth++
                                }
                                selectedDay = 1
                            }) {
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Next month")
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa").forEach { d ->
                                Text(
                                    text = d,
                                    modifier = Modifier.weight(1f),
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))

                        val totalCells = firstDayOffset + daysInMonth
                        val rows = (totalCells + 6) / 7
                        for (r in 0 until rows) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                for (c in 0..6) {
                                    val idx = r * 7 + c
                                    val dayNum = idx - firstDayOffset + 1
                                    if (dayNum in 1..daysInMonth) {
                                        val isSelected = dayNum == safeSelectedDay
                                        val hasIncome = txsByDay[dayNum]?.any { TransactionType.fromRaw(it.type) == TransactionType.INCOME } == true
                                        val hasExpense = txsByDay[dayNum]?.any { TransactionType.fromRaw(it.type) == TransactionType.EXPENSE } == true
                                        val hasUpcoming = !subsByDay[dayNum].isNullOrEmpty() || !recByDay[dayNum].isNullOrEmpty() || !debtsByDay[dayNum].isNullOrEmpty()
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .aspectRatio(1f)
                                                .padding(2.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                                    else Color.Transparent
                                                )
                                                .clickable { selectedDay = dayNum },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text(
                                                    text = dayNum.toString(),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    if (hasIncome) Box(Modifier.size(5.dp).background(Color(0xFF10B981), CircleShape))
                                                    if (hasExpense) Box(Modifier.size(5.dp).background(Color(0xFFEF4444), CircleShape))
                                                    if (hasUpcoming) Box(Modifier.size(5.dp).background(Color(0xFFF59E0B), CircleShape))
                                                }
                                            }
                                        }
                                    } else {
                                        Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = "$safeSelectedDay $monthTitle Activity",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (dayTxs.isEmpty() && daySubs.isEmpty() && dayRecs.isEmpty() && dayDebts.isEmpty()) {
                item {
                    EmptyFinanceState(
                        title = "No entries or bills on this day",
                        subtitle = "Green = Income, Red = Expense, Amber = Subscription, Recurring, or Debt due date."
                    )
                }
            } else {
                items(daySubs, key = { "sub_${it.id}" }) { sub ->
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Subscription Renewal: ${sub.name}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(currencyManager.format(sub.amount, sub.currency), fontFamily = JetBrainsMonoFontFamily)
                        }
                    }
                }
                items(dayRecs, key = { "rec_${it.id}" }) { rec ->
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Recurring: ${rec.categoryName}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(currencyManager.format(rec.amount, rec.currency), fontFamily = JetBrainsMonoFontFamily)
                        }
                    }
                }
                items(dayDebts, key = { "debt_${it.id}" }) { debt ->
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Debt Due: ${debt.personName}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(currencyManager.format(debt.remainingAmount, debt.currency), fontFamily = JetBrainsMonoFontFamily)
                        }
                    }
                }
                items(dayTxs, key = { it.id }) { tx ->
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
}

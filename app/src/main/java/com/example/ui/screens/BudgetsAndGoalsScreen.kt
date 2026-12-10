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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.data.local.SavingsGoalEntity
import com.example.data.model.BudgetPeriod
import com.example.data.model.CategoryItem
import com.example.data.model.DateFormatters
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import com.example.ui.components.EmptyFinanceState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.viewmodel.BudgetProgressUi
import java.util.Calendar

@Composable
fun BudgetsAndGoalsScreen(
    budgetProgressList: List<BudgetProgressUi>,
    goals: List<SavingsGoalEntity>,
    categories: List<CategoryItem>,
    baseCurrency: String,
    defaultWarningPercent: Int,
    currencyManager: CurrencyManager,
    onSaveBudget: (
        existingId: String?,
        name: String,
        categoryId: String,
        categoryName: String,
        amount: Double,
        currency: String,
        period: BudgetPeriod,
        thresholdPercent: Int,
        startMillis: Long,
        endMillis: Long
    ) -> Unit,
    onDeleteBudget: (String) -> Unit,
    onSaveGoal: (
        existingId: String?,
        name: String,
        targetAmount: Double,
        currentAmount: Double,
        currency: String,
        deadlineMillis: Long
    ) -> Unit,
    onContributeGoal: (String, Double) -> Unit,
    onDeleteGoal: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showBudgetDialog by remember { mutableStateOf(false) }
    var showGoalDialog by remember { mutableStateOf(false) }
    var contributeTargetGoal by remember { mutableStateOf<SavingsGoalEntity?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (selectedTab == 0) "Budgets" else "Savings Goals",
                style = MaterialTheme.typography.headlineMedium
            )
            Button(
                onClick = {
                    if (selectedTab == 0) showBudgetDialog = true else showGoalDialog = true
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.testTag(if (selectedTab == 0) "add_budget_button" else "add_goal_button")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (selectedTab == 0) "New Budget" else "New Goal")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                shape = SegmentedButtonDefaults.itemShape(0, 2)
            ) { Text("Budgets (${budgetProgressList.size})") }
            SegmentedButton(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                shape = SegmentedButtonDefaults.itemShape(1, 2)
            ) { Text("Goals (${goals.size})") }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (selectedTab == 0) {
            val now = System.currentTimeMillis()
            val activeBudgets = budgetProgressList.filter { it.budget.endDateMillis >= now }
            val pastBudgets = budgetProgressList.filter { it.budget.endDateMillis < now }

            if (budgetProgressList.isEmpty()) {
                EmptyFinanceState(
                    title = "No budgets configured",
                    subtitle = "Set monthly, weekly, or category spending caps with custom alert thresholds.",
                    actionLabel = "Create Budget",
                    onAction = { showBudgetDialog = true }
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    if (activeBudgets.isNotEmpty()) {
                        item {
                            Text("Active Budgets", style = MaterialTheme.typography.labelLarge)
                        }
                        items(activeBudgets, key = { it.budget.id }) { item ->
                            BudgetCard(
                                item = item,
                                baseCurrency = baseCurrency,
                                currencyManager = currencyManager,
                                onDelete = { onDeleteBudget(item.budget.id) }
                            )
                        }
                    }
                    if (pastBudgets.isNotEmpty()) {
                        item {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("Budget History", style = MaterialTheme.typography.labelLarge)
                        }
                        items(pastBudgets, key = { it.budget.id }) { item ->
                            BudgetCard(
                                item = item,
                                baseCurrency = baseCurrency,
                                currencyManager = currencyManager,
                                onDelete = { onDeleteBudget(item.budget.id) }
                            )
                        }
                    }
                }
            }
        } else {
            if (goals.isEmpty()) {
                EmptyFinanceState(
                    title = "No savings goals yet",
                    subtitle = "Save for an emergency fund, travel, or investments in any currency.",
                    actionLabel = "Create Goal",
                    onAction = { showGoalDialog = true }
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(goals, key = { it.id }) { goal ->
                        GoalCard(
                            goal = goal,
                            baseCurrency = baseCurrency,
                            currencyManager = currencyManager,
                            onAddFunds = { contributeTargetGoal = goal },
                            onDelete = { onDeleteGoal(goal.id) }
                        )
                    }
                }
            }
        }
    }

    if (showBudgetDialog) {
        CreateBudgetDialog(
            categories = categories.filter { it.type == TransactionType.EXPENSE },
            defaultCurrency = baseCurrency,
            defaultThreshold = defaultWarningPercent,
            onDismiss = { showBudgetDialog = false },
            onSave = { name, catId, catName, amount, currency, period, threshold, start, end ->
                onSaveBudget(null, name, catId, catName, amount, currency, period, threshold, start, end)
                showBudgetDialog = false
            }
        )
    }

    if (showGoalDialog) {
        CreateGoalDialog(
            defaultCurrency = baseCurrency,
            onDismiss = { showGoalDialog = false },
            onSave = { name, target, current, currency, deadline ->
                onSaveGoal(null, name, target, current, currency, deadline)
                showGoalDialog = false
            }
        )
    }

    contributeTargetGoal?.let { targetGoal ->
        var amountStr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { contributeTargetGoal = null },
            title = { Text("Add Funds to ${targetGoal.name}") },
            text = {
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it },
                    label = { Text("Amount (${targetGoal.currency})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val delta = amountStr.trim().toDoubleOrNull()
                        if (delta != null && delta > 0.0) {
                            onContributeGoal(targetGoal.id, delta)
                            contributeTargetGoal = null
                        }
                    }
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { contributeTargetGoal = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun BudgetCard(
    item: BudgetProgressUi,
    baseCurrency: String,
    currencyManager: CurrencyManager,
    onDelete: () -> Unit
) {
    val budget = item.budget
    val remaining = (budget.amount - item.spentInBudgetCurrency).coerceAtLeast(0.0)
    val barColor = when {
        item.isOverBudget -> MaterialTheme.colorScheme.error
        item.isWarningTriggered -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.primary
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(budget.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${budget.categoryName} • ${budget.period.replaceFirstChar { it.uppercase() }} (${DateFormatters.formatMonthDay(budget.startDateMillis)} – ${DateFormatters.formatMonthDay(budget.endDateMillis)})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = "Delete budget",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            LinearProgressIndicator(
                progress = { item.progressRatio.coerceIn(0f, 1f) },
                color = barColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(50))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${currencyManager.format(item.spentInBudgetCurrency, budget.currency)} / ${currencyManager.format(budget.amount, budget.currency)}",
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = "${currencyManager.format(remaining, budget.currency)} left",
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelLarge,
                    color = barColor
                )
            }

            if (item.isWarningTriggered) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (item.isOverBudget) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(
                            text = if (item.isOverBudget) {
                                "Budget exceeded (${(item.progressRatio * 100).toInt()}%)"
                            } else {
                                "Reached ${budget.alertThresholdPercent}% alert threshold (${(item.progressRatio * 100).toInt()}%)"
                            },
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GoalCard(
    goal: SavingsGoalEntity,
    baseCurrency: String,
    currencyManager: CurrencyManager,
    onAddFunds: () -> Unit,
    onDelete: () -> Unit
) {
    val ratio = if (goal.targetAmount > 0) (goal.currentAmount / goal.targetAmount).toFloat().coerceIn(0f, 1f) else 0f
    val pct = (ratio * 100).toInt()
    val deadlineStr = DateFormatters.formatDateShort(goal.deadlineMillis)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Rounded.Flag,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(goal.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Target date: $deadlineStr",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = "Delete goal",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            LinearProgressIndicator(
                progress = { ratio },
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(50))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "${currencyManager.format(goal.currentAmount, goal.currency)} / ${currencyManager.format(goal.targetAmount, goal.currency)} ($pct%)",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelLarge
                    )
                    if (!goal.currency.equals(baseCurrency, ignoreCase = true)) {
                        val conv = currencyManager.convert(goal.currentAmount, goal.currency, baseCurrency)
                        Text(
                            text = "≈ ${currencyManager.format(conv, baseCurrency)}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedButton(onClick = onAddFunds, shape = RoundedCornerShape(12.dp)) {
                    Text("+ Contribute")
                }
            }
        }
    }
}

@Composable
private fun CreateBudgetDialog(
    categories: List<CategoryItem>,
    defaultCurrency: String,
    defaultThreshold: Int,
    onDismiss: () -> Unit,
    onSave: (String, String, String, Double, String, BudgetPeriod, Int, Long, Long) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var amountStr by remember { mutableStateOf("") }
    var period by remember { mutableStateOf(BudgetPeriod.MONTHLY) }
    var selectedCatId by remember { mutableStateOf("all") }
    var selectedCatName by remember { mutableStateOf("All Expenses") }
    var currency by remember { mutableStateOf(defaultCurrency) }
    var threshold by remember { mutableIntStateOf(defaultThreshold) }
    var customDays by remember { mutableStateOf("30") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Budget") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Budget Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it },
                    label = { Text("Limit ($currency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Period", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BudgetPeriod.entries.forEach { p ->
                        FilterChip(
                            selected = period == p,
                            onClick = { period = p },
                            label = { Text(p.label) }
                        )
                    }
                }
                if (period == BudgetPeriod.CUSTOM) {
                    OutlinedTextField(
                        value = customDays,
                        onValueChange = { customDays = it },
                        label = { Text("Duration (days)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                }
                Text("Category", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = selectedCatId == "all",
                            onClick = {
                                selectedCatId = "all"
                                selectedCatName = "All Expenses"
                            },
                            label = { Text("All Expenses") }
                        )
                    }
                    items(categories, key = { it.id }) { cat ->
                        FilterChip(
                            selected = selectedCatId == cat.id,
                            onClick = {
                                selectedCatId = cat.id
                                selectedCatName = cat.name
                            },
                            label = { Text(cat.name) }
                        )
                    }
                }
                Text("Currency", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SupportedCurrency.entries) { cur ->
                        FilterChip(
                            selected = currency == cur.code,
                            onClick = { currency = cur.code },
                            label = { Text(cur.code) }
                        )
                    }
                }
                Text("Alert Threshold: $threshold%", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = threshold.toFloat(),
                    onValueChange = { threshold = it.toInt() },
                    valueRange = 50f..100f
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amount = amountStr.trim().toDoubleOrNull()
                    if (name.isNotBlank() && amount != null && amount > 0.0 && amount <= 1_000_000_000.0) {
                        val startCal = Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        val endCal = Calendar.getInstance()
                        when (period) {
                            BudgetPeriod.WEEKLY -> {
                                startCal.set(Calendar.DAY_OF_WEEK, startCal.firstDayOfWeek)
                                endCal.timeInMillis = startCal.timeInMillis
                                endCal.add(Calendar.DAY_OF_YEAR, 7)
                                endCal.add(Calendar.MILLISECOND, -1)
                            }
                            BudgetPeriod.MONTHLY -> {
                                startCal.set(Calendar.DAY_OF_MONTH, 1)
                                endCal.timeInMillis = startCal.timeInMillis
                                endCal.add(Calendar.MONTH, 1)
                                endCal.add(Calendar.MILLISECOND, -1)
                            }
                            BudgetPeriod.CUSTOM -> {
                                val days = (customDays.toIntOrNull() ?: 30).coerceIn(1, 365)
                                endCal.timeInMillis = startCal.timeInMillis
                                endCal.add(Calendar.DAY_OF_YEAR, days)
                                endCal.add(Calendar.MILLISECOND, -1)
                            }
                        }
                        onSave(
                            name.trim(),
                            selectedCatId,
                            selectedCatName,
                            amount,
                            currency,
                            period,
                            threshold,
                            startCal.timeInMillis,
                            endCal.timeInMillis
                        )
                    }
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun CreateGoalDialog(
    defaultCurrency: String,
    onDismiss: () -> Unit,
    onSave: (String, Double, Double, String, Long) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var targetStr by remember { mutableStateOf("") }
    var currentStr by remember { mutableStateOf("0") }
    var currency by remember { mutableStateOf(defaultCurrency) }
    var monthsAhead by remember { mutableStateOf("6") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Savings Goal") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Goal Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = targetStr,
                    onValueChange = { targetStr = it },
                    label = { Text("Target Amount ($currency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = currentStr,
                    onValueChange = { currentStr = it },
                    label = { Text("Starting Amount") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = monthsAhead,
                    onValueChange = { monthsAhead = it },
                    label = { Text("Target Timeline (months)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(SupportedCurrency.entries) { cur ->
                        FilterChip(
                            selected = currency == cur.code,
                            onClick = { currency = cur.code },
                            label = { Text(cur.code) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val target = targetStr.trim().toDoubleOrNull()
                    val current = currentStr.trim().toDoubleOrNull() ?: 0.0
                    val months = (monthsAhead.trim().toIntOrNull() ?: 6).coerceIn(1, 120)
                    if (name.isNotBlank() && target != null && target > 0.0 && current >= 0.0) {
                        val cal = Calendar.getInstance().apply { add(Calendar.MONTH, months) }
                        onSave(name.trim(), target, current, currency, cal.timeInMillis)
                    }
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

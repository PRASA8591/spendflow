package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.currency.CurrencyManager
import com.example.data.local.BudgetEntity
import com.example.data.local.DebtEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.SubscriptionEntity
import com.example.data.local.TransactionEntity
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun GlobalSearchDialog(
    transactions: List<TransactionEntity>,
    accounts: List<FinancialAccountEntity>,
    budgets: List<BudgetEntity>,
    subscriptions: List<SubscriptionEntity>,
    debts: List<DebtEntity>,
    currencyManager: CurrencyManager,
    onOpenAccount: (String) -> Unit,
    onEditTransaction: (TransactionEntity) -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenDebts: () -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val q = query.trim()

    val matchingAccounts = remember(q, accounts) {
        if (q.isBlank()) emptyList() else accounts.filter {
            !it.deleted && (it.name.contains(q, true) || (it.institutionName?.contains(q, true) == true))
        }.take(4)
    }
    val matchingTxs = remember(q, transactions) {
        if (q.isBlank()) emptyList() else transactions.asSequence().filter {
            !it.deleted && (
                it.categoryName.contains(q, true) ||
                    (it.note?.contains(q, true) == true) ||
                    it.paymentMethod.contains(q, true)
                )
        }.take(6).toList()
    }
    val matchingSubs = remember(q, subscriptions) {
        if (q.isBlank()) emptyList() else subscriptions.filter {
            !it.deleted && (it.name.contains(q, true) || (it.provider?.contains(q, true) == true))
        }.take(4)
    }
    val matchingDebts = remember(q, debts) {
        if (q.isBlank()) emptyList() else debts.filter {
            !it.deleted && (it.personName.contains(q, true) || (it.note?.contains(q, true) == true))
        }.take(4)
    }
    val matchingBudgets = remember(q, budgets) {
        if (q.isBlank()) emptyList() else budgets.filter {
            !it.deleted && (it.name.contains(q, true) || it.categoryName.contains(q, true))
        }.take(4)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Global Search", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search transactions, accounts, debts…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("global_search_input")
                )

                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (q.isBlank()) {
                        item {
                            Text(
                                text = "Search across transactions, accounts, budgets, subscriptions, and debts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else if (matchingAccounts.isEmpty() && matchingTxs.isEmpty() && matchingSubs.isEmpty() && matchingDebts.isEmpty() && matchingBudgets.isEmpty()) {
                        item {
                            Text("No matches found for \"$q\".", style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        items(matchingAccounts, key = { "acc_${it.id}" }) { acc ->
                            SearchResultTile("Account", acc.name, acc.currency) {
                                onDismiss()
                                onOpenAccount(acc.id)
                            }
                        }
                        items(matchingTxs, key = { "tx_${it.id}" }) { tx ->
                            SearchResultTile(
                                badge = "Transaction",
                                title = "${tx.categoryName}${tx.note?.let { " • $it" } ?: ""}",
                                trailing = currencyManager.format(tx.amount, tx.currency)
                            ) {
                                onDismiss()
                                onEditTransaction(tx)
                            }
                        }
                        items(matchingSubs, key = { "sub_${it.id}" }) { sub ->
                            SearchResultTile("Subscription", sub.name, currencyManager.format(sub.amount, sub.currency)) {
                                onDismiss()
                                onOpenSubscriptions()
                            }
                        }
                        items(matchingDebts, key = { "debt_${it.id}" }) { debt ->
                            SearchResultTile("Debt", debt.personName, currencyManager.format(debt.remainingAmount, debt.currency)) {
                                onDismiss()
                                onOpenDebts()
                            }
                        }
                        items(matchingBudgets, key = { "b_${it.id}" }) { b ->
                            SearchResultTile("Budget", b.name, currencyManager.format(b.amount, b.currency)) {
                                onDismiss()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun SearchResultTile(
    badge: String,
    title: String,
    trailing: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(badge, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
            Text(trailing, fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.labelMedium)
        }
    }
}

package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PendingActions
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.local.NotificationLogEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.model.DateFormatters
import com.example.notifications.NotificationChannels
import com.example.notifications.reader.NotificationAccessManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(
    settings: NotificationSettingsEntity?,
    logs: List<NotificationLogEntity>,
    baseCurrency: String,
    pendingReviewCount: Int = 0,
    onOpenSmartReader: () -> Unit = {},
    onOpenDetectedReview: () -> Unit = {},
    onUpdateSettings: ((NotificationSettingsEntity) -> NotificationSettingsEntity) -> Unit,
    onCheckAlertsNow: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val current = settings ?: NotificationSettingsEntity(userId = "")
    var hasPermission by remember {
        mutableStateOf(NotificationChannels.hasNotificationPermission(context))
    }
    val shareImportReady = remember(context) {
        NotificationAccessManager.isPlayCompliantShareImportReady(context)
    }
    var showPermissionRationale by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = NotificationChannels.hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
    }

    var lowBalanceInput by remember(current.lowBalanceThreshold) {
        mutableStateOf(current.lowBalanceThreshold.toInt().toString())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Smart Notifications") },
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
            // Section A: Play-Policy Compliant Share-to-SpendWise Bank Reader
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccountBalance,
                                contentDescription = "Smart bank alert parser",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Smart Bank Reader (Share & Paste)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (shareImportReady && current.smartDetectionEnabled) {
                                        "Smart Reader, Share-to-SpendFlow & Custom Rules Active (100% on-device)"
                                    } else {
                                        "Share-to-SpendFlow Ready • Local Parser Paused"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = current.smartDetectionEnabled,
                                onCheckedChange = { enabled ->
                                    onUpdateSettings { it.copy(smartDetectionEnabled = enabled) }
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenSmartReader,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("notif_open_smart_reader_button")
                            ) {
                                Text("Configure Reader")
                            }
                            Button(
                                onClick = onOpenDetectedReview,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("notif_open_review_button")
                            ) {
                                Icon(Icons.Rounded.PendingActions, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Review ($pendingReviewCount)")
                            }
                        }
                    }
                }
            }

            // Section B: SpendWise Posting Permission Banner
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (hasPermission) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = if (hasPermission) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsOff,
                            contentDescription = "Notification permission status"
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (hasPermission) "System Notifications Allowed" else "Notification Permission Needed",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (hasPermission) {
                                    "All 7 PrasaTek SpendFlow channels are registered and ready."
                                } else {
                                    "Grant permission so budget, low balance, and bill alerts reach your tray."
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (!hasPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            Button(
                                onClick = { showPermissionRationale = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("grant_notifications_button")
                            ) {
                                Text("Enable")
                            }
                        }
                    }
                }
            }

            // Budget Alerts
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        NotificationToggleRow(
                            title = "Budget Threshold Alerts",
                            subtitle = "Alerts at 50%, 80%, 100%, and exceeded limits",
                            checked = current.budgetAlertsEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(budgetAlertsEnabled = enabled) }
                            }
                        )
                        if (current.budgetAlertsEnabled) {
                            Text(
                                text = "Custom Budget Warning Threshold: ${current.budgetThresholdPercent}%",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Slider(
                                value = current.budgetThresholdPercent.toFloat(),
                                onValueChange = { pct ->
                                    onUpdateSettings { it.copy(budgetThresholdPercent = pct.toInt().coerceIn(50, 100)) }
                                },
                                valueRange = 50f..100f
                            )
                        }
                    }
                }
            }

            // Low Balance Alerts
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        NotificationToggleRow(
                            title = "Low Account Balance Alerts",
                            subtitle = "Warns when any active account falls below threshold",
                            checked = current.lowBalanceAlertsEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(lowBalanceAlertsEnabled = enabled) }
                            }
                        )
                        if (current.lowBalanceAlertsEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = lowBalanceInput,
                                    onValueChange = { lowBalanceInput = it },
                                    label = { Text("Default Threshold ($baseCurrency eq.)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = {
                                        val v = lowBalanceInput.toDoubleOrNull()?.coerceAtLeast(0.0) ?: return@OutlinedButton
                                        onUpdateSettings { it.copy(lowBalanceThreshold = v) }
                                    }
                                ) {
                                    Text("Apply")
                                }
                            }
                        }
                    }
                }
            }

            // Scheduled & Lifecycle Alerts
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        NotificationToggleRow(
                            title = "Daily Financial Summary",
                            subtitle = "Recap of daily income, expenses, and wealth at ${current.dailySummaryHour}:00",
                            checked = current.dailySummaryEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(dailySummaryEnabled = enabled) }
                            }
                        )
                        if (current.dailySummaryEnabled) {
                            Text(
                                text = "Preferred Summary Hour: ${current.dailySummaryHour}:00",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Slider(
                                value = current.dailySummaryHour.toFloat(),
                                onValueChange = { hr ->
                                    onUpdateSettings { it.copy(dailySummaryHour = hr.toInt().coerceIn(6, 22)) }
                                },
                                valueRange = 6f..22f
                            )
                        }
                        NotificationToggleRow(
                            title = "Weekly Reports",
                            subtitle = "7-day net cashflow and budget digest",
                            checked = current.weeklySummaryEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(weeklySummaryEnabled = enabled) }
                            }
                        )
                        NotificationToggleRow(
                            title = "Upcoming Payment Reminders",
                            subtitle = "Reminders 48 hours before recurring bills are due",
                            checked = current.paymentRemindersEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(paymentRemindersEnabled = enabled) }
                            }
                        )
                        NotificationToggleRow(
                            title = "Savings Goal Milestones",
                            subtitle = "Milestones at 25%, 50%, 75%, and 100% completion",
                            checked = current.goalMilestonesEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(goalMilestonesEnabled = enabled) }
                            }
                        )
                        NotificationToggleRow(
                            title = "Sync Error Alerts",
                            subtitle = "Alerts if offline operations fail repeated sync attempts",
                            checked = current.syncAlertsEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(syncAlertsEnabled = enabled) }
                            }
                        )
                    }
                }
            }

            item {
                OutlinedButton(
                    onClick = onCheckAlertsNow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("run_alert_check_button")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Evaluate Smart Alerts Now")
                }
            }

            if (logs.isNotEmpty()) {
                item {
                    Text("Recent Dispatched Alerts", style = MaterialTheme.typography.titleMedium)
                }
                items(logs.take(15), key = { it.dedupKey }) { log ->
                    val timeStr = DateFormatters.formatDateTimeShort(log.sentAtMillis)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(log.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(timeStr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(log.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showPermissionRationale) {
        AlertDialog(
            onDismissRequest = { showPermissionRationale = false },
            title = { Text(stringResource(R.string.notification_permission_rationale_title)) },
            text = { Text(stringResource(R.string.notification_permission_rationale_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPermissionRationale = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                ) { Text("Allow Notifications") }
            },
            dismissButton = {
                TextButton(onClick = { showPermissionRationale = false }) { Text("Not Now") }
            }
        )
    }
}

@Composable
private fun NotificationToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

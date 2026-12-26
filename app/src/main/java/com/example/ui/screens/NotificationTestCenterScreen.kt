package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.currency.CurrencyFormatter
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.local.SanitizedReaderDiagnostics
import com.example.notifications.reader.NotificationAccessManager
import com.example.notifications.reader.NotificationRecognitionDiagnostic
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationTestCenterScreen(
    sources: List<NotificationSourceConfigEntity>,
    diagnostics: SanitizedReaderDiagnostics,
    lastTestResult: NotificationRecognitionDiagnostic?,
    onBack: () -> Unit,
    onRunDiagnosticTest: (packageName: String, title: String, body: String, listenerEnabled: Boolean) -> Unit,
    onOpenSourceMapping: () -> Unit,
    onClearDiagnostics: () -> Unit
) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val dateFmt = remember { SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.US) }

    var notificationAccessEnabled by remember {
        mutableStateOf(NotificationAccessManager.isNotificationListenerEnabled(context))
    }
    var postNotifGranted by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else true
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationAccessEnabled = NotificationAccessManager.isNotificationListenerEnabled(context)
                postNotifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                } else true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var testPackage by remember(sources) {
        mutableStateOf(sources.firstOrNull { it.packageName == "lk.combank.digital" }?.packageName ?: "lk.combank.digital")
    }
    var testTitle by remember { mutableStateOf("ComBank Digital Alert") }
    var testBody by remember { mutableStateOf("LKR 4,250.00 paid at Keells Super using Card ending 4821 Ref TXN98234") }
    var showSourceMenu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reader Test Center") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("test_center_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Live Permission & Service Status (distinctly separating POST_NOTIFICATIONS vs Notification Access)
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("System Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            DiagnosticRow("Notification Access (Reader)", if (notificationAccessEnabled) "Enabled" else "Disabled", notificationAccessEnabled)
                            DiagnosticRow("Listener Service", if (diagnostics.listenerConnected || notificationAccessEnabled) "Connected / Ready" else "Disconnected", diagnostics.listenerConnected || notificationAccessEnabled)
                            DiagnosticRow("App Alerts (POST_NOTIFICATIONS)", if (postNotifGranted) "Granted" else "Not Granted", postNotifGranted)
                            DiagnosticRow("Configured Sources", "${sources.count { it.enabled }} enabled / ${sources.size} total", sources.any { it.enabled })
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { NotificationAccessManager.openNotificationListenerSettings(context) },
                                    modifier = Modifier.testTag("open_notif_access_settings_button")
                                ) {
                                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Notification Access")
                                }
                                OutlinedButton(onClick = onOpenSourceMapping) {
                                    Text("Manage Sources")
                                }
                            }
                        }
                    }
                }

                // 2. Last Live Notification Diagnostics (Sanitized - zero raw text!)
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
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
                                Text("Last Notification Diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                if (diagnostics.lastReceivedAtMillis > 0L) {
                                    TextButton(onClick = onClearDiagnostics) { Text("Clear") }
                                }
                            }
                            if (diagnostics.lastReceivedAtMillis <= 0L) {
                                Text(
                                    "No live notifications recorded yet. Raw notification text is never stored in diagnostic logs.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                DiagnosticRow("Last Received", dateFmt.format(Date(diagnostics.lastReceivedAtMillis)), true)
                                DiagnosticRow("App Package", diagnostics.lastAppPackage, diagnostics.sourceMatched)
                                DiagnosticRow("Recognition Result", diagnostics.lastStatus.ifBlank { "—" }, diagnostics.transactionDetected)
                                DiagnosticRow("Parser Result", diagnostics.lastParserResult.ifBlank { "—" }, diagnostics.transactionDetected)
                                DiagnosticRow("Linked Account", diagnostics.lastLinkedAccount.ifBlank { "None" }, diagnostics.accountMatched)
                                DiagnosticRow("Duplicate Status", if (diagnostics.duplicateDetected) "Duplicate Skipped" else "Not Duplicate", !diagnostics.duplicateDetected)
                                if (diagnostics.lastFailureReason.isNotBlank()) {
                                    DiagnosticRow("Reason / Note", diagnostics.lastFailureReason, false)
                                }
                            }
                        }
                    }
                }

                // 3. Interactive Parser Test Runner
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Interactive Test Recognition", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Runs the exact real source matcher, parser, account linker, and duplicate checker without adding anything to your ledger.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            ExposedDropdownMenuBox(
                                expanded = showSourceMenu,
                                onExpandedChange = { showSourceMenu = !showSourceMenu }
                            ) {
                                OutlinedTextField(
                                    value = testPackage,
                                    onValueChange = { testPackage = it.trim() },
                                    label = { Text("Source Package") },
                                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showSourceMenu) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .menuAnchor(MenuAnchorType.PrimaryEditable)
                                        .testTag("test_center_package_input")
                                )
                                ExposedDropdownMenu(
                                    expanded = showSourceMenu,
                                    onDismissRequest = { showSourceMenu = false }
                                ) {
                                    sources.forEach { src ->
                                        DropdownMenuItem(
                                            text = { Text("${src.displayName} (${src.packageName})") },
                                            onClick = {
                                                testPackage = src.packageName
                                                testTitle = "${src.displayName} Alert"
                                                showSourceMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = testTitle,
                                onValueChange = { testTitle = it },
                                label = { Text("Sample Notification Title") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("test_center_title_input")
                            )
                            OutlinedTextField(
                                value = testBody,
                                onValueChange = { testBody = it },
                                label = { Text("Sample Notification Body") },
                                minLines = 2,
                                modifier = Modifier.fillMaxWidth().testTag("test_center_body_input")
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    testPackage = "lk.combank.digital"
                                    testTitle = "ComBank Digital"
                                    testBody = "Your OTP for login is 482910. Do not share this code."
                                }) { Text("OTP Sample") }
                                OutlinedButton(onClick = {
                                    testPackage = "lk.boc.smartpassbook"
                                    testTitle = "BOC SmartPassbook"
                                    testBody = "LKR 25,000.00 credited as Salary to A/C ending 1004 Ref SAL2026"
                                }) { Text("Income Sample") }
                            }
                            Button(
                                onClick = {
                                    onRunDiagnosticTest(testPackage, testTitle, testBody, notificationAccessEnabled)
                                },
                                modifier = Modifier.fillMaxWidth().testTag("run_diagnostic_test_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Run Recognition Check")
                            }
                        }
                    }
                }

                // 4. Checklist Result Card
                lastTestResult?.let { res ->
                    item {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (res.status.isSuccess) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                }
                            ),
                            modifier = Modifier.testTag("diagnostic_result_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = res.status.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                if (res.failureReason.isNotBlank()) {
                                    Text(res.failureReason, style = MaterialTheme.typography.bodySmall)
                                }
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                DiagnosticRow("Source", res.sourceName, res.sourceMatched)
                                DiagnosticRow("Source Matched", if (res.sourceMatched) "YES" else "NO", res.sourceMatched)
                                DiagnosticRow("Account Matched", if (res.accountMatched) "YES (${res.linkedAccountName})" else "NO", res.accountMatched)
                                DiagnosticRow("Transaction Detected", if (res.transactionDetected) "YES" else "NO", res.transactionDetected)
                                DiagnosticRow(
                                    "Amount Extracted",
                                    res.amountExtracted?.let { CurrencyFormatter.format(it, res.currency.ifBlank { "LKR" }) } ?: "Not Found",
                                    res.amountExtracted != null
                                )
                                DiagnosticRow("Transaction Type", res.transactionType.ifBlank { "—" }, res.transactionType.isNotBlank())
                                DiagnosticRow("Currency", res.currency.ifBlank { "—" }, res.currency.isNotBlank())
                                DiagnosticRow("Duplicate", if (res.isDuplicate) "YES" else "NO", !res.isDuplicate)
                                DiagnosticRow("Review Status", res.reviewStatus.ifBlank { res.status.label }, res.status.isSuccess)
                            }
                        }
                    }
                }

                // 5. Setup Guide
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Notification Access Setup Guide", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            NotificationAccessManager.setupGuideSteps.forEachIndexed { idx, step ->
                                Text(
                                    text = "${idx + 1}. $step",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String, ok: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp)
                )
                Text(value, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
            }
        }
    }
}

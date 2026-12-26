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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.local.NotificationSourceConfigEntity
import com.example.notifications.reader.NotificationAccessManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyCenterScreen(
    sources: List<NotificationSourceConfigEntity>,
    smartDetectionEnabled: Boolean,
    aiConsentGranted: Boolean,
    onBack: () -> Unit,
    onToggleSmartDetection: (Boolean) -> Unit,
    onToggleAiConsent: (Boolean) -> Unit,
    onOpenSourceMapping: () -> Unit,
    onOpenTestCenter: () -> Unit,
    onExportReviewHistory: () -> Unit,
    onWipeReaderHistory: () -> Unit
) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val listenerEnabled = remember { NotificationAccessManager.isNotificationListenerEnabled(context) }
    val postNotifGranted = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }
    var showWipeConfirm by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Privacy Center") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("privacy_center_back_button")) {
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
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.PrivacyTip, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Text(
                                    "On-Device Privacy Guarantee",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            Text(
                                "Raw banking notifications are parsed strictly on your device. They are never logged, never uploaded to Firestore, and never shared with AI models. PrasaTek SpendFlow requests zero SMS permissions.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }

                item {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Notification Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            PrivacyStatusLine("POST_NOTIFICATIONS (App Alerts)", if (postNotifGranted) "Granted" else "Off")
                            PrivacyStatusLine("NotificationListenerService (Opt-in Reader)", if (listenerEnabled) "Enabled" else "Disabled")
                            PrivacyStatusLine("SMS Permissions (READ_SMS / RECEIVE_SMS)", "Not Requested (Play Safe)")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { NotificationAccessManager.openNotificationListenerSettings(context) },
                                    modifier = Modifier.testTag("privacy_open_listener_settings")
                                ) {
                                    Text("Android Access Settings")
                                }
                                OutlinedButton(onClick = onOpenTestCenter) {
                                    Text("Test Center")
                                }
                            }
                        }
                    }
                }

                item {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Data Processing Controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Local Smart Bank Reader", fontWeight = FontWeight.Medium)
                                    Text("Parse opt-in notifications locally into your Review queue.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = smartDetectionEnabled,
                                    onCheckedChange = onToggleSmartDetection,
                                    modifier = Modifier.testTag("privacy_smart_detection_switch")
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("AI Assistant Financial Summary", fontWeight = FontWeight.Medium)
                                    Text("Share aggregated totals only when you ask the AI assistant.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = aiConsentGranted,
                                    onCheckedChange = onToggleAiConsent,
                                    modifier = Modifier.testTag("privacy_ai_consent_switch")
                                )
                            }
                        }
                    }
                }

                item {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Connected Sources (${sources.count { it.enabled }} active)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            val totalDetected = remember(sources) { sources.sumOf { it.detectedCount } }
                            Text(
                                "Total detected alerts tracked locally: $totalDetected",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(onClick = onOpenSourceMapping, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.Security, contentDescription = null)
                                Spacer(Modifier.height(0.dp).padding(end = 8.dp))
                                Text("Review Source Mappings")
                            }
                            OutlinedButton(
                                onClick = onExportReviewHistory,
                                modifier = Modifier.fillMaxWidth().testTag("privacy_export_review_history_button")
                            ) {
                                Icon(Icons.Default.FileDownload, contentDescription = null)
                                Spacer(Modifier.height(0.dp).padding(end = 8.dp))
                                Text("Export Review History (CSV)")
                            }
                            OutlinedButton(
                                onClick = { showWipeConfirm = true },
                                modifier = Modifier.fillMaxWidth().testTag("privacy_wipe_reader_data_button")
                            ) {
                                Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.height(0.dp).padding(end = 8.dp))
                                Text("Wipe Local Reader History", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text("Wipe Local Reader Data?") },
            text = { Text("This clears detected review items, fingerprints, and sanitized diagnostics stored locally on this device. Confirmed transactions are not affected.") },
            confirmButton = {
                Button(
                    onClick = {
                        onWipeReaderHistory()
                        showWipeConfirm = false
                    },
                    modifier = Modifier.testTag("confirm_wipe_reader_button")
                ) {
                    Text("Wipe")
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun PrivacyStatusLine(label: String, status: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(status, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    }
}

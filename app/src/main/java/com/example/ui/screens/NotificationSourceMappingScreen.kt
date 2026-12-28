package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.local.DetectedTransactionEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.local.SmsSenderMappingEntity
import com.example.data.model.DateFormatters
import com.example.notifications.reader.NotificationAccessManager
import com.example.notifications.reader.SmsSenderMatcher
import java.util.UUID

/**
 * Simple SMS Sender Name Auto-Detection & Mapping screen.
 *
 * Users configure only 3 fields per mapping:
 * 1. SMS Sender Name (e.g., COMBANK, BOC, HNB)
 * 2. Linked Financial Account
 * 3. Enable / Disable toggle
 *
 * Includes explicit RECEIVE_SMS runtime permission disclosure plus a supported
 * NotificationListenerService fallback when SMS permission is restricted/unavailable.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSourceMappingScreen(
    sources: List<NotificationSourceConfigEntity>,
    accounts: List<FinancialAccountEntity>,
    detectedTransactions: List<DetectedTransactionEntity>,
    smsSenderMappings: List<SmsSenderMappingEntity> = emptyList(),
    onBack: () -> Unit,
    onSaveSource: (NotificationSourceConfigEntity) -> Unit = {},
    onToggleSource: (NotificationSourceConfigEntity, Boolean) -> Unit = { _, _ -> },
    onDeleteSource: (String) -> Unit = {},
    onSaveSmsMapping: (SmsSenderMappingEntity) -> Unit = {},
    onToggleSmsMapping: (SmsSenderMappingEntity, Boolean) -> Unit = { _, _ -> },
    onDeleteSmsMapping: (String) -> Unit = {},
    onOpenTestCenter: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activeAccounts = remember(accounts) { accounts.filter { !it.deleted && !it.archived } }

    var hasSmsPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasNotifAccess by remember {
        mutableStateOf(NotificationAccessManager.isNotificationListenerEnabled(context))
    }

    var showSmsDisclosureDialog by remember { mutableStateOf(false) }
    var showEditDialog by remember { mutableStateOf(false) }
    var editingMapping by remember { mutableStateOf<SmsSenderMappingEntity?>(null) }
    var pendingDeleteMapping by remember { mutableStateOf<SmsSenderMappingEntity?>(null) }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasSmsPermission = granted
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasSmsPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECEIVE_SMS
                ) == PackageManager.PERMISSION_GRANTED
                hasNotifAccess = NotificationAccessManager.isNotificationListenerEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("SMS Sender Mapping", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("sms_mapping_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenTestCenter,
                        modifier = Modifier.testTag("sms_mapping_test_center_button")
                    ) {
                        Icon(Icons.Rounded.BugReport, contentDescription = "Open Reader Test Center")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    editingMapping = null
                    showEditDialog = true
                },
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text("Add Sender") },
                modifier = Modifier.testTag("add_sms_sender_fab")
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Permission & Fallback Status Card
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (hasSmsPermission || hasNotifAccess) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
                        }
                    ),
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
                                imageVector = if (hasSmsPermission) Icons.Rounded.CheckCircle else Icons.Rounded.Sms,
                                contentDescription = null,
                                tint = if (hasSmsPermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (hasSmsPermission) {
                                        "SMS Auto-Detection Active"
                                    } else {
                                        "SMS Permission Optional"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (hasSmsPermission) {
                                        "Only your enabled sender IDs below are processed. OTPs, ads & unconfigured senders are ignored."
                                    } else {
                                        "Allow incoming SMS detection, or use Notification Access as the supported fallback for SMS alerts."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!hasSmsPermission) {
                                Button(
                                    onClick = { showSmsDisclosureDialog = true },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("request_sms_permission_button")
                                ) {
                                    Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Allow SMS")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("sms_mapping_notif_fallback_button")
                            ) {
                                Icon(
                                    if (hasNotifAccess) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (hasNotifAccess) "Fallback Active" else "Notif Fallback")
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Warning,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Privacy: Raw SMS & OTPs are never stored or sent to the cloud or AI. Ambiguous alerts go to Review.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Quick Example Presets when list is empty
            if (smsSenderMappings.isEmpty()) {
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "No SMS Senders Configured",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Map your bank's SMS sender name directly to an account. Examples: COMBANK → Commercial Bank, BOC → BOC Account, HNB → HNB Account.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val defaultAcc = activeAccounts.firstOrNull()
                            if (defaultAcc != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf("COMBANK", "BOC", "HNB").forEach { preset ->
                                        OutlinedButton(
                                            onClick = {
                                                val now = System.currentTimeMillis()
                                                onSaveSmsMapping(
                                                    SmsSenderMappingEntity(
                                                        id = "sms_${UUID.randomUUID()}",
                                                        userId = "",
                                                        senderName = preset,
                                                        linkedAccountId = defaultAcc.id,
                                                        enabled = true,
                                                        createdAtMillis = now,
                                                        updatedAtMillis = now
                                                    )
                                                )
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("preset_sender_${preset.lowercase()}")
                                        ) {
                                            Text("+ $preset", maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                item {
                    Text(
                        text = "Configured Senders (${smsSenderMappings.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                items(smsSenderMappings, key = { it.id }) { mapping ->
                    val linkedAccount = accounts.firstOrNull { it.id == mapping.linkedAccountId }
                    SmsSenderMappingCard(
                        mapping = mapping,
                        linkedAccountName = linkedAccount?.name ?: "Select Account",
                        linkedAccountCurrency = linkedAccount?.currency.orEmpty(),
                        onToggle = { enabled -> onToggleSmsMapping(mapping, enabled) },
                        onEdit = {
                            editingMapping = mapping
                            showEditDialog = true
                        },
                        onDelete = { pendingDeleteMapping = mapping }
                    )
                }
            }

            // Compact note on existing app notification sources (preserved)
            if (sources.isNotEmpty()) {
                item {
                    val enabledAppSources = sources.count { it.enabled }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "App notification fallback active for $enabledAppSources configured banking app(s).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSmsDisclosureDialog) {
        AlertDialog(
            onDismissRequest = { showSmsDisclosureDialog = false },
            icon = { Icon(Icons.Rounded.Security, contentDescription = null) },
            title = { Text("Incoming SMS Detection Disclosure", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "PrasaTek SpendFlow requests RECEIVE_SMS only to read newly arriving bank SMS messages from the sender names you explicitly enable (like COMBANK, BOC, HNB).\n\n" +
                        "• We do NOT request broad SMS inbox history (READ_SMS).\n" +
                        "• Unconfigured senders, OTPs, login alerts, and ads are ignored immediately.\n" +
                        "• Raw SMS text is discarded after parsing and never uploaded or sent to AI.\n" +
                        "• Note: If distributing via Google Play, SMS permissions are restricted; Notification Access remains available as the supported fallback."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSmsDisclosureDialog = false
                        smsPermissionLauncher.launch(Manifest.permission.RECEIVE_SMS)
                    },
                    modifier = Modifier.testTag("confirm_sms_disclosure_button")
                ) {
                    Text("Continue")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSmsDisclosureDialog = false }) {
                    Text("Use Fallback Instead")
                }
            }
        )
    }

    if (showEditDialog) {
        SmsSenderMappingDialog(
            existing = editingMapping,
            accounts = activeAccounts,
            onDismiss = { showEditDialog = false },
            onSave = { senderName, linkedAccountId, enabled ->
                val now = System.currentTimeMillis()
                val existing = editingMapping
                onSaveSmsMapping(
                    SmsSenderMappingEntity(
                        id = existing?.id ?: "sms_${UUID.randomUUID()}",
                        userId = existing?.userId.orEmpty(),
                        senderName = SmsSenderMatcher.normalizeSenderName(senderName),
                        linkedAccountId = linkedAccountId,
                        enabled = enabled,
                        detectedCount = existing?.detectedCount ?: 0,
                        lastDetectedAtMillis = existing?.lastDetectedAtMillis ?: 0L,
                        createdAtMillis = existing?.createdAtMillis?.takeIf { it > 0L } ?: now,
                        updatedAtMillis = now
                    )
                )
                showEditDialog = false
            }
        )
    }

    pendingDeleteMapping?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteMapping = null },
            title = { Text("Remove ${target.senderName}?") },
            text = { Text("Incoming alerts from ${target.senderName} will no longer be auto-detected. Existing transactions remain safe.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSmsMapping(target.id)
                        pendingDeleteMapping = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteMapping = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SmsSenderMappingCard(
    mapping: SmsSenderMappingEntity,
    linkedAccountName: String,
    linkedAccountCurrency: String,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sms_mapping_card_${mapping.senderName.lowercase()}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (mapping.enabled) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Icon(
                            Icons.Rounded.Sms,
                            contentDescription = null,
                            tint = if (mapping.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(8.dp).size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mapping.senderName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.AccountBalance,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (linkedAccountCurrency.isNotBlank()) {
                                    "$linkedAccountName ($linkedAccountCurrency)"
                                } else {
                                    linkedAccountName
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Switch(
                    checked = mapping.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("sms_toggle_${mapping.senderName.lowercase()}")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val stats = if (mapping.lastDetectedAtMillis > 0L) {
                    "${mapping.detectedCount} detected • ${DateFormatters.formatDateTimeShort(mapping.lastDetectedAtMillis)}"
                } else {
                    if (mapping.enabled) "Active • Waiting for alert" else "Disabled"
                }
                Text(
                    text = stats,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.testTag("edit_sms_${mapping.senderName.lowercase()}")
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit ${mapping.senderName}", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("delete_sms_${mapping.senderName.lowercase()}")
                    ) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = "Delete ${mapping.senderName}",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmsSenderMappingDialog(
    existing: SmsSenderMappingEntity?,
    accounts: List<FinancialAccountEntity>,
    onDismiss: () -> Unit,
    onSave: (senderName: String, linkedAccountId: String, enabled: Boolean) -> Unit
) {
    var senderName by remember { mutableStateOf(existing?.senderName.orEmpty()) }
    var selectedAccountId by remember {
        mutableStateOf(
            existing?.linkedAccountId?.takeIf { id -> accounts.any { it.id == id } }
                ?: accounts.firstOrNull()?.id.orEmpty()
        )
    }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    var accountMenuExpanded by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val selectedAccountLabel = accounts.firstOrNull { it.id == selectedAccountId }
        ?.let { "${it.name} (${it.currency})" }
        ?: "Select Account"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (existing == null) "Add SMS Sender Mapping" else "Edit SMS Sender Mapping",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = senderName,
                    onValueChange = {
                        senderName = it.uppercase().take(32)
                        validationError = null
                    },
                    label = { Text("SMS Sender Name") },
                    placeholder = { Text("e.g. COMBANK, BOC, HNB") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sms_sender_name_input")
                )

                Box(modifier = Modifier.fillMaxWidth()) {
                    ExposedDropdownMenuBox(
                        expanded = accountMenuExpanded,
                        onExpandedChange = { accountMenuExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = selectedAccountLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Linked Financial Account") },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = accountMenuExpanded)
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor()
                                .testTag("sms_account_dropdown")
                        )
                        DropdownMenu(
                            expanded = accountMenuExpanded,
                            onDismissRequest = { accountMenuExpanded = false }
                        ) {
                            accounts.forEach { acc ->
                                DropdownMenuItem(
                                    text = { Text("${acc.name} (${acc.currency})") },
                                    onClick = {
                                        selectedAccountId = acc.id
                                        validationError = null
                                        accountMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Enable auto-detection", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        modifier = Modifier.testTag("sms_dialog_enable_switch")
                    )
                }

                if (validationError != null) {
                    Text(
                        text = validationError.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val err = SmsSenderMatcher.validateMapping(senderName, selectedAccountId)
                    if (err != null) {
                        validationError = err
                    } else {
                        onSave(senderName, selectedAccountId, enabled)
                    }
                },
                modifier = Modifier.testTag("save_sms_mapping_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

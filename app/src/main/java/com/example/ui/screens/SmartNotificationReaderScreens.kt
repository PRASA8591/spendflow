package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PendingActions
import androidx.compose.material.icons.rounded.Rule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.currency.CurrencyManager
import com.example.data.local.BankParserTemplateEntity
import com.example.data.local.DetectedTransactionEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NotificationSettingsEntity
import com.example.data.local.NotificationSourceConfigEntity
import com.example.data.model.CategoryItem
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DateFormatters
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import com.example.notifications.NotificationChannels
import com.example.notifications.reader.DetectionOutcome
import com.example.notifications.reader.NotificationAccessManager
import com.example.ui.components.EmptyFinanceState
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartDetectionScreen(
    settings: NotificationSettingsEntity?,
    sources: List<NotificationSourceConfigEntity>,
    accounts: List<FinancialAccountEntity>,
    pendingReviewCount: Int,
    bankParserTemplates: List<BankParserTemplateEntity> = emptyList(),
    prefillSharedText: String? = null,
    onConsumePrefillSharedText: () -> Unit = {},
    onIngestAlertText: (sourceLabel: String, rawText: String, onDone: (DetectionOutcome) -> Unit) -> Unit = { _, _, _ -> },
    onSaveTemplate: (label: String, keyword: String, amountRegex: String, merchantRegex: String, defaultType: String, defaultCurrency: String?) -> Unit = { _, _, _, _, _, _ -> },
    onDeleteTemplate: (String) -> Unit = {},
    onWipeLocalReaderData: () -> Unit = {},
    onUpdateSettings: ((NotificationSettingsEntity) -> NotificationSettingsEntity) -> Unit,
    onToggleSource: (packageName: String, enabled: Boolean) -> Unit,
    onSetSourceDefaultAccount: (packageName: String, accountId: String?) -> Unit,
    onAddCustomSource: (packageName: String, displayName: String, defaultAccountId: String?) -> Unit,
    onOpenReviewScreen: () -> Unit,
    onOpenPostNotificationsSettings: () -> Unit,
    onOpenSourceMapping: () -> Unit = {},
    onOpenTestCenter: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val current = settings ?: NotificationSettingsEntity(userId = "")

    val shareReady = remember(context) {
        NotificationAccessManager.isPlayCompliantShareImportReady(context)
    }
    var postGranted by remember {
        mutableStateOf(NotificationChannels.hasNotificationPermission(context))
    }
    var listenerEnabled by remember {
        mutableStateOf(NotificationAccessManager.isNotificationListenerEnabled(context))
    }
    var showListenerDisclosureDialog by remember { mutableStateOf(false) }
    var showAddSourceDialog by remember { mutableStateOf(false) }
    var showAddTemplateDialog by remember { mutableStateOf(false) }
    var showWipeConfirmDialog by remember { mutableStateOf(false) }
    var pasteSourceLabel by remember { mutableStateOf("Bank SMS / Alert") }
    var pasteAlertText by remember { mutableStateOf("") }

    LaunchedEffect(prefillSharedText) {
        if (!prefillSharedText.isNullOrBlank()) {
            pasteAlertText = prefillSharedText
            onConsumePrefillSharedText()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                postGranted = NotificationChannels.hasNotificationPermission(context)
                listenerEnabled = NotificationAccessManager.isNotificationListenerEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeAccounts = remember(accounts) { accounts.filter { !it.deleted && !it.archived } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Smart Bank Reader") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = onOpenReviewScreen,
                        modifier = Modifier.testTag("smart_detection_review_action")
                    ) {
                        Text(if (pendingReviewCount > 0) "Review ($pendingReviewCount)" else "Review")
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
            // Quick links to Source Mapping & Test Center
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenSourceMapping,
                        modifier = Modifier.weight(1f).testTag("open_source_mapping_button")
                    ) {
                        Text("Source Mapping")
                    }
                    OutlinedButton(
                        onClick = onOpenTestCenter,
                        modifier = Modifier.weight(1f).testTag("open_test_center_button")
                    ) {
                        Text("Test Center")
                    }
                }
            }

            // Section 1: Play-Policy Compliant Share-to-SpendFlow & Opt-In Live Notification Reader
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = if (shareReady) Icons.Rounded.Share else Icons.Rounded.NotificationsActive,
                                contentDescription = "Share to PrasaTek SpendFlow",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Share-to-SpendFlow & Local Parser Ready",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Privacy-safe and Google Play compliant: share any bank SMS/alert to PrasaTek SpendFlow, paste text below, or optionally enable Notification Access. Raw messages stay 100% on-device.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (listenerEnabled) {
                                        "Live Bank Notification Access: Enabled"
                                    } else {
                                        "Live Bank Notification Access: Off (Optional)"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (listenerEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (listenerEnabled) {
                                        "Posted banking & wallet notifications are parsed locally on-device. Uncertain alerts wait in Pending Review."
                                    } else {
                                        "Opt-in only: enable Notification Access if you want posted bank alerts detected automatically on this device without SMS permissions."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedButton(
                                    onClick = { showListenerDisclosureDialog = true },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("notification_access_settings_button")
                                ) {
                                    Text(
                                        if (listenerEnabled) {
                                            "Manage Android Notification Access"
                                        } else {
                                            "Enable Live Notification Access (Opt-In)"
                                        }
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = onOpenReviewScreen,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_detected_review_button")
                        ) {
                            Icon(Icons.Rounded.PendingActions, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Review Pending Queue ($pendingReviewCount)")
                        }
                    }
                }
            }

            // Section 2: Paste or Inspect Shared Bank Alert Text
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
                        Text(
                            text = "Parse Bank / Card Alert Text",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedTextField(
                            value = pasteSourceLabel,
                            onValueChange = { pasteSourceLabel = it },
                            label = { Text("Source / Bank Label") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pasteAlertText,
                            onValueChange = { pasteAlertText = it },
                            label = { Text("Paste bank SMS or alert text") },
                            placeholder = { Text("e.g. Card purchase of USD 24.50 at Blue Bottle Coffee") },
                            minLines = 3,
                            maxLines = 5,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("paste_bank_alert_input")
                        )
                        Button(
                            enabled = pasteAlertText.trim().length >= 5,
                            onClick = {
                                val text = pasteAlertText.trim()
                                val label = pasteSourceLabel.trim().ifBlank { "Shared Bank Alert" }
                                onIngestAlertText(label, text) { outcome ->
                                    if (outcome == DetectionOutcome.QUEUED_FOR_REVIEW || outcome == DetectionOutcome.AUTO_SAVED) {
                                        pasteAlertText = ""
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("analyze_bank_alert_button")
                        ) {
                            Text("Extract & Send to Review Queue")
                        }
                    }
                }
            }

            // Clear Notice: Posting Notifications Permission
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Budget & Bill Alerts (${if (postGranted) "Allowed" else "Off"})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Budget and renewal reminders use standard Android notifications (${if (postGranted) "Allowed" else "Off"}). Notification Access above is strictly opt-in.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = onOpenPostNotificationsSettings) {
                            Text("Alerts")
                        }
                    }
                }
            }

            // Reader & Review Controls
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
                        Text("Parser & Safety Controls", style = MaterialTheme.typography.titleMedium)

                        ReaderToggleRow(
                            title = "Enable Smart Bank Reader",
                            subtitle = "Allow parsing shared or pasted bank, card & wallet transaction text locally",
                            checked = current.smartDetectionEnabled,
                            testTag = "toggle_smart_detection",
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(smartDetectionEnabled = enabled) }
                            }
                        )
                        ReaderToggleRow(
                            title = "Queue All Shared Alerts for Review",
                            subtitle = "Always hold parsed alerts in the Review Queue before affecting ledger balances",
                            checked = current.queueUncertainForReview,
                            testTag = "toggle_queue_review",
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(queueUncertainForReview = enabled) }
                            }
                        )
                        ReaderToggleRow(
                            title = "Notify When Review Needed",
                            subtitle = "Show a local PrasaTek SpendFlow reminder when parsed alerts await approval",
                            checked = current.pendingReviewAlertsEnabled,
                            testTag = "toggle_review_alert",
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(pendingReviewAlertsEnabled = enabled) }
                            }
                        )
                    }
                }
            }

            // Custom Parsing Templates
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Rule, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = "Custom Bank Rules (${bankParserTemplates.size})",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            OutlinedButton(
                                onClick = { showAddTemplateDialog = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("add_parser_template_button")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add Rule")
                            }
                        }
                        if (bankParserTemplates.isEmpty()) {
                            Text(
                                text = "Add custom keyword & regex rules to tailor parsing for your regional bank SMS format.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            bankParserTemplates.forEach { tpl ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(tpl.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                text = "Keyword: '${tpl.senderOrKeyword}' • ${tpl.defaultType.uppercase()}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(onClick = { onDeleteTemplate(tpl.id) }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Delete parser rule", tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Local-Only Privacy & Wipe Data Card
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                Icons.Rounded.Security,
                                contentDescription = "Local privacy guarantee",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "100% On-Device Privacy Guarantee",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "OTPs, verification codes, passwords, login alerts, failed attempts, and promotions are strictly ignored. Raw SMS/alert text never leaves your device or touches Firebase/AI.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { showWipeConfirmDialog = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wipe_bank_reader_data_button")
                        ) {
                            Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Wipe Local Bank Reader History")
                        }
                    }
                }
            }

            // Supported Bank & Wallet Sources Account Mapping
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Account Mapping (${sources.count { it.enabled }}/${sources.size})", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Map each bank/wallet label to a default PrasaTek SpendFlow account",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = { showAddSourceDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("add_custom_source_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add Source")
                    }
                }
            }

            items(sources, key = { it.id }) { source ->
                NotificationSourceCard(
                    source = source,
                    accounts = activeAccounts,
                    onToggle = { enabled -> onToggleSource(source.packageName, enabled) },
                    onSelectAccount = { accId -> onSetSourceDefaultAccount(source.packageName, accId) }
                )
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    if (showAddSourceDialog) {
        AddCustomNotificationSourceDialog(
            accounts = activeAccounts,
            onDismiss = { showAddSourceDialog = false },
            onAdd = { pkg, name, accId ->
                onAddCustomSource(pkg, name, accId)
                showAddSourceDialog = false
            }
        )
    }

    if (showAddTemplateDialog) {
        AddBankParserTemplateDialog(
            onDismiss = { showAddTemplateDialog = false },
            onSave = { label, keyword, amtRegex, merchRegex, defaultType, defaultCurrency ->
                onSaveTemplate(label, keyword, amtRegex, merchRegex, defaultType, defaultCurrency)
                showAddTemplateDialog = false
            }
        )
    }

    if (showListenerDisclosureDialog) {
        AlertDialog(
            onDismissRequest = { showListenerDisclosureDialog = false },
            title = { Text("On-Device Notification Access Disclosure", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "PrasaTek SpendFlow optionally reads posted transaction notifications locally on your device to detect expenses and deposits.\n\n" +
                        "• OTPs, verification codes, security alerts, failed attempts, and promotions are strictly ignored.\n" +
                        "• Raw notification text never leaves your device and is never sent to Firebase or AI.\n" +
                        "• You can disable Notification Access anytime in Android Settings, or continue using Share-to-SpendFlow and Paste."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showListenerDisclosureDialog = false
                        NotificationAccessManager.openNotificationListenerSettings(context)
                    }
                ) { Text("Open Android Settings") }
            },
            dismissButton = {
                TextButton(onClick = { showListenerDisclosureDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showWipeConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showWipeConfirmDialog = false },
            title = { Text("Wipe Local Bank Reader Data?") },
            text = { Text("Removes all parsed pending/approved/rejected alert records and custom parser templates on this device. Already saved ledger transactions are not affected.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onWipeLocalReaderData()
                        showWipeConfirmDialog = false
                    }
                ) { Text("Wipe Data", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirmDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun AddBankParserTemplateDialog(
    onDismiss: () -> Unit,
    onSave: (label: String, keyword: String, amountRegex: String, merchantRegex: String, defaultType: String, defaultCurrency: String?) -> Unit
) {
    var label by remember { mutableStateOf("") }
    var keyword by remember { mutableStateOf("") }
    var amountRegex by remember { mutableStateOf("""([0-9,]+\.[0-9]{2})""") }
    var merchantRegex by remember { mutableStateOf("""(?i)\bat\s+([A-Za-z0-9 &'._-]{2,40})""") }
    var defaultType by remember { mutableStateOf("expense") }
    var defaultCurrency by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Custom Bank Rule", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Rule Name (e.g. ComBank POS)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    label = { Text("Trigger Keyword (e.g. POS purchase)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountRegex,
                    onValueChange = { amountRegex = it },
                    label = { Text("Amount Regex") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = merchantRegex,
                    onValueChange = { merchantRegex = it },
                    label = { Text("Merchant Regex (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = defaultType == "expense",
                        onClick = { defaultType = "expense" },
                        label = { Text("Expense") }
                    )
                    FilterChip(
                        selected = defaultType == "income",
                        onClick = { defaultType = "income" },
                        label = { Text("Income") }
                    )
                }
                OutlinedTextField(
                    value = defaultCurrency,
                    onValueChange = { defaultCurrency = it.uppercase().take(3) },
                    label = { Text("Currency Code (Optional, e.g. USD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMsg != null) {
                    Text(errorMsg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val regexValid = runCatching { Regex(amountRegex) }.isSuccess &&
                        (merchantRegex.isBlank() || runCatching { Regex(merchantRegex) }.isSuccess)
                    when {
                        label.trim().length < 2 -> errorMsg = "Enter a rule name."
                        keyword.trim().length < 2 -> errorMsg = "Enter a trigger keyword."
                        !regexValid -> errorMsg = "Invalid regex syntax."
                        else -> onSave(label, keyword, amountRegex, merchantRegex, defaultType, defaultCurrency.ifBlank { null })
                    }
                }
            ) { Text("Save Rule") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationSourceCard(
    source: NotificationSourceConfigEntity,
    accounts: List<FinancialAccountEntity>,
    onToggle: (Boolean) -> Unit,
    onSelectAccount: (String?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val mappedName = accounts.firstOrNull { it.id == source.defaultAccountId }?.let {
        "${it.name} (${it.currency})"
    } ?: "Auto-match by currency / digits"

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = source.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${source.categoryHint} • ${source.packageName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = source.enabled,
                    onCheckedChange = onToggle
                )
            }

            if (source.enabled) {
                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { expanded = it }
                ) {
                    OutlinedTextField(
                        value = mappedName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Default PrasaTek SpendFlow Account") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Auto-match by currency / card digits") },
                            onClick = {
                                onSelectAccount(null)
                                expanded = false
                            }
                        )
                        accounts.forEach { acc ->
                            DropdownMenuItem(
                                text = { Text("${acc.name} (${acc.currency})") },
                                onClick = {
                                    onSelectAccount(acc.id)
                                    expanded = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddCustomNotificationSourceDialog(
    accounts: List<FinancialAccountEntity>,
    onDismiss: () -> Unit,
    onAdd: (packageName: String, displayName: String, defaultAccountId: String?) -> Unit
) {
    var displayName by remember { mutableStateOf("") }
    var packageName by remember { mutableStateOf("") }
    var selectedAccountId by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Bank or Wallet App", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("App / Bank Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text("Android Package (e.g. com.bank.app)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { expanded = it }
                ) {
                    val label = accounts.firstOrNull { it.id == selectedAccountId }?.let {
                        "${it.name} (${it.currency})"
                    } ?: "Auto-match account"
                    OutlinedTextField(
                        value = label,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Default Account (Optional)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Auto-match account") },
                            onClick = {
                                selectedAccountId = null
                                expanded = false
                            }
                        )
                        accounts.forEach { acc ->
                            DropdownMenuItem(
                                text = { Text("${acc.name} (${acc.currency})") },
                                onClick = {
                                    selectedAccountId = acc.id
                                    expanded = false
                                }
                            )
                        }
                    }
                }
                if (errorMsg != null) {
                    Text(errorMsg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val pkg = packageName.trim()
                    val name = displayName.trim()
                    if (name.length < 2) {
                        errorMsg = "Enter a valid app name."
                    } else if (!pkg.contains('.') || pkg.contains(' ')) {
                        errorMsg = "Enter a valid package name (e.g. com.mybank.mobile)."
                    } else {
                        onAdd(pkg, name, selectedAccountId)
                    }
                }
            ) { Text("Add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ReaderToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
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
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

private enum class ReviewFilter(val label: String, val statusKey: String?) {
    PENDING("Pending", "PENDING_REVIEW"),
    ALL("All", null),
    AUTO_SAVED("Auto-Saved", "AUTO_SAVED"),
    APPROVED("Approved", "APPROVED"),
    DUPLICATES("Duplicates", "DUPLICATE"),
    REJECTED("Rejected", "REJECTED")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetectedTransactionsReviewScreen(
    detectedItems: List<DetectedTransactionEntity>,
    accounts: List<FinancialAccountEntity>,
    categories: List<CategoryItem>,
    currencyManager: CurrencyManager,
    onApprove: (
        detectionId: String,
        accountId: String,
        categoryId: String,
        categoryName: String,
        type: TransactionType?,
        amount: Double?,
        note: String?,
        currency: String?,
        transactionDateMillis: Long?
    ) -> Unit,
    onReject: (String) -> Unit,
    onMarkDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpenReaderSettings: () -> Unit,
    onExportReviewHistory: () -> Unit = {},
    onBack: () -> Unit
) {
    var selectedFilter by remember { mutableStateOf(ReviewFilter.PENDING) }
    var editingItem by remember { mutableStateOf<DetectedTransactionEntity?>(null) }

    val activeAccounts = remember(accounts) { accounts.filter { !it.deleted && !it.archived } }
    val filtered = remember(detectedItems, selectedFilter) {
        val key = selectedFilter.statusKey
        if (key == null) detectedItems else detectedItems.filter { it.status == key }
    }
    val pendingCount = remember(detectedItems) { detectedItems.count { it.status == "PENDING_REVIEW" } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Detected Transactions") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = onExportReviewHistory,
                        modifier = Modifier.testTag("export_review_history_button")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = "Export Review History")
                    }
                    IconButton(
                        onClick = onOpenReaderSettings,
                        modifier = Modifier.testTag("review_open_settings_button")
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Smart Reader Settings")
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (pendingCount > 0) {
                            "$pendingCount detected entry(s) awaiting review. Pending items never affect balances or analytics until approved."
                        } else {
                            "Review high-confidence auto-saved notifications, duplicates, and pending alerts here."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ReviewFilter.entries) { filter ->
                        val count = if (filter.statusKey == null) {
                            detectedItems.size
                        } else {
                            detectedItems.count { it.status == filter.statusKey }
                        }
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            label = { Text("${filter.label} ($count)") }
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyFinanceState(
                        title = "No ${selectedFilter.label.lowercase()} detections",
                        subtitle = "Configure bank, wallet, or SMS sources in Smart Bank Reader Settings to detect incoming transactions locally.",
                        actionLabel = "Reader Settings",
                        onAction = onOpenReaderSettings
                    )
                }
            } else {
                items(filtered, key = { it.id }) { item ->
                    DetectedItemCard(
                        item = item,
                        accounts = activeAccounts,
                        currencyManager = currencyManager,
                        onQuickApprove = {
                            onApprove(
                                item.id,
                                item.suggestedAccountId.ifBlank { activeAccounts.firstOrNull()?.id ?: DEFAULT_ACCOUNT_ID },
                                item.suggestedCategoryId,
                                item.suggestedCategoryName,
                                null,
                                null,
                                null,
                                null,
                                null
                            )
                        },
                        onEditApprove = { editingItem = item },
                        onReject = { onReject(item.id) },
                        onMarkDuplicate = { onMarkDuplicate(item.id) },
                        onDelete = { onDelete(item.id) }
                    )
                }
            }
        }
    }

    editingItem?.let { item ->
        ApproveAndEditDetectionSheet(
            item = item,
            accounts = activeAccounts,
            categories = categories,
            onDismiss = { editingItem = null },
            onConfirmApprove = { accId, catId, catName, txType, amount, note, cur, dateMs ->
                onApprove(item.id, accId, catId, catName, txType, amount, note, cur, dateMs)
                editingItem = null
            }
        )
    }
}

@Composable
private fun DetectedItemCard(
    item: DetectedTransactionEntity,
    accounts: List<FinancialAccountEntity>,
    currencyManager: CurrencyManager,
    onQuickApprove: () -> Unit,
    onEditApprove: () -> Unit,
    onReject: () -> Unit,
    onMarkDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    val isPending = item.status == "PENDING_REVIEW"
    val isIncome = TransactionType.fromRaw(item.type) == TransactionType.INCOME
    val amountColor = if (isIncome) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    val accountName = accounts.firstOrNull { it.id == item.suggestedAccountId }?.name ?: "Default Account"
    val timeStr = DateFormatters.formatDateTimeShort(item.notificationTimestampMillis)

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("detected_card_${item.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.merchant,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${item.sourceAppName} • $timeStr",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = (if (isIncome) "+" else "−") + currencyManager.format(item.amount, item.currency),
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = amountColor
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(status = item.status)
                ConfidencePill(level = item.confidenceLevel, score = item.confidenceScore)
            }

            Text(
                text = "Suggested: $accountName • ${item.suggestedCategoryName} • ${item.paymentMethod}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (item.sanitizedSummary.isNotBlank()) {
                Text(
                    text = item.sanitizedSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()

            if (isPending) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onQuickApprove,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("approve_detection_${item.id}")
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Approve")
                    }
                    OutlinedButton(
                        onClick = onEditApprove,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Edit")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = onMarkDuplicate,
                        modifier = Modifier.testTag("duplicate_detection_${item.id}")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Duplicate")
                    }
                    TextButton(
                        onClick = onReject,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.testTag("reject_detection_${item.id}")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Reject")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete record")
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.status == "REJECTED" || item.status == "DUPLICATE") {
                        TextButton(onClick = onEditApprove) {
                            Text("Approve Anyway")
                        }
                    } else {
                        Text(
                            text = "Linked to ledger",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete record")
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(status: String) {
    val (bg, fg, label) = when (status) {
        "AUTO_SAVED" -> Triple(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, "Auto-Saved")
        "APPROVED" -> Triple(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, "Approved")
        "PENDING_REVIEW" -> Triple(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, "Pending Review")
        "DUPLICATE" -> Triple(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, "Duplicate")
        else -> Triple(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, "Rejected")
    }
    Surface(shape = RoundedCornerShape(50), color = bg) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ConfidencePill(level: String, score: Float) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(
            text = "$level (${(score * 100).toInt()}%)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApproveAndEditDetectionSheet(
    item: DetectedTransactionEntity,
    accounts: List<FinancialAccountEntity>,
    categories: List<CategoryItem>,
    onDismiss: () -> Unit,
    onConfirmApprove: (
        accountId: String,
        categoryId: String,
        categoryName: String,
        type: TransactionType,
        amount: Double,
        note: String?,
        currency: String,
        transactionDateMillis: Long
    ) -> Unit
) {
    var selectedType by remember { mutableStateOf(TransactionType.fromRaw(item.type)) }
    var amountText by remember { mutableStateOf(item.amount.toString()) }
    var selectedCurrency by remember { mutableStateOf(SupportedCurrency.fromCode(item.currency).code) }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var selectedDateMillis by remember { mutableStateOf(item.notificationTimestampMillis) }
    var noteText by remember { mutableStateOf(item.merchant) }
    var selectedAccountId by remember {
        mutableStateOf(
            accounts.firstOrNull { it.id == item.suggestedAccountId }?.id
                ?: accounts.firstOrNull()?.id
                ?: DEFAULT_ACCOUNT_ID
        )
    }
    var selectedCategoryId by remember { mutableStateOf(item.suggestedCategoryId) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val matchingCategories = remember(categories, selectedType) {
        categories.filter { it.type == selectedType }
    }
    val chosenCategory = matchingCategories.firstOrNull { it.id == selectedCategoryId }
        ?: matchingCategories.lastOrNull()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Approve & Edit Detected Entry",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                TransactionType.entries.forEachIndexed { idx, type ->
                    SegmentedButton(
                        selected = selectedType == type,
                        onClick = { selectedType = type },
                        shape = SegmentedButtonDefaults.itemShape(idx, TransactionType.entries.size)
                    ) {
                        Text(type.name.lowercase().replaceFirstChar { it.uppercase() })
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount ($selectedCurrency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1.4f)
                )
                ExposedDropdownMenuBox(
                    expanded = showCurrencyMenu,
                    onExpandedChange = { showCurrencyMenu = it },
                    modifier = Modifier.weight(1f)
                ) {
                    OutlinedTextField(
                        value = selectedCurrency,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Currency") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showCurrencyMenu) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(
                        expanded = showCurrencyMenu,
                        onDismissRequest = { showCurrencyMenu = false }
                    ) {
                        SupportedCurrency.entries.forEach { cur ->
                            DropdownMenuItem(
                                text = { Text("${cur.code} (${cur.symbol})") },
                                onClick = {
                                    selectedCurrency = cur.code
                                    showCurrencyMenu = false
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
                Text(
                    text = "Date: ${DateFormatters.formatDateShort(selectedDateMillis)}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { selectedDateMillis -= 86_400_000L }) { Text("−1d") }
                    TextButton(onClick = { selectedDateMillis = System.currentTimeMillis() }) { Text("Today") }
                }
            }

            ExposedDropdownMenuBox(
                expanded = showAccountMenu,
                onExpandedChange = { showAccountMenu = it }
            ) {
                val accLabel = accounts.firstOrNull { it.id == selectedAccountId }?.let {
                    "${it.name} (${it.currency})"
                } ?: "Default Account"
                OutlinedTextField(
                    value = accLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Account") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showAccountMenu) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                )
                ExposedDropdownMenu(
                    expanded = showAccountMenu,
                    onDismissRequest = { showAccountMenu = false }
                ) {
                    accounts.forEach { acc ->
                        DropdownMenuItem(
                            text = { Text("${acc.name} (${acc.currency})") },
                            onClick = {
                                selectedAccountId = acc.id
                                showAccountMenu = false
                            }
                        )
                    }
                }
            }

            Text("Category", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(matchingCategories, key = { it.id }) { cat ->
                    FilterChip(
                        selected = chosenCategory?.id == cat.id,
                        onClick = { selectedCategoryId = cat.id },
                        label = { Text(cat.name) }
                    )
                }
            }

            OutlinedTextField(
                value = noteText,
                onValueChange = { noteText = it },
                label = { Text("Merchant / Note") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (errorMsg != null) {
                Text(errorMsg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Cancel") }
                Button(
                    onClick = {
                        val parsedAmount = amountText.trim().toDoubleOrNull()
                        if (parsedAmount == null || parsedAmount <= 0.0) {
                            errorMsg = "Enter a valid positive amount."
                        } else {
                            onConfirmApprove(
                                selectedAccountId,
                                chosenCategory?.id ?: item.suggestedCategoryId,
                                chosenCategory?.name ?: item.suggestedCategoryName,
                                selectedType,
                                parsedAmount,
                                noteText.trim().takeIf { it.isNotEmpty() },
                                selectedCurrency,
                                selectedDateMillis
                            )
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Approve & Save")
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

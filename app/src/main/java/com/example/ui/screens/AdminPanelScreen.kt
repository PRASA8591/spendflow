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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.model.DateFormatters
import com.example.data.model.SupportedCurrency
import com.example.data.remote.AdminAnnouncement
import com.example.data.remote.AdminAuditLog
import com.example.data.remote.AdminClaimInfo
import com.example.data.remote.AdminEmailDeliveryLog
import com.example.data.remote.DirectoryUser
import com.example.data.remote.SystemConfigData
import com.example.data.remote.SystemFeatureFlags
import com.example.ui.auth.EmailCooldownTracker
import com.example.ui.auth.refreshEmailVerificationStatus
import com.example.ui.auth.resendVerificationEmail
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay

private const val USERS_PER_PAGE = 10

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminPanelScreen(
    currentUid: String,
    currentEmail: String,
    claimInfo: AdminClaimInfo,
    users: List<DirectoryUser>,
    systemConfig: SystemConfigData,
    announcements: List<AdminAnnouncement>,
    auditLogs: List<AdminAuditLog>,
    emailDeliveryLogs: List<AdminEmailDeliveryLog> = emptyList(),
    onBack: () -> Unit,
    onRefreshClaims: () -> Unit,
    onShowMessage: (String) -> Unit = {},
    onUpdateUserStatus: (DirectoryUser, String, String) -> Unit,
    onUpdateUserNote: (DirectoryUser, String) -> Unit,
    onSendPasswordReset: (String) -> Unit,
    onDeleteDirectoryUser: (DirectoryUser) -> Unit,
    onSaveSystemConfig: (SystemConfigData) -> Unit,
    onSaveAnnouncement: (AdminAnnouncement) -> Unit,
    onDeleteAnnouncement: (AdminAnnouncement) -> Unit,
    modifier: Modifier = Modifier
) {
    if (claimInfo.isVerifying || !claimInfo.verified) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Admin Panel") },
                    navigationIcon = {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("admin_back_button")) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
            }
        ) { pad ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(modifier = Modifier.testTag("admin_verifying_spinner"))
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    "Verifying administrator authorization…",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Checking Firebase Auth custom claims and protected users/$currentUid record.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    if (!claimInfo.isAdmin) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Access Denied") },
                    navigationIcon = {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("admin_back_button")) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
            }
        ) { pad ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(modifier = Modifier.height(12.dp))
                Text("Administrator Access Required", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Your account does not hold verified superadmin authorization via Firebase Auth custom claims or the protected users/{uid} document.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = onBack, modifier = Modifier.testTag("admin_denied_return_button")) { Text("Return to Dashboard") }
            }
        }
        return
    }

    val tabs = listOf("Overview", "Users", "Sync", "Security", "System", "Logs")
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.AdminPanelSettings, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Admin Panel", fontWeight = FontWeight.Bold)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("admin_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onRefreshClaims, modifier = Modifier.testTag("admin_refresh_claims_button")) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Re-verify Authorization")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(title, fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal) },
                        modifier = Modifier.testTag("admin_tab_${title.lowercase()}")
                    )
                }
            }

            when (selectedTab) {
                0 -> AdminOverviewTab(
                    users = users,
                    systemConfig = systemConfig,
                    announcements = announcements,
                    auditLogs = auditLogs,
                    onJumpToTab = { selectedTab = it }
                )
                1 -> AdminUsersTab(
                    currentUid = currentUid,
                    users = users,
                    onUpdateUserStatus = onUpdateUserStatus,
                    onUpdateUserNote = onUpdateUserNote,
                    onSendPasswordReset = onSendPasswordReset,
                    onDeleteDirectoryUser = onDeleteDirectoryUser
                )
                2 -> AdminSyncTab(users = users)
                3 -> AdminSecurityTab(
                    currentUid = currentUid,
                    currentEmail = currentEmail,
                    claimInfo = claimInfo,
                    users = users,
                    emailDeliveryLogs = emailDeliveryLogs,
                    onRefreshClaims = onRefreshClaims,
                    onShowMessage = onShowMessage
                )
                4 -> AdminSystemTab(
                    systemConfig = systemConfig,
                    announcements = announcements,
                    onSaveSystemConfig = onSaveSystemConfig,
                    onSaveAnnouncement = onSaveAnnouncement,
                    onDeleteAnnouncement = onDeleteAnnouncement,
                    onReturnToDashboard = onBack
                )
                5 -> AdminLogsTab(auditLogs = auditLogs)
            }
        }
    }
}

@Composable
private fun AdminOverviewTab(
    users: List<DirectoryUser>,
    systemConfig: SystemConfigData,
    announcements: List<AdminAnnouncement>,
    auditLogs: List<AdminAuditLog>,
    onJumpToTab: (Int) -> Unit
) {
    val activeUsers = users.count { it.accountStatus != "suspended" }
    val suspendedUsers = users.count { it.accountStatus == "suspended" }
    val unhealthySync = users.count { it.syncHealth != "healthy" && it.syncHealth.isNotBlank() }
    val sevenDaysAgo = remember { System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L }
    val newRegs7d = users.count { it.createdAtMillis >= sevenDaysAgo }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("PrasaTek SpendFlow Control Center", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Manage platform status, user directory metadata, and audit logs. Private user financial records, raw SMS, and OTPs stay strictly isolated.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminKpiCard("Total Users", "${users.size}", "$activeUsers active", Modifier.weight(1f))
                AdminKpiCard("Suspended", "$suspendedUsers", if (suspendedUsers > 0) "Needs review" else "Clear", Modifier.weight(1f))
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminKpiCard("New (7 Days)", "$newRegs7d", "Registrations", Modifier.weight(1f))
                AdminKpiCard("Sync Issues", "$unhealthySync", if (unhealthySync > 0) "Check clients" else "Healthy", Modifier.weight(1f))
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminKpiCard("Audit Logs", "${auditLogs.size}", "Immutable", Modifier.weight(1f))
                AdminKpiCard("Announcements", "${announcements.count { it.active }}", "${announcements.size} total", Modifier.weight(1f))
            }
        }

        item {
            Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("System Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    AdminMetaRow("Maintenance Mode", if (systemConfig.maintenanceMode) "Enabled" else "Normal")
                    AdminMetaRow("New Signups", if (systemConfig.allowNewSignups) "Open" else "Paused")
                    AdminMetaRow("Active Announcements", "${announcements.count { it.active }} / ${announcements.size}")
                    AdminMetaRow("Min App Version", systemConfig.minSupportedVersion)
                    AdminMetaRow("Default Currency", systemConfig.defaultCurrency)
                    AdminMetaRow("Android Version", "v${BuildConfig.VERSION_NAME}")
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onJumpToTab(1) }, modifier = Modifier.weight(1f)) { Text("Users") }
                        OutlinedButton(onClick = { onJumpToTab(2) }, modifier = Modifier.weight(1f)) { Text("Sync") }
                        OutlinedButton(onClick = { onJumpToTab(4) }, modifier = Modifier.weight(1f)) { Text("System") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminUsersTab(
    currentUid: String,
    users: List<DirectoryUser>,
    onUpdateUserStatus: (DirectoryUser, String, String) -> Unit,
    onUpdateUserNote: (DirectoryUser, String) -> Unit,
    onSendPasswordReset: (String) -> Unit,
    onDeleteDirectoryUser: (DirectoryUser) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    var suspendTarget by remember { mutableStateOf<DirectoryUser?>(null) }
    var suspendReason by remember { mutableStateOf("Suspended by administrator") }
    var noteTarget by remember { mutableStateOf<DirectoryUser?>(null) }
    var noteDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<DirectoryUser?>(null) }
    var resetTarget by remember { mutableStateOf<DirectoryUser?>(null) }

    val filtered = remember(users, search) {
        val q = search.trim().lowercase()
        if (q.isBlank()) users else users.filter {
            it.displayName.lowercase().contains(q) ||
                it.email.lowercase().contains(q) ||
                it.uid.lowercase().contains(q) ||
                it.accountStatus.lowercase().contains(q)
        }
    }
    val totalPages = ((filtered.size + USERS_PER_PAGE - 1) / USERS_PER_PAGE).coerceAtLeast(1)
    val safePage = page.coerceIn(0, totalPages - 1)
    val pageItems = filtered.drop(safePage * USERS_PER_PAGE).take(USERS_PER_PAGE)

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = search,
                onValueChange = {
                    search = it
                    page = 0
                },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                label = { Text("Search users by name, email, or UID") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_user_search_input")
            )
        }

        items(pageItems, key = { it.uid }) { user ->
            val isSelf = user.uid == currentUid
            val suspended = user.accountStatus == "suspended"
            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(user.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(user.email.ifBlank { "No email / Guest" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (suspended) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = if (suspended) "Suspended" else "Active",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (suspended) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = "UID: ${user.uid.take(16)}… • ${user.baseCurrency} • ${user.platform} ${user.appVersion}".trim(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Email Verification: ${when (user.emailVerified) { true -> "Verified"; false -> "Unverified"; null -> "Unknown" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (user.emailVerified == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Created: ${if (user.createdAtMillis > 0) DateFormatters.formatDateTimeShort(user.createdAtMillis) else "—"} • Last seen: ${if (user.lastSeenAtMillis > 0) DateFormatters.formatDateTimeShort(user.lastSeenAtMillis) else "—"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (user.roleNote.isNotBlank()) {
                        Text("Note: ${user.roleNote}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (suspended && user.suspendedReason.isNotBlank()) {
                        Text("Reason: ${user.suspendedReason}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                noteTarget = user
                                noteDraft = user.roleNote
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Label", maxLines = 1) }

                        if (user.email.isNotBlank()) {
                            OutlinedButton(
                                onClick = { resetTarget = user },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.LockReset, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Reset", maxLines = 1)
                            }
                        }

                        if (!isSelf) {
                            Button(
                                onClick = {
                                    if (suspended) {
                                        onUpdateUserStatus(user, "active", "")
                                    } else {
                                        suspendTarget = user
                                        suspendReason = "Account under administrative review"
                                    }
                                },
                                colors = if (suspended) {
                                    ButtonDefaults.buttonColors()
                                } else {
                                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (suspended) "Restore" else "Suspend", maxLines = 1)
                            }
                        }
                    }
                    if (!isSelf) {
                        TextButton(onClick = { deleteTarget = user }) {
                            Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Remove Directory Entry", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        if (totalPages > 1) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(enabled = safePage > 0, onClick = { page = safePage - 1 }) { Text("Prev") }
                    Text("Page ${safePage + 1} / $totalPages (${filtered.size} users)", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(enabled = safePage + 1 < totalPages, onClick = { page = safePage + 1 }) { Text("Next") }
                }
            }
        }
    }

    suspendTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { suspendTarget = null },
            title = { Text("Suspend ${target.displayName}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This blocks protected financial writes and locks their app session until restored.")
                    OutlinedTextField(
                        value = suspendReason,
                        onValueChange = { suspendReason = it.take(240) },
                        label = { Text("Suspension Reason") },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        onUpdateUserStatus(target, "suspended", suspendReason)
                        suspendTarget = null
                    }
                ) { Text("Confirm Suspend") }
            },
            dismissButton = { TextButton(onClick = { suspendTarget = null }) { Text("Cancel") } }
        )
    }

    noteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { noteTarget = null },
            title = { Text("Admin Label") },
            text = {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it.take(60) },
                    label = { Text("Role / Note (max 60 chars)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onUpdateUserNote(target, noteDraft)
                    noteTarget = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { noteTarget = null }) { Text("Cancel") } }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Remove Directory Entry?") },
            text = { Text("Removes metadata for ${target.email.ifBlank { target.displayName }}. Their private financial records stay untouched.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        onDeleteDirectoryUser(target)
                        deleteTarget = null
                    }
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }

    resetTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { resetTarget = null },
            title = { Text("Send Password Reset Email?") },
            text = { Text("Send password reset instructions to ${target.email}? This action will be recorded in the audit log.") },
            confirmButton = {
                Button(
                    onClick = {
                        onSendPasswordReset(target.email)
                        resetTarget = null
                    }
                ) { Text("Send Reset") }
            },
            dismissButton = { TextButton(onClick = { resetTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AdminSyncTab(users: List<DirectoryUser>) {
    val healthy = users.count { it.syncHealth.isBlank() || it.syncHealth == "healthy" }
    val degraded = users.size - healthy

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminKpiCard("Healthy Clients", "$healthy", "Sync normal", Modifier.weight(1f))
                AdminKpiCard("Degraded Sync", "$degraded", if (degraded > 0) "Attention" else "All clear", Modifier.weight(1f))
            }
        }
        if (users.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "No client sync heartbeats recorded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        }
        items(users, key = { it.uid }) { user ->
            val isDegraded = user.syncHealth.isNotBlank() && user.syncHealth != "healthy"
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(user.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(user.email.ifBlank { user.uid.take(16) }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isDegraded) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = (user.syncHealth.ifBlank { "healthy" }).uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isDegraded) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    AdminMetaRow("Platform", "${user.platform} ${user.appVersion}".trim())
                    AdminMetaRow("Last Heartbeat", if (user.lastSeenAtMillis > 0) DateFormatters.formatDateTimeShort(user.lastSeenAtMillis) else "—")
                }
            }
        }
    }
}

@Composable
private fun AdminSecurityTab(
    currentUid: String,
    currentEmail: String,
    claimInfo: AdminClaimInfo,
    users: List<DirectoryUser>,
    emailDeliveryLogs: List<AdminEmailDeliveryLog>,
    onRefreshClaims: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cooldownKey = "verify_$currentUid"
    var isSendingVerify by remember(cooldownKey) { mutableStateOf(EmailCooldownTracker.isInFlight(cooldownKey)) }
    var verifyCooldownSec by remember(cooldownKey) {
        mutableIntStateOf(EmailCooldownTracker.remainingSeconds(cooldownKey, context = context))
    }
    var verifyErrorMsg by remember(cooldownKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(verifyCooldownSec) {
        if (verifyCooldownSec > 0) {
            delay(1000L)
            verifyCooldownSec = EmailCooldownTracker.remainingSeconds(cooldownKey, context = context)
        }
    }
    val mustChangeCount = users.count { it.mustChangePassword }
    val suspendedCount = users.count { it.accountStatus == "suspended" }
    val unverifiedCount = users.count { it.emailVerified == false }
    val syncIssueCount = users.count { it.syncHealth != "healthy" && it.syncHealth.isNotBlank() }
    val sourceLabel = when (claimInfo.authorizationSource) {
        "both" -> "Custom Claim + users/{uid}"
        "custom_claim" -> "Custom Claim Only"
        "firestore_user_doc" -> "Firestore users/{uid} Only"
        else -> "None"
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Role Authorization Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(onClick = onRefreshClaims) { Text("Re-verify") }
                    }
                    AdminMetaRow("Authenticated UID", currentUid.take(20))
                    AdminMetaRow("Email", currentEmail.ifBlank { "—" })
                    AdminMetaRow("Email Verified", if (claimInfo.emailVerified) "Verified" else "Unverified")
                    AdminMetaRow("Authorization Source", sourceLabel)
                    AdminMetaRow("Effective Role", claimInfo.role)
                    AdminMetaRow("JWT Custom Claim", if (claimInfo.claimAdmin) "Verified" else "Not set")
                    AdminMetaRow("JWT admin / superAdmin", "${claimInfo.adminFlag} / ${claimInfo.superAdminFlag}")
                    AdminMetaRow("Firestore users/{uid}", when {
                        claimInfo.userDocAdmin -> "Verified (${claimInfo.userDocRole})"
                        claimInfo.userDocFound -> "Found (not admin: ${claimInfo.userDocRole.ifBlank { "none" }})"
                        !claimInfo.userDocError.isNullOrBlank() -> "Error"
                        else -> "Not found"
                    })
                    AdminMetaRow("mustChangePassword", claimInfo.mustChangePassword.toString())
                    AdminMetaRow("Provider", claimInfo.signInProvider.ifBlank { "—" })
                    AdminMetaRow("Token Expires", if (claimInfo.expiresAtMillis > 0) DateFormatters.formatDateTimeShort(claimInfo.expiresAtMillis) else "—")
                    if (!claimInfo.emailVerified && !verifyErrorMsg.isNullOrBlank()) {
                        Text(
                            text = verifyErrorMsg.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!claimInfo.emailVerified && currentEmail.isNotBlank()) {
                            Button(
                                enabled = !isSendingVerify && verifyCooldownSec <= 0,
                                onClick = {
                                    isSendingVerify = true
                                    verifyErrorMsg = null
                                    resendVerificationEmail(
                                        scope = scope,
                                        context = context,
                                        onSent = {
                                            isSendingVerify = false
                                            verifyCooldownSec = EmailCooldownTracker.remainingSeconds(cooldownKey, context = context)
                                            onShowMessage("Verification email requested for $currentEmail (check inbox & spam).")
                                        },
                                        onError = { err ->
                                            isSendingVerify = false
                                            verifyCooldownSec = EmailCooldownTracker.remainingSeconds(cooldownKey, context = context)
                                            verifyErrorMsg = err
                                            onShowMessage(err)
                                        },
                                        onRateLimited = { sec ->
                                            verifyCooldownSec = sec
                                        }
                                    )
                                },
                                modifier = Modifier.weight(1f).testTag("admin_send_verify_email_button")
                            ) {
                                Text(
                                    when {
                                        isSendingVerify -> "Sending…"
                                        verifyCooldownSec > 0 -> "Resend in ${EmailCooldownTracker.formatRemaining(verifyCooldownSec)}"
                                        else -> "Verify My Email"
                                    }
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                refreshEmailVerificationStatus(scope) { _, msg ->
                                    onRefreshClaims()
                                    onShowMessage(msg)
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("admin_refresh_email_status_button")
                        ) { Text("Refresh Email") }
                    }
                    Text(
                        "Note: Firebase Auth Custom Claims (preferred server-side mechanism) and Firestore users/{uid} fields are separate. Clients can never modify admin/role fields.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            if (suspendedCount > 0 || mustChangeCount > 0 || syncIssueCount > 0) Icons.Rounded.Warning else Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = if (suspendedCount > 0 || mustChangeCount > 0 || syncIssueCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                        Text("Security & Activity Indicators", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    AdminMetaRow("Suspended Accounts", "$suspendedCount")
                    AdminMetaRow("Unverified Email Accounts", "$unverifiedCount")
                    AdminMetaRow("Pending Password Changes", "$mustChangeCount")
                    AdminMetaRow("Degraded Sync Clients", "$syncIssueCount")
                    AdminMetaRow("Private User Data Access", "Blocked by rules")
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Email Delivery Diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (emailDeliveryLogs.isEmpty()) {
                        Text(
                            "No backend email delivery records yet. Standard client Firebase Auth emails do not write here; configure RESEND_API_KEY and EMAIL_FROM on Cloud Functions for branded server-side delivery logs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        emailDeliveryLogs.take(10).forEach { log ->
                            AdminMetaRow(
                                label = "${log.type} (${log.recipientMasked})",
                                value = if (log.accepted) "ACCEPTED (${log.provider})" else "FAILED: ${log.errorSummary?.take(36) ?: log.provider}"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminSystemTab(
    systemConfig: SystemConfigData,
    announcements: List<AdminAnnouncement>,
    onSaveSystemConfig: (SystemConfigData) -> Unit,
    onSaveAnnouncement: (AdminAnnouncement) -> Unit,
    onDeleteAnnouncement: (AdminAnnouncement) -> Unit,
    onReturnToDashboard: () -> Unit
) {
    var maintMode by remember(systemConfig) { mutableStateOf(systemConfig.maintenanceMode) }
    var maintMsg by remember(systemConfig) { mutableStateOf(systemConfig.maintenanceMessage) }
    var allowSignups by remember(systemConfig) { mutableStateOf(systemConfig.allowNewSignups) }
    var minVer by remember(systemConfig) { mutableStateOf(systemConfig.minSupportedVersion) }
    var defaultCur by remember(systemConfig) { mutableStateOf(systemConfig.defaultCurrency) }
    var smsFlag by remember(systemConfig) { mutableStateOf(systemConfig.featureFlags.smsDetectionEnabled) }
    var aiFlag by remember(systemConfig) { mutableStateOf(systemConfig.featureFlags.aiAssistantEnabled) }
    var fxFlag by remember(systemConfig) { mutableStateOf(systemConfig.featureFlags.multiCurrencyEnabled) }

    var annTitle by remember { mutableStateOf("") }
    var annBody by remember { mutableStateOf("") }
    var annSeverity by remember { mutableStateOf("info") }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Platform Config & Feature Flags", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    AdminToggleRow("Maintenance Mode", maintMode) { maintMode = it }
                    AdminToggleRow("Allow New Signups", allowSignups) { allowSignups = it }
                    AdminToggleRow("SMS Detection Flag", smsFlag) { smsFlag = it }
                    AdminToggleRow("AI Assistant Flag", aiFlag) { aiFlag = it }
                    AdminToggleRow("Multi-Currency Flag", fxFlag) { fxFlag = it }
                    OutlinedTextField(
                        value = maintMsg,
                        onValueChange = { maintMsg = it.take(400) },
                        label = { Text("Maintenance Banner Message") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = minVer,
                        onValueChange = { minVer = it.take(24) },
                        label = { Text("Minimum Supported Version") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Admin Settings — Default Platform Currency", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("LKR", "USD", "EUR", "GBP").forEach { code ->
                            FilterChip(
                                selected = defaultCur == code,
                                onClick = { defaultCur = code },
                                label = { Text(code) }
                            )
                        }
                    }
                    Button(
                        onClick = {
                            onSaveSystemConfig(
                                systemConfig.copy(
                                    maintenanceMode = maintMode,
                                    maintenanceMessage = maintMsg,
                                    allowNewSignups = allowSignups,
                                    minSupportedVersion = minVer,
                                    defaultCurrency = SupportedCurrency.fromCode(defaultCur).code,
                                    featureFlags = SystemFeatureFlags(
                                        smsDetectionEnabled = smsFlag,
                                        aiAssistantEnabled = aiFlag,
                                        multiCurrencyEnabled = fxFlag
                                    )
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth().testTag("admin_save_system_config_button")
                    ) { Text("Save System Config & Settings") }
                    OutlinedButton(
                        onClick = onReturnToDashboard,
                        modifier = Modifier.fillMaxWidth().testTag("admin_return_user_dashboard_button")
                    ) { Text("Switch to Normal User Dashboard") }
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Publish Announcement", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    OutlinedTextField(value = annTitle, onValueChange = { annTitle = it.take(100) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = annBody, onValueChange = { annBody = it.take(500) }, label = { Text("Message") }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("info", "warn", "success").forEach { sev ->
                            FilterChip(selected = annSeverity == sev, onClick = { annSeverity = sev }, label = { Text(sev.uppercase()) })
                        }
                    }
                    Button(
                        enabled = annTitle.isNotBlank() && annBody.isNotBlank(),
                        onClick = {
                            onSaveAnnouncement(AdminAnnouncement(title = annTitle, body = annBody, severity = annSeverity, active = true))
                            annTitle = ""
                            annBody = ""
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Publish Announcement")
                    }
                }
            }
        }

        items(announcements, key = { it.id }) { ann ->
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(ann.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Switch(checked = ann.active, onCheckedChange = { onSaveAnnouncement(ann.copy(active = it)) })
                    }
                    Text(ann.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(ann.severity.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = { onDeleteAnnouncement(ann) }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminLogsTab(auditLogs: List<AdminAuditLog>) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (auditLogs.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "No administrative activity recorded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        }
        items(auditLogs, key = { it.id }) { log ->
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(log.action, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            if (log.createdAtMillis > 0) DateFormatters.formatDateTimeShort(log.createdAtMillis) else "—",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(log.summary, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Actor: ${log.actorEmail.ifBlank { log.actorUid }} • Target: ${log.target}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AdminKpiCard(title: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Card(shape = RoundedCornerShape(16.dp), modifier = modifier) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun AdminMetaRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AdminToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

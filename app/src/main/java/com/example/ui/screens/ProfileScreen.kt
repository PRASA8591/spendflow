package com.example.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PendingActions
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import coil.compose.AsyncImage
import com.example.BuildConfig
import com.example.data.currency.ExchangeRatesSnapshot
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.UserProfileEntity
import com.example.data.model.DateFormatters
import com.example.data.model.SupportedCurrency
import com.example.data.model.ThemeMode
import com.example.data.remote.SyncState
import com.example.ui.auth.EmailCooldownTracker
import com.example.ui.auth.linkGuestWithEmail
import com.example.ui.auth.linkGuestWithGoogle
import com.example.ui.auth.refreshEmailVerificationStatus
import com.example.ui.auth.resendVerificationEmail
import com.google.firebase.Firebase
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

@Composable
fun ProfileScreen(
    profile: UserProfileEntity?,
    isOnline: Boolean,
    pendingOps: List<PendingSyncOpEntity>,
    syncState: SyncState,
    lastSyncMillis: Long,
    lastAttemptedSyncMillis: Long = 0L,
    lastSyncErrorMessage: String? = null,
    exchangeRates: ExchangeRatesSnapshot,
    activeAccountsCount: Int,
    pendingReviewCount: Int = 0,
    failedSyncCount: Int = 0,
    onSelectCurrency: (String) -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onUpdateWarningThreshold: (Int) -> Unit,
    onToggleAiConsent: (Boolean) -> Unit,
    onOpenAiAssistant: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenTransfer: () -> Unit,
    onOpenCurrencies: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenSmartReader: () -> Unit = {},
    onOpenDetectedReview: () -> Unit = {},
    onOpenToolsHub: () -> Unit = {},
    onOpenSecurity: () -> Unit = {},
    onOpenImportExport: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onSyncLinkedProfile: (displayName: String?, email: String?, photoUrl: String?, message: String) -> Unit = { _, _, _, _ -> },
    onShowMessage: (String) -> Unit = {},
    onSyncNow: () -> Unit,
    onRetryFailedSync: () -> Unit = {},
    onRefreshRates: () -> Unit,
    onSignOut: () -> Unit,
    onDeleteAccount: () -> Unit,
    isAdmin: Boolean = false,
    isAdminVerifying: Boolean = false,
    userRoleLabel: String = "Standard User",
    onOpenAdminPanel: () -> Unit = {},
    onRefreshClaims: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showUpgradeEmailDialog by remember { mutableStateOf(false) }
    var authRefreshTick by remember { mutableIntStateOf(0) }
    var isLinkingAccount by remember { mutableStateOf(false) }

    val authUser = remember(authRefreshTick) { Firebase.auth.currentUser }
    val isGuest = authUser?.isAnonymous == true
    val usesPasswordProvider = authUser?.providerData?.any {
        it.providerId == EmailAuthProvider.PROVIDER_ID
    } == true
    val isEmailVerified = authUser?.isEmailVerified == true

    val currentCurrency = SupportedCurrency.fromCode(profile?.baseCurrency)
    val currentTheme = ThemeMode.fromRaw(profile?.themeMode)
    val currentLanguage = profile?.language ?: "en"
    val warningPct = profile?.budgetWarningPercent ?: 80

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Profile & Settings", style = MaterialTheme.typography.headlineMedium)
        }

        // User Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!profile?.photoUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = profile.photoUrl,
                            contentDescription = "Profile avatar",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                        )
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(56.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Person,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = profile?.displayName ?: "PrasaTek SpendFlow User",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = when {
                                isGuest -> "Guest Mode Session • Local + Temporary UID"
                                !profile?.email.isNullOrBlank() -> profile.email
                                !authUser?.email.isNullOrBlank() -> authUser.email ?: "Authenticated User"
                                else -> "Signed in with Google"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = when {
                                isAdminVerifying && !isAdmin -> "Role: Checking authorization…"
                                else -> "Role: $userRoleLabel"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isAdmin) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Loading indicator while verifying Firebase role authorization (prevents flickering)
        if (isAdminVerifying && !isAdmin) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = "Checking administrator authorization…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Admin Panel Entry (rendered ONLY after verified Custom Claim or server-protected users/{uid} authorization)
        if (isAdmin) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.AdminPanelSettings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Admin Panel",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "Manage platform configuration, sync monitoring, user directory status, announcements, and audit logs. Private user financial data stays isolated.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onOpenAdminPanel,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("profile_open_admin_panel_button")
                            ) {
                                Text("Admin Panel")
                            }
                            OutlinedButton(
                                onClick = onRefreshClaims,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("profile_reverify_claim_button")
                            ) {
                                Text("Re-verify")
                            }
                        }
                    }
                }
            }
        }

        // Guest Upgrade or Email Verification Card
        if (isGuest) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Upgrade Guest Account",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Link Google or Email & Password now to keep every existing transaction, account, and budget while securing cloud recovery across devices.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                enabled = !isLinkingAccount,
                                onClick = {
                                    isLinkingAccount = true
                                    linkGuestWithGoogle(
                                        context = context,
                                        credentialManager = credentialManager,
                                        scope = scope,
                                        onSuccess = { name, email, photo ->
                                            isLinkingAccount = false
                                            authRefreshTick++
                                            onSyncLinkedProfile(
                                                name,
                                                email,
                                                photo,
                                                "Guest account upgraded with Google without losing data"
                                            )
                                        },
                                        onError = { err ->
                                            isLinkingAccount = false
                                            onShowMessage(err)
                                        },
                                        onCancelled = { isLinkingAccount = false }
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("upgrade_guest_google_button")
                            ) {
                                Text("Link Google")
                            }
                            OutlinedButton(
                                enabled = !isLinkingAccount,
                                onClick = { showUpgradeEmailDialog = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("upgrade_guest_email_button")
                            ) {
                                Text("Link Email")
                            }
                        }
                    }
                }
            }
        } else if (usesPasswordProvider && !isEmailVerified) {
            item {
                val cooldownKey = "verify_${authUser.uid}"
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

                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.MarkEmailRead, contentDescription = null)
                            Text(
                                text = "Verify Your Email Address",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "Your email (${authUser.email.orEmpty()}) is not verified yet. Send a verification link, check your inbox/spam folder, then tap Refresh Status.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (!verifyErrorMsg.isNullOrBlank()) {
                            Text(
                                text = verifyErrorMsg.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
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
                                            onShowMessage("Verification email requested for ${authUser.email.orEmpty()}. Check inbox & spam.")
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
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("profile_resend_verification_button")
                            ) {
                                Text(
                                    when {
                                        isSendingVerify -> "Sending…"
                                        verifyCooldownSec > 0 -> "Resend in ${EmailCooldownTracker.formatRemaining(verifyCooldownSec)}"
                                        else -> "Resend Email"
                                    }
                                )
                            }
                            TextButton(
                                onClick = {
                                    refreshEmailVerificationStatus(scope) { _, msg ->
                                        authRefreshTick++
                                        onRefreshClaims()
                                        onShowMessage(msg)
                                    }
                                },
                                modifier = Modifier.testTag("profile_refresh_verification_button")
                            ) { Text("Refresh Status") }
                        }
                    }
                }
            }
        }

        // Financial Management Hubs
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Financial Tools", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenAccounts,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_accounts_button")
                        ) {
                            Icon(Icons.Rounded.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Accounts ($activeAccountsCount)")
                        }
                        OutlinedButton(
                            onClick = onOpenTransfer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_transfer_button")
                        ) {
                            Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Transfer")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenCurrencies,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_currencies_button")
                        ) {
                            Icon(Icons.Rounded.CurrencyExchange, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Currencies & FX")
                        }
                        OutlinedButton(
                            onClick = onOpenNotifications,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_notifications_button")
                        ) {
                            Icon(Icons.Rounded.Notifications, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Notifications")
                        }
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
                                .testTag("profile_smart_reader_button")
                        ) {
                            Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Bank Reader")
                        }
                        OutlinedButton(
                            onClick = onOpenDetectedReview,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_detected_review_button")
                        ) {
                            Icon(Icons.Rounded.PendingActions, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Review ($pendingReviewCount)")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenToolsHub,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_tools_hub_button")
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Tools & Profiles")
                        }
                        OutlinedButton(
                            onClick = onOpenSecurity,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("profile_security_button")
                        ) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("PIN & Lock")
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenImportExport,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_import_export_button")
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import, Export & JSON Backup")
                    }
                }
            }
        }

        // Base Currency & FX Rates
        item {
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.CurrencyExchange, contentDescription = null)
                            Text("Base Currency", style = MaterialTheme.typography.titleMedium)
                        }
                        Row {
                            TextButton(onClick = onOpenCurrencies) {
                                Text("All (${SupportedCurrency.entries.size})")
                            }
                            TextButton(onClick = onRefreshRates) {
                                Text("Refresh FX")
                            }
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(SupportedCurrency.entries) { cur ->
                            FilterChip(
                                selected = currentCurrency == cur,
                                onClick = { onSelectCurrency(cur.code) },
                                label = { Text("${cur.code} (${cur.symbol})") }
                            )
                        }
                    }
                    val rateStamp = if (exchangeRates.updatedAtMillis > 0L) {
                        DateFormatters.formatDateTimeShort(exchangeRates.updatedAtMillis)
                    } else {
                        "Bundled reference rates"
                    }
                    Text(
                        text = "FX status: $rateStamp • ${exchangeRates.manualRatesPerUsd.size} manual rate(s)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Theme & Language
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Appearance", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = currentTheme == mode,
                                onClick = { onSelectTheme(mode) },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    Text("Language Architecture", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("en" to "English", "es" to "Español", "fr" to "Français").forEach { (code, name) ->
                            FilterChip(
                                selected = currentLanguage == code,
                                onClick = { onSelectLanguage(code) },
                                label = { Text(name) }
                            )
                        }
                    }
                    Text("Default Budget Warning: $warningPct%", style = MaterialTheme.typography.titleMedium)
                    Slider(
                        value = warningPct.toFloat(),
                        onValueChange = { onUpdateWarningThreshold(it.toInt()) },
                        valueRange = 50f..100f
                    )
                }
            }
        }

        // Offline Sync & Conflict Policy
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Offline SQLite & Cloud Sync", style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(
                            onClick = onSyncNow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("sync_now_button")
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sync Now")
                        }
                    }
                    Text(
                        text = "Connectivity: ${if (isOnline) "Online" else "Offline"} • Pending: ${pendingOps.size} • Failed: $failedSyncCount",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    val lastError = pendingOps.firstOrNull { !it.lastError.isNullOrBlank() }?.lastError
                        ?: lastSyncErrorMessage
                    if (!lastError.isNullOrBlank()) {
                        Text(
                            text = "Last sync note: $lastError",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (failedSyncCount > 0 || (pendingOps.isNotEmpty() && !lastError.isNullOrBlank())) {
                        OutlinedButton(
                            onClick = onRetryFailedSync,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("retry_failed_sync_button")
                        ) {
                            Text("Retry Failed Operations (${maxOf(failedSyncCount, pendingOps.size)})")
                        }
                    }
                    val attemptStr = if (lastAttemptedSyncMillis > 0L) {
                        DateFormatters.formatDateTimeFull(lastAttemptedSyncMillis)
                    } else {
                        "No sync attempt yet"
                    }
                    val syncStr = if (lastSyncMillis > 0L) {
                        DateFormatters.formatDateTimeFull(lastSyncMillis)
                    } else {
                        "Not synced yet"
                    }
                    Text(
                        text = "Last attempted: $attemptStr",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Last synced: $syncStr • State: ${syncState::class.simpleName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Conflict policy: Last-Write-Wins via clientUpdatedAtMillis with server-timestamp immutability.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // AI Consent & Assistant
        item {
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
                            Text("AI Financial Context Consent", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Share anonymized totals with Gemini AI Assistant",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = profile?.aiConsentGranted == true,
                            onCheckedChange = onToggleAiConsent
                        )
                    }
                    Button(
                        onClick = onOpenAiAssistant,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open PrasaTek SpendFlow AI Assistant")
                    }
                }
            }
        }

        // Sign Out & Account Deletion
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onSignOut,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("sign_out_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sign Out", fontWeight = FontWeight.SemiBold)
                }

                Button(
                    onClick = { showDeleteConfirm = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("delete_account_button")
                ) {
                    Icon(Icons.Rounded.DeleteForever, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Delete Account & Data", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Developer Information & About SpendWise
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Business, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Developer & About PrasaTek SpendFlow", style = MaterialTheme.typography.titleMedium)
                        }
                        TextButton(
                            onClick = onOpenAbout,
                            modifier = Modifier.testTag("profile_about_button")
                        ) {
                            Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("About")
                        }
                    }
                    Text(
                        text = DeveloperBranding.COMPANY_NAME,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { DeveloperBranding.openDialer(context) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Phone, contentDescription = "Call", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(DeveloperBranding.PHONE_NUMBER, style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { DeveloperBranding.openEmail(context) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Email, contentDescription = "Email", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(DeveloperBranding.EMAIL, style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { DeveloperBranding.openWebsite(context) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Language, contentDescription = "Website", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(DeveloperBranding.WEBSITE_URL, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        text = "PrasaTek SpendFlow v${BuildConfig.VERSION_NAME} • © 2026 ${DeveloperBranding.COMPANY_NAME}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    if (showUpgradeEmailDialog) {
        UpgradeGuestEmailDialog(
            onDismiss = { showUpgradeEmailDialog = false },
            onLink = { fullName, email, password, confirm ->
                isLinkingAccount = true
                linkGuestWithEmail(
                    fullName = fullName,
                    email = email,
                    password = password,
                    confirmPassword = confirm,
                    scope = scope,
                    onSuccess = { name, linkedEmail, sent ->
                        isLinkingAccount = false
                        showUpgradeEmailDialog = false
                        authRefreshTick++
                        val msg = if (sent) {
                            "Guest account linked & verification sent to $linkedEmail"
                        } else {
                            "Guest account linked to $linkedEmail"
                        }
                        onSyncLinkedProfile(name, linkedEmail, null, msg)
                    },
                    onError = { err ->
                        isLinkingAccount = false
                        onShowMessage(err)
                    }
                )
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Account Permanently?") },
            text = {
                Text("This permanently deletes your Firestore transactions, budgets, goals, and local SQLite ledger. This action cannot be undone.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteAccount()
                    }
                ) {
                    Text("Delete Forever", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun UpgradeGuestEmailDialog(
    onDismiss: () -> Unit,
    onLink: (fullName: String, email: String, password: String, confirm: String) -> Unit
) {
    var fullName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPwd by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Upgrade Guest to Email Account", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "All your existing transactions and accounts remain linked to your account.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it },
                    label = { Text("Full Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email Address") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (8+ chars, letters & numbers)") },
                    singleLine = true,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPwd = !showPwd }) {
                            Icon(
                                if (showPwd) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Toggle password"
                            )
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text("Confirm Password") },
                    singleLine = true,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onLink(fullName, email, password, confirm) }) {
                Text("Link Account")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

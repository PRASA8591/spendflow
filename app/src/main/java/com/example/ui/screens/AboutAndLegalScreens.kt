package com.example.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R

object DeveloperBranding {
    const val COMPANY_NAME = "Prasatek System Solutions"
    const val PHONE_NUMBER = "0719323239"
    const val EMAIL = "info@prasatek.lk"
    const val WEBSITE_URL = "https://www.prasatek.lk"

    fun openDialer(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:$PHONE_NUMBER")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    fun openEmail(context: Context) {
        runCatching {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:$EMAIL")
                putExtra(Intent.EXTRA_SUBJECT, "PrasaTek SpendFlow Support Inquiry")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun openWebsite(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(WEBSITE_URL)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutSpendWiseScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var activeLegalDialog by remember { mutableStateOf<LegalDocType?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about_spendwise_title)) },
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
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_launcher_fg_img),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(20.dp))
                        )
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.tagline),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "Version ${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Business,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Developer Information",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = DeveloperBranding.COMPANY_NAME,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ContactActionRow(
                            icon = Icons.Rounded.Phone,
                            label = "Phone",
                            value = DeveloperBranding.PHONE_NUMBER,
                            testTag = "about_phone_row",
                            onClick = { DeveloperBranding.openDialer(context) }
                        )
                        HorizontalDivider()
                        ContactActionRow(
                            icon = Icons.Rounded.Email,
                            label = "Email",
                            value = DeveloperBranding.EMAIL,
                            testTag = "about_email_row",
                            onClick = { DeveloperBranding.openEmail(context) }
                        )
                        HorizontalDivider()
                        ContactActionRow(
                            icon = Icons.Rounded.Language,
                            label = "Website",
                            value = DeveloperBranding.WEBSITE_URL,
                            testTag = "about_website_row",
                            onClick = { DeveloperBranding.openWebsite(context) }
                        )
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Legal & Privacy",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        ContactActionRow(
                            icon = Icons.Rounded.PrivacyTip,
                            label = "Privacy Policy",
                            value = "Local notification parsing & zero-trust storage",
                            testTag = "about_privacy_row",
                            onClick = { activeLegalDialog = LegalDocType.PRIVACY_POLICY }
                        )
                        HorizontalDivider()
                        ContactActionRow(
                            icon = Icons.Rounded.Description,
                            label = "Terms & Conditions",
                            value = "PrasaTek SpendFlow usage terms",
                            testTag = "about_terms_row",
                            onClick = { activeLegalDialog = LegalDocType.TERMS_AND_CONDITIONS }
                        )
                        HorizontalDivider()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "© 2026 ${DeveloperBranding.COMPANY_NAME}. All rights reserved.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    activeLegalDialog?.let { docType ->
        LegalPolicyDialog(
            docType = docType,
            onDismiss = { activeLegalDialog = null }
        )
    }
}

@Composable
private fun ContactActionRow(
    icon: ImageVector,
    label: String,
    value: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = "Open $label",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

enum class LegalDocType {
    PRIVACY_POLICY,
    TERMS_AND_CONDITIONS
}

@Composable
fun LegalPolicyDialog(
    docType: LegalDocType,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val title = if (docType == LegalDocType.PRIVACY_POLICY) "Privacy Policy" else "Terms & Conditions"
    val body = if (docType == LegalDocType.PRIVACY_POLICY) {
        """
        PrasaTek SpendFlow is developed by ${DeveloperBranding.COMPANY_NAME}.

        1. Personal Financial Records
        Your accounts, transactions, transfers, budgets, and goals are stored locally in SQLite on your device and synchronized strictly under your authenticated Firebase UID. Other users cannot access your data.

        2. Smart Bank Notification Reader Privacy
        Notification access is strictly opt-in and controlled by you in Android Settings. All notification parsing runs 100% locally on your device:
        • Raw notification text is NEVER uploaded to Firebase or AI services.
        • OTPs, verification codes, passwords, login alerts, and promotions are immediately discarded.
        • Only normalized transaction metadata you approve or auto-save enters your financial ledger.

        3. PrasaTek SpendFlow AI Assistant
        AI queries only include anonymized category/budget summaries when you explicitly enable Financial Context Access.

        Support: ${DeveloperBranding.EMAIL} | ${DeveloperBranding.PHONE_NUMBER} | ${DeveloperBranding.WEBSITE_URL}
        """.trimIndent()
    } else {
        """
        PrasaTek SpendFlow Terms & Conditions (${DeveloperBranding.COMPANY_NAME})

        1. Personal Finance Tool
        PrasaTek SpendFlow assists with personal expense tracking, multi-currency budgeting, and optional local bank notification parsing. Always review auto-detected entries and verify critical financial balances with your financial institution.

        2. Accounts & Guest Mode
        Guest sessions can be upgraded to a permanent Google or Email account inside Profile settings while keeping your financial records intact. Deleting your account permanently removes your cloud and local ledger data.

        3. Exchange Rates
        Live FX rates are cached locally for offline use, and historical rates on saved transactions are preserved for accurate reporting.

        Contact: ${DeveloperBranding.COMPANY_NAME} (${DeveloperBranding.EMAIL}, ${DeveloperBranding.PHONE_NUMBER})
        """.trimIndent()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = {
            TextButton(onClick = { DeveloperBranding.openWebsite(context) }) {
                Text("Visit Website")
            }
        }
    )
}

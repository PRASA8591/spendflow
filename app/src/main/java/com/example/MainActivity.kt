package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.data.local.PreferencesStore
import com.example.data.remote.configureAppCheck
import com.example.data.security.PinSecurityHelper
import com.example.ui.navigation.SpendWiseRootApp
import com.example.widget.SpendWiseBalanceWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    private val incomingSharedText = MutableStateFlow<String?>(null)
    private val openAddTransactionFromWidget = MutableStateFlow(false)
    private val appLockRequestedByTimeout = MutableStateFlow(false)

    private val prefs by lazy { PreferencesStore(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before Compose UI or ViewModels
        configureAppCheck(this, intent)
        com.example.notifications.NotificationChannels.registerAllChannels(this)
        handleIncomingIntent(intent)

        enableEdgeToEdge()
        setContent {
            val sharedText by incomingSharedText.collectAsStateWithLifecycle()
            val quickAdd by openAddTransactionFromWidget.collectAsStateWithLifecycle()
            val lockFromResume by appLockRequestedByTimeout.collectAsStateWithLifecycle()

            SpendWiseRootApp(
                incomingSharedBankText = sharedText,
                onConsumeSharedBankText = { incomingSharedText.value = null },
                openQuickAddFromWidget = quickAdd,
                onConsumeQuickAddFromWidget = { openAddTransactionFromWidget.value = false },
                lockRequestedByTimeout = lockFromResume,
                onConsumeLockRequest = { appLockRequestedByTimeout.value = false }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            val sec = prefs.getSecuritySnapshot()
            if (sec.isAppLockEnabled &&
                PinSecurityHelper.shouldLockAfterResume(
                    lastBackgroundAtMillis = sec.lastBackgroundAtMillis,
                    timeoutSeconds = sec.autoLockTimeoutSeconds
                )
            ) {
                appLockRequestedByTimeout.value = true
            }
            prefs.setLastBackgroundAtMillis(0L)
        }
    }

    override fun onStop() {
        super.onStop()
        lifecycleScope.launch {
            val sec = prefs.getSecuritySnapshot()
            if (sec.isAppLockEnabled) {
                prefs.setLastBackgroundAtMillis(System.currentTimeMillis())
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!shared.isNullOrBlank()) {
                incomingSharedText.value = shared
            }
        }
        if (intent.getBooleanExtra(SpendWiseBalanceWidgetProvider.EXTRA_OPEN_ADD_TX, false)) {
            openAddTransactionFromWidget.value = true
            intent.removeExtra(SpendWiseBalanceWidgetProvider.EXTRA_OPEN_ADD_TX)
        }
    }
}

package com.example.data.local

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.spendWisePrefs by preferencesDataStore(name = "spendwise_prefs")

@Immutable
data class DashboardVisibilityPrefs(
    val showBalanceCard: Boolean = true,
    val showAccountsCard: Boolean = true,
    val showNetWorthCard: Boolean = true,
    val showUpcomingBillsCard: Boolean = true,
    val showBudgetsCard: Boolean = true,
    val showChartsCard: Boolean = true,
    val showRecentTxsCard: Boolean = true
)

@Immutable
data class SecurityPrefs(
    val pinHash: String? = null,
    val pinSalt: String? = null,
    val biometricEnabled: Boolean = false,
    val autoLockTimeoutSeconds: Int = 30,
    val lastBackgroundAtMillis: Long = 0L
) {
    val isPinConfigured: Boolean
        get() = !pinHash.isNullOrBlank() && !pinSalt.isNullOrBlank()

    val isAppLockEnabled: Boolean
        get() = isPinConfigured
}

class PreferencesStore(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LAST_SYNC_MILLIS = longPreferencesKey("last_sync_millis")
        val LAST_SYNC_ATTEMPT_MILLIS = longPreferencesKey("last_sync_attempt_millis")
        val LAST_SYNC_ERROR = stringPreferencesKey("last_sync_error")
        val RATES_JSON = stringPreferencesKey("exchange_rates_json")
        val RATES_UPDATED_MILLIS = longPreferencesKey("exchange_rates_updated_millis")
        val MANUAL_RATES_JSON = stringPreferencesKey("manual_exchange_rates_json")
        val ACTIVE_USER_ID = stringPreferencesKey("active_user_id")
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")

        // Dashboard visibility
        val SHOW_BALANCE = booleanPreferencesKey("dash_show_balance")
        val SHOW_ACCOUNTS = booleanPreferencesKey("dash_show_accounts")
        val SHOW_NET_WORTH = booleanPreferencesKey("dash_show_net_worth")
        val SHOW_UPCOMING_BILLS = booleanPreferencesKey("dash_show_upcoming_bills")
        val SHOW_BUDGETS = booleanPreferencesKey("dash_show_budgets")
        val SHOW_CHARTS = booleanPreferencesKey("dash_show_charts")
        val SHOW_RECENT_TXS = booleanPreferencesKey("dash_show_recent_txs")

        // App lock / security
        val PIN_HASH = stringPreferencesKey("sec_pin_hash")
        val PIN_SALT = stringPreferencesKey("sec_pin_salt")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("sec_biometric_enabled")
        val AUTO_LOCK_TIMEOUT_SEC = intPreferencesKey("sec_auto_lock_timeout_sec")
        val LAST_BACKGROUND_MILLIS = longPreferencesKey("sec_last_background_millis")
    }

    val themeMode: Flow<ThemeMode> = context.spendWisePrefs.data.map { prefs ->
        ThemeMode.fromRaw(prefs[Keys.THEME_MODE])
    }

    val lastSyncMillis: Flow<Long> = context.spendWisePrefs.data.map { prefs ->
        prefs[Keys.LAST_SYNC_MILLIS] ?: 0L
    }

    val lastAttemptedSyncMillis: Flow<Long> = context.spendWisePrefs.data.map { prefs ->
        prefs[Keys.LAST_SYNC_ATTEMPT_MILLIS] ?: (prefs[Keys.LAST_SYNC_MILLIS] ?: 0L)
    }

    val lastSyncError: Flow<String?> = context.spendWisePrefs.data.map { prefs ->
        prefs[Keys.LAST_SYNC_ERROR]
    }

    val cachedRates: Flow<Pair<String?, Long>> = context.spendWisePrefs.data.map { prefs ->
        prefs[Keys.RATES_JSON] to (prefs[Keys.RATES_UPDATED_MILLIS] ?: 0L)
    }

    val manualRatesJson: Flow<String?> = context.spendWisePrefs.data.map { prefs ->
        prefs[Keys.MANUAL_RATES_JSON]
    }

    val activeUserId: Flow<String?> = context.spendWisePrefs.data.map { prefs ->
        prefs[Keys.ACTIVE_USER_ID]
    }

    val activeProfileId: Flow<String> = context.spendWisePrefs.data.map { prefs ->
        prefs[Keys.ACTIVE_PROFILE_ID]?.takeIf { it.isNotBlank() } ?: DEFAULT_PROFILE_ID
    }

    val dashboardVisibility: Flow<DashboardVisibilityPrefs> = context.spendWisePrefs.data.map { prefs ->
        DashboardVisibilityPrefs(
            showBalanceCard = prefs[Keys.SHOW_BALANCE] ?: true,
            showAccountsCard = prefs[Keys.SHOW_ACCOUNTS] ?: true,
            showNetWorthCard = prefs[Keys.SHOW_NET_WORTH] ?: true,
            showUpcomingBillsCard = prefs[Keys.SHOW_UPCOMING_BILLS] ?: true,
            showBudgetsCard = prefs[Keys.SHOW_BUDGETS] ?: true,
            showChartsCard = prefs[Keys.SHOW_CHARTS] ?: true,
            showRecentTxsCard = prefs[Keys.SHOW_RECENT_TXS] ?: true
        )
    }

    val securityPrefs: Flow<SecurityPrefs> = context.spendWisePrefs.data.map { prefs ->
        SecurityPrefs(
            pinHash = prefs[Keys.PIN_HASH],
            pinSalt = prefs[Keys.PIN_SALT],
            biometricEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: false,
            autoLockTimeoutSeconds = prefs[Keys.AUTO_LOCK_TIMEOUT_SEC] ?: 30,
            lastBackgroundAtMillis = prefs[Keys.LAST_BACKGROUND_MILLIS] ?: 0L
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.spendWisePrefs.edit { it[Keys.THEME_MODE] = mode.value }
    }

    suspend fun setLastSyncMillis(millis: Long) {
        context.spendWisePrefs.edit {
            it[Keys.LAST_SYNC_MILLIS] = millis
            it[Keys.LAST_SYNC_ATTEMPT_MILLIS] = millis
            it.remove(Keys.LAST_SYNC_ERROR)
        }
    }

    suspend fun setLastSyncAttempt(millis: Long, errorMessage: String?) {
        context.spendWisePrefs.edit {
            it[Keys.LAST_SYNC_ATTEMPT_MILLIS] = millis
            if (errorMessage.isNullOrBlank()) {
                it.remove(Keys.LAST_SYNC_ERROR)
            } else {
                it[Keys.LAST_SYNC_ERROR] = errorMessage.take(240)
            }
        }
    }

    suspend fun saveRates(json: String, updatedMillis: Long) {
        context.spendWisePrefs.edit {
            it[Keys.RATES_JSON] = json
            it[Keys.RATES_UPDATED_MILLIS] = updatedMillis
        }
    }

    suspend fun saveManualRates(json: String) {
        context.spendWisePrefs.edit { it[Keys.MANUAL_RATES_JSON] = json }
    }

    suspend fun setActiveUserId(userId: String?) {
        context.spendWisePrefs.edit {
            if (userId.isNullOrBlank()) it.remove(Keys.ACTIVE_USER_ID)
            else it[Keys.ACTIVE_USER_ID] = userId
        }
    }

    suspend fun setActiveProfileId(profileId: String) {
        context.spendWisePrefs.edit {
            it[Keys.ACTIVE_PROFILE_ID] = profileId.ifBlank { DEFAULT_PROFILE_ID }
        }
    }

    suspend fun setDashboardVisibility(prefs: DashboardVisibilityPrefs) {
        context.spendWisePrefs.edit {
            it[Keys.SHOW_BALANCE] = prefs.showBalanceCard
            it[Keys.SHOW_ACCOUNTS] = prefs.showAccountsCard
            it[Keys.SHOW_NET_WORTH] = prefs.showNetWorthCard
            it[Keys.SHOW_UPCOMING_BILLS] = prefs.showUpcomingBillsCard
            it[Keys.SHOW_BUDGETS] = prefs.showBudgetsCard
            it[Keys.SHOW_CHARTS] = prefs.showChartsCard
            it[Keys.SHOW_RECENT_TXS] = prefs.showRecentTxsCard
        }
    }

    suspend fun savePin(hash: String, salt: String) {
        context.spendWisePrefs.edit {
            it[Keys.PIN_HASH] = hash
            it[Keys.PIN_SALT] = salt
        }
    }

    suspend fun clearPinAndLock() {
        context.spendWisePrefs.edit {
            it.remove(Keys.PIN_HASH)
            it.remove(Keys.PIN_SALT)
            it[Keys.BIOMETRIC_ENABLED] = false
        }
    }

    suspend fun setBiometricEnabled(enabled: Boolean) {
        context.spendWisePrefs.edit { it[Keys.BIOMETRIC_ENABLED] = enabled }
    }

    suspend fun setAutoLockTimeoutSeconds(seconds: Int) {
        context.spendWisePrefs.edit { it[Keys.AUTO_LOCK_TIMEOUT_SEC] = seconds.coerceAtLeast(0) }
    }

    suspend fun setLastBackgroundAtMillis(millis: Long) {
        context.spendWisePrefs.edit { it[Keys.LAST_BACKGROUND_MILLIS] = millis }
    }

    suspend fun getSecuritySnapshot(): SecurityPrefs = securityPrefs.first()
}

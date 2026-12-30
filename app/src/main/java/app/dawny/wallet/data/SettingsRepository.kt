package app.dawny.wallet.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.dawny.wallet.core.chain.ChainNetwork
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }


private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "dawny_settings")

class SettingsRepository(context: Context) {

    private val store = context.applicationContext.dataStore

    private object Keys {
        val themeMode = stringPreferencesKey("theme_mode")
        val biometricEnabled = booleanPreferencesKey("biometric_enabled")
        val selectedWalletId = stringPreferencesKey("selected_wallet_id")
        val pinFailures = intPreferencesKey("pin_failures")
        val pinLockedUntil = longPreferencesKey("pin_locked_until")
        val networkId = longPreferencesKey("network_chain_id")
        val hideBalances = booleanPreferencesKey("hide_balances")
        val freeTransfers = booleanPreferencesKey("free_transfers")
        val backupPending = stringSetPreferencesKey("backup_pending")
    }

    /** Recovery phrases (by secret id) the user hasn't written down and confirmed yet. */
    val backupPending: Flow<Set<String>> = store.data.map { it[Keys.backupPending] ?: emptySet() }

    suspend fun setBackupPending(secretId: String, pending: Boolean) {
        store.edit {
            val now = it[Keys.backupPending] ?: emptySet()
            it[Keys.backupPending] = if (pending) now + secretId else now - secretId
        }
    }

    val network: Flow<ChainNetwork> = store.data.map { prefs ->
        prefs[Keys.networkId]?.let { ChainNetwork.byChainId(it) } ?: ChainNetwork.BSC
    }

    suspend fun setNetwork(network: ChainNetwork) {
        store.edit { it[Keys.networkId] = network.chainId }
    }

    val hideBalances: Flow<Boolean> = store.data.map { it[Keys.hideBalances] ?: false }

    suspend fun setHideBalances(hide: Boolean) {
        store.edit { it[Keys.hideBalances] = hide }
    }

    /** Whether Dawny may pay the network fee for transfers it covers. */
    val freeTransfers: Flow<Boolean> = store.data.map { it[Keys.freeTransfers] ?: true }

    suspend fun setFreeTransfers(on: Boolean) {
        store.edit { it[Keys.freeTransfers] = on }
    }

    val themeMode: Flow<ThemeMode> = store.data.map { prefs ->
        prefs[Keys.themeMode]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.DARK
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        store.edit { it[Keys.themeMode] = mode.name }
    }

    val biometricEnabled: Flow<Boolean> = store.data.map { it[Keys.biometricEnabled] ?: false }

    suspend fun setBiometricEnabled(enabled: Boolean) {
        store.edit { it[Keys.biometricEnabled] = enabled }
    }

    val selectedWalletId: Flow<String?> = store.data.map { it[Keys.selectedWalletId] }

    suspend fun setSelectedWalletId(id: String) {
        store.edit { it[Keys.selectedWalletId] = id }
    }

    data class PinAttempts(val failures: Int, val lockedUntil: Long)

    val pinAttempts: Flow<PinAttempts> = store.data.map {
        PinAttempts(it[Keys.pinFailures] ?: 0, it[Keys.pinLockedUntil] ?: 0L)
    }

    suspend fun currentPinAttempts(): PinAttempts = pinAttempts.first()

    suspend fun setPinAttempts(attempts: PinAttempts) {
        store.edit {
            it[Keys.pinFailures] = attempts.failures
            it[Keys.pinLockedUntil] = attempts.lockedUntil
        }
    }

    suspend fun clearAll() {
        store.edit { it.clear() }
    }
}

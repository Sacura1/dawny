package app.dawny.wallet.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.dawny.wallet.core.chain.ChainNetwork
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }

const val DEFAULT_AGENT_MODEL = "gpt-5-mini"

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
        val strictPrivacy = booleanPreferencesKey("strict_privacy")
        val mixnetEnabled = booleanPreferencesKey("mixnet_enabled")
        val agentModel = stringPreferencesKey("agent_model")
        val agentKeySet = booleanPreferencesKey("agent_key_set")
        val hideBalances = booleanPreferencesKey("hide_balances")
    }

    val network: Flow<ChainNetwork> = store.data.map { prefs ->
        prefs[Keys.networkId]?.let { ChainNetwork.byChainId(it) } ?: ChainNetwork.BSC
    }

    suspend fun setNetwork(network: ChainNetwork) {
        store.edit { it[Keys.networkId] = network.chainId }
    }

    val strictPrivacy: Flow<Boolean> = store.data.map { it[Keys.strictPrivacy] ?: false }

    suspend fun setStrictPrivacy(enabled: Boolean) {
        store.edit { it[Keys.strictPrivacy] = enabled }
    }

    /** Route traffic through the Nym mixnet. On by default: privacy is the point of Dawny. */
    val mixnetEnabled: Flow<Boolean> = store.data.map { it[Keys.mixnetEnabled] ?: true }

    suspend fun setMixnetEnabled(enabled: Boolean) {
        store.edit { it[Keys.mixnetEnabled] = enabled }
    }

    val agentModel: Flow<String> = store.data.map { it[Keys.agentModel] ?: DEFAULT_AGENT_MODEL }

    suspend fun setAgentModel(model: String) {
        store.edit { it[Keys.agentModel] = model.trim().ifEmpty { DEFAULT_AGENT_MODEL } }
    }

    val agentKeySet: Flow<Boolean> = store.data.map { it[Keys.agentKeySet] ?: false }

    suspend fun setAgentKeySet(set: Boolean) {
        store.edit { it[Keys.agentKeySet] = set }
    }

    val hideBalances: Flow<Boolean> = store.data.map { it[Keys.hideBalances] ?: false }

    suspend fun setHideBalances(hide: Boolean) {
        store.edit { it[Keys.hideBalances] = hide }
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

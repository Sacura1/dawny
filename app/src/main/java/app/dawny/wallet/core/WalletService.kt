package app.dawny.wallet.core

import app.dawny.wallet.core.crypto.Bip32
import app.dawny.wallet.core.crypto.Bip39
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.core.crypto.Hex
import app.dawny.wallet.core.session.Session
import app.dawny.wallet.core.vault.BiometricKeyStore
import app.dawny.wallet.core.vault.PinGuard
import app.dawny.wallet.core.vault.SecretKind
import app.dawny.wallet.core.vault.Vault
import app.dawny.wallet.core.vault.VaultPayload
import app.dawny.wallet.core.vault.VaultSecret
import app.dawny.wallet.data.SettingsRepository
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.data.WalletKind
import app.dawny.wallet.data.WalletRepository
import java.util.UUID
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

sealed interface NewSecret {
    class Mnemonic(val words: List<String>) : NewSecret
    class PrivateKey(val key: ByteArray) : NewSecret
}

sealed interface RevealedSecret {
    class Phrase(val words: List<String>) : RevealedSecret
    class Key(val hex: String) : RevealedSecret
}

class WalletException(message: String) : Exception(message)

sealed interface UnlockResult {
    data object Success : UnlockResult
    data class WrongPin(val freeAttemptsLeft: Int, val lockedForMs: Long) : UnlockResult
    data class LockedOut(val remainingMs: Long) : UnlockResult
}

/** Orchestrates the vault, wallet list, passcode guard and session. */
class WalletService(
    private val vault: Vault,
    private val wallets: WalletRepository,
    private val settings: SettingsRepository,
    private val session: Session,
    private val pinGuard: PinGuard,
    private val biometrics: BiometricKeyStore,
) {

    /** First wallet: creates the vault with [pin] and unlocks the session. */
    /**
     * Sets up the vault with its first wallet. [backedUp] is false for a phrase made on this
     * phone that the user hasn't written down yet: the home screen then asks them to.
     */
    suspend fun createFirstWallet(pin: String, secret: NewSecret, name: String? = null, backedUp: Boolean = true): WalletAccount {
        val (vaultSecret, account) = buildAccount(secret, name ?: wallets.nextDefaultName())
        if (vault.exists()) vault.wipe()
        val key = vault.create(pin, VaultPayload(listOf(vaultSecret)))
        wallets.clear()
        wallets.add(account)
        settings.setSelectedWalletId(account.id)
        if (!backedUp) account.secretId?.let { settings.setBackupPending(it, true) }
        pinGuard.recordSuccess()
        session.unlock(key)
        key.fill(0)
        return account
    }

    suspend fun unlockWithPin(pin: String): UnlockResult {
        val attempts = settings.currentPinAttempts()
        val lockedFor = pinGuard.remainingLockMs(attempts)
        if (lockedFor > 0) return UnlockResult.LockedOut(lockedFor)

        val key = vault.keyForPin(pin)
        return if (vault.open(key) != null) {
            pinGuard.recordSuccess()
            session.unlock(key)
            key.fill(0)
            UnlockResult.Success
        } else {
            key.fill(0)
            val failed = pinGuard.recordFailure()
            UnlockResult.WrongPin(pinGuard.freeAttemptsLeft(failed), pinGuard.remainingLockMs(failed))
        }
    }

    /** Checks a passcode without changing the session (used to approve sensitive actions). */
    suspend fun verifyPin(pin: String): Boolean {
        val key = vault.keyForPin(pin)
        return (vault.open(key) != null).also { key.fill(0) }
    }

    fun biometricUnlockCipher(): Cipher? = biometrics.decryptCipher()

    suspend fun unlockWithBiometric(authenticatedCipher: Cipher): Boolean = withContext(Dispatchers.Default) {
        val key = runCatching { biometrics.read(authenticatedCipher) }.getOrNull() ?: return@withContext false
        val ok = vault.open(key) != null
        if (ok) {
            pinGuard.recordSuccess()
            session.unlock(key)
        }
        key.fill(0)
        ok
    }

    fun biometricEnrollCipher(): Cipher = biometrics.encryptCipher()

    suspend fun enableBiometric(authenticatedCipher: Cipher): Boolean = withContext(Dispatchers.Default) {
        val key = session.keyCopy() ?: return@withContext false
        try {
            biometrics.store(authenticatedCipher, key)
            settings.setBiometricEnabled(true)
            true
        } catch (_: Exception) {
            false
        } finally {
            key.fill(0)
        }
    }

    suspend fun disableBiometric() {
        biometrics.clear()
        settings.setBiometricEnabled(false)
    }

    suspend fun confirmWithBiometric(authenticatedCipher: Cipher): Boolean = withContext(Dispatchers.Default) {
        val key = runCatching { biometrics.read(authenticatedCipher) }.getOrNull() ?: return@withContext false
        val ok = vault.open(key) != null
        key.fill(0)
        ok
    }

    /** Opens the vault with the session key. Throws if Dawny is locked. */
    private suspend fun <T> withPayload(block: suspend (VaultPayload, ByteArray) -> T): T {
        val key = session.keyCopy() ?: throw WalletException("Dawny is locked")
        try {
            val payload = vault.open(key) ?: throw WalletException("Couldn't open the wallet vault")
            return block(payload, key)
        } finally {
            key.fill(0)
        }
    }

    /** The signing key for [wallet]. The caller must zero it after use. */
    suspend fun privateKeyFor(wallet: WalletAccount): ByteArray = withContext(Dispatchers.Default) {
        withPayload { payload, _ ->
            val secret = payload.secret(wallet.secretId ?: throw WalletException("This wallet is watch-only"))
                ?: throw WalletException("This wallet's key is missing")
            when (secret.kind) {
                SecretKind.MNEMONIC -> {
                    val seed = Bip39.toSeed(secret.value.split(" "))
                    val derived = Bip32.derive(seed, Bip32.ethereumPath(wallet.derivationIndex ?: 0))
                    seed.fill(0)
                    derived.key.copyOf().also { derived.wipe() }
                }
                SecretKind.PRIVATE_KEY -> Hex.decode(secret.value)
            }
        }
    }

    suspend fun revealSecret(wallet: WalletAccount): RevealedSecret = withContext(Dispatchers.Default) {
        withPayload { payload, _ ->
            val secret = payload.secret(wallet.secretId ?: throw WalletException("This wallet is watch-only"))
                ?: throw WalletException("This wallet's key is missing")
            when (secret.kind) {
                SecretKind.MNEMONIC -> RevealedSecret.Phrase(secret.value.split(" "))
                SecretKind.PRIVATE_KEY -> RevealedSecret.Key("0x" + secret.value)
            }
        }
    }

    /** Derives the next account from the recovery phrase behind [preferred] (or the first phrase). */
    suspend fun addDerivedAccount(preferred: WalletAccount?, name: String? = null): WalletAccount =
        withContext(Dispatchers.Default) {
            val all = wallets.wallets.value
            val secretId = preferred?.takeIf { it.kind == WalletKind.HD }?.secretId
                ?: all.firstOrNull { it.kind == WalletKind.HD }?.secretId
                ?: throw WalletException("Add a recovery phrase first")
            withPayload { payload, _ ->
                val secret = payload.secret(secretId) ?: throw WalletException("Recovery phrase missing")
                val used = all.filter { it.secretId == secretId }.mapNotNull { it.derivationIndex }.toSet()
                var index = 0
                while (index in used) index++
                val address = EthAddress.fromMnemonic(secret.value.split(" "), index)
                val account = WalletAccount(
                    id = UUID.randomUUID().toString(),
                    name = name ?: wallets.nextDefaultName(),
                    address = address,
                    kind = WalletKind.HD,
                    secretId = secretId,
                    derivationIndex = index,
                    createdAt = System.currentTimeMillis(),
                )
                wallets.add(account)
                settings.setSelectedWalletId(account.id)
                account
            }
        }

    /** Adds a wallet from an imported phrase or key to the existing vault. */
    suspend fun importWallet(secret: NewSecret, name: String? = null): WalletAccount = withContext(Dispatchers.Default) {
        val (vaultSecret, account) = buildAccount(secret, name ?: wallets.nextDefaultName())
        if (wallets.wallets.value.any { it.address.equals(account.address, ignoreCase = true) }) {
            throw WalletException("This wallet is already in Dawny")
        }
        withPayload { _, key ->
            vault.update(key) { it.copy(secrets = it.secrets + vaultSecret) }
        }
        wallets.add(account)
        settings.setSelectedWalletId(account.id)
        account
    }

    suspend fun renameWallet(id: String, name: String) {
        if (name.isNotBlank()) wallets.rename(id, name.take(32))
    }

    suspend fun removeWallet(id: String) = withContext(Dispatchers.Default) {
        val all = wallets.wallets.value
        if (all.size <= 1) throw WalletException("You can't remove your only wallet")
        val target = all.firstOrNull { it.id == id } ?: return@withContext
        val secretStillUsed = all.any { it.id != id && it.secretId == target.secretId }
        if (!secretStillUsed && target.secretId != null) {
            withPayload { _, key ->
                vault.update(key) { p -> p.copy(secrets = p.secrets.filterNot { it.id == target.secretId }) }
            }
        }
        wallets.remove(id)
        runCatching { setApiKey(SponsoredGas.tokenName(target.address), null) }
        val remaining = wallets.wallets.value
        settings.setSelectedWalletId(remaining.first().id)
    }

    suspend fun setApiKey(name: String, value: String?) = withContext(Dispatchers.Default) {
        withPayload { _, key ->
            vault.update(key) { p ->
                p.copy(apiKeys = if (value.isNullOrBlank()) p.apiKeys - name else p.apiKeys + (name to value.trim()))
            }
        }
    }

    suspend fun apiKey(name: String): String? = withContext(Dispatchers.Default) {
        withPayload { payload, _ -> payload.apiKeys[name] }
    }

    suspend fun selectWallet(id: String) = settings.setSelectedWalletId(id)

    /**
     * Moves the vault to [newPin]. Fingerprint unlock held a copy of the old key, so it is
     * switched off and has to be set up again. Returns true when that happened.
     */
    suspend fun changePin(newPin: String): Boolean = withContext(Dispatchers.Default) {
        val key = session.keyCopy() ?: throw WalletException("Dawny is locked")
        try {
            if (vault.open(key) == null) throw WalletException("Couldn't open the wallet vault")
            val newKey = vault.rekey(key, newPin)
            session.unlock(newKey)
            newKey.fill(0)
            pinGuard.recordSuccess()
            val hadBiometric = settings.biometricEnabled.first()
            if (hadBiometric) disableBiometric()
            hadBiometric
        } finally {
            key.fill(0)
        }
    }

    private suspend fun buildAccount(secret: NewSecret, name: String): Pair<VaultSecret, WalletAccount> =
        withContext(Dispatchers.Default) {
            val secretId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            when (secret) {
                is NewSecret.Mnemonic -> {
                    val address = EthAddress.fromMnemonic(secret.words, 0)
                    VaultSecret(secretId, SecretKind.MNEMONIC, secret.words.joinToString(" "), now) to
                        WalletAccount(
                            id = UUID.randomUUID().toString(),
                            name = name,
                            address = address,
                            kind = WalletKind.HD,
                            secretId = secretId,
                            derivationIndex = 0,
                            createdAt = now,
                        )
                }
                is NewSecret.PrivateKey -> {
                    val address = EthAddress.fromPrivateKey(secret.key)
                    VaultSecret(secretId, SecretKind.PRIVATE_KEY, Hex.encode(secret.key), now) to
                        WalletAccount(
                            id = UUID.randomUUID().toString(),
                            name = name,
                            address = address,
                            kind = WalletKind.PRIVATE_KEY,
                            secretId = secretId,
                            createdAt = now,
                        )
                }
            }
        }
}

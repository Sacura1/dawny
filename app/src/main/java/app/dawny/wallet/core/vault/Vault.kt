package app.dawny.wallet.core.vault

import android.util.AtomicFile
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class SecretKind { MNEMONIC, PRIVATE_KEY }

@Serializable
data class VaultSecret(
    val id: String,
    val kind: SecretKind,
    val value: String,
    val createdAt: Long,
)

@Serializable
data class VaultPayload(
    val secrets: List<VaultSecret> = emptyList(),
    /** Third-party API keys the user entered, e.g. for the AI agent. Encrypted like the secrets. */
    val apiKeys: Map<String, String> = emptyMap(),
) {
    fun secret(id: String): VaultSecret? = secrets.firstOrNull { it.id == id }
}

@Serializable
private data class VaultFile(
    val version: Int = 1,
    val salt: String,
    val iterations: Int,
    val sealed: SealedBox,
)

/**
 * Wallet secrets at rest, in two layers:
 *  1. AES-GCM with a key derived from the 6-digit passcode (PBKDF2-SHA256), so the
 *     passcode is needed to read them;
 *  2. AES-GCM with a non-exportable Android Keystore key, so a copied file is
 *     useless off this device and the passcode cannot be brute-forced offline.
 */
class Vault(
    file: File,
    private val keystore: KeystoreCipher,
) {
    private val atomic = AtomicFile(file)
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val random = SecureRandom()

    fun exists(): Boolean = atomic.baseFile.exists()

    /** Creates a fresh vault and returns the passcode-derived key for the session. */
    suspend fun create(pin: String, payload: VaultPayload): ByteArray = withContext(Dispatchers.Default) {
        mutex.withLock {
            val salt = ByteArray(16).also(random::nextBytes)
            val key = deriveKey(pin, salt, ITERATIONS)
            write(salt, ITERATIONS, key, payload)
            key
        }
    }

    /** Derives the passcode key using the salt stored in the vault. */
    suspend fun keyForPin(pin: String): ByteArray = withContext(Dispatchers.Default) {
        val file = read()
        deriveKey(pin, Base64.getDecoder().decode(file.salt), file.iterations)
    }

    /** Returns null when [key] is not the right passcode key. */
    suspend fun open(key: ByteArray): VaultPayload? = withContext(Dispatchers.Default) {
        mutex.withLock {
            val file = read()
            val inner = keystore.open(file.sealed)
            try {
                val plain = SoftwareAead.open(key, inner)
                json.decodeFromString<VaultPayload>(plain.decodeToString()).also { plain.fill(0) }
            } catch (_: AEADBadTagException) {
                null
            } finally {
                inner.fill(0)
            }
        }
    }

    suspend fun update(key: ByteArray, transform: (VaultPayload) -> VaultPayload) = withContext(Dispatchers.Default) {
        mutex.withLock {
            val file = read()
            val inner = keystore.open(file.sealed)
            val current = json.decodeFromString<VaultPayload>(SoftwareAead.open(key, inner).decodeToString())
            write(Base64.getDecoder().decode(file.salt), file.iterations, key, transform(current))
        }
    }

    /**
     * Re-encrypts the vault under a new passcode with a fresh salt and returns the new key.
     * The atomic write means a crash leaves either the old vault or the new one, never half.
     */
    suspend fun rekey(oldKey: ByteArray, newPin: String): ByteArray = withContext(Dispatchers.Default) {
        mutex.withLock {
            val file = read()
            val inner = keystore.open(file.sealed)
            val plain = try {
                SoftwareAead.open(oldKey, inner)
            } finally {
                inner.fill(0)
            }
            val payload = json.decodeFromString<VaultPayload>(plain.decodeToString())
            plain.fill(0)
            val salt = ByteArray(16).also(random::nextBytes)
            val key = deriveKey(newPin, salt, ITERATIONS)
            write(salt, ITERATIONS, key, payload)
            key
        }
    }

    fun wipe() {
        atomic.delete()
        keystore.delete()
    }

    private fun read(): VaultFile = json.decodeFromString(atomic.readFully().decodeToString())

    private fun write(salt: ByteArray, iterations: Int, key: ByteArray, payload: VaultPayload) {
        val plain = json.encodeToString(payload).toByteArray()
        val inner = SoftwareAead.seal(key, plain)
        plain.fill(0)
        val file = VaultFile(
            salt = Base64.getEncoder().encodeToString(salt),
            iterations = iterations,
            sealed = keystore.seal(inner),
        )
        val stream = atomic.startWrite()
        try {
            stream.write(json.encodeToString(file).toByteArray())
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }

    private fun deriveKey(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private companion object {
        const val ITERATIONS = 120_000
    }
}

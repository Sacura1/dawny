package app.dawny.wallet.core.vault

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Lets a strong biometric unlock the vault: the passcode-derived key is sealed with
 * a Keystore key that can only be used right after a fingerprint/face match, and is
 * invalidated if a new fingerprint is enrolled.
 */
class BiometricKeyStore(file: File) {

    private val atomic = AtomicFile(file)
    private val keyStore: KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val json = Json

    fun isEnrolled(): Boolean = atomic.baseFile.exists()

    /** A cipher to pass to BiometricPrompt when turning biometric unlock on. */
    fun encryptCipher(): Cipher {
        if (keyStore.containsAlias(ALIAS)) keyStore.deleteEntry(ALIAS)
        return Cipher.getInstance(AES_GCM).apply { init(Cipher.ENCRYPT_MODE, generateKey()) }
    }

    /** A cipher to pass to BiometricPrompt when unlocking, or null if biometrics changed. */
    fun decryptCipher(): Cipher? {
        if (!isEnrolled()) return null
        val key = keyStore.getKey(ALIAS, null) as? SecretKey ?: return null.also { clear() }
        val box = runCatching { json.decodeFromString<SealedBox>(atomic.readFully().decodeToString()) }
            .getOrNull() ?: return null.also { clear() }
        return try {
            Cipher.getInstance(AES_GCM).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, box.ivBytes()))
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            clear()
            null
        }
    }

    /** Call with the cipher returned by an authenticated BiometricPrompt. */
    fun store(authenticatedCipher: Cipher, vaultKey: ByteArray) {
        val sealed = authenticatedCipher.doFinal(vaultKey)
        val box = SealedBox.of(authenticatedCipher.iv, sealed)
        val stream = atomic.startWrite()
        try {
            stream.write(json.encodeToString(box).toByteArray())
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }

    /** Call with the cipher returned by an authenticated BiometricPrompt. */
    fun read(authenticatedCipher: Cipher): ByteArray {
        val box = json.decodeFromString<SealedBox>(atomic.readFully().decodeToString())
        return authenticatedCipher.doFinal(box.dataBytes())
    }

    fun clear() {
        atomic.delete()
        if (keyStore.containsAlias(ALIAS)) keyStore.deleteEntry(ALIAS)
    }

    private fun generateKey(): SecretKey {
        val builder = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(builder.build()) }
            .generateKey()
    }

    private companion object {
        const val ALIAS = "dawny_biometric_unlock"
        const val AES_GCM = "AES/GCM/NoPadding"
    }
}

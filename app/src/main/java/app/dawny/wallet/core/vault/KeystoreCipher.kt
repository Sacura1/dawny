package app.dawny.wallet.core.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable

@Serializable
data class SealedBox(val iv: String, val data: String) {
    fun ivBytes(): ByteArray = Base64.getDecoder().decode(iv)
    fun dataBytes(): ByteArray = Base64.getDecoder().decode(data)

    companion object {
        fun of(iv: ByteArray, data: ByteArray) = SealedBox(
            Base64.getEncoder().encodeToString(iv),
            Base64.getEncoder().encodeToString(data),
        )
    }
}

private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val AES_GCM = "AES/GCM/NoPadding"

/**
 * A non-exportable AES-256 key held by the Android Keystore (StrongBox when the
 * device has one). Data sealed with it cannot be opened off this device.
 */
class KeystoreCipher(private val alias: String) {

    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun key(): SecretKey = (keyStore.getKey(alias, null) as? SecretKey) ?: generate()

    private fun generate(): SecretKey {
        fun spec(strongBox: Boolean) = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        return try {
            generator.init(spec(strongBox = true))
            generator.generateKey()
        } catch (_: Exception) {
            generator.init(spec(strongBox = false))
            generator.generateKey()
        }
    }

    fun seal(plain: ByteArray): SealedBox {
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return SealedBox.of(cipher.iv, cipher.doFinal(plain))
    }

    fun open(box: SealedBox): ByteArray {
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, box.ivBytes()))
        return cipher.doFinal(box.dataBytes())
    }

    fun delete() {
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }
}

/** AES-256-GCM with a key held in memory (the passcode-derived key). */
object SoftwareAead {
    private val random = SecureRandom()

    fun seal(key: ByteArray, plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(plain)
    }

    /** Throws [javax.crypto.AEADBadTagException] when the key is wrong. */
    fun open(key: ByteArray, sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, sealed, 0, 12),
        )
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }
}

package app.dawny.wallet.core.crypto

import java.math.BigInteger
import java.security.MessageDigest
import org.bouncycastle.crypto.digests.KeccakDigest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.params.KeyParameter

object Hex {
    private val DIGITS = "0123456789abcdef".toCharArray()

    fun encode(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        bytes.forEachIndexed { i, b ->
            val v = b.toInt() and 0xff
            out[i * 2] = DIGITS[v ushr 4]
            out[i * 2 + 1] = DIGITS[v and 0x0f]
        }
        return String(out)
    }

    /** Returns null when [hex] is not valid hexadecimal (an optional 0x prefix is allowed). */
    fun decodeOrNull(hex: String): ByteArray? {
        val s = hex.trim().removePrefix("0x").removePrefix("0X")
        if (s.length % 2 != 0) return null
        val out = ByteArray(s.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(s[i * 2], 16)
            val lo = Character.digit(s[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun decode(hex: String): ByteArray =
        requireNotNull(decodeOrNull(hex)) { "Invalid hex string" }
}

/** Unsigned big-endian, left-padded to exactly 32 bytes. */
fun BigInteger.toBytes32(): ByteArray {
    val raw = toByteArray()
    return when {
        raw.size == 32 -> raw
        raw.size == 33 && raw[0] == 0.toByte() -> raw.copyOfRange(1, 33)
        raw.size < 32 -> ByteArray(32 - raw.size) + raw
        else -> throw IllegalArgumentException("Value does not fit in 32 bytes")
    }
}

fun sha256(input: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(input)

fun keccak256(input: ByteArray): ByteArray {
    val digest = KeccakDigest(256)
    digest.update(input, 0, input.size)
    val out = ByteArray(32)
    digest.doFinal(out, 0)
    return out
}

fun hmacSha512(key: ByteArray, data: ByteArray): ByteArray {
    val mac = HMac(SHA512Digest())
    mac.init(KeyParameter(key))
    mac.update(data, 0, data.size)
    val out = ByteArray(64)
    mac.doFinal(out, 0)
    return out
}

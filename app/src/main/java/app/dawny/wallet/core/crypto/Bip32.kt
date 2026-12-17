package app.dawny.wallet.core.crypto

import java.math.BigInteger
import org.bouncycastle.asn1.x9.X9ECParameters
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.math.ec.FixedPointCombMultiplier

object Secp256k1 {
    val params: X9ECParameters = CustomNamedCurves.getByName("secp256k1")
    val n: BigInteger = params.n

    fun isValidPrivateKey(key: ByteArray): Boolean {
        if (key.size != 32) return false
        val k = BigInteger(1, key)
        return k.signum() > 0 && k < n
    }

    fun publicKey(privateKey: ByteArray, compressed: Boolean): ByteArray =
        FixedPointCombMultiplier()
            .multiply(params.g, BigInteger(1, privateKey))
            .normalize()
            .getEncoded(compressed)
}

class ExtendedPrivateKey(val key: ByteArray, val chainCode: ByteArray) {
    fun wipe() {
        key.fill(0)
        chainCode.fill(0)
    }
}

/** BIP-32 private derivation on secp256k1. */
object Bip32 {
    const val HARDENED = 0x80000000L

    fun ethereumPath(index: Int): String = "m/44'/60'/0'/0/$index"

    fun master(seed: ByteArray): ExtendedPrivateKey {
        val i = hmacSha512("Bitcoin seed".toByteArray(Charsets.US_ASCII), seed)
        val key = i.copyOfRange(0, 32)
        require(Secp256k1.isValidPrivateKey(key)) { "Seed produced an invalid master key" }
        return ExtendedPrivateKey(key, i.copyOfRange(32, 64))
    }

    fun child(parent: ExtendedPrivateKey, index: Long): ExtendedPrivateKey {
        val data = if (index >= HARDENED) {
            byteArrayOf(0) + parent.key + ser32(index)
        } else {
            Secp256k1.publicKey(parent.key, compressed = true) + ser32(index)
        }
        val i = hmacSha512(parent.chainCode, data)
        val il = BigInteger(1, i.copyOfRange(0, 32))
        require(il < Secp256k1.n) { "Derived key out of range, use the next index" }
        val ki = il.add(BigInteger(1, parent.key)).mod(Secp256k1.n)
        require(ki.signum() != 0) { "Derived key is zero, use the next index" }
        return ExtendedPrivateKey(ki.toBytes32(), i.copyOfRange(32, 64))
    }

    fun parsePath(path: String): List<Long> {
        val parts = path.trim().split("/")
        require(parts.firstOrNull() == "m") { "Path must start with m" }
        return parts.drop(1).map { part ->
            val hardened = part.endsWith("'") || part.endsWith("h")
            val number = part.trimEnd('\'', 'h').toLong()
            require(number in 0 until HARDENED) { "Index out of range: $part" }
            if (hardened) number + HARDENED else number
        }
    }

    fun derive(seed: ByteArray, path: String): ExtendedPrivateKey {
        var key = master(seed)
        for (index in parsePath(path)) {
            val next = child(key, index)
            key.wipe()
            key = next
        }
        return key
    }

    private fun ser32(index: Long): ByteArray = byteArrayOf(
        (index shr 24).toByte(),
        (index shr 16).toByte(),
        (index shr 8).toByte(),
        index.toByte(),
    )
}

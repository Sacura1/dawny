package app.dawny.wallet.core.chain

import app.dawny.wallet.core.crypto.Hex
import app.dawny.wallet.core.crypto.Secp256k1
import app.dawny.wallet.core.crypto.keccak256
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import org.bouncycastle.asn1.x9.X9IntegerConverter
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.crypto.signers.HMacDSAKCalculator
import org.bouncycastle.math.ec.ECAlgorithms
import org.bouncycastle.math.ec.ECPoint

/** Recursive Length Prefix encoding, as used for Ethereum transactions. */
object Rlp {
    fun bytes(value: ByteArray): ByteArray = when {
        value.size == 1 && (value[0].toInt() and 0xFF) < 0x80 -> value
        else -> header(value.size, 0x80) + value
    }

    fun int(value: BigInteger): ByteArray {
        require(value.signum() >= 0) { "RLP integers must be non-negative" }
        if (value.signum() == 0) return bytes(ByteArray(0))
        var raw = value.toByteArray()
        if (raw[0].toInt() == 0) raw = raw.copyOfRange(1, raw.size)
        return bytes(raw)
    }

    fun int(value: Long) = int(BigInteger.valueOf(value))

    fun list(items: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        items.forEach { out.write(it) }
        val payload = out.toByteArray()
        return header(payload.size, 0xC0) + payload
    }

    private fun header(length: Int, offset: Int): ByteArray {
        if (length < 56) return byteArrayOf((offset + length).toByte())
        val lenBytes = BigInteger.valueOf(length.toLong()).toByteArray().dropWhile { it.toInt() == 0 }.toByteArray()
        return byteArrayOf((offset + 55 + lenBytes.size).toByte()) + lenBytes
    }
}

/** A legacy (type 0) transaction, replay-protected with EIP-155. Accepted by every BNB Chain network. */
data class LegacyTransaction(
    val nonce: BigInteger,
    val gasPrice: BigInteger,
    val gasLimit: BigInteger,
    val to: String,
    val value: BigInteger,
    val data: ByteArray,
    val chainId: Long,
)

class SignedTransaction(val raw: ByteArray) {
    val rawHex: String get() = "0x" + Hex.encode(raw)
    val hash: String get() = "0x" + Hex.encode(keccak256(raw))
}

object TransactionSigner {
    private val domain = ECDomainParameters(
        Secp256k1.params.curve, Secp256k1.params.g, Secp256k1.params.n, Secp256k1.params.h,
    )
    private val halfN: BigInteger = Secp256k1.n.shiftRight(1)

    fun sign(tx: LegacyTransaction, privateKey: ByteArray): SignedTransaction {
        val to = Hex.decode(tx.to.removePrefix("0x"))
        val unsigned = Rlp.list(
            listOf(
                Rlp.int(tx.nonce), Rlp.int(tx.gasPrice), Rlp.int(tx.gasLimit), Rlp.bytes(to),
                Rlp.int(tx.value), Rlp.bytes(tx.data), Rlp.int(tx.chainId), Rlp.int(0), Rlp.int(0),
            ),
        )
        val hash = keccak256(unsigned)
        val (r, s, recId) = signHash(hash, privateKey)
        val v = BigInteger.valueOf(recId + tx.chainId * 2 + 35)

        val raw = Rlp.list(
            listOf(
                Rlp.int(tx.nonce), Rlp.int(tx.gasPrice), Rlp.int(tx.gasLimit), Rlp.bytes(to),
                Rlp.int(tx.value), Rlp.bytes(tx.data), Rlp.int(v), Rlp.int(r), Rlp.int(s),
            ),
        )
        return SignedTransaction(raw)
    }

    /** Deterministic (RFC 6979), low-s ECDSA over a 32-byte hash, with the recovery id. */
    fun signHash(hash: ByteArray, privateKey: ByteArray): Triple<BigInteger, BigInteger, Int> {
        val signer = ECDSASigner(HMacDSAKCalculator(SHA256Digest()))
        signer.init(true, ECPrivateKeyParameters(BigInteger(1, privateKey), domain))
        val (r, sRaw) = signer.generateSignature(hash).let { it[0] to it[1] }
        val s = if (sRaw > halfN) Secp256k1.n.subtract(sRaw) else sRaw
        val publicKey = Secp256k1.publicKey(privateKey, compressed = false)
        val recId = (0..1).firstOrNull { id -> recoverPublicKey(id, r, s, hash)?.contentEquals(publicKey) == true }
            ?: error("Could not compute signature recovery id")
        return Triple(r, s, recId)
    }

    /** 65-byte r ‖ s ‖ v signature (v = 27 or 28), the format dApps expect from personal_sign. */
    fun signMessageHash(hash: ByteArray, privateKey: ByteArray): String {
        val (r, s, recId) = signHash(hash, privateKey)
        return "0x" + Hex.encode(pad32(r) + pad32(s) + byteArrayOf((27 + recId).toByte()))
    }

    /** EIP-191 hash for personal_sign. */
    fun personalMessageHash(message: ByteArray): ByteArray =
        keccak256("\u0019Ethereum Signed Message:\n${message.size}".toByteArray(Charsets.UTF_8) + message)

    private fun pad32(value: BigInteger): ByteArray {
        val raw = value.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        return ByteArray(32 - raw.size) + raw
    }

    private fun recoverPublicKey(recId: Int, r: BigInteger, s: BigInteger, hash: ByteArray): ByteArray? {
        val n = Secp256k1.n
        val x = r.add(BigInteger.valueOf((recId / 2).toLong()).multiply(n))
        val prime = Secp256k1.params.curve.field.characteristic
        if (x >= prime) return null
        val rPoint = decompress(x, (recId and 1) == 1)
        if (!rPoint.multiply(n).isInfinity) return null
        val e = BigInteger(1, hash)
        val eInv = BigInteger.ZERO.subtract(e).mod(n)
        val rInv = r.modInverse(n)
        val q = ECAlgorithms.sumOfTwoMultiplies(
            Secp256k1.params.g, rInv.multiply(eInv).mod(n),
            rPoint, rInv.multiply(s).mod(n),
        )
        return q.normalize().getEncoded(false)
    }

    private fun decompress(x: BigInteger, yOdd: Boolean): ECPoint {
        val converter = X9IntegerConverter()
        val encoded = converter.integerToBytes(x, 1 + converter.getByteLength(Secp256k1.params.curve))
        encoded[0] = if (yOdd) 0x03 else 0x02
        return Secp256k1.params.curve.decodePoint(encoded)
    }
}

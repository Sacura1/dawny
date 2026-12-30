package app.dawny.wallet.core.chain

import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.core.crypto.Hex
import java.math.BigInteger

/** Just enough Solidity ABI encoding for BEP-20 tokens. */
object Abi {
    const val BALANCE_OF = "70a08231"
    const val TRANSFER = "a9059cbb"
    const val ALLOWANCE = "dd62ed3e"
    const val APPROVE = "095ea7b3"
    const val INCREASE_ALLOWANCE = "39509351"
    const val DECIMALS = "313ce567"
    const val SYMBOL = "95d89b41"
    const val NAME = "06fdde03"

    fun word(value: BigInteger): String = value.toString(16).padStart(64, '0')

    fun address(address: String): String = address.removePrefix("0x").lowercase().padStart(64, '0')

    fun balanceOf(owner: String) = "0x$BALANCE_OF${address(owner)}"

    fun transfer(to: String, amount: BigInteger) = "0x$TRANSFER${address(to)}${word(amount)}"

    fun allowance(owner: String, spender: String) = "0x$ALLOWANCE${address(owner)}${address(spender)}"

    fun approve(spender: String, amount: BigInteger) = "0x$APPROVE${address(spender)}${word(amount)}"

    /** The spender in a call that lets a contract spend tokens; null for any other call, or an amount of zero. */
    fun approvedSpender(data: ByteArray): String? {
        if (data.size < 68) return null
        val hex = Hex.encode(data)
        if (hex.take(8) != APPROVE && hex.take(8) != INCREASE_ALLOWANCE) return null
        if (BigInteger(hex.substring(72, 136), 16).signum() == 0) return null
        return EthAddress.toChecksum("0x" + hex.substring(32, 72))
    }

    /** More than any token's supply. Sites don't all use the same huge number for "no limit". */
    fun isUnlimited(amount: BigInteger): Boolean = amount.bitLength() >= 160

    /** A number a contract returned, or null if it didn't return one. */
    fun decodeWord(hex: String): BigInteger? =
        hex.removePrefix("0x").takeIf { it.length >= 64 }?.let { runCatching { BigInteger(it.take(64), 16) }.getOrNull() }

    fun decodeUint(hex: String): BigInteger {
        val body = hex.removePrefix("0x")
        if (body.isEmpty()) return BigInteger.ZERO
        return BigInteger(body.take(64), 16)
    }

    /** A `string` return value of any length up to [maxBytes], or null if it isn't one. */
    fun decodeText(hex: String, maxBytes: Int = 16_384): String? = runCatching {
        val body = hex.removePrefix("0x")
        val offset = size(body.substring(0, 64)) * 2
        val length = size(body.substring(offset, offset + 64))
        require(length in 1..maxBytes)
        Hex.decode(body.substring(offset + 64, offset + 64 + length * 2)).decodeToString()
    }.getOrNull()

    /** A length or position. BigInteger.intValueExact would do, but needs Android 12. */
    private fun size(word: String): Int = BigInteger(word, 16).also { require(it.bitLength() < 24) }.toInt()

    /** Decodes a `string` return value, falling back to `bytes32` for older tokens. */
    fun decodeString(hex: String): String? {
        val body = hex.removePrefix("0x")
        if (body.isEmpty()) return null
        return runCatching {
            if (body.length >= 128) {
                val offset = BigInteger(body.substring(0, 64), 16).toInt() * 2
                val length = BigInteger(body.substring(offset, offset + 64), 16).toInt()
                val data = body.substring(offset + 64, offset + 64 + length * 2)
                Hex.decode(data).decodeToString()
            } else {
                Hex.decode(body.take(64)).decodeToString().trimEnd('\u0000')
            }
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 64 }
    }
}

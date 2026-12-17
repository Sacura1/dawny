package app.dawny.wallet.core.chain

import app.dawny.wallet.core.crypto.Hex
import java.math.BigInteger

/** Just enough Solidity ABI encoding for BEP-20 tokens. */
object Abi {
    const val BALANCE_OF = "70a08231"
    const val TRANSFER = "a9059cbb"
    const val DECIMALS = "313ce567"
    const val SYMBOL = "95d89b41"
    const val NAME = "06fdde03"

    fun word(value: BigInteger): String = value.toString(16).padStart(64, '0')

    fun address(address: String): String = address.removePrefix("0x").lowercase().padStart(64, '0')

    fun balanceOf(owner: String) = "0x$BALANCE_OF${address(owner)}"

    fun transfer(to: String, amount: BigInteger) = "0x$TRANSFER${address(to)}${word(amount)}"

    fun decodeUint(hex: String): BigInteger {
        val body = hex.removePrefix("0x")
        if (body.isEmpty()) return BigInteger.ZERO
        return BigInteger(body.take(64), 16)
    }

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

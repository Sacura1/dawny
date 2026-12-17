package app.dawny.wallet.core.chain

import app.dawny.wallet.core.crypto.EthAddress
import java.math.BigDecimal
import java.math.BigInteger

/** What a scanned QR code asks for: at least a recipient, maybe a chain, token and amount. */
data class PaymentRequest(
    val recipient: String,
    val chainId: Long? = null,
    /** BEP-20 contract for a token transfer; null means the native coin. */
    val tokenContract: String? = null,
    /** Amount in the asset's smallest unit, when the code carries one. */
    val amountRaw: BigInteger? = null,
)

/**
 * Reads plain addresses and EIP-681 payment links, the formats wallets put in QR codes:
 *  - `0xabc…`
 *  - `ethereum:0xabc…@56?value=1.5e18`
 *  - `ethereum:0xToken@56/transfer?address=0xabc…&uint256=1e6`
 */
object PaymentUri {
    private val hexAddress = Regex("^0x[0-9a-fA-F]{40}$")

    fun parse(text: String): PaymentRequest? {
        val trimmed = text.trim()
        address(trimmed)?.let { return PaymentRequest(it) }

        val scheme = trimmed.substringBefore(':', "").lowercase()
        if (scheme != "ethereum" && scheme != "bnb" && scheme != "binance") return null
        val rest = trimmed.substringAfter(':').removePrefix("//").removePrefix("pay-")
        val path = rest.substringBefore('?')
        val query = rest.substringAfter('?', "")
            .split('&')
            .mapNotNull { pair -> pair.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to java.net.URLDecoder.decode(it[1], "UTF-8") } }
            .toMap()
        val target = address(path.substringBefore('@').substringBefore('/')) ?: return null
        val chainId = path.substringAfter('@', "").substringBefore('/').toLongOrNull()
        val function = path.substringAfter('/', "")

        return if (function.equals("transfer", ignoreCase = true)) {
            val recipient = address(query["address"].orEmpty()) ?: return null
            PaymentRequest(recipient, chainId, target, query["uint256"]?.let(::number))
        } else {
            PaymentRequest(target, chainId, null, query["value"]?.let(::number))
        }
    }

    private fun address(text: String): String? =
        text.takeIf { hexAddress.matches(it) }?.let { if (EthAddress.isValid(it)) EthAddress.toChecksum(it) else null }

    /** EIP-681 numbers may use scientific notation: `2.014e18`. */
    private fun number(text: String): BigInteger? = runCatching {
        BigDecimal(text.trim()).takeIf { it.signum() >= 0 }?.toBigIntegerExact()
    }.getOrNull()
}

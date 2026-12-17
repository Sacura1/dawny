package app.dawny.wallet

import app.dawny.wallet.core.chain.PaymentUri
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaymentUriTest {
    private val addr = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"

    @Test
    fun plainAddress() {
        assertEquals(addr, PaymentUri.parse(addr)?.recipient)
        assertEquals(addr, PaymentUri.parse(addr.lowercase())?.recipient)
        assertNull(PaymentUri.parse("0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAeD"))
        assertNull(PaymentUri.parse("hello"))
    }

    @Test
    fun nativePaymentLink() {
        val request = PaymentUri.parse("ethereum:$addr@56?value=1.5e18")!!
        assertEquals(addr, request.recipient)
        assertEquals(56L, request.chainId)
        assertNull(request.tokenContract)
        assertEquals(BigInteger("1500000000000000000"), request.amountRaw)
        assertEquals(addr, PaymentUri.parse("ethereum:pay-$addr")?.recipient)
    }

    @Test
    fun tokenTransferLink() {
        val usdt = "0x55d398326f99059fF775485246999027B3197955"
        val request = PaymentUri.parse("ethereum:$usdt@56/transfer?address=$addr&uint256=2.5e18")!!
        assertEquals(addr, request.recipient)
        assertEquals(usdt.lowercase(), request.tokenContract!!.lowercase())
        assertEquals(BigInteger("2500000000000000000"), request.amountRaw)
    }
}

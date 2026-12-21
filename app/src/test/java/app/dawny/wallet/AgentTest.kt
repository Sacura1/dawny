package app.dawny.wallet

import app.dawny.wallet.core.agent.AddressRedactor
import app.dawny.wallet.core.agent.ProofOfWork
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentTest {
    @Test
    fun proofOfWorkMatchesTheService() = runBlocking {
        // Same first answer the service's Node check finds for this challenge at 12 bits.
        assertEquals("zu", ProofOfWork.solve("1797604113013.abc.sig", 12))
    }

    @Test
    fun leadingZeroBits() {
        assertEquals(0, ProofOfWork.leadingZeroBits(byteArrayOf(0x80.toByte())))
        assertEquals(8 + 3, ProofOfWork.leadingZeroBits(byteArrayOf(0, 0x10, 0)))
        assertEquals(16, ProofOfWork.leadingZeroBits(byteArrayOf(0, 0)))
    }

    @Test
    fun savedChatKeepsItsPlaceholders() {
        val a = "0x1111111111111111111111111111111111111111"
        val b = "0xAbCdEf0000000000000000000000000000000002"
        val first = AddressRedactor()
        assertEquals("send to ADDRESS_1 and ADDRESS_2", first.redact("send to $a and $b"))
        val reopened = AddressRedactor(first.addresses())
        assertEquals(b, reopened.address("ADDRESS_2"))
        assertEquals("again ADDRESS_1", reopened.redact("again $a"))
        assertEquals("ADDRESS_3", reopened.redact("0x3333333333333333333333333333333333333333"))
    }
}

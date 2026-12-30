package app.dawny.wallet

import app.dawny.wallet.core.agent.AgentIdentity
import app.dawny.wallet.core.agent.IdentityState
import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.crypto.Hex
import java.io.IOException
import java.math.BigInteger
import java.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentIdentityTest {
    private val service = "https://agent.example.com"
    private var calls = 0
    private var clock = 0L

    private fun identity(id: Long? = 42, answer: () -> String) =
        AgentIdentity(id, service, { clock }) { contract, data ->
            assertEquals(AgentIdentity.REGISTRY, contract)
            assertEquals("0xc87b56dd" + Abi.word(BigInteger.valueOf(42)), data)
            calls++
            answer()
        }

    /** What the registry returns: an ABI string. */
    private fun text(value: String): String {
        val hex = Hex.encode(value.toByteArray()).removePrefix("0x")
        val padded = hex.padEnd((hex.length + 63) / 64 * 64, '0')
        return "0x" + Abi.word(BigInteger.valueOf(32)) + Abi.word(BigInteger.valueOf(hex.length / 2L)) + padded
    }

    private fun record(endpoint: String, active: Boolean = true): String {
        val json = """{"name":"Dawny","services":[{"name":"web","endpoint":"https://example.com"},""" +
            """{"name":"dawny","endpoint":"$endpoint"}],"active":$active}"""
        return text("data:application/json;base64," + Base64.getEncoder().encodeToString(json.toByteArray()))
    }

    @Test
    fun aRecordNamingThisServiceVerifies() = runBlocking {
        assertEquals(IdentityState.VERIFIED, identity { record("$service/") }.check())
    }

    @Test
    fun aRecordNamingAnotherServiceDoesNot() = runBlocking {
        assertEquals(IdentityState.MISMATCH, identity { record("https://agent.example.com.evil.test") }.check())
    }

    @Test
    fun aSwitchedOffAgentDoesNotVerify() = runBlocking {
        assertEquals(IdentityState.MISMATCH, identity { record(service, active = false) }.check())
    }

    @Test
    fun anUnreadableRecordIsNeitherVerifiedNorRefused() = runBlocking {
        val answers = listOf<() -> String>(
            { throw IOException("no answer") }, { "0x" }, { text("https://example.com/agent.json") },
            { text("data:application/json;base64,@@@") }, { "0x" + "f".repeat(128) },
        )
        answers.forEach { assertEquals(IdentityState.UNKNOWN, identity(answer = it).check()) }
    }

    @Test
    fun aVerifiedRecordIsReusedForAnHour() = runBlocking {
        val identity = identity { record(service) }
        List(4) { async { identity.check() } }.awaitAll()
        assertEquals(1, calls)
        clock += 61 * 60_000
        identity.check()
        assertEquals(2, calls)
    }

    @Test
    fun aRefusalStaysUntilTheRecordSaysOtherwise() = runBlocking {
        var answer: () -> String = { record("https://other.example") }
        val identity = identity { answer() }
        assertEquals(IdentityState.MISMATCH, identity.check())
        answer = { throw IOException("no answer") }
        assertEquals(IdentityState.MISMATCH, identity.check())
        answer = { record(service) }
        assertEquals(IdentityState.VERIFIED, identity.check())
    }

    @Test
    fun buildsWithoutAnIdSkipTheLookup() = runBlocking {
        val identity = identity(id = null) { record(service) }
        assertEquals(IdentityState.UNKNOWN, identity.check())
        assertNull(identity.pageUrl)
        assertEquals(0, calls)
    }
}

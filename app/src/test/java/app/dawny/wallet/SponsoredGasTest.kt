package app.dawny.wallet

import app.dawny.wallet.core.SponsorRefusedException
import app.dawny.wallet.core.SponsoredGas
import app.dawny.wallet.core.TokenStore
import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.chain.Broadcast
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.LegacyTransaction
import app.dawny.wallet.core.chain.SignedTransaction
import app.dawny.wallet.core.chain.TransactionSigner
import app.dawny.wallet.core.crypto.Hex
import app.dawny.wallet.core.net.BlockedByPrivacyModeException
import app.dawny.wallet.core.net.HttpRequest
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.core.net.Transport
import app.dawny.wallet.data.Token
import java.io.IOException
import java.math.BigInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SponsoredGasTest {
    private val bsc = ChainNetwork.BSC
    private val walletA = "0xAAAA000000000000000000000000000000000001"
    private val walletB = "0xBBBB000000000000000000000000000000000002"
    private val usdt = Token(56, "0x55d398326f99059fF775485246999027B3197955", "USDT", "Tether USD", 18)
    private val data = Abi.transfer(walletB, BigInteger.TEN)
    private val gasLimit = BigInteger.valueOf(60_000)
    private val signed = SignedTransaction(byteArrayOf(1, 2, 3))

    private val requests = java.util.concurrent.CopyOnWriteArrayList<HttpRequest>()
    private val vault = mutableMapOf<String, String>()
    private var issued = 0
    private lateinit var net: NetworkClient

    /** The service; [answer] handles the gas requests and null loses the answer. */
    private fun gas(connected: Boolean = true, answer: (HttpRequest) -> Pair<Int, String>?): SponsoredGas {
        val tunnel = object : Transport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                requests += request
                val (code, body) = when {
                    request.url.endsWith("/v1/challenge") -> 200 to """{"challenge":"1.a.s","bits":4}"""
                    request.url.endsWith("/v1/token") -> 200 to """{"token":"token${++issued}.sig"}"""
                    else -> answer(request) ?: throw IOException("timed out")
                }
                return HttpResponse(code, body.toByteArray())
            }
        }
        net = NetworkClient(
            TrafficLedger(),
            direct = object : Transport {
                override suspend fun execute(request: HttpRequest): HttpResponse = throw AssertionError("went direct")
            },
            connectWaitMs = 20,
        )
        if (connected) net.attachMixnet(tunnel, MixnetState.CONNECTED, "") else net.attachMixnet(null, MixnetState.CONNECTING, "")
        val store = object : TokenStore {
            override suspend fun read(name: String) = vault[name]
            override suspend fun write(name: String, value: String?) {
                if (value == null) vault -= name else vault[name] = value
            }
        }
        return SponsoredGas(net, store, CoroutineScope(SupervisorJob() + Dispatchers.Default), "https://service.example")
    }

    private suspend fun SponsoredGas.offer(from: String = walletA, token: Token = usdt, network: ChainNetwork = bsc) =
        offer(network, from, token, data, gasLimit)

    private fun gasRequests() = requests.filter { "/v1/gas/" in it.url }
    private fun error(code: String, message: String = "") = """{"error":{"code":"$code","message":"$message"}}"""

    @Test
    fun aCoveredTransferUsesTheSponsorsNonce() = runBlocking {
        assertEquals(BigInteger.valueOf(18), gas { 200 to """{"sponsored":true,"nonce":"0x12"}""" }.offer())
        val body = gasRequests().single().body!!.decodeToString()
        assertTrue(""""chainId":56""" in body && """"gas":"0xea60"""" in body && data in body)
    }

    @Test
    fun anythingButAClearYesMeansTheNormalFee() = runBlocking {
        assertNull(gas { 200 to """{"sponsored":false}""" }.offer())
        assertNull(gas { 200 to """{"sponsored":true}""" }.offer())
        assertNull(gas { 200 to """{"sponsored":true,"nonce":"oops"}""" }.offer())
        assertNull(gas { 200 to "<html>" }.offer())
        assertNull(gas { 503 to error("not_configured") }.offer())
        assertNull(gas { null }.offer())
    }

    @Test
    fun nothingIsAskedForTransfersThatArentCovered() = runBlocking {
        val gas = gas { throw AssertionError("asked") }
        assertNull(gas.offer(token = Token.native(bsc)))
        assertNull(gas.offer(token = usdt.copy(address = walletB)))
        assertNull(gas.offer(network = ChainNetwork.OPBNB))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun eachWalletHasItsOwnToken() = runBlocking {
        val gas = gas { 200 to """{"sponsored":true,"nonce":"0x1"}""" }
        gas.offer(walletA)
        gas.offer(walletB)
        gas.offer(walletA.lowercase())
        val used = gasRequests().map { it.headers["Authorization"] }
        assertNotEquals("Two wallets must never share a token", used[0], used[1])
        assertEquals(used[0], used[2])
        assertFalse("The agent's token must not be touched", "agent_token" in vault)
        // The service is never told whose token it is handing out.
        val setup = requests - gasRequests().toSet()
        assertTrue(setup.none { walletA.lowercase() in (it.url + it.body?.decodeToString()).lowercase() })
    }

    @Test
    fun offersMadeTogetherSetUpOneToken() = runBlocking {
        val gas = gas { 200 to """{"sponsored":true,"nonce":"0x1"}""" }
        gas.prepare(walletA)
        val offers = List(4) { async { gas.offer(walletA) } }.awaitAll()
        assertTrue(offers.all { it == BigInteger.ONE })
        assertEquals(1, gasRequests().map { it.headers["Authorization"] }.toSet().size)
    }

    @Test
    fun aRejectedTokenIsReplacedOnce() = runBlocking {
        var first = true
        val gas = gas { if (first) (401 to error("bad_token")).also { first = false } else 200 to """{"sponsored":true,"nonce":"0x1"}""" }
        assertEquals(BigInteger.ONE, gas.offer())
        assertEquals(2, issued)
    }

    @Test
    fun withoutTheMixnetNothingIsSent() = runBlocking {
        val gas = gas(connected = false) { throw AssertionError("asked") }
        assertNull(gas.offer())
        vault[SponsoredGas.tokenName(walletA)] = "t.s"
        try {
            gas.send(walletA, signed)
            fail("Reported as sent")
        } catch (_: BlockedByPrivacyModeException) {
        }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun anAcceptedTransferIsSent() = runBlocking {
        assertEquals(Broadcast(signed.hash, confirmed = true), gas { 200 to """{"sent":true}""" }.send(walletA, signed))
        assertTrue(signed.rawHex in gasRequests().single().body!!.decodeToString())
    }

    @Test
    fun aRefusedTransferWasNotSent() = runBlocking {
        try {
            gas { 422 to error("refused", "nonce too low") }.send(walletA, signed)
            fail("Reported as sent")
        } catch (_: SponsorRefusedException) {
        }
        assertEquals(1, gasRequests().size)
    }

    @Test
    fun aLostAnswerIsTriedAgainWithTheSameTransaction() = runBlocking {
        var asked = 0
        val gas = gas { if (++asked == 1) null else 200 to """{"sent":true}""" }
        assertEquals(Broadcast(signed.hash, confirmed = true), gas.send(walletA, signed))
        assertEquals(1, gasRequests().map { it.body!!.decodeToString() }.toSet().size)
    }

    @Test
    fun aTransferThatMayHaveGoneOutIsNeverCalledFailed() = runBlocking {
        val unknown = Broadcast(signed.hash, confirmed = false)
        assertEquals(unknown, gas { null }.send(walletA, signed))
        assertEquals(unknown, gas { 504 to error("unknown") }.send(walletA, signed))
        // The sponsor may have taken the first one, even though it refuses the second.
        var asked = 0
        assertEquals(unknown, gas { if (++asked == 1) null else 422 to error("refused", "nonce too low") }.send(walletA, signed))
        asked = 0
        val known = gas { if (++asked == 1) null else 422 to error("refused", "already known") }.send(walletA, signed)
        assertEquals(Broadcast(signed.hash, confirmed = true), known)
    }

    @Test
    fun aZeroGasPriceIsEncodedAsEmpty() {
        val tx = LegacyTransaction(
            BigInteger.valueOf(7), BigInteger.ZERO, gasLimit, usdt.address!!, BigInteger.ZERO,
            Hex.decode(data.removePrefix("0x")), bsc.chainId,
        )
        val raw = Hex.encode(TransactionSigner.sign(tx, ByteArray(32) { 1 }).raw)
        // nonce 7, gas price empty, gas limit 0xea60, then the 20-byte contract.
        assertTrue(raw, "078082ea6094" + usdt.address!!.removePrefix("0x").lowercase() + "80b844a9059cbb" in raw)
    }
}

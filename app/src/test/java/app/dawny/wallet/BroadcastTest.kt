package app.dawny.wallet

import app.dawny.wallet.core.chain.Broadcast
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.JsonRpcClient
import app.dawny.wallet.core.chain.RpcException
import app.dawny.wallet.core.chain.SignedTransaction
import app.dawny.wallet.core.dapp.wantsOtherNodes
import app.dawny.wallet.core.net.BlockedByPrivacyModeException
import app.dawny.wallet.core.net.HttpRequest
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.core.net.Transport
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A transaction that was sent is never called failed, and one that wasn't is never called sent. */
class BroadcastTest {
    private val signed = SignedTransaction(byteArrayOf(1, 2, 3))
    private val sent = Broadcast(signed.hash, confirmed = true)
    private val broadcasts = mutableListOf<String>()
    private lateinit var net: NetworkClient

    /** Answers each request with the next of [answers]; null loses the answer. */
    private fun rpc(vararg answers: String?, onRequest: (Int) -> Unit = {}): JsonRpcClient {
        val left = ArrayDeque(answers.toList())
        var asked = 0
        val tunnel = object : Transport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                if (request.purpose == Purpose.BROADCAST) broadcasts += request.body!!.decodeToString()
                onRequest(++asked)
                val answer = left.removeFirst() ?: throw IOException("timed out")
                return HttpResponse(200, answer.toByteArray())
            }
        }
        net = NetworkClient(
            TrafficLedger(),
            direct = object : Transport {
                override suspend fun execute(request: HttpRequest): HttpResponse = throw AssertionError("went direct")
            },
            connectWaitMs = 20,
        )
        net.attachMixnet(tunnel, MixnetState.CONNECTED, "")
        return JsonRpcClient(net)
    }

    private fun error(message: String) = """{"error":{"code":-32000,"message":"$message"}}"""
    private val accepted = """{"result":"0x1"}"""
    private val notFound = """{"result":null}"""
    private val found = """{"result":{"hash":"0x1"}}"""
    private val lost = arrayOfNulls<String>(ChainNetwork.BSC.rpcUrls.size)

    @Test
    fun aDroppedRouteIsTriedAgainWithTheSameTransaction() = runBlocking {
        assertEquals(sent, rpc(*lost, null, accepted).sendTransaction(ChainNetwork.BSC, signed))
        assertEquals(lost.size + 2, broadcasts.size)
        assertEquals("Every try must carry the same transaction", 1, broadcasts.toSet().size)
        assertTrue(signed.rawHex in broadcasts.first())
    }

    @Test
    fun aRepeatAfterALostAnswerCountsAsSent() = runBlocking {
        assertEquals(sent, rpc(null, error("already known")).sendTransaction(ChainNetwork.BSC, signed))
    }

    @Test
    fun aTransactionAlreadyOnTheNetworkCountsAsSent() = runBlocking {
        assertEquals(sent, rpc(null, error("nonce too low"), found).sendTransaction(ChainNetwork.BSC, signed))
        assertEquals(sent, rpc(*lost, *lost, found).sendTransaction(ChainNetwork.BSC, signed))
    }

    @Test
    fun whenNobodyAnswersItIsNeitherSentNorFailed() = runBlocking {
        val unknown = Broadcast(signed.hash, confirmed = false)
        assertEquals(unknown, rpc(*lost, *lost, *lost).sendTransaction(ChainNetwork.BSC, signed))
        // The first node may have taken it, even though the second refuses it.
        assertEquals(unknown, rpc(null, error("nonce too low"), notFound, notFound).sendTransaction(ChainNetwork.BSC, signed))
    }

    @Test
    fun aRouteThatStaysDownAfterATryIsNotCalledFailed() = runBlocking {
        val rpc = rpc(null) { net.attachMixnet(null, MixnetState.CONNECTING, "") }
        assertEquals(Broadcast(signed.hash, confirmed = false), rpc.sendTransaction(ChainNetwork.BSC, signed))
    }

    @Test
    fun aTransactionThatNeverLeftIsFailed() = runBlocking {
        val rpc = rpc()
        net.attachMixnet(null, MixnetState.CONNECTING, "")
        try {
            rpc.sendTransaction(ChainNetwork.BSC, signed)
            fail("Reported as sent")
        } catch (_: BlockedByPrivacyModeException) {
        }
        assertTrue(broadcasts.isEmpty())
    }

    @Test
    fun aRefusedTransactionStaysFailed() = runBlocking {
        try {
            rpc(error("insufficient funds"), notFound).sendTransaction(ChainNetwork.BSC, signed)
            fail("Reported as sent")
        } catch (e: RpcException) {
            assertEquals("insufficient funds", e.message)
        }
    }

    @Test
    fun aSiteCantSwapInItsOwnNodes() {
        fun wants(network: ChainNetwork, vararg urls: String) = wantsOtherNodes(
            network,
            Json.parseToJsonElement("""[{"chainId":"0x38","rpcUrls":[${urls.joinToString { "\"$it\"" }}]}]""").jsonArray,
        )
        assertTrue(wants(ChainNetwork.BSC, "https://bscrpc.pancakeswap.finance"))
        assertTrue(wants(ChainNetwork.BSC, "https://rpc.48.club"))
        assertTrue(wants(ChainNetwork.BSC, "https://bnbchain.org.example.com"))
        assertTrue(wants(ChainNetwork.BSC, "not a url"))
        // A site that only adds the plain network keeps working.
        assertFalse(wants(ChainNetwork.BSC, "https://bsc-dataseed.binance.org/"))
        assertFalse(wants(ChainNetwork.BSC, "https://bsc-dataseed1.defibit.io"))
        assertFalse(wants(ChainNetwork.OPBNB, "https://opbnb-mainnet-rpc.bnbchain.org"))
        assertFalse(wantsOtherNodes(ChainNetwork.BSC, Json.parseToJsonElement("""[{"chainId":"0x38"}]""").jsonArray))
    }
}

package app.dawny.wallet

import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.JsonRpcClient
import app.dawny.wallet.core.chain.RpcException
import app.dawny.wallet.core.chain.SignedTransaction
import app.dawny.wallet.core.net.HttpRequest
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.core.net.Transport
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** A transaction that was sent is never called failed, and one that wasn't is never called sent. */
class BroadcastTest {
    private val signed = SignedTransaction(byteArrayOf(1, 2, 3))

    /** Answers each request with the next of [answers]; null loses the answer. */
    private fun rpc(vararg answers: String?): JsonRpcClient {
        val left = ArrayDeque(answers.toList())
        val tunnel = object : Transport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                val answer = left.removeFirst() ?: throw IOException("timed out")
                return HttpResponse(200, answer.toByteArray())
            }
        }
        val net = NetworkClient(TrafficLedger(), direct = object : Transport {
            override suspend fun execute(request: HttpRequest): HttpResponse = throw AssertionError("went direct")
        })
        net.attachMixnet(tunnel, MixnetState.CONNECTED, "")
        return JsonRpcClient(net)
    }

    private fun error(message: String) = """{"error":{"code":-32000,"message":"$message"}}"""
    private val notFound = """{"result":null}"""
    private val found = """{"result":{"hash":"0x1"}}"""

    @Test
    fun aRepeatAfterALostAnswerCountsAsSent() = runBlocking {
        assertEquals(signed.hash, rpc(null, error("already known")).sendTransaction(ChainNetwork.BSC, signed))
    }

    @Test
    fun aTransactionAlreadyOnTheNetworkCountsAsSent() = runBlocking {
        assertEquals(signed.hash, rpc(null, error("nonce too low"), found).sendTransaction(ChainNetwork.BSC, signed))
        assertEquals(signed.hash, rpc(null, null, null, found).sendTransaction(ChainNetwork.BSC, signed))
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
}

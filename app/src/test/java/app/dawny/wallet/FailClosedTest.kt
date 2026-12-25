package app.dawny.wallet

import app.dawny.wallet.core.net.BlockedByPrivacyModeException
import app.dawny.wallet.core.net.HttpRequest
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.MixnetStatus
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.OtherWalletRouteException
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.core.net.refusesWithoutMixnet
import app.dawny.wallet.core.net.Transport
import app.dawny.wallet.core.net.forWallet
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Without a tunnel nothing leaves the phone, whatever moment the tunnel goes away. */
class FailClosedTest {
    private class CountingTransport : Transport {
        val sent = AtomicInteger()
        override suspend fun execute(request: HttpRequest): HttpResponse {
            sent.incrementAndGet()
            return HttpResponse(200, ByteArray(0))
        }
    }

    private val direct = CountingTransport()
    private val tunnel = CountingTransport()
    private fun client(waitMs: Long = 20) = NetworkClient(TrafficLedger(100_000), direct = direct, connectWaitMs = waitMs)
    private fun request() = HttpRequest("https://rpc.example/", Purpose.RPC)

    private suspend fun assertBlocked(net: NetworkClient) {
        try {
            net.execute(request())
            fail("The request was sent without the mixnet")
        } catch (_: BlockedByPrivacyModeException) {
        }
        assertEquals(Route.BLOCKED, net.ledger.entries.value.first().route)
        assertEquals(0, direct.sent.get())
    }

    @Test
    fun nothingIsSentInAnyStateButConnected() = runBlocking {
        MixnetState.entries.filter { it != MixnetState.CONNECTED }.forEach { state ->
            val net = client()
            net.attachMixnet(null, state, "")
            assertBlocked(net)
            // Not even if a transport was left behind.
            net.attachMixnet(tunnel, state, "")
            assertBlocked(net)
        }
        assertEquals(0, tunnel.sent.get())
    }

    @Test
    fun connectedWithoutATransportIsBlockedToo() = runBlocking {
        val net = client()
        net.attachMixnet(null, MixnetState.CONNECTED, "")
        assertBlocked(net)
    }

    @Test
    fun nothingGoesDirectWhileTheTunnelComesAndGoes() = runBlocking(Dispatchers.Default) {
        val net = client(waitMs = 1)
        val done = AtomicBoolean()
        val flapping = launch {
            while (!done.get()) {
                net.attachMixnet(tunnel, MixnetState.CONNECTED, "a")
                net.attachMixnet(null, MixnetState.ERROR, "a")
            }
        }
        List(8) {
            launch {
                repeat(5_000) {
                    try {
                        net.execute(request())
                    } catch (_: IOException) {
                    }
                }
            }
        }.forEach { it.join() }
        done.set(true)
        flapping.join()

        val routes = net.ledger.entries.value.groupingBy { it.route }.eachCount()
        assertEquals(0, direct.sent.get())
        assertEquals(tunnel.sent.get(), routes[Route.MIXNET] ?: 0)
        // Both outcomes really happened, so the moments in between were exercised.
        assertTrue("$routes", (routes[Route.MIXNET] ?: 0) > 0 && (routes[Route.BLOCKED] ?: 0) > 0)
    }

    @Test
    fun aWalletNeverUsesAnotherWalletsTunnelWhileTheySwitch() = runBlocking(Dispatchers.Default) {
        val net = client(waitMs = 1)
        val tunnelB = CountingTransport()
        val done = AtomicBoolean()
        val switching = launch {
            while (!done.get()) {
                net.attachMixnet(tunnel, MixnetState.CONNECTED, "a")
                net.attachMixnet(tunnelB, MixnetState.CONNECTED, "b")
            }
        }
        List(8) {
            launch {
                repeat(5_000) {
                    try {
                        forWallet("a") { net.execute(request()) }
                    } catch (_: OtherWalletRouteException) {
                    }
                }
            }
        }.forEach { it.join() }
        done.set(true)
        switching.join()

        assertTrue(tunnel.sent.get() > 0)
        assertEquals(0, tunnelB.sent.get())
        assertEquals(0, direct.sent.get())
    }

    @Test
    fun theLeakTestSeesThatNothingFallsBack() = runBlocking {
        assertTrue(refusesWithoutMixnet())
    }

    @Test
    fun aFailedConnectionIsExplainedInPlainWords() {
        val raw = "Couldn't reach the Nym network: api directory error: failed to send request for https://validator.example/api"
        val status = MixnetStatus(MixnetState.ERROR, error = raw)
        assertEquals("Can't reach the Nym network. Check your internet connection.", status.problem)
        listOf("The mixnet exit didn't pass traffic", "Couldn't open the mixnet tunnel: os error 5", "os error 5", null).forEach {
            val problem = status.copy(error = it).problem
            assertTrue(problem, problem.endsWith(".") && "error" !in problem && "https" !in problem)
        }
    }
}

package app.dawny.wallet

import app.dawny.wallet.core.net.HttpRequest
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.OtherWalletRouteException
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.core.net.Transport
import app.dawny.wallet.core.net.forWallet
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WalletRouteTest {
    private class CountingTransport : Transport {
        val sent = AtomicInteger()
        override suspend fun execute(request: HttpRequest): HttpResponse {
            sent.incrementAndGet()
            return HttpResponse(200, ByteArray(0))
        }
    }

    private val walletA = "0xAAAA000000000000000000000000000000000001"
    private val walletB = "0xBBBB000000000000000000000000000000000002"
    private fun request() = HttpRequest("https://rpc.example/", Purpose.RPC)

    @Test
    fun anotherWalletsRequestIsNeverSent() = runBlocking {
        val tunnel = CountingTransport()
        val net = NetworkClient(TrafficLedger(), direct = CountingTransport())
        net.attachMixnet(tunnel, MixnetState.CONNECTED, walletA.lowercase())

        try {
            forWallet(walletB) { net.execute(request()) }
            fail("Wallet B's request used wallet A's route")
        } catch (_: OtherWalletRouteException) {
        }
        assertEquals(0, tunnel.sent.get())
        assertEquals(Route.BLOCKED, net.ledger.entries.value.first().route)

        // The owner, matched case-insensitively, and wallet-neutral requests go through.
        forWallet(walletA.uppercase().replace("0X", "0x")) { net.execute(request()) }
        net.execute(request())
        assertEquals(2, tunnel.sent.get())
    }

    @Test
    fun aWalletsRequestWaitsForItsOwnRoute() = runBlocking {
        val oldTunnel = CountingTransport()
        val newTunnel = CountingTransport()
        val net = NetworkClient(TrafficLedger(), direct = CountingTransport())
        net.attachMixnet(oldTunnel, MixnetState.CONNECTED, walletA.lowercase())

        // The user switches to wallet B: its route is being built.
        net.attachMixnet(null, MixnetState.CONNECTING, walletB.lowercase())
        val pending = async { forWallet(walletB) { net.execute(request()) } }
        delay(200)
        assertTrue(!pending.isCompleted)

        net.attachMixnet(newTunnel, MixnetState.CONNECTED, walletB.lowercase())
        pending.await()
        assertEquals(0, oldTunnel.sent.get())
        assertEquals(1, newTunnel.sent.get())
    }
}

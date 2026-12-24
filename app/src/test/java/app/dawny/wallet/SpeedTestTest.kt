package app.dawny.wallet

import app.dawny.wallet.core.net.HttpRequest
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.MixnetStatus
import app.dawny.wallet.core.net.NameLookups
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.core.net.SpeedTest
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.core.net.Transport
import app.dawny.wallet.ui.screens.privacy.routingReport
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SpeedTestTest {
    private class Recording(private val fail: (HttpRequest) -> Boolean = { false }) : Transport {
        val sent: MutableList<HttpRequest> = Collections.synchronizedList(mutableListOf())
        override suspend fun execute(request: HttpRequest): HttpResponse {
            sent += request
            if (fail(request)) throw IOException("down")
            return HttpResponse(200, ByteArray(0))
        }
    }

    @Test
    fun comparesTheSameRequestsBothWays() = runBlocking {
        val tunnel = Recording()
        val direct = Recording()
        val net = NetworkClient(TrafficLedger(), direct)
        net.attachMixnet(tunnel, MixnetState.CONNECTED, "")

        val report = SpeedTest(net).run()

        assertTrue(report.flows.count { it.compared } >= 3)
        assertEquals(tunnel.sent.map { it.url to it.body?.decodeToString() }, direct.sent.map { it.url to it.body?.decodeToString() })
        assertTrue(net.ledger.entries.value.all { it.purpose == Purpose.SPEED_TEST })
        // Direct requests show the phone's address, so none may carry a wallet's data.
        assertTrue(direct.sent.all { request -> request.body?.decodeToString()?.contains("\"params\":[]") ?: true })
    }

    @Test
    fun nothingGoesDirectInPlaceOfAFailedMixnetRequest() = runBlocking {
        val direct = Recording()
        val net = NetworkClient(TrafficLedger(), direct)
        net.attachMixnet(Recording { "coingecko" in it.url }, MixnetState.CONNECTED, "")

        val price = SpeedTest(net).run().flows.single { "coingecko" in it.host }

        assertEquals(null, price.mixnetMs)
        assertEquals(SpeedTest.ATTEMPTS, direct.sent.count { "coingecko" in it.url })
    }

    @Test
    fun onlyTestsMaySendDirectRequests() = runBlocking {
        val direct = Recording()
        val net = NetworkClient(TrafficLedger(), direct)
        try {
            net.probeDirect("https://rpc.example/", Purpose.RPC)
            fail("A wallet request went direct")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(0, direct.sent.size)
    }

    @Test
    fun lookupsAreOnlyAllowedWhileADirectRequestRuns() = runBlocking {
        var allowed = false
        var held = false
        fun record(value: Boolean) { allowed = value }
        val lookups = object : NameLookups {
            override fun set(allowed: Boolean) = record(allowed)
        }
        val duringRequest = mutableListOf<Pair<Boolean, Boolean>>()
        val direct = object : Transport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                duringRequest += allowed to held
                throw IOException("down")
            }
        }
        val net = NetworkClient(TrafficLedger(), direct, lookups)
        net.holdPages = { held = it }

        runCatching { net.probeDirect("https://rpc.example/") }

        assertEquals(listOf(true to true), duringRequest)
        assertEquals(false to false, allowed to held)

        net.setDirectUntil(System.currentTimeMillis() + 60_000)
        assertTrue(allowed)
        net.setDirectUntil(0)
        assertEquals(false, allowed)
    }

    @Test
    fun theReportExplainsDirectRequests() = runBlocking {
        val net = NetworkClient(TrafficLedger(), Recording())
        net.attachMixnet(Recording(), MixnetState.CONNECTED, "")
        val speed = SpeedTest(net).run()
        val entries = net.ledger.entries.value
        val direct = entries.count { it.route == Route.DIRECT }

        val text = routingReport(entries, MixnetStatus(MixnetState.CONNECTED), false, null, speed)

        assertTrue(text.contains("Tests the user started: $direct direct requests"))
        assertTrue(text.contains("allowed while the mixnet was down: 0"))
        speed.flows.forEach { assertTrue(text.contains(it.label)) }
    }
}

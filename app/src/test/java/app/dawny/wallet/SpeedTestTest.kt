package app.dawny.wallet

import app.dawny.wallet.core.net.CheckResult
import app.dawny.wallet.core.net.ExitNode
import app.dawny.wallet.core.net.HttpRequest
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.LeakCheck
import app.dawny.wallet.core.net.LeakReport
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.MixnetStatus
import app.dawny.wallet.core.net.NameLookups
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.core.net.SeenRoute
import app.dawny.wallet.core.net.SiteView
import app.dawny.wallet.core.net.SpeedMode
import app.dawny.wallet.core.net.SpeedTest
import app.dawny.wallet.core.net.Timing
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.core.net.Transport
import app.dawny.wallet.core.net.Vantage
import app.dawny.wallet.ui.screens.privacy.RoutingReport
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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
            return HttpResponse(200, """{"result":"0x1"}""".toByteArray())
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
        // Direct requests show the phone's address, so the only address in them is a public token contract's.
        val named = direct.sent.flatMap { Regex("0x[0-9a-fA-F]{40}").findAll(it.url + it.body?.decodeToString().orEmpty()).map { m -> m.value } }
        assertEquals(setOf(USDT, CAKE), named.toSet())
    }

    @Test
    fun nothingGoesDirectInPlaceOfAFailedMixnetRequest() = runBlocking {
        val direct = Recording()
        val net = NetworkClient(TrafficLedger(), direct)
        net.attachMixnet(Recording { "coingecko" in it.url }, MixnetState.CONNECTED, "")

        val price = SpeedTest(net).run().flows.single { "coingecko" in it.host }

        assertEquals(null, price.mixnet.medianMs)
        assertEquals(List(SpeedMode.QUICK.attempts) { "down" }, price.mixnet.failures)
        // Only the direct half's own requests, none standing in for a failed one.
        assertEquals(SpeedMode.QUICK.warmUps + SpeedMode.QUICK.attempts, direct.sent.count { "coingecko" in it.url })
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
    fun aFullRunCountsEveryAttemptBothWays() = runBlocking {
        val limited = object : Transport {
            var n = 0
            override suspend fun execute(request: HttpRequest) =
                if ("coingecko" in request.url && ++n > 12) HttpResponse(429, ByteArray(0))
                else HttpResponse(200, """{"result":"0x1"}""".toByteArray())
        }
        val net = NetworkClient(TrafficLedger(), limited)
        net.attachMixnet(Recording(), MixnetState.CONNECTED, "")

        val report = SpeedTest(net, pace = {}).run(SpeedMode.FULL)

        assertTrue(report.flows.size >= 4)
        report.flows.forEach {
            assertEquals(20, it.mixnet.attempts)
            assertEquals(20, it.direct.attempts)
        }
        // Being turned away is a result, not something to leave out: 2 warm-ups, 10 answers, 10 refusals.
        val price = report.flows.single { "coingecko" in it.host }.direct
        assertEquals(10, price.answered.size)
        assertEquals(List(10) { "HTTP 429" }, price.failures)
    }

    @Test
    fun anErrorInsideAnAnswerIsAFailure() = runBlocking {
        val broken = object : Transport {
            override suspend fun execute(request: HttpRequest) = HttpResponse(200, """{"error":{"code":-32000}}""".toByteArray())
        }
        val net = NetworkClient(TrafficLedger(), broken)
        net.attachMixnet(Recording(), MixnetState.CONNECTED, "")

        val fee = SpeedTest(net).run().flows.first()

        assertEquals(0, fee.direct.answered.size)
        assertEquals(SpeedMode.QUICK.attempts, fee.direct.failures.size)
    }

    @Test
    fun mediansAndPercentiles() {
        assertEquals(null, Timing().medianMs)
        assertEquals(null, Timing().p95Ms)
        assertEquals(20L, Timing(answered = listOf(30, 10, 20)).medianMs)
        assertEquals(25L, Timing(answered = listOf(40, 10, 30, 20)).medianMs)
        assertEquals(19L, Timing(answered = (1L..20L).toList()).p95Ms)
    }

    @Test
    fun readsAnExitFromTheDirectory() {
        val json = """{"gateway_identity_key":"abc","bonded":true,"description":{"moniker":"node one"},"self_described":{
            "auxiliary_details":{"location":"CH"},"declared_role":{"exit_ipr":true},"host_information":{"ip_address":["203.0.113.7"]}}}"""
        assertEquals(ExitNode("abc", "node one", "CH", listOf("203.0.113.7"), registered = true, isExit = true), ExitNode.parse("abc", json))
        // The operator chose the name, so nothing but plain characters is kept.
        assertEquals("Petroff Staking GB#10", ExitNode.parse("abc", json.replace("node one", "\uD83D\uDCA5Petroff Staking |GB#10\uD83D\uDCA5"))!!.name)
        assertEquals(null, ExitNode.parse("abc", json.replace("node one", "\uD83D\uDCA5"))!!.name)
        // Another node's entry, or anything unexpected, proves nothing.
        assertEquals(null, ExitNode.parse("other", json))
        assertEquals(null, ExitNode.parse("abc", "<html>"))
        assertEquals(false, ExitNode.parse("abc", """{"gateway_identity_key":"abc"}""")!!.registered)
    }

    @Test
    fun theReportExplainsDirectRequestsAndKeepsPrivateThingsOut() = runBlocking {
        val net = NetworkClient(TrafficLedger(), Recording())
        net.attachMixnet(Recording(), MixnetState.CONNECTED, "")
        val speed = SpeedTest(net).run()
        val entries = net.ledger.entries.value
        val direct = entries.count { it.route == Route.DIRECT }
        val leak = LeakReport(
            0,
            listOf(LeakCheck("A check", "Fine", CheckResult.PASS)),
            listOf(SiteView("Cloudflare", Vantage("198.51.100.23", "NG", 90), Vantage("203.0.113.7", "CH", 900))),
            ExitNode("abc", "node one", "CH", listOf("203.0.113.7"), registered = true, isExit = true),
        )
        val report = RoutingReport(
            entries, MixnetStatus(MixnetState.CONNECTED), false, leak, speed,
            listOf(SeenRoute("abc", "203.0.113.7", "CH", 0), SeenRoute("def", "203.0.113.9", "DE", 0)),
        )

        val text = report.text()
        assertTrue(text.contains("Tests the user started: $direct direct requests"))
        assertTrue(text.contains("allowed while the mixnet was down: 0"))
        assertTrue(text.contains("Wallet 2: exit def, sites saw 203.0.113.9 DE"))
        speed.flows.forEach { assertTrue(text.contains(it.label)) }

        val json = Json.parseToJsonElement(report.json()).jsonObject
        assertEquals(entries.size, json.getValue("requests").jsonArray.size)
        listOf(text, report.json()).forEach { assertTrue("198.51.100.23" !in it && "node one" in it) }
    }

    @Test
    fun aLeakTestWithUnansweredChecksIsNotCalledPassed() {
        fun report(vararg results: CheckResult) = LeakReport(0, results.map { LeakCheck("A check", "", it) }, emptyList())
        val clean = report(CheckResult.PASS, CheckResult.PASS)
        assertTrue(clean.passed)
        assertEquals("2 of 2 checks passed", clean.summary)
        val unanswered = report(CheckResult.PASS, CheckResult.WARN)
        assertTrue(!unanswered.passed)
        assertEquals("1 of 2 checks passed, 1 not verified", unanswered.summary)
        assertEquals("0 of 1 checks passed, 1 failed", report(CheckResult.FAIL).summary)
    }

    private companion object {
        const val USDT = "0x55d398326f99059fF775485246999027B3197955"
        const val CAKE = "0x0E09FaBB73Bd3Ade0a17ECC321fD13a19e81cE82"
    }
}

package app.dawny.wallet.core.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

enum class CheckResult { PASS, WARN, FAIL }

data class LeakCheck(val title: String, val detail: String, val result: CheckResult)

/** What one service saw of us. */
data class Vantage(val ip: String, val country: String?, val ms: Long)

/** The address one service saw each way. Null where it didn't answer. */
data class SiteView(val service: String, val direct: Vantage?, val mixnet: Vantage?)

/** The exit a wallet's route used, and the address sites saw on it. */
data class SeenRoute(val exit: String, val ip: String, val country: String?, val at: Long)

data class LeakReport(
    val ranAt: Long,
    val checks: List<LeakCheck>,
    /** The services asked, the main one first. */
    val seen: List<SiteView>,
    /** The exit's entry in Nym's public directory. */
    val exit: ExitNode? = null,
) {
    val direct: Vantage? get() = seen.firstOrNull()?.direct
    val mixnet: Vantage? get() = seen.firstOrNull()?.mixnet
    /** Every check gave a good answer; one that couldn't be verified doesn't count. */
    val passed: Boolean get() = checks.all { it.result == CheckResult.PASS }

    /** The result in words, e.g. "5 of 8 checks passed, 3 not verified". */
    val summary: String
        get() {
            fun count(result: CheckResult) = checks.count { it.result == result }
            return buildString {
                append("${count(CheckResult.PASS)} of ${checks.size} checks passed")
                if (count(CheckResult.WARN) > 0) append(", ${count(CheckResult.WARN)} not verified")
                if (count(CheckResult.FAIL) > 0) append(", ${count(CheckResult.FAIL)} failed")
            }
        }
}

/**
 * Proves the privacy claims on the device itself:
 * 1. the tunnel is up,
 * 2. sites see the exit's address, not the phone's,
 * 3. DNS for app traffic is resolved inside the tunnel,
 * 4. no app flow has gone direct since the tunnel came up,
 * 5. a request made while the tunnel is down is refused, not sent directly,
 * 6. web pages can't open connections that skip the mixnet,
 * 7. one wallet's requests can't travel another wallet's route,
 * 8. the exit is a node registered on the Nym network,
 * plus the latency cost of the mixnet.
 */
class LeakTest(
    private val net: NetworkClient,
    private val mixnet: MixnetController,
    private val ledger: TrafficLedger,
) {
    private val _last = MutableStateFlow<LeakReport?>(null)
    val last: StateFlow<LeakReport?> = _last.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /** What the running test is doing, when it's more than the usual few seconds. */
    private val _stage = MutableStateFlow<String?>(null)
    val stage: StateFlow<String?> = _stage.asStateFlow()

    private val _walletRoutes = MutableStateFlow<Map<String, SeenRoute>>(emptyMap())

    /** The route each wallet had when the test last ran on it this session, by wallet. */
    val walletRoutes: StateFlow<Map<String, SeenRoute>> = _walletRoutes.asStateFlow()

    suspend fun run(): LeakReport {
        _running.value = true
        try {
            var status = mixnet.status.value
            val connected = status.state == MixnetState.CONNECTED
            var (direct, viaMixnet) = coroutineScope {
                val d = async { runCatching { trace { net.probeDirect(TRACE_URL) } }.getOrNull() }
                val m = async { if (connected) runCatching { trace { net.probeMixnet(TRACE_URL) } } else null }
                d.await() to m.await()
            }
            // Mixnet exits are run by independent operators, and now and then one stops
            // answering. Don't report that as a problem: move to a new route, as the app
            // would anyway, and check again there.
            if (connected && viaMixnet?.isFailure == true && viaMixnet.exceptionOrNull() is MixnetException) {
                _stage.value = "The exit didn't answer. Building a new route…"
                val before = status.info?.connectedAt
                mixnet.reconnect()
                val fresh = withTimeoutOrNull(REROUTE_WAIT_MS) {
                    mixnet.status.first { it.state == MixnetState.CONNECTED && it.info?.connectedAt != before }
                }
                if (fresh != null) {
                    _stage.value = "Checking again on the new route…"
                    status = fresh
                    viaMixnet = runCatching { trace { net.probeMixnet(TRACE_URL) } }
                    if (direct == null) direct = runCatching { trace { net.probeDirect(TRACE_URL) } }.getOrNull()
                }
            }
            val mixnetVantage = viaMixnet?.getOrNull()
            // A second service, run by another company, so the answer doesn't rest on one.
            // And the exit is looked up in Nym's directory, only ever through the mixnet.
            val wallet = mixnet.currentWallet
            val exitId = status.info?.exitId.takeIf { mixnetVantage != null }
            val (second, exit) = coroutineScope {
                val d = async { runCatching { plainAddress { net.probeDirect(SECOND_URL) } }.getOrNull() }
                val m = async { if (mixnetVantage == null) null else runCatching { plainAddress { net.probeMixnet(SECOND_URL) } }.getOrNull() }
                val e = async { exitId?.let { lookUpExit(it) } }
                SiteView("Amazon", d.await(), m.await()) to e.await()
            }
            val seen = listOf(SiteView("Cloudflare", direct, mixnetVantage), second)
            // Any address the phone was seen with directly must never come back through the mixnet.
            val own = seen.mapNotNull { it.direct?.ip }.toSet()
            if (mixnetVantage != null && status.info != null && wallet.isNotEmpty() && mixnet.status.value.info?.connectedAt == status.info?.connectedAt) {
                val route = SeenRoute(status.info!!.exitId, mixnetVantage.ip, mixnetVantage.country, System.currentTimeMillis())
                _walletRoutes.value = _walletRoutes.value + (wallet to route)
            }
            val checks = buildList {
                add(
                    when {
                        connected -> LeakCheck(
                            "Mixnet tunnel is up",
                            "Exit gateway ${status.info?.exitGateway}, connected in %.1f s".format(
                                (status.info?.connectMs ?: 0) / 1000f,
                            ),
                            CheckResult.PASS,
                        )
                        status.state == MixnetState.UNAVAILABLE -> LeakCheck(
                            "Mixnet tunnel is up",
                            "The Nym core isn't included in this build for this device",
                            CheckResult.FAIL,
                        )
                        status.state == MixnetState.OFF -> LeakCheck(
                            "Mixnet tunnel is up",
                            "Mixnet routing is turned off",
                            CheckResult.FAIL,
                        )
                        else -> LeakCheck(
                            "Mixnet tunnel is up",
                            if (status.error == null) "Still connecting" else status.problem,
                            CheckResult.FAIL,
                        )
                    },
                )
                add(
                    when {
                        // A timeout means the check couldn't run, not that anything leaked:
                        // the request never left the mixnet.
                        mixnetVantage == null -> LeakCheck(
                            "Your IP address is hidden",
                            "Not verified: the test site didn't answer through the mixnet" +
                                (viaMixnet?.exceptionOrNull()?.message?.let { " ($it)" } ?: "") +
                                ". Nothing was sent outside it.",
                            CheckResult.WARN,
                        )
                        own.isEmpty() -> LeakCheck(
                            "Your IP address is hidden",
                            "Sites see ${mixnetVantage.ip}. Couldn't reach the test site directly to compare.",
                            CheckResult.WARN,
                        )
                        seen.any { it.mixnet?.ip in own } -> LeakCheck(
                            "Your IP address is hidden",
                            "Sites still see your own address",
                            CheckResult.FAIL,
                        )
                        else -> LeakCheck(
                            "Your IP address is hidden",
                            "Sites see ${mixnetVantage.ip}${mixnetVantage.country?.let { " ($it)" } ?: ""} instead of your address" +
                                if (second.mixnet != null) ". Cloudflare and Amazon were both asked." else "",
                            CheckResult.PASS,
                        )
                    },
                )
                add(
                    when {
                        // The phone was asked for a name that exists, and should have refused.
                        !withContext(Dispatchers.IO) { SystemLookups.refused(LOOKUP_HOST) } -> LeakCheck(
                            "DNS stays inside the tunnel",
                            "The phone can still look host names up outside the mixnet",
                            CheckResult.FAIL,
                        )
                        mixnetVantage != null -> LeakCheck(
                            "DNS stays inside the tunnel",
                            "Host names are looked up inside the mixnet tunnel. The phone refuses to look them up any other way.",
                            CheckResult.PASS,
                        )
                        else -> LeakCheck("DNS stays inside the tunnel", "Not verified: the mixnet probe failed", CheckResult.WARN)
                    },
                )
                add(exitCheck(exit, mixnetVantage))
                val since = status.info?.connectedAt
                val leaked = if (since == null) emptyList() else ledger.entries.value.filter {
                    it.startedAt >= since && it.route == Route.DIRECT && !it.purpose.isTest
                }
                add(
                    when {
                        since == null -> LeakCheck(
                            "Every flow uses the mixnet",
                            "Not verified: the tunnel isn't up",
                            CheckResult.WARN,
                        )
                        leaked.isEmpty() -> LeakCheck(
                            "Every flow uses the mixnet",
                            "RPC, broadcasts, prices, charts, logos and the agent: no direct request since the tunnel came up",
                            CheckResult.PASS,
                        )
                        else -> LeakCheck(
                            "Every flow uses the mixnet",
                            "${leaked.size} request(s) went direct: " +
                                leaked.map { it.purpose.label }.distinct().joinToString(", "),
                            CheckResult.FAIL,
                        )
                    },
                )
                add(
                    if (refusesWithoutMixnet()) {
                        LeakCheck(
                            "No fallback to direct",
                            "A wallet request was tried as if the mixnet were down. Dawny refused it and sent nothing. No setting changes that.",
                            CheckResult.PASS,
                        )
                    } else {
                        LeakCheck(
                            "No fallback to direct",
                            "A wallet request could leave without the mixnet",
                            CheckResult.FAIL,
                        )
                    },
                )
                add(webPagesContained())
                add(walletSeparation(connected))
                val direct = direct
                if (direct != null && mixnetVantage != null) {
                    add(
                        LeakCheck(
                            "Latency cost",
                            "${mixnetVantage.ms} ms through the mixnet vs ${direct.ms} ms direct",
                            CheckResult.PASS,
                        ),
                    )
                }
            }
            val report = LeakReport(System.currentTimeMillis(), checks, seen, exit)
            _last.value = report
            return report
        } finally {
            _stage.value = null
            _running.value = false
        }
    }

    /** A different address alone could be any proxy's. This shows it belongs to the Nym network. */
    private fun exitCheck(exit: ExitNode?, seen: Vantage?): LeakCheck {
        val title = "The exit is a Nym node"
        return when {
            seen == null -> LeakCheck(title, "Not verified: the mixnet probe failed", CheckResult.WARN)
            exit == null -> LeakCheck(title, "Not verified: Nym's public directory didn't answer", CheckResult.WARN)
            !exit.registered || !exit.isExit -> LeakCheck(title, "Nym's public directory doesn't list this node as a registered exit", CheckResult.WARN)
            else -> LeakCheck(
                title,
                "Nym's public directory lists it as a registered exit" +
                    listOfNotNull(exit.name, exit.country).joinToString(", ").let { if (it.isEmpty()) "" else ": $it" } +
                    if (seen.ip in exit.addresses) ", at the address sites saw." else ".",
                CheckResult.PASS,
            )
        }
    }

    private suspend fun lookUpExit(id: String): ExitNode? {
        repeat(2) {
            val answer = runCatching { net.probeMixnet(ExitNode.directoryUrl(id)) }.getOrNull()
            if (answer?.isSuccessful == true) return ExitNode.parse(id, answer.text())
        }
        return null
    }

    /**
     * WebRTC in a web page would send UDP straight from the phone, past the proxy that
     * carries pages through the mixnet. Android refuses this app those sockets.
     */
    private fun webPagesContained(): LeakCheck {
        val title = "Websites can't go around the mixnet"
        val blocked = NymNative.loaded && runCatching { NymNative.udpBlocked() }.getOrDefault(false)
        return if (blocked) {
            LeakCheck(title, "Direct connections a page could use to find your address, such as WebRTC, are refused by Android.", CheckResult.PASS)
        } else {
            LeakCheck(title, "A page in the browser could open a direct connection and see your address", CheckResult.FAIL)
        }
    }

    /**
     * Asks the Nym core to send a request on behalf of a wallet that doesn't own the open
     * tunnel. The core must refuse it before anything leaves the phone; that is what keeps
     * one wallet's traffic off another wallet's route.
     */
    private suspend fun walletSeparation(connected: Boolean): LeakCheck {
        val title = "Wallets can't be linked"
        if (!connected) return LeakCheck(title, "Not verified: the tunnel isn't up", CheckResult.WARN)
        val attempt = withContext(Dispatchers.IO) {
            runCatching { NymNative.request("GET", TRACE_URL, emptyArray(), null, 5_000, PROBE_WALLET) }
        }
        val refusal = attempt.exceptionOrNull()?.message
        return when {
            refusal == OTHER_WALLET_REFUSAL -> LeakCheck(
                title,
                "Each wallet has its own Nym identity and exit. A request for another wallet was refused on this route before anything was sent.",
                CheckResult.PASS,
            )
            attempt.isSuccess -> LeakCheck(
                title,
                "A request for another wallet went out on this wallet's route",
                CheckResult.FAIL,
            )
            else -> LeakCheck(title, "Not verified: ${refusal ?: "the core didn't answer"}", CheckResult.WARN)
        }
    }

    private suspend fun trace(call: suspend () -> HttpResponse): Vantage {
        val started = System.currentTimeMillis()
        val response = call()
        val ms = System.currentTimeMillis() - started
        if (!response.isSuccessful) throw java.io.IOException("Test site answered HTTP ${response.code}")
        val fields = response.text().lineSequence()
            .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }
            .toMap()
        val ip = fields["ip"] ?: throw java.io.IOException("Test site didn't report an address")
        return Vantage(ip, fields["loc"], ms)
    }

    /** For a service that answers with nothing but the caller's address. */
    private suspend fun plainAddress(call: suspend () -> HttpResponse): Vantage {
        val started = System.currentTimeMillis()
        val response = call()
        val ms = System.currentTimeMillis() - started
        val ip = response.text().trim()
        if (!response.isSuccessful || !ADDRESS.matches(ip)) throw java.io.IOException("No address in the answer")
        return Vantage(ip, null, ms)
    }

    companion object {
        // Cloudflare's trace page reports the address it sees. Served from the DNS-over-HTTPS
        // host, it reuses the tunnel's existing connection instead of a fresh TLS handshake.
        const val TRACE_URL = "https://cloudflare-dns.com/cdn-cgi/trace"

        private const val SECOND_URL = "https://checkip.amazonaws.com/"
        private val ADDRESS = Regex("[0-9a-fA-F.:]{3,45}")

        /** Always exists, so failing to look it up means lookups are refused. */
        private const val LOOKUP_HOST = "one.one.one.one"

        /** Building a route usually takes 10 to 30 seconds. */
        private const val REROUTE_WAIT_MS = 90_000L

        /** A wallet label no real wallet has (real ones are addresses). */
        private const val PROBE_WALLET = "leak-test"

        /** Shows enough of an address to compare, not enough to identify. */
        fun mask(ip: String): String = if (':' in ip) {
            ip.split(':').take(2).joinToString(":") + ":…"
        } else {
            ip.split('.').let { if (it.size == 4) "${it[0]}.${it[1]}.•.•" else ip }
        }
    }
}

/**
 * Runs a wallet request through the app's own way out in every state but connected, with a
 * stand-in for the direct connection that only counts. True when each one was refused and
 * the stand-in was never used.
 */
internal suspend fun refusesWithoutMixnet(): Boolean {
    var sent = 0
    val counting = object : Transport {
        override suspend fun execute(request: HttpRequest): HttpResponse {
            sent++
            return HttpResponse(200, ByteArray(0))
        }
    }
    val net = NetworkClient(TrafficLedger(), direct = counting, connectWaitMs = 0)
    val refused = MixnetState.entries.filter { it != MixnetState.CONNECTED }.all { state ->
        net.attachMixnet(null, state, "")
        try {
            net.execute(HttpRequest("https://rpc.example/", Purpose.RPC))
            false
        } catch (_: BlockedByPrivacyModeException) {
            true
        }
    }
    return refused && sent == 0
}

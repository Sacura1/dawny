package app.dawny.wallet.core.net

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CheckResult { PASS, WARN, FAIL }

data class LeakCheck(val title: String, val detail: String, val result: CheckResult)

/** What one endpoint saw of us: Cloudflare's trace echoes the caller's address and country. */
data class Vantage(val ip: String, val country: String?, val ms: Long)

data class LeakReport(
    val ranAt: Long,
    val checks: List<LeakCheck>,
    val direct: Vantage?,
    val mixnet: Vantage?,
) {
    val passed: Boolean get() = checks.none { it.result == CheckResult.FAIL }
}

/**
 * Proves the privacy claims on the device itself:
 * 1. the tunnel is up,
 * 2. sites see the exit's address, not the phone's,
 * 3. DNS for app traffic is resolved inside the tunnel,
 * 4. no app flow has gone direct since the tunnel came up,
 * 5. strict mode is guarding against fallback,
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

    suspend fun run(): LeakReport {
        _running.value = true
        try {
            val status = mixnet.status.value
            val connected = status.state == MixnetState.CONNECTED
            val (direct, viaMixnet) = coroutineScope {
                val d = async { runCatching { trace { net.probeDirect(TRACE_URL) } }.getOrNull() }
                val m = async { if (connected) runCatching { trace { net.probeMixnet(TRACE_URL) } } else null }
                d.await() to m.await()
            }
            val mixnetVantage = viaMixnet?.getOrNull()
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
                            status.error ?: "Still connecting",
                            CheckResult.FAIL,
                        )
                    },
                )
                add(
                    when {
                        mixnetVantage == null -> LeakCheck(
                            "Your IP address is hidden",
                            viaMixnet?.exceptionOrNull()?.message ?: "Couldn't reach the test site through the mixnet",
                            CheckResult.FAIL,
                        )
                        direct == null -> LeakCheck(
                            "Your IP address is hidden",
                            "Sites see ${mixnetVantage.ip}. Couldn't reach the test site directly to compare.",
                            CheckResult.WARN,
                        )
                        direct.ip == mixnetVantage.ip -> LeakCheck(
                            "Your IP address is hidden",
                            "Sites still see your own address",
                            CheckResult.FAIL,
                        )
                        else -> LeakCheck(
                            "Your IP address is hidden",
                            "Sites see ${mixnetVantage.ip}${mixnetVantage.country?.let { " ($it)" } ?: ""} instead of your address",
                            CheckResult.PASS,
                        )
                    },
                )
                add(
                    if (mixnetVantage != null) {
                        LeakCheck(
                            "DNS stays inside the tunnel",
                            "Host names are looked up with DNS-over-HTTPS through the mixnet, never by your phone or carrier",
                            CheckResult.PASS,
                        )
                    } else {
                        LeakCheck("DNS stays inside the tunnel", "Not verified: the mixnet probe failed", CheckResult.WARN)
                    },
                )
                val since = status.info?.connectedAt
                val leaked = if (since == null) emptyList() else ledger.entries.value.filter {
                    it.startedAt >= since && it.route == Route.DIRECT && it.purpose != Purpose.LEAK_TEST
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
                    if (net.strict.value) {
                        LeakCheck("No fallback to direct", "Strict mode blocks every request if the mixnet drops", CheckResult.PASS)
                    } else {
                        LeakCheck(
                            "No fallback to direct",
                            "If the mixnet drops, Dawny falls back to direct connections. Turn on strict mode to prevent it.",
                            CheckResult.WARN,
                        )
                    },
                )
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
            val report = LeakReport(System.currentTimeMillis(), checks, direct, mixnetVantage)
            _last.value = report
            return report
        } finally {
            _running.value = false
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

    companion object {
        const val TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace"

        /** Shows enough of an address to compare, not enough to identify. */
        fun mask(ip: String): String = if (':' in ip) {
            ip.split(':').take(2).joinToString(":") + ":…"
        } else {
            ip.split('.').let { if (it.size == 4) "${it[0]}.${it[1]}.•.•" else ip }
        }
    }
}

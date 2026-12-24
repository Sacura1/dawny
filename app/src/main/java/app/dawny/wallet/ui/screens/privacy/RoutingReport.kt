package app.dawny.wallet.ui.screens.privacy

import app.dawny.wallet.BuildConfig
import app.dawny.wallet.core.net.LeakReport
import app.dawny.wallet.core.net.LeakTest
import app.dawny.wallet.core.net.LedgerEntry
import app.dawny.wallet.core.net.MixnetStatus
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.core.net.SpeedReport
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Plain-text routing report: tunnel, tests, what went outside the mixnet and why, every request. */
internal fun routingReport(
    entries: List<LedgerEntry>,
    status: MixnetStatus,
    directWindow: Boolean,
    leak: LeakReport?,
    speed: SpeedReport?,
): String = buildString {
    val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
    appendLine("Dawny routing report")
    appendLine("Version ${BuildConfig.VERSION_NAME}  ·  generated ${stamp.format(Date())}")
    appendLine()
    appendLine("Transport")
    appendLine("- Nym mixnet: ${status.state.name.lowercase()}  ·  fallback to direct: ${if (directWindow) "allowed by the user for a few minutes" else "never"}")
    status.info?.let {
        appendLine("- Exit (IP Packet Router): ${it.exit}")
        appendLine("- Tunnel address: ${it.tunnelIpv4} / ${it.tunnelIpv6}")
        appendLine("- Tunnel built in ${it.connectMs} ms, up since ${stamp.format(Date(it.connectedAt))}")
    }
    status.error?.let { appendLine("- Last error: $it") }
    appendLine("- Stack: nym-smolmix TCP tunnel, rustls TLS 1.2/1.3 end to end, HTTP/1.1, DNS over UDP inside the tunnel (DNS-over-HTTPS as fallback)")
    appendLine()
    if (leak != null) {
        appendLine("Leak test (${stamp.format(Date(leak.ranAt))}): ${if (leak.passed) "passed" else "failed"}")
        leak.direct?.let { appendLine("- Address seen without the mixnet: ${LeakTest.mask(it.ip)} ${it.country ?: ""} in ${it.ms} ms") }
        leak.mixnet?.let { appendLine("- Address seen through the mixnet: ${it.ip} ${it.country ?: ""} in ${it.ms} ms") }
        leak.checks.forEach { appendLine("- [${it.result}] ${it.title}: ${it.detail}") }
        appendLine()
    }
    if (speed != null) {
        appendLine("Speed comparison (${stamp.format(Date(speed.ranAt))}), median of ${speed.attempts} requests each way, all three in brackets. The first often opens a new connection.")
        speed.flows.forEach { flow ->
            appendLine("- ${flow.label} (${flow.host}): mixnet ${timing(flow.mixnetMs, flow.mixnet)}, direct ${timing(flow.directMs, flow.direct)}")
        }
        appendLine()
    }
    val tests = entries.count { it.isTestComparison }
    val allowed = entries.count { it.route == Route.DIRECT && !it.isTestComparison }
    appendLine("Outside the mixnet, and why")
    appendLine("- Connecting to Nym itself: the phone reaches its entry gateway and Nym's directory directly, and finds them with encrypted lookups at public name services, because that is how it gets into the mixnet. They see the phone's address, not what it asks for or from whom.")
    appendLine("- Tests the user started: $tests direct requests, sent to compare with the same request through the mixnet. They ask for public data and name no wallet.")
    appendLine("- Requests the user allowed while the mixnet was down: $allowed. Dawny never does this on its own.")
    appendLine()
    appendLine("Flows by purpose")
    entries.groupBy { it.purpose }.forEach { (purpose, list) ->
        val hosts = list.map { it.host }.distinct().joinToString(", ")
        val routes = list.groupingBy { it.reportRoute }.eachCount().entries.joinToString(", ") { "${it.key} ${it.value}" }
        appendLine("- ${purpose.label}: ${list.size} requests ($routes) to $hosts")
        // The browser logs which hosts a page used, not how long each request took.
        if (purpose == Purpose.DAPP) return@forEach
        list.filter { it.route != Route.BLOCKED && it.ok }.groupBy { it.reportRoute }.forEach { (route, timed) ->
            val sorted = timed.map { it.durationMs }.sorted()
            appendLine("    $route: median ${sorted[sorted.size / 2]} ms, avg %.0f ms".format(Locale.US, sorted.average()))
        }
    }
    appendLine()
    appendLine("Requests (newest first)")
    entries.forEach {
        appendLine("${stamp.format(Date(it.startedAt))}  ${it.reportRoute.uppercase().padEnd(7)}  ${it.purpose.name.padEnd(10)}  ${it.method} ${it.host}  ${it.durationMs} ms  ${if (it.ok) "ok" else it.error ?: "failed"}")
    }
}

/** "812 ms (790, 812, 1204)", or "no answer". */
private fun timing(median: Long?, attempts: List<Long>): String =
    if (median == null) "no answer" else "$median ms (${attempts.joinToString(", ")})"

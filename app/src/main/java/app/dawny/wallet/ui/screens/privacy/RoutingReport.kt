package app.dawny.wallet.ui.screens.privacy

import app.dawny.wallet.BuildConfig
import app.dawny.wallet.core.net.LeakReport
import app.dawny.wallet.core.net.LeakTest
import app.dawny.wallet.core.net.LedgerEntry
import app.dawny.wallet.core.net.MixnetStatus
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.core.net.SeenRoute
import app.dawny.wallet.core.net.SpeedMode
import app.dawny.wallet.core.net.SpeedReport
import app.dawny.wallet.core.net.Timing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Everything a routing report is made of. Wallets appear by number only: no address or name
 * goes into a report, and the phone's own IP address is masked.
 */
internal class RoutingReport(
    private val entries: List<LedgerEntry>,
    private val status: MixnetStatus,
    private val directWindow: Boolean,
    private val leak: LeakReport?,
    private val speed: SpeedReport?,
    /** The route each wallet had when the leak test last ran on it, in the order wallets are listed. */
    private val walletRoutes: List<SeenRoute> = emptyList(),
    private val device: String = "",
    private val now: Date = Date(),
) {
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
    private fun at(time: Long) = stamp.format(Date(time))

    private val tests = entries.count { it.isTestComparison }
    private val allowed = entries.count { it.route == Route.DIRECT && !it.isTestComparison }
    private val broadcasts = entries.filter { it.purpose == Purpose.BROADCAST && it.route == Route.MIXNET }.let { sent ->
        Timing(answered = sent.filter { it.ok }.map { it.durationMs }, failures = sent.filter { !it.ok }.map { it.error ?: "failed" })
    }

    fun text(): String = buildString {
        appendLine("Dawny routing report")
        appendLine("Version ${BuildConfig.VERSION_NAME}  ·  generated ${stamp.format(now)}${if (device.isEmpty()) "" else "  ·  $device"}")
        appendLine()
        appendLine("Transport")
        appendLine("- Nym mixnet: ${status.state.name.lowercase()}  ·  fallback to direct: ${if (directWindow) "allowed by the user for a few minutes" else "never"}")
        status.info?.let {
            appendLine("- Exit (IP Packet Router): ${it.exit}")
            appendLine("- Tunnel address: ${it.tunnelIpv4} / ${it.tunnelIpv6}")
            appendLine("- Tunnel built in ${it.connectMs} ms, up since ${at(it.connectedAt)}")
        }
        status.error?.let { appendLine("- Last error: $it") }
        appendLine("- Stack: nym-smolmix TCP tunnel, rustls TLS 1.2/1.3 end to end, HTTP/1.1, DNS over UDP inside the tunnel (DNS-over-HTTPS as fallback)")
        appendLine()
        if (leak != null) {
            appendLine("Leak test (${at(leak.ranAt)}): ${leak.summary}")
            leak.seen.forEach { site ->
                val direct = site.direct?.let { "${LeakTest.mask(it.ip)}${it.country.orEmpty(" ")} in ${it.ms} ms" } ?: "no answer"
                val mixnet = site.mixnet?.let { "${it.ip}${it.country.orEmpty(" ")} in ${it.ms} ms" } ?: "no answer"
                appendLine("- Address ${site.service} saw: $direct without the mixnet, $mixnet through it")
            }
            leak.exit?.let {
                appendLine("- Exit in Nym's directory: ${it.id}${it.name.orEmpty(", ")}${it.country.orEmpty(", ")}, listed at ${it.addresses.joinToString(", ")}")
            }
            leak.checks.forEach { appendLine("- [${it.result}] ${it.title}: ${it.detail}") }
            appendLine()
        }
        if (walletRoutes.isNotEmpty()) {
            appendLine("Route of each wallet the leak test ran on")
            walletRoutes.forEachIndexed { i, it ->
                appendLine("- Wallet ${i + 1}: exit ${it.exit}, sites saw ${it.ip}${it.country.orEmpty(" ")}, ${at(it.at)}")
            }
            appendLine()
        }
        if (speed != null) {
            appendLine("Speed comparison (${at(speed.ranAt)}): ${speed.mode.attempts} requests each way, taking turns, after ${speed.mode.warmUps} to warm up")
            speed.flows.forEach { flow ->
                appendLine("- ${flow.label} (${flow.host})")
                appendLine("    mixnet: ${summary(flow.mixnet)}")
                appendLine("    direct: ${summary(flow.direct)}")
            }
            appendLine()
        }
        if (broadcasts.attempts > 0) {
            appendLine("Transactions sent this session")
            appendLine("    mixnet: ${summary(broadcasts)}")
            appendLine("    direct: not measured, by design")
            appendLine()
        }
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
                val times = timed.map { it.durationMs }
                appendLine("    $route: median ${Timing(answered = times).medianMs} ms, avg %.0f ms".format(Locale.US, times.average()))
            }
        }
        appendLine()
        appendLine("Requests (newest first)")
        entries.forEach {
            appendLine("${at(it.startedAt)}  ${it.reportRoute.uppercase().padEnd(7)}  ${it.purpose.name.padEnd(10)}  ${it.method} ${it.host}  ${it.durationMs} ms  ${if (it.ok) "ok" else it.error ?: "failed"}")
        }
    }

    /** The same report as data. */
    fun json(): String = pretty.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("app", "Dawny ${BuildConfig.VERSION_NAME}")
            put("device", device)
            put("generated", stamp.format(now))
            put("mixnet", status.state.name)
            put("exit", status.info?.exit)
            put("directWindowOpen", directWindow)
            leak?.let { leak ->
                put("leakTest", buildJsonObject {
                    put("ranAt", at(leak.ranAt))
                    put("passed", leak.passed)
                    put("summary", leak.summary)
                    put("addressSeen", list(leak.seen) { site ->
                        put("service", site.service)
                        put("direct", site.direct?.let { LeakTest.mask(it.ip) })
                        put("mixnet", site.mixnet?.ip)
                    })
                    leak.exit?.let { exit ->
                        put("exitInDirectory", buildJsonObject {
                            put("id", exit.id)
                            put("name", exit.name)
                            put("country", exit.country)
                            put("registered", exit.registered)
                            put("addresses", JsonArray(exit.addresses.map(::JsonPrimitive)))
                        })
                    }
                    put("checks", list(leak.checks) { check ->
                        put("title", check.title)
                        put("result", check.result.name)
                        put("detail", check.detail)
                    })
                })
            }
            put("walletRoutes", list(walletRoutes) { route ->
                put("exit", route.exit)
                put("addressSeen", route.ip)
                put("at", at(route.at))
            })
            speed?.let { speed ->
                put("speed", buildJsonObject {
                    put("ranAt", at(speed.ranAt))
                    put("warmUps", speed.mode.warmUps)
                    put("attemptsEachWay", speed.mode.attempts)
                    put("flows", list(speed.flows) { flow ->
                        put("label", flow.label)
                        put("host", flow.host)
                        put("mixnet", timing(flow.mixnet))
                        put("direct", timing(flow.direct))
                    })
                })
            }
            if (broadcasts.attempts > 0) put("transactions", buildJsonObject { put("mixnet", timing(broadcasts)) })
            put("directRequests", buildJsonObject {
                put("tests", tests)
                put("allowedByUser", allowed)
            })
            put("requests", list(entries) { entry ->
                put("at", at(entry.startedAt))
                put("route", entry.reportRoute)
                put("purpose", entry.purpose.label)
                put("host", entry.host)
                put("ms", entry.durationMs)
                put("ok", entry.ok)
                if (entry.error != null) put("error", entry.error)
            })
        },
    )

    private fun <T> list(items: List<T>, each: JsonObjectBuilder.(T) -> Unit) =
        JsonArray(items.map { item -> buildJsonObject { each(item) } })

    private fun timing(t: Timing) = buildJsonObject {
        put("medianMs", t.medianMs)
        put("p95Ms", t.p95Ms)
        put("firstMs", t.first)
        put("answeredMs", JsonArray(t.answered.map(::JsonPrimitive)))
        put("failures", JsonArray(t.failures.map(::JsonPrimitive)))
    }

    private companion object {
        val pretty = Json { prettyPrint = true }
    }
}

private fun String?.orEmpty(prefix: String) = if (isNullOrEmpty()) "" else prefix + this

/** "median 812 ms, 95% within 1204 ms, first request 1920 ms, 19 of 20 answered (1 HTTP 429)" */
private fun summary(t: Timing): String = buildList {
    add(t.medianMs?.let { "median $it ms" } ?: "no answer")
    // With only a few attempts this is just the slowest one.
    if (t.attempts >= SpeedMode.FULL.attempts) t.p95Ms?.let { add("95% within $it ms") }
    t.first?.let { add("first request $it ms") }
    val why = t.failures.groupingBy { it }.eachCount().entries.joinToString(", ") { "${it.value} ${it.key}" }
    add("${t.answered.size} of ${t.attempts} answered${if (why.isEmpty()) "" else " ($why)"}")
}.joinToString(", ")

package app.dawny.wallet.ui.screens.privacy

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.BuildConfig
import app.dawny.wallet.core.net.LedgerEntry
import app.dawny.wallet.core.net.CheckResult
import app.dawny.wallet.core.net.LeakCheck
import app.dawny.wallet.core.net.LeakReport
import app.dawny.wallet.core.net.LeakTest
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.MixnetStatus
import app.dawny.wallet.core.net.Route
import androidx.compose.ui.unit.sp
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DetailRow
import app.dawny.wallet.ui.components.PillAction
import app.dawny.wallet.ui.components.DawnySwitch
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.IconCircleButton
import app.dawny.wallet.ui.components.ScreenPadding
import app.dawny.wallet.ui.components.TabHeader
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.theme.DawnBrand
import app.dawny.wallet.ui.theme.Dawny
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun PrivacyTab(container: AppContainer) {
    val c = Dawny.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by container.ledger.entries.collectAsStateWithLifecycle()
    val status by container.mixnet.status.collectAsStateWithLifecycle()
    val strict by container.settings.strictPrivacy.collectAsStateWithLifecycle(initialValue = false)
    val mixnetEnabled by container.settings.mixnetEnabled.collectAsStateWithLifecycle(initialValue = true)
    val report by container.leakTest.last.collectAsStateWithLifecycle()
    val testing by container.leakTest.running.collectAsStateWithLifecycle()

    val total = entries.size
    val viaMixnet = entries.count { it.route == Route.MIXNET }
    val direct = entries.count { it.route == Route.DIRECT }
    val blocked = entries.count { it.route == Route.BLOCKED }

    Column(Modifier.fillMaxSize()) {
        TabHeader("Privacy") {
            IconCircleButton(Icons.Rounded.IosShare, "Share routing report", onClick = {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Dawny routing report")
                    putExtra(Intent.EXTRA_TEXT, routingReport(entries, status, strict, report))
                }
                context.startActivity(Intent.createChooser(intent, "Share routing report"))
            })
            IconCircleButton(Icons.Rounded.DeleteOutline, "Clear log", onClick = { container.ledger.clear() })
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                StatusCard(
                    status = status,
                    strict = strict,
                    onReconnect = { container.mixnet.reconnect() },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item {
                DawnyCard(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                ) {
                    ToggleRow(
                        title = "Route through Nym",
                        body = if (status.state == MixnetState.UNAVAILABLE) {
                            "Not available in this build"
                        } else {
                            "Send all wallet traffic through the mixnet: RPC, broadcasts, prices, logos and the agent."
                        },
                        checked = mixnetEnabled && status.state != MixnetState.UNAVAILABLE,
                        enabled = status.state != MixnetState.UNAVAILABLE,
                        onChange = { scope.launch { container.settings.setMixnetEnabled(it) } },
                    )
                    Hairline()
                    ToggleRow(
                        title = "Strict privacy mode",
                        body = "Block every request that can't go through the mixnet. Dawny stays offline rather than leak.",
                        checked = strict,
                        onChange = { scope.launch { container.settings.setStrictPrivacy(it) } },
                    )
                }
            }
            item {
                LeakTestCard(
                    report = report,
                    running = testing,
                    onRun = { scope.launch { container.leakTest.run() } },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Stat("Requests", total.toString(), c.textPrimary, Modifier.weight(1f))
                    Stat("Mixnet", viaMixnet.toString(), c.success, Modifier.weight(1f))
                    Stat("Direct", direct.toString(), c.warning, Modifier.weight(1f))
                    Stat("Blocked", blocked.toString(), c.error, Modifier.weight(1f))
                }
            }
            item {
                Text(
                    "Traffic ledger",
                    style = Dawny.type.titleSmall,
                    color = c.textPrimary,
                    modifier = Modifier.padding(start = ScreenPadding, end = ScreenPadding, top = 20.dp, bottom = 4.dp),
                )
                Text(
                    "Every network request Dawny has made since it opened: where it went, why, and how.",
                    style = Dawny.type.caption,
                    color = c.textSecondary,
                    modifier = Modifier.padding(horizontal = ScreenPadding),
                )
                VSpace(8.dp)
            }
            if (entries.isEmpty()) {
                item {
                    Text(
                        "No requests yet.",
                        style = Dawny.type.bodySmall,
                        color = c.textTertiary,
                        modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 16.dp),
                    )
                }
            }
            items(entries, key = { it.id }) { entry ->
                LedgerRow(entry)
                Hairline(Modifier.padding(start = ScreenPadding))
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    body: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val c = Dawny.colors
    Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Dawny.type.bodyStrong, color = if (enabled) c.textPrimary else c.textTertiary)
            VSpace(2.dp)
            Text(body, style = Dawny.type.caption, color = c.textSecondary)
        }
        HSpace(12.dp)
        DawnySwitch(checked = checked, onCheckedChange = { if (enabled) onChange(it) })
    }
}

@Composable
private fun StatusCard(
    status: MixnetStatus,
    strict: Boolean,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Dawny.colors
    val state = status.state
    val connected = state == MixnetState.CONNECTED
    val accent = when (state) {
        MixnetState.CONNECTED -> c.success
        MixnetState.CONNECTING -> c.brand
        MixnetState.ERROR -> if (strict) c.error else c.warning
        MixnetState.OFF, MixnetState.UNAVAILABLE -> if (strict) c.error else c.warning
    }
    val pulse = rememberInfiniteTransition(label = "pulse")
    val glow by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "glow",
    )
    DawnyCard(
        modifier = modifier,
        radius = 24.dp,
        decoration = {
            drawRect(
                Brush.radialGradient(
                    listOf((if (connected) c.success else DawnBrand.Ember).copy(alpha = if (c.isDark) 0.22f else 0.12f), Color.Transparent),
                    center = Offset(size.width, 0f),
                    radius = size.width * 0.8f,
                ),
            )
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = if (state == MixnetState.CONNECTING) 0.14f * glow else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Shield, null, tint = accent, modifier = Modifier.size(24.dp))
            }
            HSpace(14.dp)
            Column(Modifier.weight(1f)) {
                Text("Nym mixnet", style = Dawny.type.label, color = c.textSecondary)
                Text(
                    when (state) {
                        MixnetState.CONNECTED -> "Connected"
                        MixnetState.CONNECTING -> "Connecting"
                        MixnetState.ERROR -> "Couldn't connect"
                        MixnetState.OFF -> "Off"
                        MixnetState.UNAVAILABLE -> "Not available"
                    },
                    style = Dawny.type.title,
                    color = c.textPrimary,
                )
            }
            if (state == MixnetState.CONNECTED || state == MixnetState.ERROR) {
                PillAction(
                    text = if (connected) "Reconnect" else "Try now",
                    onClick = onReconnect,
                    icon = Icons.Rounded.Refresh,
                )
            }
        }
        VSpace(14.dp)
        if (connected && status.info != null) {
            RoutePath()
            VSpace(14.dp)
            DetailRow("Exit gateway", status.info.exitGateway, mono = true)
            DetailRow("Tunnel address", status.info.tunnelIpv4, mono = true)
            DetailRow("Connected in", "%.1f s".format(Locale.US, status.info.connectMs / 1000f))
            VSpace(6.dp)
        }
        Text(
            when (state) {
                MixnetState.CONNECTED ->
                    "Balances, prices, logos, the agent and transaction broadcasts all travel through five hops of the mixnet. " +
                        "RPC nodes and APIs see the exit, never your IP address, and timing is mixed so requests can't be linked."
                MixnetState.CONNECTING ->
                    "Building a route through the mixnet" +
                        (if (status.attempt > 1) " (attempt ${status.attempt})" else "") +
                        ". Requests wait for it instead of going direct."
                MixnetState.ERROR -> buildString {
                    append(status.error ?: "The mixnet didn't answer.")
                    status.nextRetryAt?.let {
                        val seconds = ((it - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
                        append(" Retrying in ${seconds}s.")
                    }
                    append(if (strict) " Strict mode is blocking requests until then." else " Requests go direct until then.")
                }
                MixnetState.OFF ->
                    if (strict) "Mixnet routing is off and strict mode is on, so Dawny makes no requests."
                    else "Mixnet routing is off. Requests go direct and are recorded below."
                MixnetState.UNAVAILABLE ->
                    "This build doesn't include the Nym core for this device, so requests go direct. Each one is recorded below."
            },
            style = Dawny.type.bodySmall,
            color = if (state == MixnetState.ERROR) c.textPrimary else c.textSecondary,
        )
    }
}

/** Phone → entry gateway → three mix layers → exit → internet. */
@Composable
private fun RoutePath() {
    val c = Dawny.colors
    val hops = listOf("You", "Entry", "Mix 1", "Mix 2", "Mix 3", "Exit", "Web")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        hops.forEachIndexed { index, label ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (index == 0 || index == hops.lastIndex) c.textPrimary else c.success),
                )
                VSpace(4.dp)
                Text(label, style = Dawny.type.caption.copy(fontSize = 10.sp), color = c.textSecondary, maxLines = 1)
            }
            if (index < hops.lastIndex) {
                Box(
                    Modifier
                        .weight(1f)
                        .padding(bottom = 16.dp)
                        .height(1.5.dp)
                        .background(c.success.copy(alpha = 0.5f)),
                )
            }
        }
    }
}

@Composable
private fun LeakTestCard(
    report: LeakReport?,
    running: Boolean,
    onRun: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Dawny.colors
    DawnyCard(modifier = modifier, padding = PaddingValues(18.dp)) {
        Text("Leak test", style = Dawny.type.bodyStrong, color = c.textPrimary)
        VSpace(2.dp)
        Text(
            "Checks on this phone that your address, DNS and every wallet flow stay inside the mixnet. " +
                "It makes one direct request to learn your real address for comparison.",
            style = Dawny.type.caption,
            color = c.textSecondary,
        )
        if (report != null) {
            VSpace(14.dp)
            if (report.direct != null || report.mixnet != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    VantageBox("Your phone", report.direct?.let { LeakTest.mask(it.ip) } ?: "unknown", report.direct?.country, c.warning, Modifier.weight(1f))
                    VantageBox("Sites see", report.mixnet?.ip ?: "no answer", report.mixnet?.country, c.success, Modifier.weight(1f))
                }
                VSpace(10.dp)
            }
            report.checks.forEach { CheckLine(it) }
            VSpace(4.dp)
            Text(
                "Ran at " + timeFormat.format(Date(report.ranAt)),
                style = Dawny.type.caption,
                color = c.textTertiary,
            )
        }
        VSpace(14.dp)
        DawnyButton(
            text = if (report == null) "Run leak test" else "Run again",
            onClick = onRun,
            kind = if (report == null) ButtonKind.Primary else ButtonKind.Secondary,
            loading = running,
            enabled = !running,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun VantageBox(label: String, ip: String, country: String?, accent: Color, modifier: Modifier) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.08f))
            .border(1.dp, accent.copy(alpha = 0.25f), shape)
            .padding(12.dp),
    ) {
        Text(label, style = Dawny.type.caption, color = c.textSecondary)
        VSpace(2.dp)
        Text(ip, style = Dawny.type.monoSmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (country != null) Text(country, style = Dawny.type.caption, color = accent)
    }
}

@Composable
private fun CheckLine(check: LeakCheck) {
    val c = Dawny.colors
    val (icon, tint) = when (check.result) {
        CheckResult.PASS -> Icons.Rounded.CheckCircle to c.success
        CheckResult.WARN -> Icons.Rounded.Warning to c.warning
        CheckResult.FAIL -> Icons.Rounded.Cancel to c.error
    }
    Row(Modifier.padding(vertical = 7.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        HSpace(10.dp)
        Column {
            Text(check.title, style = Dawny.type.label, color = c.textPrimary)
            Text(check.detail, style = Dawny.type.caption, color = c.textSecondary)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, color: Color, modifier: Modifier) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = Dawny.type.title, color = color)
        Text(label, style = Dawny.type.caption, color = c.textSecondary)
    }
}

private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

@Composable
private fun LedgerRow(entry: LedgerEntry) {
    val c = Dawny.colors
    val (routeLabel, routeColor) = when (entry.route) {
        Route.MIXNET -> "MIXNET" to c.success
        Route.DIRECT -> "DIRECT" to c.warning
        Route.BLOCKED -> "BLOCKED" to c.error
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.host, style = Dawny.type.monoSmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            VSpace(2.dp)
            Text(
                buildString {
                    append(entry.purpose.label)
                    append("  ·  ")
                    append(timeFormat.format(Date(entry.startedAt)))
                    if (entry.route != Route.BLOCKED) {
                        append("  ·  ${entry.durationMs} ms")
                        append("  ·  ${formatBytes(entry.bytesOut + entry.bytesIn)}")
                    }
                    if (!entry.ok && entry.error != null && entry.route != Route.BLOCKED) append("  ·  failed")
                },
                style = Dawny.type.caption,
                color = if (entry.ok || entry.route == Route.BLOCKED) c.textSecondary else c.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HSpace(10.dp)
        Text(
            routeLabel,
            style = Dawny.type.overline,
            color = routeColor,
            modifier = Modifier
                .clip(CircleShape)
                .background(routeColor.copy(alpha = 0.12f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private fun formatBytes(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(Locale.US, bytes / 1024f)
    else -> "%.1f MB".format(Locale.US, bytes / (1024f * 1024f))
}

/** Plain-text routing report: tunnel, leak test, every flow and its route. */
private fun routingReport(
    entries: List<LedgerEntry>,
    status: MixnetStatus,
    strict: Boolean,
    leak: LeakReport?,
): String = buildString {
    val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
    appendLine("Dawny routing report")
    appendLine("Version ${BuildConfig.VERSION_NAME}  ·  generated ${stamp.format(Date())}")
    appendLine()
    appendLine("Transport")
    appendLine("- Nym mixnet: ${status.state.name.lowercase()}  ·  strict mode: ${if (strict) "on" else "off"}")
    status.info?.let {
        appendLine("- Exit (IP Packet Router): ${it.exit}")
        appendLine("- Tunnel address: ${it.tunnelIpv4} / ${it.tunnelIpv6}")
        appendLine("- Tunnel built in ${it.connectMs} ms, up since ${stamp.format(Date(it.connectedAt))}")
    }
    status.error?.let { appendLine("- Last error: $it") }
    appendLine("- Stack: nym-smolmix TCP tunnel, rustls TLS 1.2/1.3 end to end, HTTP/1.1, DNS-over-HTTPS inside the tunnel")
    appendLine()
    if (leak != null) {
        appendLine("Leak test (${stamp.format(Date(leak.ranAt))}): ${if (leak.passed) "passed" else "failed"}")
        leak.direct?.let { appendLine("- Direct: ${LeakTest.mask(it.ip)} ${it.country ?: ""} in ${it.ms} ms") }
        leak.mixnet?.let { appendLine("- Mixnet: ${it.ip} ${it.country ?: ""} in ${it.ms} ms") }
        leak.checks.forEach { appendLine("- [${it.result}] ${it.title}: ${it.detail}") }
        appendLine()
    }
    appendLine("Flows by purpose")
    entries.groupBy { it.purpose }.forEach { (purpose, list) ->
        val hosts = list.map { it.host }.distinct().joinToString(", ")
        val routes = list.groupingBy { it.route }.eachCount().entries.joinToString(", ") { "${it.key.name.lowercase()} ${it.value}" }
        appendLine("- ${purpose.label}: ${list.size} requests ($routes) to $hosts")
        list.filter { it.route != Route.BLOCKED && it.ok }.groupBy { it.route }.forEach { (route, timed) ->
            val sorted = timed.map { it.durationMs }.sorted()
            appendLine("    ${route.name.lowercase()}: median ${sorted[sorted.size / 2]} ms, avg %.0f ms".format(Locale.US, sorted.average()))
        }
    }
    appendLine()
    appendLine("Requests (newest first)")
    entries.forEach {
        appendLine("${stamp.format(Date(it.startedAt))}  ${it.route.name.padEnd(7)}  ${it.purpose.name.padEnd(9)}  ${it.method} ${it.host}  ${it.durationMs} ms  ${if (it.ok) "ok" else it.error ?: "failed"}")
    }
}

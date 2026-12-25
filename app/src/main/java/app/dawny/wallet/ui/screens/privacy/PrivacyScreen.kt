package app.dawny.wallet.ui.screens.privacy

import android.content.Intent
import android.os.Build
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.net.CheckResult
import app.dawny.wallet.core.net.LeakCheck
import app.dawny.wallet.core.net.LeakReport
import app.dawny.wallet.core.net.LeakTest
import app.dawny.wallet.core.net.LedgerEntry
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.MixnetStatus
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.core.net.SpeedMode
import app.dawny.wallet.core.net.SpeedReport
import app.dawny.wallet.core.net.Timing
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.screens.browser.BrowserProfiles
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DawnySheet
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.IconCircleButton
import app.dawny.wallet.ui.components.PillAction
import app.dawny.wallet.ui.components.ScreenPadding
import app.dawny.wallet.ui.components.TabHeader
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.theme.DawnBrand
import app.dawny.wallet.ui.theme.Dawny
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Requests listed on the tab itself; the rest are one tap away. */
private const val RECENT = 10

@Composable
fun PrivacyTab(container: AppContainer, onViewAll: () -> Unit) {
    val c = Dawny.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by container.ledger.entries.collectAsStateWithLifecycle()
    val status by container.mixnet.shown.collectAsStateWithLifecycle()
    val directUntil by container.net.directUntil.collectAsStateWithLifecycle()
    val now by rememberNow(active = directUntil > 0)
    val directLeft = (directUntil - now).coerceAtLeast(0)
    var confirmDirect by remember { mutableStateOf(false) }
    var confirmLeakTest by remember { mutableStateOf(false) }
    var confirmSpeedTest by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<LedgerEntry?>(null) }
    val report by container.leakTest.last.collectAsStateWithLifecycle()
    val testing by container.leakTest.running.collectAsStateWithLifecycle()
    val testStage by container.leakTest.stage.collectAsStateWithLifecycle()
    val speed by container.speedTest.last.collectAsStateWithLifecycle()
    val timing by container.speedTest.running.collectAsStateWithLifecycle()
    val timingStage by container.speedTest.stage.collectAsStateWithLifecycle()
    val wallets by container.wallets.wallets.collectAsStateWithLifecycle()
    val routes by container.mixnet.routes.collectAsStateWithLifecycle()

    // The counters cover the wallet's own traffic. Direct requests a test makes to compare
    // are listed as TEST, not counted as direct traffic.
    val counted = entries.filterNot { it.isTestComparison }

    if (confirmDirect) {
        DirectSheet(
            onDismiss = { confirmDirect = false },
            onConfirm = {
                confirmDirect = false
                container.mixnet.allowDirect()
            },
        )
    }
    if (confirmLeakTest) {
        LeakTestSheet(
            onDismiss = { confirmLeakTest = false },
            onRun = {
                confirmLeakTest = false
                scope.launch { container.leakTest.run() }
            },
        )
    }
    if (confirmSpeedTest) {
        SpeedTestSheet(
            onDismiss = { confirmSpeedTest = false },
            onRun = { mode ->
                confirmSpeedTest = false
                scope.launch { container.speedTest.run(mode) }
            },
        )
    }
    if (sharing) {
        ShareSheet(
            onDismiss = { sharing = false },
            onShare = { asData ->
                sharing = false
                val seen = container.leakTest.walletRoutes.value
                val routing = RoutingReport(
                    entries, status, directLeft > 0, report, speed,
                    walletRoutes = wallets.mapNotNull { seen[it.address.lowercase()] },
                    device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Dawny routing report")
                    putExtra(Intent.EXTRA_TEXT, if (asData) routing.json() else routing.text())
                }
                context.startActivity(Intent.createChooser(intent, "Share routing report"))
            },
        )
    }
    open?.let { RequestSheet(it, onDismiss = { open = null }) }

    Column(Modifier.fillMaxSize()) {
        TabHeader("Privacy") {
            IconCircleButton(Icons.Rounded.IosShare, "Share routing report", onClick = { sharing = true })
            IconCircleButton(Icons.Rounded.DeleteOutline, "Clear log", onClick = { container.ledger.clear() })
        }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp)) {
            item {
                StatusCard(
                    status = status,
                    directLeft = directLeft,
                    onReconnect = { container.mixnet.reconnect() },
                    onAllowDirect = { confirmDirect = true },
                    onEndDirect = { container.mixnet.endDirect() },
                )
            }

            item {
                SectionHeader("Wallet separation", trailing = if (wallets.size == 1) "1 wallet" else "${wallets.size} wallets")
                WalletRoutesCard(
                    wallets = wallets,
                    current = container.mixnet.currentWallet,
                    connected = status.state == MixnetState.CONNECTED,
                    routes = routes,
                    separateBrowsers = remember { BrowserProfiles.separateProfiles },
                )
            }

            item {
                SectionHeader(
                    "Leak test",
                    trailing = report?.let { "Ran at " + clock.format(Date(it.ranAt)) },
                )
                LeakTestCard(
                    report = report,
                    running = testing,
                    stage = testStage,
                    onRun = { confirmLeakTest = true },
                )
            }

            item {
                SectionHeader(
                    "Speed comparison",
                    trailing = speed?.let { "Ran at " + clock.format(Date(it.ranAt)) },
                )
                SpeedCard(
                    report = speed,
                    running = timing,
                    stage = timingStage,
                    enabled = status.state == MixnetState.CONNECTED && !testing,
                    onRun = { confirmSpeedTest = true },
                )
            }

            item {
                SectionHeader("Traffic", trailing = "Since Dawny opened")
                StatsCard(
                    mixnet = counted.count { it.route == Route.MIXNET },
                    direct = counted.count { it.route == Route.DIRECT },
                    blocked = counted.count { it.route == Route.BLOCKED },
                )
                VSpace(12.dp)
                RecentRequests(
                    entries = entries,
                    onOpen = { open = it },
                    onViewAll = onViewAll,
                )
            }
        }
    }
}

/** Small-caps heading above each card, with optional quiet text on the right. */
@Composable
private fun SectionHeader(title: String, trailing: String? = null) {
    val c = Dawny.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 28.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title.uppercase(), style = Dawny.type.overline, color = c.textTertiary, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = Dawny.type.caption, color = c.textTertiary)
    }
}

// ---------------------------------------------------------------------------------------
// Connection

@Composable
private fun StatusCard(
    status: MixnetStatus,
    directLeft: Long,
    onReconnect: () -> Unit,
    onAllowDirect: () -> Unit,
    onEndDirect: () -> Unit,
) {
    val c = Dawny.colors
    val state = status.state
    val connected = state == MixnetState.CONNECTED
    val direct = directLeft > 0 && !connected
    // Offer the way out only once the mixnet has really failed, not during a normal start-up.
    val stuck = state == MixnetState.ERROR || state == MixnetState.UNAVAILABLE ||
        (state == MixnetState.CONNECTING && status.attempt > 1)
    val accent = when {
        connected -> c.success
        direct -> c.warning
        state == MixnetState.CONNECTING -> c.brand
        else -> c.error
    }
    val pulse = rememberInfiniteTransition(label = "pulse")
    val glow by pulse.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "glow",
    )
    DawnyCard(
        radius = 24.dp,
        decoration = {
            drawRect(
                Brush.radialGradient(
                    listOf((if (connected) c.success else DawnBrand.Ember).copy(alpha = if (c.isDark) 0.18f else 0.10f), Color.Transparent),
                    center = Offset(size.width, 0f),
                    radius = size.width * 0.8f,
                ),
            )
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = if (state == MixnetState.CONNECTING) 0.16f * glow else 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Shield, null, tint = accent, modifier = Modifier.size(22.dp))
            }
            HSpace(14.dp)
            Column(Modifier.weight(1f)) {
                Text("NYM MIXNET", style = Dawny.type.overline, color = c.textTertiary)
                VSpace(2.dp)
                Text(
                    if (direct) "Direct for ${formatLeft(directLeft)}" else when (state) {
                        MixnetState.CONNECTED -> "Connected"
                        MixnetState.CONNECTING -> when {
                            status.switchingWallet -> "Opening wallet route"
                            status.rerouting -> "Switching route"
                            else -> "Connecting"
                        }
                        MixnetState.ERROR -> "Couldn't connect"
                        MixnetState.OFF -> "Off"
                        MixnetState.UNAVAILABLE -> "Not available"
                    },
                    style = Dawny.type.title,
                    color = c.textPrimary,
                )
            }
            if (direct) {
                PillAction(text = "End", onClick = onEndDirect, icon = Icons.Rounded.Shield)
            } else if (state == MixnetState.CONNECTED || state == MixnetState.ERROR) {
                PillAction(
                    text = if (connected) "Reconnect" else "Try now",
                    onClick = onReconnect,
                    icon = Icons.Rounded.Refresh,
                )
            }
        }

        if (connected && status.info != null) {
            VSpace(22.dp)
            RoutePath()
            VSpace(20.dp)
            Hairline()
            VSpace(16.dp)
            Row(Modifier.fillMaxWidth()) {
                Fact("Exit", status.info.exitGateway, mono = true, modifier = Modifier.weight(1.2f))
                Fact("Tunnel IP", status.info.tunnelIpv4, mono = true, modifier = Modifier.weight(1.2f))
                Fact("Built in", "%.1f s".format(Locale.US, status.info.connectMs / 1000f), modifier = Modifier.weight(0.8f))
            }
        }

        VSpace(16.dp)
        Text(
            if (direct) {
                "Requests go direct because you allowed it, so servers can see your IP address. Dawny switches back as soon as the mixnet connects."
            } else when (state) {
                MixnetState.CONNECTED ->
                    "Every request travels five hops. Servers see the exit, never your IP address."
                MixnetState.CONNECTING -> if (status.switchingWallet) {
                    "You switched wallets, so Dawny is building this wallet's own route: a new Nym identity and a different exit. Its requests wait for it; nothing goes direct."
                } else if (status.rerouting) {
                    "The last exit stopped answering. Requests wait a few seconds for the new route; nothing goes direct."
                } else {
                    "Building a private route. Requests wait for it; nothing goes direct."
                }
                MixnetState.ERROR -> buildString {
                    append(status.error ?: "The mixnet didn't answer.")
                    status.nextRetryAt?.let {
                        val seconds = ((it - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
                        append(" Retrying in ${seconds}s.")
                    }
                    append(" Nothing goes direct meanwhile.")
                }
                MixnetState.OFF -> "The mixnet is off, so Dawny makes no requests."
                MixnetState.UNAVAILABLE ->
                    "This build has no Nym core for this device, so Dawny can't reach the network privately."
            },
            style = Dawny.type.bodySmall,
            color = c.textSecondary,
        )
        if (stuck && !direct) {
            VSpace(16.dp)
            DawnyButton(
                "Go online without Nym for 10 minutes",
                onClick = onAllowDirect,
                kind = ButtonKind.Secondary,
            )
        }
    }
}

/** A small label over its value. */
@Composable
private fun Fact(label: String, value: String, modifier: Modifier = Modifier, mono: Boolean = false) {
    val c = Dawny.colors
    Column(modifier.padding(end = 10.dp)) {
        Text(label, style = Dawny.type.caption, color = c.textTertiary)
        VSpace(4.dp)
        Text(
            value,
            style = if (mono) Dawny.type.monoSmall else Dawny.type.label,
            color = c.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Phone → entry gateway → three mix layers → exit → internet. */
@Composable
private fun RoutePath() {
    val c = Dawny.colors
    val hops = listOf("You", "Entry", "Mix", "Mix", "Mix", "Exit", "Web")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        hops.forEachIndexed { index, label ->
            val end = index == 0 || index == hops.lastIndex
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(if (end) 8.dp else 10.dp)
                        .clip(CircleShape)
                        .background(if (end) c.textSecondary else c.success),
                )
                VSpace(6.dp)
                Text(label, style = Dawny.type.caption.copy(fontSize = 10.sp), color = c.textTertiary, maxLines = 1)
            }
            if (index < hops.lastIndex) {
                Box(
                    Modifier
                        .weight(1f)
                        .padding(bottom = 18.dp)
                        .height(1.dp)
                        .background(c.success.copy(alpha = 0.4f)),
                )
            }
        }
    }
}

@Composable
private fun DirectSheet(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val c = Dawny.colors
    DawnySheet(onDismiss = onDismiss, title = "Go online without Nym?") {
        Column(Modifier.padding(horizontal = ScreenPadding)) {
            Text(
                "For the next 10 minutes, requests go straight to RPC nodes and APIs instead of through the mixnet. " +
                    "They will see your IP address and can link it to your wallet addresses.",
                style = Dawny.type.bodySmall,
                color = c.textSecondary,
            )
            VSpace(10.dp)
            Text(
                "Use this only if you must move funds while the mixnet is down. It ends on its own, or as soon as the mixnet reconnects, and every direct request is marked in the log.",
                style = Dawny.type.bodySmall,
                color = c.textSecondary,
            )
            VSpace(20.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DawnyButton("Keep waiting", onClick = onDismiss, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
                DawnyButton("Go direct", onClick = onConfirm, modifier = Modifier.weight(1f))
            }
            VSpace(16.dp)
        }
    }
}

// ---------------------------------------------------------------------------------------
// Before a test: both send direct requests, so the user says yes each time

@Composable
private fun LeakTestSheet(onDismiss: () -> Unit, onRun: () -> Unit) {
    DawnySheet(onDismiss = onDismiss, title = "Run the leak test?") {
        Column(Modifier.padding(horizontal = ScreenPadding)) {
            TestWarning(
                what = "This checks that Dawny is hiding you. It asks two test sites which address they see, once through " +
                    "the mixnet and once directly, and compares the answers.",
                exposes = "The direct half shows your real IP address to Cloudflare and Amazon.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DawnyButton("Cancel", onClick = onDismiss, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
                DawnyButton("Run test", onClick = onRun, modifier = Modifier.weight(1f))
            }
            VSpace(16.dp)
        }
    }
}

@Composable
private fun SpeedTestSheet(onDismiss: () -> Unit, onRun: (SpeedMode) -> Unit) {
    DawnySheet(onDismiss = onDismiss, title = "Compare speed?") {
        Column(Modifier.padding(horizontal = ScreenPadding)) {
            TestWarning(
                what = "This times a few public requests, once through the mixnet and once directly, to show what the privacy costs.",
                exposes = "The direct half shows your real IP address to BNB Chain's nodes, CoinGecko and GitHub.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DawnyButton("Cancel", onClick = onDismiss, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
                DawnyButton("Run test", onClick = { onRun(SpeedMode.QUICK) }, modifier = Modifier.weight(1f))
            }
            VSpace(10.dp)
            DawnyButton(
                "Full test, ${SpeedMode.FULL.attempts} of each (several minutes)",
                onClick = { onRun(SpeedMode.FULL) },
                kind = ButtonKind.Ghost,
                modifier = Modifier.fillMaxWidth(),
            )
            VSpace(8.dp)
        }
    }
}

/** What a test does, what it gives away, and that nobody needs to run it. */
@Composable
private fun TestWarning(what: String, exposes: String) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(16.dp)
    Text(what, style = Dawny.type.bodySmall, color = c.textSecondary)
    VSpace(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.warning.copy(alpha = 0.10f))
            .border(1.dp, c.warning.copy(alpha = 0.30f), shape)
            .padding(14.dp),
    ) {
        Icon(Icons.Rounded.Warning, null, tint = c.warning, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        HSpace(12.dp)
        Column {
            Text(exposes, style = Dawny.type.label, color = c.textPrimary)
            VSpace(4.dp)
            Text("It doesn't mention your wallets, and everything else stays in the mixnet.", style = Dawny.type.caption, color = c.textSecondary)
        }
    }
    VSpace(14.dp)
    Text("It's only for testing. You don't need to run it to be protected.", style = Dawny.type.bodySmall, color = c.textSecondary)
    VSpace(20.dp)
}

@Composable
private fun ShareSheet(onDismiss: () -> Unit, onShare: (asData: Boolean) -> Unit) {
    val c = Dawny.colors
    DawnySheet(onDismiss = onDismiss, title = "Share routing report") {
        Column(Modifier.padding(horizontal = ScreenPadding)) {
            Text(
                "Lists your recent requests, the route each one took and your test results. Your IP address is masked and " +
                    "your wallet addresses are left out, but it does name the sites you opened in the browser.",
                style = Dawny.type.bodySmall,
                color = c.textSecondary,
            )
            VSpace(20.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DawnyButton("Data (JSON)", onClick = { onShare(true) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
                DawnyButton("Text", onClick = { onShare(false) }, modifier = Modifier.weight(1f))
            }
            VSpace(16.dp)
        }
    }
}

// ---------------------------------------------------------------------------------------
// Leak test

@Composable
private fun LeakTestCard(report: LeakReport?, running: Boolean, stage: String?, onRun: () -> Unit) {
    val c = Dawny.colors
    DawnyCard(padding = PaddingValues(18.dp)) {
        if (report == null) {
            Text(
                "Checks that your IP address and DNS lookups stay hidden, and that every wallet flow uses the mixnet.",
                style = Dawny.type.bodySmall,
                color = c.textSecondary,
            )
        } else {
            val passed = report.checks.count { it.result == CheckResult.PASS }
            val failed = report.checks.any { it.result == CheckResult.FAIL }
            val tint = if (failed) c.error else if (passed == report.checks.size) c.success else c.warning
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (failed) Icons.Rounded.Cancel else if (passed == report.checks.size) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                    null,
                    tint = tint,
                    modifier = Modifier.size(28.dp),
                )
                HSpace(12.dp)
                Column {
                    Text(
                        when {
                            failed -> "Something isn't private"
                            passed == report.checks.size -> "No leaks found"
                            else -> "Some checks didn't finish"
                        },
                        style = Dawny.type.titleSmall,
                        color = c.textPrimary,
                    )
                    Text("$passed of ${report.checks.size} checks passed", style = Dawny.type.caption, color = c.textSecondary)
                }
            }

            if (report.direct != null || report.mixnet != null) {
                VSpace(16.dp)
                Vantage(
                    phone = report.direct?.let { LeakTest.mask(it.ip) } ?: "Unknown",
                    phoneCountry = report.direct?.country,
                    seen = report.mixnet?.ip ?: "No answer",
                    seenCountry = report.mixnet?.country,
                )
            }

            VSpace(12.dp)
            report.checks.forEach { CheckLine(it) }
        }
        VSpace(16.dp)
        DawnyButton(
            text = if (report == null) "Run leak test" else "Run again",
            onClick = onRun,
            kind = if (report == null) ButtonKind.Primary else ButtonKind.Secondary,
            loading = running,
            enabled = !running,
            modifier = Modifier.fillMaxWidth(),
        )
        if (running && stage != null) {
            VSpace(10.dp)
            Text(
                stage,
                style = Dawny.type.caption,
                color = c.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Your real address next to the one sites see. */
@Composable
private fun Vantage(phone: String, phoneCountry: String?, seen: String, seenCountry: String?) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(c.surfaceRaised)
            .border(1.dp, c.border, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VantageSide("Your phone", phone, phoneCountry, c.warning, Modifier.weight(1f))
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(c.surface)
                .border(1.dp, c.border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
        }
        VantageSide("Sites see", seen, seenCountry, c.success, Modifier.weight(1f))
    }
}

@Composable
private fun VantageSide(label: String, ip: String, country: String?, accent: Color, modifier: Modifier) {
    val c = Dawny.colors
    Column(modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(label, style = Dawny.type.caption, color = c.textTertiary)
        VSpace(4.dp)
        Text(ip, style = Dawny.type.monoSmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (country != null) {
            VSpace(2.dp)
            Text(country, style = Dawny.type.caption, color = accent)
        }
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
    Row(Modifier.padding(vertical = 8.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        HSpace(12.dp)
        Column {
            Text(check.title, style = Dawny.type.label, color = c.textPrimary)
            VSpace(2.dp)
            Text(check.detail, style = Dawny.type.caption, color = c.textSecondary)
        }
    }
}

// ---------------------------------------------------------------------------------------
// Speed comparison

/** What the mixnet costs in time, for requests the wallet really makes. */
@Composable
private fun SpeedCard(report: SpeedReport?, running: Boolean, stage: String?, enabled: Boolean, onRun: () -> Unit) {
    val c = Dawny.colors
    DawnyCard(padding = PaddingValues(18.dp)) {
        if (report != null) {
            Row(Modifier.padding(bottom = 4.dp)) {
                Spacer(Modifier.weight(1f))
                SpeedCell("Mixnet", c.textTertiary)
                SpeedCell("Direct", c.textTertiary)
            }
            report.flows.forEach { flow ->
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(flow.label, style = Dawny.type.label, color = c.textPrimary)
                        missed(flow.mixnet, flow.direct)?.let { Text(it, style = Dawny.type.caption, color = c.textTertiary) }
                    }
                    SpeedCell(flow.mixnet.medianMs?.let(::seconds) ?: "No answer", c.textPrimary)
                    SpeedCell(flow.direct.medianMs?.let(::seconds) ?: "No answer", c.textSecondary)
                }
            }
            VSpace(8.dp)
        }
        Text(
            "Times a few public requests through the mixnet and directly, to show what the privacy costs.",
            style = Dawny.type.bodySmall,
            color = c.textSecondary,
        )
        VSpace(16.dp)
        DawnyButton(
            text = if (report == null) "Compare speed" else "Run again",
            onClick = onRun,
            kind = ButtonKind.Secondary,
            loading = running,
            enabled = enabled && !running,
            modifier = Modifier.fillMaxWidth(),
        )
        if (running && stage != null) {
            VSpace(10.dp)
            Text(
                stage,
                style = Dawny.type.caption,
                color = c.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SpeedCell(text: String, color: Color) {
    Text(text, style = Dawny.type.caption, color = color, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(80.dp))
}

/** "2 of 20 unanswered through the mixnet", when some were. */
private fun missed(mixnet: Timing, direct: Timing): String? = listOfNotNull(
    mixnet.failures.size.takeIf { it > 0 }?.let { "$it of ${mixnet.attempts} unanswered through the mixnet" },
    direct.failures.size.takeIf { it > 0 }?.let { "$it of ${direct.attempts} unanswered directly" },
).joinToString(", ").ifEmpty { null }

private fun seconds(ms: Long): String = "%.1f s".format(Locale.US, ms / 1000f)

// ---------------------------------------------------------------------------------------
// Traffic

/** One card, three numbers: where the wallet's requests went. */
// ---------------------------------------------------------------------------------------
// Wallet separation

/**
 * One row per wallet: each has its own route through the mixnet, opened when the user
 * switches to it, and its own browser data.
 */
@Composable
private fun WalletRoutesCard(
    wallets: List<WalletAccount>,
    current: String,
    connected: Boolean,
    routes: Map<String, String>,
    separateBrowsers: Boolean,
) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape),
    ) {
        wallets.forEachIndexed { index, wallet ->
            if (index > 0) Hairline(Modifier.padding(start = 16.dp))
            val label = wallet.address.lowercase()
            val open = label == current && connected
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (open) c.success else c.border),
                )
                HSpace(12.dp)
                Column(Modifier.weight(1f)) {
                    Text(wallet.name, style = Dawny.type.label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    VSpace(2.dp)
                    Text(
                        wallet.address.take(6) + "…" + wallet.address.takeLast(4),
                        style = Dawny.type.monoSmall,
                        color = c.textTertiary,
                    )
                }
                HSpace(12.dp)
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        when {
                            open -> "Route open"
                            label == current -> "Opening route"
                            routes[label] != null -> "Route closed"
                            else -> "Opens on switch"
                        },
                        style = Dawny.type.caption,
                        color = if (open) c.success else c.textSecondary,
                    )
                    routes[label]?.let { exit ->
                        VSpace(2.dp)
                        Text("Exit $exit", style = Dawny.type.monoSmall, color = c.textTertiary)
                    }
                }
            }
        }
        Hairline()
        Text(
            buildString {
                append("Each wallet uses its own Nym identity, entry gateway and exit, and only one route is open at a time. ")
                append("A wallet's balance checks and transactions never travel another wallet's route, ")
                append(
                    if (separateBrowsers) "and the browser keeps each wallet's sites, cookies and connections apart. "
                    else "and the browser clears its cookies and site data when you change wallets. ",
                )
                append("Nothing Dawny sends ties your wallets together.")
            },
            style = Dawny.type.bodySmall,
            color = c.textSecondary,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun StatsCard(mixnet: Int, direct: Int, blocked: Int) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape)
            .padding(vertical = 16.dp),
    ) {
        Stat("Mixnet", mixnet, c.success, Modifier.weight(1f))
        Divider()
        Stat("Direct", direct, if (direct > 0) c.warning else c.textPrimary, Modifier.weight(1f))
        Divider()
        Stat("Blocked", blocked, if (blocked > 0) c.error else c.textPrimary, Modifier.weight(1f))
    }
}

@Composable
private fun Stat(label: String, value: Int, color: Color, modifier: Modifier) {
    val c = Dawny.colors
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), style = Dawny.type.title, color = color)
        VSpace(2.dp)
        Text(label, style = Dawny.type.caption, color = c.textSecondary)
    }
}

@Composable
private fun Divider() {
    Box(
        Modifier
            .fillMaxHeight()
            .width(1.dp)
            .background(Dawny.colors.border),
    )
}

/** The latest requests, with the full history one tap away. */
@Composable
private fun RecentRequests(entries: List<LedgerEntry>, onOpen: (LedgerEntry) -> Unit, onViewAll: () -> Unit) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape),
    ) {
        if (entries.isEmpty()) {
            Text(
                "No requests yet",
                style = Dawny.type.bodySmall,
                color = c.textTertiary,
                modifier = Modifier.padding(20.dp),
            )
            return@Column
        }
        entries.take(RECENT).forEachIndexed { index, entry ->
            if (index > 0) Hairline(Modifier.padding(start = 64.dp))
            LedgerRow(entry) { onOpen(entry) }
        }
        if (entries.size > RECENT) {
            Hairline()
            val interaction = remember { MutableInteractionSource() }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(interactionSource = interaction, indication = null, onClick = onViewAll)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("View all ${entries.size} requests", style = Dawny.type.label, color = c.textPrimary, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------------------
// Helpers

private fun formatLeft(ms: Long): String {
    val total = (ms + 999) / 1000
    return "%d:%02d".format(Locale.US, total / 60, total % 60)
}

/** Current time, ticking once a second while [active]. */
@Composable
private fun rememberNow(active: Boolean): androidx.compose.runtime.State<Long> {
    val now = remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        while (active) {
            now.value = System.currentTimeMillis()
            delay(1000)
        }
        now.value = System.currentTimeMillis()
    }
    return now
}

private val clock = SimpleDateFormat("HH:mm", Locale.US)

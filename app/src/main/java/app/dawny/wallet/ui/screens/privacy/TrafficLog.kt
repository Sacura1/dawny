package app.dawny.wallet.ui.screens.privacy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.net.LedgerEntry
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.ui.components.DawnyScreen
import app.dawny.wallet.ui.components.DawnySheet
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.ScreenPadding
import app.dawny.wallet.ui.components.SegmentedControl
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.theme.Dawny
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full request history, with a route filter. Opened from "View all" on the Privacy tab. */
@Composable
fun TrafficLogScreen(container: AppContainer, onBack: () -> Unit) {
    val c = Dawny.colors
    val entries by container.ledger.entries.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf(0) }
    var open by remember { mutableStateOf<LedgerEntry?>(null) }
    val shown = when (filter) {
        1 -> entries.filter { it.route == Route.MIXNET }
        2 -> entries.filter { it.route == Route.DIRECT && !it.isTestComparison }
        3 -> entries.filter { it.route == Route.BLOCKED }
        else -> entries
    }

    open?.let { RequestSheet(it, onDismiss = { open = null }) }

    DawnyScreen(onBack = onBack, title = "Requests") {
        SegmentedControl(
            options = listOf("All", "Mixnet", "Direct", "Blocked"),
            selected = filter,
            onSelect = { filter = it },
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (entries.isEmpty()) "No requests yet" else "Nothing here",
                    style = Dawny.type.bodySmall,
                    color = c.textTertiary,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(shown, key = { it.id }) { entry ->
                    LedgerRow(entry, horizontalPadding = 0.dp) { open = entry }
                    Hairline(Modifier.padding(start = 48.dp))
                }
            }
        }
    }
}

/** One request: what it was for, where it went, and which route it took. */
@Composable
internal fun LedgerRow(entry: LedgerEntry, horizontalPadding: Dp = 16.dp, onClick: () -> Unit) {
    val c = Dawny.colors
    val (tag, tint) = entry.routeTag()
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(c.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Icon(entry.purpose.icon(), null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
        }
        HSpace(12.dp)
        Column(Modifier.weight(1f)) {
            Text(entry.purpose.label, style = Dawny.type.label, color = c.textPrimary, maxLines = 1)
            VSpace(2.dp)
            Text(
                entry.host,
                style = Dawny.type.monoSmall,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HSpace(10.dp)
        Column(horizontalAlignment = Alignment.End) {
            RouteTag(tag, tint)
            VSpace(4.dp)
            // A request that didn't complete keeps its time, in yellow; the sheet explains it.
            Text(
                clock.format(Date(entry.startedAt)),
                style = Dawny.type.caption,
                color = if (entry.failed) c.warning else c.textTertiary,
            )
        }
    }
}

@Composable
internal fun RouteTag(text: String, tint: Color) {
    Text(
        text,
        style = Dawny.type.overline,
        color = tint,
        modifier = Modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Everything known about one request, with nothing cut off. */
@Composable
internal fun RequestSheet(entry: LedgerEntry, onDismiss: () -> Unit) {
    val c = Dawny.colors
    val (tag, tint) = entry.routeTag()
    DawnySheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = ScreenPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(c.surfaceRaised),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(entry.purpose.icon(), null, tint = c.textPrimary, modifier = Modifier.size(22.dp))
                }
                HSpace(14.dp)
                Column(Modifier.weight(1f)) {
                    Text(entry.purpose.label, style = Dawny.type.title, color = c.textPrimary)
                    Text(fullTime.format(Date(entry.startedAt)), style = Dawny.type.caption, color = c.textTertiary)
                }
                RouteTag(tag, tint)
            }
            VSpace(16.dp)
            Text(entry.routeExplanation(), style = Dawny.type.bodySmall, color = c.textSecondary)
            VSpace(16.dp)

            val shape = RoundedCornerShape(16.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .border(1.dp, c.border, shape)
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Field("Host", entry.host, mono = true)
                Hairline()
                Field("Method", entry.method)
                if (entry.purpose != Purpose.DAPP && entry.route != Route.BLOCKED) {
                    Hairline()
                    Field("Time taken", formatDuration(entry.durationMs))
                    Hairline()
                    Field("Sent", formatBytes(entry.bytesOut))
                    Hairline()
                    Field("Received", formatBytes(entry.bytesIn))
                }
                Hairline()
                Field(
                    "Result",
                    when {
                        entry.route == Route.BLOCKED -> "Not sent"
                        entry.purpose == Purpose.DAPP && entry.ok -> "Requested by the page"
                        entry.ok -> "Completed"
                        else -> "Didn't complete"
                    },
                    color = if (entry.failed) c.warning else null,
                )
            }
            if (!entry.error.isNullOrBlank()) {
                VSpace(12.dp)
                Text(
                    entry.error,
                    style = Dawny.type.bodySmall,
                    color = if (entry.route == Route.BLOCKED) c.textSecondary else c.warning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (entry.route == Route.BLOCKED) c.surfaceRaised else c.warningSoft)
                        .padding(14.dp),
                )
            }
            VSpace(8.dp)
        }
    }
}

/** Label on the left, value on the right; long values wrap instead of being cut. */
@Composable
private fun Field(label: String, value: String, mono: Boolean = false, color: Color? = null) {
    val c = Dawny.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.Top) {
        Text(label, style = Dawny.type.bodySmall, color = c.textSecondary, modifier = Modifier.width(96.dp))
        Text(
            value,
            style = if (mono) Dawny.type.monoSmall else Dawny.type.label,
            color = color ?: c.textPrimary,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

internal val LedgerEntry.failed: Boolean
    get() = !ok && route != Route.BLOCKED

/** A deliberate direct request from the leak test or the speed comparison. */
internal val LedgerEntry.isTestComparison: Boolean
    get() = purpose.isTest && route == Route.DIRECT

internal val LedgerEntry.reportRoute: String
    get() = if (isTestComparison) "test" else route.name.lowercase()

@Composable
internal fun LedgerEntry.routeTag(): Pair<String, Color> {
    val c = Dawny.colors
    return when {
        isTestComparison -> "TEST" to c.textSecondary
        route == Route.MIXNET -> "MIXNET" to c.success
        route == Route.DIRECT -> "DIRECT" to c.warning
        else -> "BLOCKED" to c.error
    }
}

private fun LedgerEntry.routeExplanation(): String = when {
    isTestComparison ->
        "A test you started sent this request directly, on purpose, to compare it with the same request through the mixnet."
    route == Route.MIXNET && failed && purpose == Purpose.DAPP ->
        "The page asked for this host through the Nym mixnet, but it didn't load. Nothing was sent outside the mixnet."
    route == Route.MIXNET && failed ->
        "Sent through the Nym mixnet but it didn't complete. It was not retried outside the mixnet."
    route == Route.MIXNET -> if (purpose == Purpose.DAPP) {
        "The page loaded this host through the Nym mixnet. The site saw the mixnet exit, not your IP address."
    } else {
        "Sent through the Nym mixnet. The server saw the mixnet exit, not your IP address."
    }
    route == Route.DIRECT ->
        "Sent directly. The server could see your IP address."
    else -> "Held back because the mixnet wasn't connected. Nothing was sent."
}

private fun Purpose.icon(): ImageVector = when (this) {
    Purpose.RPC -> Icons.Rounded.Hub
    Purpose.BROADCAST -> Icons.Rounded.Send
    Purpose.PRICES -> Icons.Rounded.TrendingUp
    Purpose.CHART -> Icons.Rounded.ShowChart
    Purpose.LOGOS -> Icons.Rounded.Image
    Purpose.AGENT -> Icons.Rounded.AutoAwesome
    Purpose.GAS -> Icons.Rounded.LocalGasStation
    Purpose.LEAK_TEST -> Icons.Rounded.Science
    Purpose.SPEED_TEST -> Icons.Rounded.Speed
    Purpose.DAPP -> Icons.Rounded.Language
}

private fun formatDuration(ms: Long): String =
    if (ms < 1000) "$ms ms" else "%.1f s".format(Locale.US, ms / 1000f)

internal fun formatBytes(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(Locale.US, bytes / 1024f)
    else -> "%.1f MB".format(Locale.US, bytes / (1024f * 1024f))
}

private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
private val fullTime = SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale.US)

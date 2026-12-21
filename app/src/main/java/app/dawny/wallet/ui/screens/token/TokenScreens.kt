package app.dawny.wallet.ui.screens.token

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.core.net.friendlyNetworkMessage
import app.dawny.wallet.data.ChartPoint
import app.dawny.wallet.data.ChartRange
import app.dawny.wallet.data.Token
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DawnyScreen
import app.dawny.wallet.ui.components.DawnyTextField
import app.dawny.wallet.ui.components.DetailRow
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.IconCircleButton
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.MiniIconButton
import app.dawny.wallet.ui.components.Notice
import app.dawny.wallet.ui.components.PillAction
import app.dawny.wallet.ui.components.PriceChart
import app.dawny.wallet.ui.components.QrCode
import app.dawny.wallet.ui.components.SegmentedControl
import app.dawny.wallet.ui.components.Skeleton
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.TokenLogo
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.screens.activity.TxRow
import app.dawny.wallet.ui.theme.Dawny
import kotlinx.coroutines.launch

private fun copy(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun TokenDetailScreen(
    container: AppContainer,
    wallet: WalletAccount,
    tokenKey: String,
    onBack: () -> Unit,
    onSend: (String) -> Unit,
    onReceive: () -> Unit,
    onOpenTx: (String) -> Unit,
) {
    val c = Dawny.colors
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val custom by container.tokens.custom.collectAsStateWithLifecycle()
    val token = remember(tokenKey, custom) { container.tokens.find(tokenKey) }
    if (token == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val network = token.network ?: ChainNetwork.BSC
    val portfolio by remember(wallet.address, network) { container.portfolio.state(wallet.address, network) }
        .collectAsStateWithLifecycle()
    val holding = portfolio.holding(tokenKey)
    val records by container.activity.records.collectAsStateWithLifecycle()
    val history = remember(records, tokenKey, wallet.address) {
        records.filter { it.tokenKey == tokenKey && it.involves(wallet.address) }
    }

    var range by remember { mutableStateOf(ChartRange.WEEK) }
    var chart by remember { mutableStateOf<List<ChartPoint>?>(null) }
    val hasChart = remember(token) { container.prices.hasChart(token) }
    LaunchedEffect(token.key, range) {
        if (!hasChart) return@LaunchedEffect
        // Show the last chart at once (if there is one) and update it quietly.
        chart = container.prices.cachedChart(token, range)
        chart = runCatching { container.prices.chart(token, range) }.getOrDefault(chart ?: emptyList())
    }
    LaunchedEffect(wallet.address, network, holding == null) {
        if (!portfolio.loaded || holding == null) container.portfolio.refresh(wallet.address, network)
    }

    DawnyScreen(
        onBack = onBack,
        title = token.symbol,
        topBarActions = {
            if (token.custom) {
                IconCircleButton(Icons.Rounded.DeleteOutline, "Remove token", onClick = {
                    scope.launch {
                        container.tokens.remove(token.key)
                        toast.show("${token.symbol} removed", ToastKind.Info)
                        onBack()
                    }
                })
            }
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                TokenLogo(token, size = 64.dp)
                VSpace(14.dp)
                Text(token.name, style = Dawny.type.label, color = c.textSecondary)
                VSpace(6.dp)
                if (holding != null) {
                    Text(
                        "${Units.amount(holding.amount)} ${token.symbol}",
                        style = Dawny.type.headline,
                        color = c.textPrimary,
                        textAlign = TextAlign.Center,
                    )
                    holding.valueUsd?.let {
                        VSpace(4.dp)
                        Text(Units.usd(it), style = Dawny.type.body, color = c.textSecondary)
                    }
                } else {
                    Skeleton(width = 160.dp, height = 32.dp, radius = 10.dp)
                }
            }
            VSpace(22.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DawnyButton("Send", onClick = { onSend(token.key) }, modifier = Modifier.weight(1f), icon = Icons.Rounded.ArrowUpward)
                DawnyButton("Receive", onClick = onReceive, modifier = Modifier.weight(1f), kind = ButtonKind.Secondary, icon = Icons.Rounded.ArrowDownward)
            }
            VSpace(24.dp)

            val price = holding?.price
            if (hasChart || price != null) {
                DawnyCard(padding = PaddingValues(18.dp)) {
                    Text("Price", style = Dawny.type.label, color = c.textSecondary)
                    VSpace(4.dp)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(price?.let { Units.price(it.usd) } ?: "—", style = Dawny.type.title, color = c.textPrimary)
                        price?.change24h?.let {
                            HSpace(10.dp)
                            Text(
                                Units.percent(it) + " 24h",
                                style = Dawny.type.label,
                                color = if (it >= 0) c.success else c.error,
                                modifier = Modifier.padding(bottom = 2.dp),
                            )
                        }
                    }
                    if (hasChart) {
                        VSpace(16.dp)
                        val points = chart
                        Crossfade(points, animationSpec = tween(260), label = "chart") { data ->
                            when {
                                data == null -> Skeleton(width = 400.dp, height = 150.dp, radius = 12.dp, modifier = Modifier.fillMaxWidth())
                                data.size < 2 -> Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                                    Text("Chart unavailable", style = Dawny.type.caption, color = c.textTertiary)
                                }
                                else -> PriceChart(
                                    data,
                                    rising = data.last().price >= data.first().price,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(150.dp),
                                )
                            }
                        }
                        VSpace(14.dp)
                        SegmentedControl(
                            options = ChartRange.entries.map { it.label },
                            selected = range.ordinal,
                            onSelect = { range = ChartRange.entries[it] },
                        )
                    }
                }
                VSpace(16.dp)
            }

            DawnyCard(padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                DetailRow("Network", network.displayName)
                Hairline()
                DetailRow("Standard", if (token.isNative) "Native coin" else "BEP-20")
                if (token.address != null) {
                    Hairline()
                    DetailRow("Contract", EthAddress.short(token.address, 8, 6), mono = true) {
                        MiniIconButton(Icons.Rounded.ContentCopy, "Copy contract") {
                            copy(context, "Contract address", token.address)
                            toast.show("Contract address copied")
                        }
                    }
                }
                Hairline()
                DetailRow("Decimals", token.decimals.toString())
            }
            VSpace(24.dp)
            Text("Activity", style = Dawny.type.titleSmall, color = c.textPrimary)
            VSpace(4.dp)
            if (history.isEmpty()) {
                Text(
                    "Transfers you send and receive appear here.",
                    style = Dawny.type.bodySmall,
                    color = c.textTertiary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                history.forEach { record -> TxRow(record, owner = wallet.address, compact = true) { onOpenTx(record.hash) } }
            }
            VSpace(24.dp)
        }
    }
}

@Composable
fun ReceiveScreen(wallet: WalletAccount, network: ChainNetwork, onBack: () -> Unit) {
    val c = Dawny.colors
    val context = LocalContext.current
    val toast = LocalToast.current
    DawnyScreen(onBack = onBack, title = "Receive") {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            VSpace(12.dp)
            Text(wallet.name, style = Dawny.type.title, color = c.textPrimary)
            VSpace(4.dp)
            Text("Scan to send to this wallet", style = Dawny.type.bodySmall, color = c.textSecondary)
            VSpace(24.dp)
            Box(
                Modifier
                    .fillMaxWidth(0.78f)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.White)
                    .padding(22.dp),
            ) {
                QrCode(wallet.address, Modifier.fillMaxWidth())
            }
            VSpace(24.dp)
            DawnyCard(padding = PaddingValues(18.dp)) {
                Text("Your ${network.displayName} address", style = Dawny.type.caption, color = c.textSecondary)
                VSpace(8.dp)
                Text(
                    wallet.address.chunked(21).joinToString("\n"),
                    style = Dawny.type.mono,
                    color = c.textPrimary,
                )
            }
            VSpace(16.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DawnyButton(
                    "Copy",
                    onClick = {
                        copy(context, "Wallet address", wallet.address)
                        toast.show("Address copied")
                    },
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.ContentCopy,
                )
                DawnyButton(
                    "Share",
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, wallet.address)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share address"))
                    },
                    modifier = Modifier.weight(1f),
                    kind = ButtonKind.Secondary,
                    icon = Icons.Rounded.IosShare,
                )
            }
            VSpace(16.dp)
            Notice(
                text = "Only send ${network.displayName} assets to this address. Assets sent from other networks may be lost.",
                icon = Icons.Rounded.WarningAmber,
            )
            VSpace(24.dp)
        }
    }
}

@Composable
fun ImportTokenScreen(container: AppContainer, network: ChainNetwork, onBack: () -> Unit, onImported: (String) -> Unit) {
    val c = Dawny.colors
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<Token?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var looking by remember { mutableStateOf(false) }

    val trimmed = address.trim()
    val valid = EthAddress.isValid(trimmed) || (trimmed.length == 42 && trimmed.startsWith("0x") && trimmed.drop(2).all { it.isLetterOrDigit() })

    LaunchedEffect(trimmed) {
        token = null
        error = null
        if (trimmed.isEmpty()) return@LaunchedEffect
        if (!valid || runCatching { EthAddress.toChecksum(trimmed) }.isFailure) {
            if (trimmed.length >= 42) error = "That isn't a valid contract address"
            return@LaunchedEffect
        }
        val existing = container.tokens.tokensFor(network).firstOrNull { it.address.equals(trimmed, ignoreCase = true) }
        if (existing != null) {
            error = "${existing.symbol} is already in your list"
            return@LaunchedEffect
        }
        looking = true
        token = try {
            container.tokens.lookup(network, trimmed)
        } catch (e: Exception) {
            error = when (e) {
                is IllegalStateException, is IllegalArgumentException -> e.message
                else -> "Couldn't read this contract. ${e.friendlyNetworkMessage()}"
            }
            null
        }
        looking = false
    }

    DawnyScreen(
        onBack = onBack,
        title = "Import token",
        bottomBar = {
            DawnyButton(
                "Add token",
                enabled = token != null,
                onClick = {
                    val t = token ?: return@DawnyButton
                    scope.launch {
                        container.tokens.add(t)
                        toast.show("${t.symbol} added")
                        onImported(t.key)
                    }
                },
            )
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            Text(
                "Paste the token's contract address on ${network.displayName}. Dawny reads its name, symbol and decimals from the chain.",
                style = Dawny.type.bodySmall,
                color = c.textSecondary,
            )
            VSpace(20.dp)
            DawnyTextField(
                value = address,
                onValueChange = { address = it.trim() },
                label = "Contract address",
                placeholder = "0x…",
                mono = true,
                error = error,
                trailing = {
                    PillAction("Paste", icon = Icons.Rounded.ContentPaste, onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.let { address = it }
                    })
                },
            )
            VSpace(20.dp)
            if (looking) {
                DawnyCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Skeleton(width = 48.dp, height = 48.dp, radius = 24.dp)
                        HSpace(14.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Skeleton(width = 120.dp, height = 16.dp)
                            Skeleton(width = 80.dp, height = 12.dp)
                        }
                    }
                }
            }
            AnimatedVisibility(visible = token != null, enter = fadeIn(tween(240))) {
                val t = token ?: return@AnimatedVisibility
                Column {
                    DawnyCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TokenLogo(t, size = 48.dp)
                            HSpace(14.dp)
                            Column {
                                Text(t.name, style = Dawny.type.bodyStrong, color = c.textPrimary)
                                Text(t.symbol, style = Dawny.type.caption, color = c.textSecondary)
                            }
                        }
                        VSpace(12.dp)
                        Hairline()
                        DetailRow("Decimals", t.decimals.toString())
                        DetailRow("Network", network.displayName)
                    }
                    VSpace(16.dp)
                    Notice(
                        text = "Anyone can create a token, including fakes that copy real names. Only add tokens you trust.",
                        icon = Icons.Rounded.WarningAmber,
                    )
                }
            }
        }
    }
}

/** A tappable selectable row used in the token picker. */
@Composable
fun TokenPickRow(token: Token, subtitle: String, trailing: String?, selected: Boolean, onClick: () -> Unit) {
    val c = Dawny.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .background(if (selected) c.surfaceRaised else Color.Transparent)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TokenLogo(token, size = 40.dp)
        HSpace(14.dp)
        Column(Modifier.weight(1f)) {
            Text(token.symbol, style = Dawny.type.bodyStrong, color = c.textPrimary)
            Text(subtitle, style = Dawny.type.caption, color = c.textSecondary)
        }
        if (trailing != null) Text(trailing, style = Dawny.type.label, color = c.textPrimary)
    }
}


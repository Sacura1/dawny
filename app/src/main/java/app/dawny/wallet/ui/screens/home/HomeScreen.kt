@file:OptIn(ExperimentalMaterial3Api::class)

package app.dawny.wallet.ui.screens.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.data.Holding
import app.dawny.wallet.data.PortfolioState
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DawnySheet
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.MiniIconButton
import app.dawny.wallet.ui.components.Notice
import app.dawny.wallet.ui.components.ScreenPadding
import app.dawny.wallet.ui.components.Skeleton
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.TokenLogo
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.WalletAvatar
import app.dawny.wallet.ui.components.pressScale
import app.dawny.wallet.ui.screens.main.MainActions
import app.dawny.wallet.ui.theme.DawnBrand
import app.dawny.wallet.ui.theme.Dawny
import java.math.RoundingMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomeTab(
    container: AppContainer,
    wallet: WalletAccount,
    network: ChainNetwork,
    actions: MainActions,
    onOpenAgent: () -> Unit,
) {
    val c = Dawny.colors
    val scope = rememberCoroutineScope()
    val wallets by container.wallets.wallets.collectAsStateWithLifecycle()
    val hidden by container.settings.hideBalances.collectAsStateWithLifecycle(initialValue = false)
    val stateFlow = remember(wallet.address, network) { container.portfolio.state(wallet.address, network) }
    val state by stateFlow.collectAsStateWithLifecycle()
    val custom by container.tokens.custom.collectAsStateWithLifecycle()
    var switcherOpen by remember { mutableStateOf(false) }
    var networkOpen by remember { mutableStateOf(false) }

    // Refresh on open, when the token list changes, and every minute while visible.
    LaunchedEffect(wallet.address, network, custom.size) {
        while (true) {
            container.portfolio.refresh(wallet.address, network)
            delay(60_000)
        }
    }

    PullToRefreshBox(
        isRefreshing = state.loading && state.loaded,
        onRefresh = { scope.launch { container.portfolio.refresh(wallet.address, network) } },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .padding(start = 16.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WalletChip(wallet) { switcherOpen = true }
                    Box(Modifier.weight(1f))
                    NetworkPill(container, network) { networkOpen = true }
                }
            }
            item {
                BalanceCard(
                    wallet = wallet,
                    network = network,
                    state = state,
                    hidden = hidden,
                    onToggleHidden = { scope.launch { container.settings.setHideBalances(!hidden) } },
                    onReceive = actions.receive,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ActionTile(Icons.Rounded.ArrowUpward, "Send", Modifier.weight(1f)) { actions.send(null) }
                    ActionTile(Icons.Rounded.ArrowDownward, "Receive", Modifier.weight(1f), actions.receive)
                    ActionTile(Icons.Rounded.AutoAwesome, "Agent", Modifier.weight(1f), onOpenAgent)
                    ActionTile(Icons.Rounded.Language, "dApps", Modifier.weight(1f), actions.browser)
                }
            }
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = ScreenPadding, end = 16.dp, top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Assets", style = Dawny.type.titleSmall, color = c.textPrimary, modifier = Modifier.weight(1f))
                    if (state.loaded && state.error != null) {
                        Text(
                            "Update failed",
                            style = Dawny.type.caption,
                            color = c.warning,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        MiniIconButton(Icons.Rounded.Refresh, "Retry") {
                            scope.launch { container.portfolio.refresh(wallet.address, network) }
                        }
                    }
                }
            }
            when {
                !state.loaded && state.error != null -> item {
                    LoadError(
                        message = state.error!!,
                        loading = state.loading,
                        onRetry = { scope.launch { container.portfolio.refresh(wallet.address, network) } },
                    )
                }
                !state.loaded -> items(3) { AssetRowSkeleton() }
                else -> items(state.visible, key = { it.token.key }) { holding ->
                    AssetRow(holding, hidden, network) { actions.openToken(holding.token.key) }
                }
            }
            if (state.loaded) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = actions.importToken,
                            )
                            .padding(horizontal = ScreenPadding, vertical = 18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Add, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                        HSpace(6.dp)
                        Text("Import a token by contract address", style = Dawny.type.label, color = c.textSecondary)
                    }
                }
            }
        }
    }

    if (switcherOpen) {
        DawnySheet(onDismiss = { switcherOpen = false }, title = "Wallets") {
            wallets.forEachIndexed { index, w ->
                if (index > 0) Hairline(Modifier.padding(start = 76.dp))
                WalletRow(w, selected = w.id == wallet.id) {
                    scope.launch {
                        container.walletService.selectWallet(w.id)
                        switcherOpen = false
                    }
                }
            }
            VSpace(12.dp)
            Row(Modifier.padding(horizontal = ScreenPadding), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetButton("Add wallet", Icons.Rounded.Add, Modifier.weight(1f)) {
                    switcherOpen = false
                    actions.addWallet()
                }
                SheetButton("Manage", null, Modifier.weight(1f)) {
                    switcherOpen = false
                    actions.wallets()
                }
            }
        }
    }

    if (networkOpen) {
        NetworkSheet(container, network) { networkOpen = false }
    }
}

@Composable
private fun WalletChip(wallet: WalletAccount, onClick: () -> Unit) {
    val c = Dawny.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .pressScale(interaction, 0.96f)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WalletAvatar(wallet.name, wallet.address, size = 36.dp)
        HSpace(10.dp)
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(wallet.name, style = Dawny.type.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
            }
            Text(EthAddress.short(wallet.address), style = Dawny.type.monoSmall.copy(fontSize = 11.sp), color = c.textTertiary)
        }
    }
}

@Composable
private fun NetworkPill(container: AppContainer, network: ChainNetwork, onClick: () -> Unit) {
    val c = Dawny.colors
    val mixnet by container.net.mixnet.collectAsStateWithLifecycle()
    val strict by container.net.strict.collectAsStateWithLifecycle()
    val route = remember(mixnet, strict) { container.net.currentRoute() }
    val dot = when {
        mixnet == app.dawny.wallet.core.net.MixnetState.CONNECTING -> c.brand
        route == Route.MIXNET -> c.success
        route == Route.DIRECT -> c.warning
        else -> c.error
    }
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .pressScale(interaction, 0.95f)
            .clip(CircleShape)
            .border(1.dp, c.border, CircleShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(start = 10.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TokenLogo(app.dawny.wallet.data.Token.native(network), size = 18.dp)
        HSpace(8.dp)
        Text(network.shortName, style = Dawny.type.label, color = c.textPrimary)
        HSpace(8.dp)
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dot),
        )
        Icon(Icons.Rounded.KeyboardArrowDown, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun BalanceCard(
    wallet: WalletAccount,
    network: ChainNetwork,
    state: PortfolioState,
    hidden: Boolean,
    onToggleHidden: () -> Unit,
    onReceive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Dawny.colors
    val context = LocalContext.current
    val toast = LocalToast.current
    val glow = if (c.isDark) 1f else 0.6f
    DawnyCard(
        modifier = modifier,
        radius = 24.dp,
        padding = PaddingValues(start = 22.dp, end = 16.dp, top = 20.dp, bottom = 18.dp),
        decoration = {
            drawRect(
                Brush.radialGradient(
                    listOf(DawnBrand.Ember.copy(alpha = 0.30f * glow), Color.Transparent),
                    center = Offset(size.width * 1.02f, -size.height * 0.1f),
                    radius = size.width * 0.85f,
                ),
            )
            drawRect(
                Brush.radialGradient(
                    listOf(DawnBrand.Flame.copy(alpha = 0.14f * glow), Color.Transparent),
                    center = Offset(-size.width * 0.05f, size.height * 1.1f),
                    radius = size.width * 0.7f,
                ),
            )
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (network.isTestnet) "${network.symbol} balance" else "Total balance",
                style = Dawny.type.label,
                color = c.textSecondary,
                modifier = Modifier.weight(1f),
            )
            MiniIconButton(if (hidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Hide balances", onToggleHidden)
        }
        VSpace(6.dp)
        val headline: String? = when {
            !state.loaded -> null
            hidden -> "••••••"
            network.isTestnet -> state.holdings.firstOrNull { it.token.isNative }
                ?.let { "${Units.amount(it.amount)} ${network.symbol}" } ?: "0 ${network.symbol}"
            else -> state.totalUsd?.let { Units.usd(it) } ?: "—"
        }
        AnimatedContent(
            targetState = headline,
            transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(160)) },
            label = "balance",
        ) { text ->
            if (text == null) {
                Skeleton(width = 200.dp, height = 46.dp, radius = 12.dp, modifier = Modifier.padding(vertical = 2.dp))
            } else {
                Text(text, style = Dawny.type.display, color = c.textPrimary, maxLines = 1)
            }
        }
        VSpace(6.dp)
        val change = state.change24hUsd
        val total = state.totalUsd
        if (state.loaded && !hidden && change != null && total != null && total.signum() > 0 && !network.isTestnet) {
            val base = total - change
            val pct = if (base.signum() > 0) change.divide(base, 6, RoundingMode.HALF_UP).toDouble() * 100 else 0.0
            val up = change.signum() >= 0
            Text(
                (if (up) "+" else "-") + Units.usd(change.abs()) + "  " + Units.percent(pct) + "  today",
                style = Dawny.type.label,
                color = if (up) c.success else c.error,
            )
        } else {
            Text(
                when {
                    network.isTestnet -> "Test network: tokens have no market value"
                    state.loaded && total?.signum() == 0 -> "Receive BNB or tokens to get started"
                    else -> " "
                },
                style = Dawny.type.label,
                color = c.textTertiary,
            )
        }
        VSpace(18.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                EthAddress.short(wallet.address, 8, 6),
                style = Dawny.type.monoSmall,
                color = c.textSecondary,
                modifier = Modifier.weight(1f),
            )
            MiniIconButton(Icons.Rounded.ContentCopy, "Copy address") {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Wallet address", wallet.address))
                toast.show("Address copied")
            }
            HSpace(8.dp)
            MiniIconButton(Icons.Rounded.QrCode2, "Show QR code", onReceive)
        }
    }
}

@Composable
private fun ActionTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Dawny.colors
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .pressScale(interaction, 0.94f)
            .clip(RoundedCornerShape(18.dp))
            .background(c.surface)
            .border(1.dp, c.border, RoundedCornerShape(18.dp))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(c.brandSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = c.brand, modifier = Modifier.size(20.dp))
        }
        VSpace(8.dp)
        Text(label, style = Dawny.type.caption, color = c.textPrimary, maxLines = 1)
    }
}

@Composable
fun AssetRow(holding: Holding, hidden: Boolean, network: ChainNetwork, onClick: () -> Unit) {
    val c = Dawny.colors
    val token = holding.token
    val price = holding.price
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = ScreenPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TokenLogo(token, size = 42.dp)
        HSpace(14.dp)
        Column(Modifier.weight(1f)) {
            Text(token.name, style = Dawny.type.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (price != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Units.price(price.usd), style = Dawny.type.caption, color = c.textSecondary)
                    price.change24h?.let { change ->
                        HSpace(6.dp)
                        Text(
                            Units.percent(change),
                            style = Dawny.type.caption,
                            color = when {
                                change >= 0.005 -> c.success
                                change <= -0.005 -> c.error
                                else -> c.textSecondary
                            },
                        )
                    }
                }
            } else {
                Text(
                    if (token.custom) "Imported" else network.shortName,
                    style = Dawny.type.caption,
                    color = c.textTertiary,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            val value = holding.valueUsd
            Text(
                when {
                    hidden -> "••••"
                    value != null -> Units.usd(value)
                    else -> Units.amount(holding.amount)
                },
                style = Dawny.type.bodyStrong,
                color = c.textPrimary,
            )
            Text(
                if (hidden) token.symbol else "${Units.amount(holding.amount)} ${token.symbol}",
                style = Dawny.type.caption,
                color = c.textSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AssetRowSkeleton() {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Skeleton(width = 42.dp, height = 42.dp, radius = 21.dp)
        HSpace(14.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Skeleton(width = 96.dp, height = 14.dp)
            Skeleton(width = 64.dp, height = 11.dp)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Skeleton(width = 72.dp, height = 14.dp)
            Skeleton(width = 48.dp, height = 11.dp)
        }
    }
}

@Composable
private fun LoadError(message: String, loading: Boolean, onRetry: () -> Unit) {
    val c = Dawny.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Notice(text = "Couldn't load balances. $message.", kind = ToastKind.Error)
        VSpace(12.dp)
        app.dawny.wallet.ui.components.DawnyButton(
            text = "Try again",
            onClick = onRetry,
            kind = app.dawny.wallet.ui.components.ButtonKind.Secondary,
            loading = loading,
        )
        if (message.contains("strict", ignoreCase = true)) {
            VSpace(8.dp)
            Text(
                "Strict privacy mode is on in the Privacy tab, and the mixnet isn't connected yet.",
                style = Dawny.type.caption,
                color = c.textSecondary,
            )
        }
    }
}

@Composable
private fun WalletRow(wallet: WalletAccount, selected: Boolean, onClick: () -> Unit) {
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
            .padding(horizontal = ScreenPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WalletAvatar(wallet.name, wallet.address, size = 40.dp)
        HSpace(14.dp)
        Column(Modifier.weight(1f)) {
            Text(wallet.name, style = Dawny.type.bodyStrong, color = c.textPrimary)
            Text(EthAddress.short(wallet.address), style = Dawny.type.monoSmall, color = c.textSecondary)
        }
        if (selected) {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(c.brand),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Check, null, tint = Color.Black, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun SheetButton(text: String, icon: ImageVector?, modifier: Modifier, onClick: () -> Unit) {
    app.dawny.wallet.ui.components.DawnyButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        kind = app.dawny.wallet.ui.components.ButtonKind.Secondary,
        icon = icon,
    )
}

@Composable
private fun NetworkSheet(container: AppContainer, current: ChainNetwork, onDismiss: () -> Unit) {
    val c = Dawny.colors
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val route = container.net.currentRoute()
    DawnySheet(onDismiss = onDismiss, title = "Network") {
        ChainNetwork.entries.forEachIndexed { index, network ->
            if (index > 0) Hairline(Modifier.padding(start = 76.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.RadioButton,
                    ) {
                        scope.launch {
                            container.settings.setNetwork(network)
                            toast.show("Switched to ${network.displayName}", ToastKind.Info)
                            onDismiss()
                        }
                    }
                    .padding(horizontal = ScreenPadding, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TokenLogo(app.dawny.wallet.data.Token.native(network), size = 40.dp)
                HSpace(14.dp)
                Column(Modifier.weight(1f)) {
                    Text(network.displayName, style = Dawny.type.bodyStrong, color = c.textPrimary)
                    Text(
                        "Chain ID ${network.chainId}" + if (network.isTestnet) "  ·  Testnet" else "",
                        style = Dawny.type.caption,
                        color = c.textSecondary,
                    )
                }
                if (network == current) {
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(c.brand),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Check, null, tint = Color.Black, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
        VSpace(12.dp)
        Notice(
            text = when (route) {
                Route.MIXNET -> "Requests are routed through the Nym mixnet."
                Route.DIRECT -> "Requests are going direct right now. See the Privacy tab for the mixnet status."
                Route.BLOCKED -> "Strict privacy mode is blocking requests until the mixnet connects."
            },
            kind = if (route == Route.MIXNET) ToastKind.Success else ToastKind.Info,
            modifier = Modifier.padding(horizontal = ScreenPadding),
        )
    }
}


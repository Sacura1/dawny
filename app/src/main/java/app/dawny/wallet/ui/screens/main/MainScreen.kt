package app.dawny.wallet.ui.screens.main

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.ui.components.DawnyIcons
import app.dawny.wallet.ui.components.DawnyMark
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.WalletAvatar
import app.dawny.wallet.ui.screens.browser.BrowserScreen
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.hapticTick
import app.dawny.wallet.ui.components.pressScale
import app.dawny.wallet.ui.screens.activity.ActivityTab
import app.dawny.wallet.ui.screens.agent.AgentTab
import app.dawny.wallet.ui.screens.home.HomeTab
import app.dawny.wallet.ui.screens.privacy.PrivacyTab
import app.dawny.wallet.ui.theme.Dawny

/** Navigation out of the tabbed area into full screens. */
class MainActions(
    val openToken: (String) -> Unit,
    val send: (String?) -> Unit,
    val sendPrefilled: (app.dawny.wallet.ui.screens.send.SendPrefill) -> Unit,
    val receive: () -> Unit,
    val importToken: () -> Unit,
    val openTx: (String) -> Unit,
    val review: () -> Unit,
    val wallets: () -> Unit,
    val addWallet: () -> Unit,
    val revealSecret: () -> Unit,
    val backup: () -> Unit,
    val changePin: () -> Unit,
    val settings: () -> Unit,
    val trafficLog: () -> Unit,
)

enum class MainTab(val label: String) {
    WALLET("Wallet"),
    AGENT("Agent"),
    ACTIVITY("Activity"),
    PRIVACY("Privacy"),
    BROWSER("Browser"),
    ;

    /** Still being worked on: sites can be slow to open through the mixnet. */
    val beta: Boolean get() = this == BROWSER

    val icon: ImageVector
        get() = when (this) {
            WALLET -> DawnyIcons.Wallet
            AGENT -> DawnyIcons.Agent
            ACTIVITY -> DawnyIcons.Activity
            PRIVACY -> DawnyIcons.Privacy
            BROWSER -> DawnyIcons.Browser
        }
}

/** The selected wallet, falling back to the first one. */
@Composable
fun activeWallet(container: AppContainer): WalletAccount? {
    val wallets by container.wallets.wallets.collectAsStateWithLifecycle()
    val selectedId by container.settings.selectedWalletId.collectAsStateWithLifecycle(initialValue = null)
    return wallets.firstOrNull { it.id == selectedId } ?: wallets.firstOrNull()
}

@Composable
fun activeNetwork(container: AppContainer): ChainNetwork {
    val network by container.settings.network.collectAsStateWithLifecycle(initialValue = ChainNetwork.BSC)
    return network
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(container: AppContainer, actions: MainActions) {
    val c = Dawny.colors
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = MainTab.entries[tabIndex]
    val holder = rememberSaveableStateHolder()
    val wallet = activeWallet(container) ?: return
    val network = activeNetwork(container)
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    // The browser keeps its page while you visit other tabs, once it has been opened.
    var browserOpened by rememberSaveable { mutableStateOf(false) }
    if (tab == MainTab.BROWSER) browserOpened = true
    val browserRequest by container.browserRequest.collectAsStateWithLifecycle()
    LaunchedEffect(browserRequest) {
        if (browserRequest != null) tabIndex = MainTab.BROWSER.ordinal
    }

    fun select(next: MainTab) {
        tabIndex = next.ordinal
    }

    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    BackHandler(enabled = !drawer.isOpen && tab != MainTab.WALLET) { select(MainTab.WALLET) }

    ModalNavigationDrawer(
        drawerState = drawer,
        // Swiping only closes it, so pages and charts keep their own sideways gestures.
        gesturesEnabled = drawer.isOpen,
        scrimColor = c.scrim,
        drawerContent = {
            SideMenu(
                container = container,
                wallet = wallet,
                onItem = { action ->
                    scope.launch { drawer.close() }
                    action()
                },
                actions = actions,
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(c.background),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    // The tab bar never leaves; an open keyboard simply covers it. Marking the
                    // bar's space as used means a tab's imePadding only lifts its content by the
                    // part of the keyboard taller than the bar, so opening and closing the
                    // keyboard is one smooth movement with nothing appearing or vanishing mid-way.
                    .consumeWindowInsets(WindowInsets.navigationBars.add(WindowInsets(bottom = BottomBarHeight + 1.dp))),
            ) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) },
                    label = "tab",
                ) { current ->
                    holder.SaveableStateProvider(current.name) {
                        when (current) {
                            MainTab.WALLET -> HomeTab(
                                container, wallet, network, actions,
                                onOpenAgent = { select(MainTab.AGENT) },
                                onOpenBrowser = { select(MainTab.BROWSER) },
                                onOpenMenu = { scope.launch { drawer.open() } },
                            )
                            MainTab.AGENT -> AgentTab(container, wallet, network, actions)
                            MainTab.ACTIVITY -> ActivityTab(container, wallet, actions)
                            MainTab.PRIVACY -> PrivacyTab(container, onViewAll = actions.trafficLog)
                            MainTab.BROWSER -> Box(Modifier.fillMaxSize())
                        }
                    }
                }
                if (browserOpened) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .keepAlive(visible = tab == MainTab.BROWSER),
                    ) {
                        // A new browser for each wallet: its own pages, history and site data, so
                        // no site sees one person behind two wallets.
                        key(wallet.id) {
                            BrowserScreen(
                                container = container,
                                wallet = wallet,
                                network = network,
                                active = tab == MainTab.BROWSER,
                            )
                        }
                    }
                }
            }
            BottomBar(selected = tab, onSelect = { select(it) })
        }
    }
}

private val BottomBarHeight = 64.dp

/** Lays the content out but only places it while [visible], so a hidden tab keeps its state. */
private fun Modifier.keepAlive(visible: Boolean): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        if (visible) placeable.place(0, 0)
    }
}

/** The side menu: the active wallet, then the places that don't need a tab. */
@Composable
private fun SideMenu(container: AppContainer, wallet: WalletAccount, actions: MainActions, onItem: (() -> Unit) -> Unit) {
    val c = Dawny.colors
    val shown by container.mixnet.shown.collectAsStateWithLifecycle()
    val connected = shown.state == app.dawny.wallet.core.net.MixnetState.CONNECTED
    Column(
        Modifier
            .fillMaxHeight()
            .width(304.dp)
            .background(c.background)
            .drawBehind {
                drawLine(c.border, Offset(size.width, 0f), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp),
    ) {
        Row(Modifier.padding(start = 12.dp, top = 20.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            DawnyMark(size = 30.dp)
            HSpace(10.dp)
            Text("Dawny", style = Dawny.type.title, color = c.textPrimary)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(c.surface)
                .border(1.dp, c.border, RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WalletAvatar(wallet.name, wallet.address, size = 40.dp)
            HSpace(12.dp)
            Column(Modifier.weight(1f)) {
                Text(wallet.name, style = Dawny.type.bodyStrong, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(EthAddress.short(wallet.address), style = Dawny.type.monoSmall, color = c.textTertiary)
            }
        }
        VSpace(16.dp)
        MenuItem(DawnyIcons.Wallets, "Wallets") { onItem(actions.wallets) }
        MenuItem(DawnyIcons.Plus, "Add a wallet") { onItem(actions.addWallet) }
        MenuItem(DawnyIcons.Settings, "Settings") { onItem(actions.settings) }
        MenuItem(DawnyIcons.Lock, "Lock now") { onItem { container.session.lock() } }
        Box(Modifier.weight(1f))
        Row(Modifier.padding(start = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (connected) c.success else c.brand),
            )
            HSpace(8.dp)
            Text(
                (if (connected) "Private through Nym" else "Connecting to Nym") + "  ·  v${app.dawny.wallet.BuildConfig.VERSION_NAME}",
                style = Dawny.type.caption,
                color = c.textTertiary,
            )
        }
    }
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    val c = Dawny.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .pressScale(interaction, 0.98f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(22.dp))
        HSpace(14.dp)
        Text(label, style = Dawny.type.bodyStrong, color = c.textPrimary)
    }
}

@Composable
private fun BottomBar(selected: MainTab, onSelect: (MainTab) -> Unit) {
    val c = Dawny.colors
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.background)
            .navigationBarsPadding(),
    ) {
        Hairline()
        Row(
            Modifier
                .fillMaxWidth()
                .height(BottomBarHeight),
        ) {
            MainTab.entries.forEach { item ->
                BottomItem(item, item == selected, Modifier.weight(1f)) { onSelect(item) }
            }
        }
    }
}

@Composable
private fun BottomItem(tab: MainTab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Dawny.colors
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val iconColor by animateColorAsState(if (selected) c.brand else c.textTertiary, tween(180), label = "tabIcon")
    val labelColor by animateColorAsState(if (selected) c.textPrimary else c.textTertiary, tween(180), label = "tabLabel")
    val pill by animateColorAsState(if (selected) c.brandSoft else c.background.copy(alpha = 0f), tween(220), label = "tabPill")
    Column(
        modifier
            .fillMaxHeight()
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab) {
                if (!selected) view.hapticTick()
                onClick()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        Box(Modifier.pressScale(interaction, 0.9f)) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(pill)
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(tab.icon, tab.label, tint = iconColor, modifier = Modifier.size(22.dp))
            }
            if (tab.beta) BetaTag(Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-6).dp))
        }
        Text(tab.label, style = Dawny.type.caption, color = labelColor, modifier = Modifier.padding(top = 3.dp))
    }
}

/** Marks a tab that still has rough edges. The ring in the bar's colour lifts it off the icon. */
@Composable
private fun BetaTag(modifier: Modifier = Modifier) {
    val c = Dawny.colors
    // Sized in dp, so a large system font can't push it over the next tab.
    val size = with(LocalDensity.current) { 8.dp.toSp() }
    Text(
        "Beta",
        style = Dawny.type.caption.copy(fontSize = size, lineHeight = size, fontWeight = FontWeight.SemiBold),
        color = c.brand,
        maxLines = 1,
        modifier = modifier
            .background(c.background, CircleShape)
            .padding(1.5.dp)
            .background(c.brandSoft, CircleShape)
            .padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

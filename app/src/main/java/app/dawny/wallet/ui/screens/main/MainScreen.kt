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
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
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
import app.dawny.wallet.ui.screens.settings.SettingsTab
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
    val agentSettings: () -> Unit,
    val wallets: () -> Unit,
    val addWallet: () -> Unit,
    val revealSecret: () -> Unit,
    val changePin: () -> Unit,
    val browser: () -> Unit,
)

enum class MainTab(val label: String, val icon: ImageVector) {
    WALLET("Wallet", Icons.Rounded.AccountBalanceWallet),
    ACTIVITY("Activity", Icons.Rounded.History),
    AGENT("Agent", Icons.Rounded.AutoAwesome),
    PRIVACY("Privacy", Icons.Rounded.Shield),
    SETTINGS("Settings", Icons.Rounded.Settings),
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

    BackHandler(enabled = tab != MainTab.WALLET) { tabIndex = 0 }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background),
    ) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .statusBarsPadding(),
        ) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) },
                label = "tab",
            ) { current ->
                holder.SaveableStateProvider(current.name) {
                    when (current) {
                        MainTab.WALLET -> HomeTab(container, wallet, network, actions, onOpenAgent = { tabIndex = MainTab.AGENT.ordinal })
                        MainTab.ACTIVITY -> ActivityTab(container, wallet, actions)
                        MainTab.AGENT -> AgentTab(container, wallet, network, actions)
                        MainTab.PRIVACY -> PrivacyTab(container)
                        MainTab.SETTINGS -> SettingsTab(container, wallet, network, actions)
                    }
                }
            }
        }
        if (!WindowInsets.isImeVisible) {
            BottomBar(selected = tab, onSelect = { tabIndex = it.ordinal })
        }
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
                .height(64.dp),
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
        Box(
            Modifier
                .pressScale(interaction, 0.9f)
                .clip(CircleShape)
                .background(pill)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(tab.icon, tab.label, tint = iconColor, modifier = Modifier.size(22.dp))
        }
        Text(tab.label, style = Dawny.type.caption, color = labelColor, modifier = Modifier.padding(top = 3.dp))
    }
}

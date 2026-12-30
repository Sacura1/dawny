package app.dawny.wallet.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.PRIVACY_POLICY_URL
import app.dawny.wallet.BuildConfig
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.data.ThemeMode
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.data.WalletKind
import app.dawny.wallet.ui.components.DawnySwitch
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.SegmentedControl
import app.dawny.wallet.ui.components.SettingsRow
import app.dawny.wallet.ui.components.SettingsSection
import app.dawny.wallet.ui.components.TabHeader
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.screens.main.activeNetwork
import app.dawny.wallet.ui.screens.main.activeWallet
import app.dawny.wallet.ui.components.DawnyTopBar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import app.dawny.wallet.ui.security.BiometricAuth
import app.dawny.wallet.ui.theme.Dawny
import app.dawny.wallet.ui.theme.findActivity
import kotlinx.coroutines.launch

@Composable
private fun Chevron() {
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Dawny.colors.textTertiary)
}

@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onWallets: () -> Unit,
    onRevealSecret: () -> Unit,
    onChangePin: () -> Unit,
    onApprovals: () -> Unit,
) {
    val wallet = activeWallet(container) ?: return
    val network = activeNetwork(container)
    val c = Dawny.colors
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.DARK)
    val biometricEnabled by container.settings.biometricEnabled.collectAsStateWithLifecycle(initialValue = false)
    val freeTransfers by container.settings.freeTransfers.collectAsStateWithLifecycle(initialValue = true)
    val agentCredits by container.agent.credits.collectAsStateWithLifecycle()
    val chatCount = container.chats.chats.collectAsStateWithLifecycle().value.size
    val wallets by container.wallets.wallets.collectAsStateWithLifecycle()
    val biometricAvailable = remember { BiometricAuth.isAvailable(context) }
    var biometricBusy by remember { mutableStateOf(false) }
    val modes = listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK)

    fun toggleBiometric(enable: Boolean) {
        if (!enable) {
            scope.launch {
                container.walletService.disableBiometric()
                toast.show("Fingerprint unlock is off", ToastKind.Info)
            }
            return
        }
        val activity = context.findActivity() as? FragmentActivity ?: return
        biometricBusy = true
        val cipher = runCatching { container.walletService.biometricEnrollCipher() }.getOrElse {
            biometricBusy = false
            toast.show("Biometrics aren't available right now", ToastKind.Error)
            return
        }
        BiometricAuth.prompt(
            activity = activity,
            title = "Turn on fingerprint unlock",
            subtitle = "Confirm it's you",
            cipher = cipher,
            negativeText = "Cancel",
            onSuccess = { unlocked ->
                scope.launch {
                    val ok = container.walletService.enableBiometric(unlocked)
                    biometricBusy = false
                    toast.show(
                        if (ok) "Fingerprint unlock is on" else "Couldn't turn on fingerprint unlock",
                        if (ok) ToastKind.Success else ToastKind.Error,
                    )
                }
            },
            onFailure = { message ->
                biometricBusy = false
                if (message != null) toast.show(message, ToastKind.Error)
            },
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        DawnyTopBar(onBack = onBack, title = "Settings")
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            VSpace(8.dp)
            SettingsSection("Wallets") {
                SettingsRow(
                    icon = Icons.Rounded.AccountBalanceWallet,
                    title = "Manage wallets",
                    subtitle = "${wallets.size} ${if (wallets.size == 1) "wallet" else "wallets"}  ·  add, rename or remove",
                    onClick = onWallets,
                ) { Chevron() }
                if (wallet.kind != WalletKind.WATCH_ONLY) {
                    Hairline(Modifier.padding(start = 66.dp))
                    SettingsRow(
                        icon = Icons.Rounded.Key,
                        title = if (wallet.kind == WalletKind.HD) "Show recovery phrase" else "Show private key",
                        subtitle = "For ${wallet.name}  ·  needs your passcode",
                        onClick = onRevealSecret,
                    ) { Chevron() }
                }
            }
            VSpace(28.dp)
            SettingsSection("Security") {
                SettingsRow(
                    icon = Icons.Rounded.Verified,
                    title = "Token approvals",
                    subtitle = "See and revoke what sites can spend",
                    onClick = onApprovals,
                ) { Chevron() }
                Hairline(Modifier.padding(start = 66.dp))
                SettingsRow(
                    icon = Icons.Rounded.Fingerprint,
                    title = "Fingerprint unlock",
                    subtitle = if (biometricAvailable) "Unlock and approve with your fingerprint" else "No fingerprint set up on this phone",
                ) {
                    DawnySwitch(
                        checked = biometricEnabled,
                        onCheckedChange = { toggleBiometric(it) },
                        enabled = biometricAvailable && !biometricBusy,
                    )
                }
                Hairline(Modifier.padding(start = 66.dp))
                SettingsRow(
                    icon = Icons.Rounded.Password,
                    title = "Change passcode",
                    subtitle = "Re-encrypts your wallets with the new passcode",
                    onClick = onChangePin,
                )
                Hairline(Modifier.padding(start = 66.dp))
                SettingsRow(
                    icon = Icons.Rounded.Lock,
                    title = "Lock now",
                    subtitle = "Auto-locks after 1 minute in the background",
                    onClick = { container.session.lock() },
                )
            }
            VSpace(28.dp)
            SettingsSection("Transfers") {
                SettingsRow(
                    icon = Icons.Rounded.LocalGasStation,
                    title = "Free transfers",
                    subtitle = "Dawny pays the network fee when it can. The blockchain shows that Dawny paid",
                ) {
                    DawnySwitch(
                        checked = freeTransfers,
                        onCheckedChange = { scope.launch { container.settings.setFreeTransfers(it) } },
                    )
                }
            }
            VSpace(28.dp)
            SettingsSection("AI agent") {
                SettingsRow(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "Dawny Agent",
                    subtitle = agentCredits?.let { "${it.left} of ${it.limit} free messages left today" }
                        ?: "Free daily messages, sent through the mixnet",
                )
                Hairline(Modifier.padding(start = 66.dp))
                SettingsRow(
                    icon = Icons.Rounded.DeleteOutline,
                    title = "Delete all chats",
                    subtitle = if (chatCount == 0) "No saved chats" else "$chatCount saved on this phone",
                    onClick = {
                        if (chatCount > 0) scope.launch {
                            container.chats.deleteAll()
                            toast.show("Chats deleted", ToastKind.Info)
                        }
                    },
                )
            }
            VSpace(28.dp)
            SettingsSection("Appearance") {
                Column(Modifier.padding(16.dp)) {
                    Text("Theme", style = Dawny.type.bodyStrong, color = c.textPrimary)
                    VSpace(4.dp)
                    Text(
                        "Dark uses pure black, which looks sharper and saves battery on OLED screens.",
                        style = Dawny.type.caption,
                        color = c.textSecondary,
                    )
                    VSpace(14.dp)
                    SegmentedControl(
                        options = listOf("System", "Light", "Dark"),
                        icons = listOf(Icons.Rounded.BrightnessAuto, Icons.Rounded.LightMode, Icons.Rounded.DarkMode),
                        selected = modes.indexOf(themeMode),
                        onSelect = { index -> scope.launch { container.settings.setThemeMode(modes[index]) } },
                    )
                }
            }
            VSpace(28.dp)
            SettingsSection("About") {
                SettingsRow(
                    icon = Icons.Rounded.Hub,
                    title = "Network",
                    subtitle = "${network.displayName}  ·  chain ${network.chainId}",
                )
                Hairline(Modifier.padding(start = 66.dp))
                SettingsRow(
                    icon = Icons.Rounded.Shield,
                    title = "Network privacy",
                    subtitle = when (container.net.currentRoute()) {
                        Route.MIXNET -> "Routed through the Nym mixnet"
                        else -> "Waiting for the Nym mixnet"
                    },
                )
                Hairline(Modifier.padding(start = 66.dp))
                SettingsRow(
                    icon = Icons.Rounded.Policy,
                    title = "Privacy policy",
                    subtitle = "Opens in the Dawny browser, through the mixnet",
                    onClick = {
                        container.browserRequest.value = PRIVACY_POLICY_URL
                        onBack()
                    },
                    trailing = { Chevron() },
                )
                Hairline(Modifier.padding(start = 66.dp))
                SettingsRow(
                    icon = Icons.Rounded.Info,
                    title = "Version",
                    subtitle = BuildConfig.VERSION_NAME,
                )
            }
            VSpace(32.dp)
        }
    }
}

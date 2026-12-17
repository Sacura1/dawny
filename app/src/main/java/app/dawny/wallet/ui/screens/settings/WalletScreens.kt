package app.dawny.wallet.ui.screens.settings

import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Visibility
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.RevealedSecret
import app.dawny.wallet.core.WalletException
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.data.WalletKind
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DawnyScreen
import app.dawny.wallet.ui.components.DawnySheet
import app.dawny.wallet.ui.components.DawnyTextField
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.MiniIconButton
import app.dawny.wallet.ui.components.Notice
import app.dawny.wallet.ui.components.ScreenPadding
import app.dawny.wallet.ui.components.SecureContent
import app.dawny.wallet.ui.components.Skeleton
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.WalletAvatar
import app.dawny.wallet.ui.components.hapticTick
import app.dawny.wallet.ui.theme.Dawny
import kotlinx.coroutines.launch

@Composable
fun WalletsScreen(container: AppContainer, onBack: () -> Unit, onAdd: () -> Unit) {
    val c = Dawny.colors
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val wallets by container.wallets.wallets.collectAsStateWithLifecycle()
    val selectedId by container.settings.selectedWalletId.collectAsStateWithLifecycle(initialValue = null)
    var renaming by remember { mutableStateOf<WalletAccount?>(null) }
    var removing by remember { mutableStateOf<WalletAccount?>(null) }

    DawnyScreen(
        onBack = onBack,
        title = "Wallets",
        bottomBar = { DawnyButton("Add wallet", onClick = onAdd, icon = Icons.Rounded.Add) },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            DawnyCard(padding = PaddingValues(0.dp)) {
                wallets.forEachIndexed { index, w ->
                    if (index > 0) Hairline(Modifier.padding(start = 70.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { scope.launch { container.walletService.selectWallet(w.id) } }
                            .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WalletAvatar(w.name, w.address, size = 40.dp)
                        HSpace(14.dp)
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(w.name, style = Dawny.type.bodyStrong, color = c.textPrimary)
                                if (w.id == (selectedId ?: wallets.firstOrNull()?.id)) {
                                    HSpace(8.dp)
                                    Text(
                                        "Active",
                                        style = Dawny.type.caption,
                                        color = c.brand,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(c.brandSoft)
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                EthAddress.short(w.address) + "  ·  " + when (w.kind) {
                                    WalletKind.HD -> "Account ${(w.derivationIndex ?: 0) + 1}"
                                    WalletKind.PRIVATE_KEY -> "Imported key"
                                    WalletKind.WATCH_ONLY -> "Watch only"
                                },
                                style = Dawny.type.caption,
                                color = c.textSecondary,
                            )
                        }
                        MiniIconButton(Icons.Rounded.Edit, "Rename") { renaming = w }
                        if (wallets.size > 1) {
                            HSpace(6.dp)
                            MiniIconButton(Icons.Rounded.DeleteOutline, "Remove") { removing = w }
                        }
                    }
                }
            }
            VSpace(16.dp)
            Text(
                "Accounts from the same recovery phrase share one backup. Imported keys need their own.",
                style = Dawny.type.caption,
                color = c.textTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }

    renaming?.let { w ->
        var name by remember(w.id) { mutableStateOf(w.name) }
        DawnySheet(onDismiss = { renaming = null }, title = "Rename wallet") {
            Column(Modifier.padding(horizontal = ScreenPadding)) {
                DawnyTextField(value = name, onValueChange = { name = it.take(32) }, placeholder = "Wallet name")
                VSpace(16.dp)
                DawnyButton("Save", enabled = name.isNotBlank(), onClick = {
                    scope.launch {
                        container.walletService.renameWallet(w.id, name)
                        renaming = null
                    }
                })
            }
        }
    }

    removing?.let { w ->
        DawnySheet(onDismiss = { removing = null }, title = "Remove ${w.name}?") {
            Column(Modifier.padding(horizontal = ScreenPadding)) {
                Text(
                    if (w.kind == WalletKind.PRIVATE_KEY) {
                        "Its private key will be deleted from this phone. You can only get this wallet back with a copy of that key."
                    } else {
                        "This account is hidden from Dawny. You can add it back any time from the same recovery phrase."
                    },
                    style = Dawny.type.body,
                    color = c.textSecondary,
                )
                VSpace(20.dp)
                DawnyButton("Remove wallet", kind = ButtonKind.Destructive, onClick = {
                    scope.launch {
                        try {
                            container.walletService.removeWallet(w.id)
                            toast.show("${w.name} removed", ToastKind.Info)
                        } catch (e: WalletException) {
                            toast.show(e.message ?: "Couldn't remove wallet", ToastKind.Error)
                        }
                        removing = null
                    }
                })
                VSpace(8.dp)
                DawnyButton("Cancel", kind = ButtonKind.Ghost, onClick = { removing = null })
            }
        }
    }
}

@Composable
fun AddWalletScreen(
    container: AppContainer,
    current: WalletAccount?,
    onBack: () -> Unit,
    onImport: () -> Unit,
    onNewPhrase: () -> Unit,
    onAdded: () -> Unit,
) {
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val wallets by container.wallets.wallets.collectAsStateWithLifecycle()
    val hasPhrase = wallets.any { it.kind == WalletKind.HD }
    var busy by remember { mutableStateOf(false) }

    DawnyScreen(onBack = onBack, title = "Add wallet") {
        Column {
            VSpace(8.dp)
            if (hasPhrase) {
                OptionCard(
                    icon = Icons.Rounded.Add,
                    title = "New account",
                    body = "Create another address from your existing recovery phrase. No new backup needed.",
                    busy = busy,
                ) {
                    busy = true
                    scope.launch {
                        try {
                            val account = container.walletService.addDerivedAccount(current)
                            toast.show("${account.name} created")
                            onAdded()
                        } catch (e: WalletException) {
                            toast.show(e.message ?: "Couldn't add account", ToastKind.Error)
                        } finally {
                            busy = false
                        }
                    }
                }
                VSpace(12.dp)
            }
            OptionCard(
                icon = Icons.Rounded.Key,
                title = "New recovery phrase",
                body = "A separate wallet with its own 12 words, unlinked from your other wallets. You'll back it up next.",
                onClick = onNewPhrase,
            )
            VSpace(12.dp)
            OptionCard(
                icon = Icons.Rounded.Download,
                title = "Import a wallet",
                body = "Bring in another wallet with its 12 or 24-word recovery phrase or a private key.",
                onClick = onImport,
            )
        }
    }
}

@Composable
private fun OptionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = !busy,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(c.brandSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = c.brand, modifier = Modifier.size(22.dp))
        }
        HSpace(14.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = Dawny.type.bodyStrong, color = c.textPrimary)
            VSpace(2.dp)
            Text(body, style = Dawny.type.caption, color = c.textSecondary)
        }
        HSpace(8.dp)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.textTertiary)
    }
}

/** Shows a wallet's recovery phrase or private key, after the passcode was confirmed. */
@Composable
fun RevealSecretScreen(container: AppContainer, wallet: WalletAccount, onBack: () -> Unit) {
    SecureContent()
    val c = Dawny.colors
    val view = LocalView.current
    var secret by remember { mutableStateOf<RevealedSecret?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var revealed by remember { mutableStateOf(false) }
    val blur by animateDpAsState(if (revealed) 0.dp else 14.dp, tween(420), label = "secretBlur")
    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    LaunchedEffect(wallet.id) {
        secret = try {
            container.walletService.revealSecret(wallet)
        } catch (e: Exception) {
            error = e.message
            null
        }
    }

    val isPhrase = wallet.kind == WalletKind.HD
    DawnyScreen(onBack = onBack, title = wallet.name, bottomBar = { DawnyButton("Done", onClick = onBack) }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            Text(
                if (isPhrase) "Recovery phrase" else "Private key",
                style = Dawny.type.headline,
                color = c.textPrimary,
            )
            VSpace(8.dp)
            Text(
                if (isPhrase) {
                    "These words restore every account made from this phrase, on any wallet app. Keep them offline."
                } else {
                    "This key controls ${EthAddress.short(wallet.address)}. Anyone with it can take the funds."
                },
                style = Dawny.type.body,
                color = c.textSecondary,
            )
            VSpace(24.dp)
            error?.let { Notice(text = it, kind = ToastKind.Error) }
            Box {
                DawnyCard(
                    padding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
                    modifier = if (canBlur) Modifier.blur(blur) else Modifier,
                ) {
                    when (val s = secret) {
                        null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            repeat(4) { Skeleton(width = 260.dp, height = 16.dp) }
                        }
                        is RevealedSecret.Phrase -> {
                            val half = (s.words.size + 1) / 2
                            Row(Modifier.fillMaxWidth()) {
                                listOf(0 until half, half until s.words.size).forEach { range ->
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                        range.forEach { i ->
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    "${i + 1}".padStart(2, ' '),
                                                    style = Dawny.type.monoSmall,
                                                    color = c.textTertiary,
                                                    modifier = Modifier.width(26.dp),
                                                )
                                                Text(s.words[i], style = Dawny.type.mono, color = c.textPrimary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        is RevealedSecret.Key -> Text(
                            s.hex.chunked(22).joinToString("\n"),
                            style = Dawny.type.mono,
                            color = c.textPrimary,
                        )
                    }
                }
                if (!revealed && secret != null) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (canBlur) c.background.copy(alpha = 0.35f) else c.surface)
                            .border(1.dp, c.border, RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                            ) {
                                view.hapticTick()
                                revealed = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(c.surfaceRaised),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.Visibility, null, tint = c.textPrimary, modifier = Modifier.size(22.dp))
                            }
                            VSpace(12.dp)
                            Text("Tap to reveal", style = Dawny.type.bodyStrong, color = c.textPrimary)
                            VSpace(4.dp)
                            Text("Make sure no one is watching", style = Dawny.type.caption, color = c.textSecondary)
                        }
                    }
                }
            }
            VSpace(16.dp)
            Notice(
                text = "Never share this. Dawny, and anyone legitimate, will never ask for it.",
                icon = Icons.Rounded.WarningAmber,
            )
            VSpace(24.dp)
        }
    }
}

@Composable
fun AgentSettingsScreen(container: AppContainer, onBack: () -> Unit) {
    val c = Dawny.colors
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val keySet by container.settings.agentKeySet.collectAsStateWithLifecycle(initialValue = false)
    val savedModel by container.settings.agentModel.collectAsStateWithLifecycle(initialValue = "")
    var key by remember { mutableStateOf("") }
    var model by remember(savedModel) { mutableStateOf(savedModel) }
    var busy by remember { mutableStateOf(false) }

    DawnyScreen(
        onBack = onBack,
        title = "AI agent",
        bottomBar = {
            DawnyButton(
                if (keySet && key.isBlank()) "Save model" else "Save",
                enabled = !busy && (key.trim().length >= 20 || (keySet && model.isNotBlank())),
                loading = busy,
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            if (key.isNotBlank()) {
                                container.walletService.setApiKey(OPENAI_KEY, key.trim())
                                container.settings.setAgentKeySet(true)
                            }
                            container.settings.setAgentModel(model)
                            toast.show("Agent settings saved")
                            onBack()
                        } catch (e: Exception) {
                            toast.show(e.message ?: "Couldn't save", ToastKind.Error)
                        } finally {
                            busy = false
                        }
                    }
                },
            )
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(c.brandSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = c.brand, modifier = Modifier.size(22.dp))
                }
                HSpace(14.dp)
                Column {
                    Text("OpenAI", style = Dawny.type.title, color = c.textPrimary)
                    Text(
                        if (keySet) "Connected" else "Not connected",
                        style = Dawny.type.caption,
                        color = if (keySet) c.success else c.textSecondary,
                    )
                }
            }
            VSpace(20.dp)
            DawnyTextField(
                value = key,
                onValueChange = { key = it.trim() },
                label = if (keySet) "Replace API key" else "API key",
                placeholder = if (keySet) "Key saved. Paste a new one to replace it." else "sk-…",
                mono = true,
                keyboardType = KeyboardType.Password,
            )
            VSpace(16.dp)
            DawnyTextField(
                value = model,
                onValueChange = { model = it.trim() },
                label = "Model",
                placeholder = app.dawny.wallet.data.DEFAULT_AGENT_MODEL,
                mono = true,
            )
            VSpace(20.dp)
            DawnyCard(padding = PaddingValues(18.dp)) {
                Text("How the agent handles your data", style = Dawny.type.bodyStrong, color = c.textPrimary)
                VSpace(10.dp)
                listOf(
                    "Your key is encrypted in the same vault as your wallets.",
                    "Addresses in your messages are swapped for placeholders before anything is sent to OpenAI.",
                    "The agent can only draft a transfer. You review every detail and approve it with your passcode.",
                    "Requests to OpenAI go through Dawny's network layer and appear in the Privacy ledger.",
                ).forEach { line ->
                    Row(Modifier.padding(vertical = 5.dp)) {
                        Box(
                            Modifier
                                .padding(top = 7.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(c.brand),
                        )
                        HSpace(10.dp)
                        Text(line, style = Dawny.type.bodySmall, color = c.textSecondary)
                    }
                }
            }
            if (keySet) {
                VSpace(16.dp)
                DawnyButton("Disconnect OpenAI", kind = ButtonKind.Destructive, icon = Icons.Rounded.Key, onClick = {
                    scope.launch {
                        container.walletService.setApiKey(OPENAI_KEY, null)
                        container.settings.setAgentKeySet(false)
                        toast.show("OpenAI disconnected", ToastKind.Info)
                    }
                })
            }
            VSpace(24.dp)
        }
    }
}

const val OPENAI_KEY = "openai"

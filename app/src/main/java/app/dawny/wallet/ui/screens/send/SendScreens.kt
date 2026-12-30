package app.dawny.wallet.ui.screens.send

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.QrCodeScanner
import app.dawny.wallet.core.chain.PaymentUri
import app.dawny.wallet.ui.components.QrScannerDialog
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.SendPhase
import app.dawny.wallet.core.TransferDraft
import app.dawny.wallet.core.WalletException
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.data.Holding
import app.dawny.wallet.data.Token
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DawnyScreen
import app.dawny.wallet.ui.components.DawnySheet
import app.dawny.wallet.ui.components.DawnyTextField
import app.dawny.wallet.ui.components.DetailRow
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.MiniIconButton
import app.dawny.wallet.ui.components.Notice
import app.dawny.wallet.ui.components.PillAction
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.TokenLogo
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.WalletAvatar
import app.dawny.wallet.ui.components.hapticConfirm
import app.dawny.wallet.ui.components.hapticReject
import app.dawny.wallet.ui.components.pressScale
import app.dawny.wallet.ui.screens.token.TokenPickRow
import app.dawny.wallet.ui.theme.Dawny
import java.math.BigDecimal
import kotlinx.coroutines.launch

/** Values the agent (or a token screen) passes in to pre-fill the send form. */
data class SendPrefill(
    val tokenKey: String?,
    val recipient: String? = null,
    val amount: String? = null,
    val viaAgent: Boolean = false,
    /** The agent's transfer card this send started from. */
    val agentDraftId: String? = null,
)

@Composable
fun SendScreen(
    container: AppContainer,
    wallet: WalletAccount,
    network: ChainNetwork,
    prefill: SendPrefill,
    onBack: () -> Unit,
    onReview: () -> Unit,
) {
    val c = Dawny.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val portfolio by remember(wallet.address, network) { container.portfolio.state(wallet.address, network) }
        .collectAsStateWithLifecycle()
    val wallets by container.wallets.wallets.collectAsStateWithLifecycle()
    val tokens = remember(network) { container.tokens.tokensFor(network) }

    var tokenKey by remember { mutableStateOf(prefill.tokenKey ?: tokens.first().key) }
    var recipient by remember { mutableStateOf(prefill.recipient ?: "") }
    var amountText by remember { mutableStateOf(prefill.amount ?: "") }
    var pickerOpen by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    val toast = LocalToast.current
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { if (!portfolio.loaded) container.portfolio.refresh(wallet.address, network) }

    val token = tokens.firstOrNull { it.key == tokenKey } ?: tokens.first()
    LaunchedEffect(wallet.address, token.key) { container.transfers.prepare(wallet, network, token) }
    val holding = portfolio.holding(token.key)
    val balance = holding?.raw
    val amount = Units.parse(amountText, token.decimals)
    val recipientTrim = recipient.trim()
    val recipientValid = EthAddress.isValid(recipientTrim)
    val recipientError = when {
        recipientTrim.isEmpty() -> null
        recipientTrim.length < 42 -> null
        !recipientTrim.startsWith("0x") || recipientTrim.length != 42 -> "An address is 0x followed by 40 characters"
        !recipientValid -> "The checksum doesn't match. Check the capital letters for typos."
        else -> null
    }
    val amountError = when {
        amountText.isBlank() -> null
        amount == null -> "Enter a valid amount"
        amount.signum() == 0 -> "Enter an amount above zero"
        balance != null && amount > balance -> "More than your ${token.symbol} balance"
        else -> null
    }
    val usd = if (amount != null && holding?.price != null) Units.toDecimal(amount, token.decimals).multiply(holding.price.usd) else null
    val selfSend = recipientValid && recipientTrim.equals(wallet.address, ignoreCase = true)
    val canContinue = recipientValid && amount != null && amount.signum() > 0 && amountError == null && !busy

    DawnyScreen(
        onBack = onBack,
        title = "Send",
        bottomBar = {
            error?.let {
                Notice(text = it, kind = ToastKind.Error)
                VSpace(12.dp)
            }
            DawnyButton(
                "Review",
                enabled = canContinue,
                loading = busy,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            container.transfers.quote(
                                TransferDraft(
                                    wallet = wallet,
                                    network = network,
                                    token = token,
                                    recipient = EthAddress.toChecksum(recipientTrim),
                                    amount = amount!!,
                                    viaAgent = prefill.viaAgent,
                                    agentDraftId = prefill.agentDraftId,
                                ),
                            )
                            onReview()
                        } catch (e: WalletException) {
                            error = e.message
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
            if (prefill.viaAgent) {
                Notice(text = "Drafted by Dawny Agent. Check every detail before you continue.", icon = Icons.Rounded.AutoAwesome)
                VSpace(16.dp)
            }
            Text("Asset", style = Dawny.type.label, color = c.textSecondary, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            TokenSelector(token, holding) { pickerOpen = true }
            VSpace(20.dp)
            DawnyTextField(
                value = recipient,
                onValueChange = { recipient = it.trim() },
                label = "To",
                placeholder = "0x address",
                mono = true,
                error = recipientError,
                trailing = {
                    if (recipient.isEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MiniIconButton(Icons.Rounded.QrCodeScanner, "Scan QR code") { scanning = true }
                            HSpace(6.dp)
                            PillAction("Paste", icon = Icons.Rounded.ContentPaste, onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.let { pasted ->
                                    recipient = PaymentUri.parse(pasted)?.recipient ?: pasted
                                }
                            })
                        }
                    } else {
                        MiniIconButton(Icons.Rounded.Close, "Clear") { recipient = "" }
                    }
                },
            )
            if (scanning) {
                QrScannerDialog(
                    title = "Scan an address",
                    hint = "Point the camera at a wallet address or payment QR code",
                    accept = { PaymentUri.parse(it) != null },
                    onResult = { text ->
                        scanning = false
                        val request = PaymentUri.parse(text) ?: return@QrScannerDialog
                        if (request.chainId != null && request.chainId != network.chainId) {
                            toast.show("That code is for another network (chain ${request.chainId}). Only the address was used.", ToastKind.Info)
                        }
                        recipient = request.recipient
                        val asset = if (request.tokenContract == null) {
                            tokens.firstOrNull { it.isNative }
                        } else {
                            tokens.firstOrNull { it.address.equals(request.tokenContract, ignoreCase = true) }
                        }
                        if (asset != null && (request.chainId == null || request.chainId == network.chainId)) {
                            tokenKey = asset.key
                            request.amountRaw?.takeIf { it.signum() > 0 }?.let {
                                amountText = Units.toDecimal(it, asset.decimals).stripTrailingZeros().toPlainString()
                            }
                        } else if (request.tokenContract != null) {
                            toast.show("That code asks for a token Dawny isn't tracking. Import it first to send it.", ToastKind.Info)
                        }
                    },
                    onDismiss = { scanning = false },
                )
            }
            val others = wallets.filter { it.id != wallet.id }
            if (others.isNotEmpty() && recipient.isEmpty()) {
                VSpace(10.dp)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    others.forEach { w ->
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .border(1.dp, c.border, CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { recipient = w.address }
                                .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            WalletAvatar(w.name, w.address, size = 22.dp)
                            HSpace(8.dp)
                            Text(w.name, style = Dawny.type.label, color = c.textPrimary)
                        }
                    }
                }
            }
            if (selfSend) {
                VSpace(10.dp)
                Notice(text = "This is the wallet you're sending from.", icon = Icons.Rounded.WarningAmber)
            }
            VSpace(24.dp)
            AmountInput(
                text = amountText,
                symbol = token.symbol,
                onChange = { amountText = it },
                error = amountError,
                usd = usd,
                balance = holding,
                onMax = {
                    scope.launch {
                        if (token.isNative) {
                            val max = runCatching { container.transfers.maxNative(wallet, network) }.getOrNull()
                            if (max != null) amountText = Units.plain(max, token.decimals)
                        } else if (balance != null) {
                            amountText = Units.plain(balance, token.decimals)
                        }
                    }
                },
            )
            VSpace(24.dp)
        }
    }

    if (pickerOpen) {
        DawnySheet(onDismiss = { pickerOpen = false }, title = "Choose asset") {
            tokens.forEach { t ->
                val h = portfolio.holding(t.key)
                TokenPickRow(
                    token = t,
                    subtitle = t.name,
                    trailing = h?.let { Units.amount(it.amount) },
                    selected = t.key == token.key,
                ) {
                    tokenKey = t.key
                    amountText = ""
                    pickerOpen = false
                }
            }
        }
    }
}

@Composable
private fun TokenSelector(token: Token, holding: Holding?, onClick: () -> Unit) {
    val c = Dawny.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .pressScale(interaction, 0.98f)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TokenLogo(token, size = 36.dp)
        HSpace(12.dp)
        Column(Modifier.weight(1f)) {
            Text(token.symbol, style = Dawny.type.bodyStrong, color = c.textPrimary)
            Text(
                holding?.let { "Balance ${Units.amount(it.amount)}" } ?: "Loading balance",
                style = Dawny.type.caption,
                color = c.textSecondary,
            )
        }
        Icon(Icons.Rounded.KeyboardArrowDown, null, tint = c.textSecondary)
    }
}

@Composable
private fun AmountInput(
    text: String,
    symbol: String,
    onChange: (String) -> Unit,
    error: String?,
    usd: BigDecimal?,
    balance: Holding?,
    onMax: () -> Unit,
) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(1.dp, if (error != null) c.error else c.border, shape)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Amount", style = Dawny.type.label, color = c.textSecondary, modifier = Modifier.weight(1f))
            PillAction("Max", onClick = onMax)
        }
        VSpace(8.dp)
        Row(verticalAlignment = Alignment.Bottom) {
            BasicTextField(
                value = text,
                onValueChange = { input -> onChange(input.replace(',', '.').filter { it.isDigit() || it == '.' }) },
                singleLine = true,
                textStyle = Dawny.type.display.copy(color = c.textPrimary, fontSize = 38.sp),
                cursorBrush = SolidColor(c.brand),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) Text("0", style = Dawny.type.display.copy(fontSize = 38.sp), color = c.textTertiary)
                        inner()
                    }
                },
            )
            HSpace(8.dp)
            Text(symbol, style = Dawny.type.title, color = c.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
        }
        VSpace(6.dp)
        Text(
            error ?: usd?.let { "≈ ${Units.usd(it)}" } ?: balance?.let { "Available ${Units.amount(it.amount)} $symbol" } ?: " ",
            style = Dawny.type.caption,
            color = if (error != null) c.error else c.textSecondary,
        )
    }
}

@Composable
fun ReviewScreen(container: AppContainer, onBack: () -> Unit, onConfirm: () -> Unit) {
    val c = Dawny.colors
    val quote = container.transfers.quote
    if (quote == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val draft = quote.draft
    val network = draft.network
    val portfolio by remember(draft.wallet.address, network) { container.portfolio.state(draft.wallet.address, network) }
        .collectAsStateWithLifecycle()
    val tokenPrice = portfolio.holding(draft.token.key)?.price
    val nativePrice = portfolio.holding(Token.native(network).key)?.price
    val amountDec = Units.toDecimal(draft.amount, draft.token.decimals)
    val feeDec = Units.toDecimal(quote.fee, 18)
    val route = container.net.currentRoute()

    DawnyScreen(
        onBack = onBack,
        title = "Review",
        bottomBar = {
            DawnyButton(if (draft.revoke != null) "Confirm and revoke" else "Confirm and send", onClick = onConfirm)
            VSpace(8.dp)
            DawnyButton("Cancel", onClick = onBack, kind = ButtonKind.Ghost)
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(12.dp)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                TokenLogo(draft.token, size = 56.dp)
                VSpace(14.dp)
                Text(if (draft.revoke != null) "You're revoking" else "You're sending", style = Dawny.type.label, color = c.textSecondary)
                VSpace(6.dp)
                Text(
                    if (draft.revoke != null) "${draft.token.symbol} approval" else "${Units.amount(amountDec)} ${draft.token.symbol}",
                    style = Dawny.type.headline,
                    color = c.textPrimary,
                    textAlign = TextAlign.Center,
                )
                tokenPrice?.takeIf { draft.revoke == null }?.let {
                    VSpace(4.dp)
                    Text("≈ ${Units.usd(amountDec.multiply(it.usd))}", style = Dawny.type.body, color = c.textSecondary)
                }
            }
            VSpace(24.dp)
            DawnyCard(padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                DetailRow("From", draft.wallet.name)
                Hairline()
                draft.revoke?.site?.let {
                    DetailRow("Site", it)
                    Hairline()
                }
                DetailRow(if (draft.revoke != null) "Contract" else "To", EthAddress.short(draft.recipient, 10, 8), mono = true)
                Hairline()
                DetailRow("Network", network.displayName)
                Hairline()
                if (quote.sponsored) {
                    DetailRow("Network fee", "Free, paid by Dawny")
                } else {
                    DetailRow(
                        "Network fee",
                        "${Units.amount(feeDec)} ${network.symbol}" + (nativePrice?.let { "  ·  ${Units.usd(feeDec.multiply(it.usd))}" } ?: ""),
                    )
                    Hairline()
                    DetailRow("Gas price", Units.gwei(quote.gasPrice))
                }
                if (draft.token.isNative) {
                    Hairline()
                    DetailRow("Total", "${Units.amount(amountDec + feeDec)} ${network.symbol}")
                }
            }
            VSpace(16.dp)
            Notice(
                text = when (route) {
                    Route.MIXNET -> "This transaction will be broadcast through the Nym mixnet."
                    else -> "The Nym mixnet isn't connected yet. This transaction waits for it and is never sent another way."
                },
                kind = if (route == Route.MIXNET) ToastKind.Success else ToastKind.Info,
                icon = Icons.Rounded.Shield,
            )
            VSpace(10.dp)
            Text(
                if (draft.revoke != null) "This contract won't be able to spend your ${draft.token.symbol} unless you approve it again."
                else "Transactions can't be reversed. Make sure the address is correct.",
                style = Dawny.type.caption,
                color = c.textTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            VSpace(16.dp)
        }
    }
}

/** Pending, success and failure in one screen, driven by the transfer's live phase. */
@Composable
fun TxStatusScreen(
    container: AppContainer,
    onDone: () -> Unit,
    onTryAgain: () -> Unit,
    onDetails: (String) -> Unit,
    onExplore: (String) -> Unit,
) {
    val c = Dawny.colors
    val context = LocalContext.current
    val toast = LocalToast.current
    val view = LocalView.current
    val phase by container.transfers.phase.collectAsStateWithLifecycle()
    val current = phase ?: run {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    val finished = current is SendPhase.Confirmed || current is SendPhase.Failed
    BackHandler { if (finished) onDone() }

    LaunchedEffect(current::class) {
        when (current) {
            is SendPhase.Confirmed -> view.hapticConfirm()
            is SendPhase.Failed -> view.hapticReject()
            else -> Unit
        }
    }

    val quote = current.quote
    val draft = quote.draft
    val amountText = "${Units.amount(draft.amount, draft.token.decimals)} ${draft.token.symbol}"
    val hash = when (current) {
        is SendPhase.Pending -> current.hash
        is SendPhase.Confirmed -> current.hash
        is SendPhase.Failed -> current.hash
        else -> null
    }

    DawnyScreen(
        bottomBar = {
            when (current) {
                is SendPhase.Confirmed -> {
                    DawnyButton("Done", onClick = onDone)
                    VSpace(8.dp)
                    DawnyButton("View details", onClick = { onDetails(current.hash) }, kind = ButtonKind.Ghost)
                }
                is SendPhase.Failed -> {
                    DawnyButton("Try again", onClick = onTryAgain)
                    VSpace(8.dp)
                    DawnyButton("Close", onClick = onDone, kind = ButtonKind.Ghost)
                }
                else -> DawnyButton("Continue in background", onClick = onDone, kind = ButtonKind.Secondary)
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.8f))
            StatusBadge(current)
            VSpace(28.dp)
            AnimatedContent(
                targetState = current::class,
                transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(160)) },
                label = "statusTitle",
            ) { _ ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when (current) {
                            is SendPhase.Signing -> "Signing"
                            is SendPhase.Broadcasting -> "Broadcasting"
                            is SendPhase.Pending -> if (current.answered) "Confirming" else "Still checking"
                            is SendPhase.Confirmed -> if (draft.revoke != null) "Revoked" else "Sent"
                            is SendPhase.Failed -> if (draft.revoke != null) "Not revoked" else "Transfer failed"
                        },
                        style = Dawny.type.headline,
                        color = c.textPrimary,
                    )
                    VSpace(10.dp)
                    Text(
                        when (current) {
                            is SendPhase.Confirmed ->
                                if (draft.revoke != null) "${EthAddress.short(draft.recipient)} can no longer spend your ${draft.token.symbol}."
                                else "$amountText is on its way to ${EthAddress.short(draft.recipient)}."
                            is SendPhase.Failed -> current.message
                            is SendPhase.Pending ->
                                if (current.answered) "Waiting for ${draft.network.displayName} to include your transaction. This usually takes a few seconds."
                                else "The connection dropped before ${draft.network.displayName} answered, so your transaction may have gone through. Dawny keeps checking. Don't send it again until this settles."
                            else -> if (draft.revoke != null) "Revoking the ${draft.token.symbol} approval" else "Sending $amountText to ${EthAddress.short(draft.recipient)}"
                        },
                        style = Dawny.type.body,
                        color = if (current is SendPhase.Failed) c.error else c.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
            VSpace(28.dp)
            StepList(current)
            if (hash != null) {
                VSpace(20.dp)
                Row(
                    Modifier
                        .clip(CircleShape)
                        .border(1.dp, c.border, CircleShape)
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(EthAddress.short(hash, 10, 8), style = Dawny.type.monoSmall, color = c.textSecondary)
                    HSpace(8.dp)
                    MiniIconButton(Icons.Rounded.ContentCopy, "Copy hash") {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Transaction hash", hash))
                        toast.show("Transaction hash copied")
                    }
                    HSpace(4.dp)
                    MiniIconButton(Icons.AutoMirrored.Rounded.OpenInNew, "Open in explorer") {
                        onExplore(draft.network.txUrl(hash))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatusBadge(phase: SendPhase) {
    val c = Dawny.colors
    val size = 112.dp
    val done = phase is SendPhase.Confirmed
    val failed = phase is SendPhase.Failed
    val transition = rememberInfiniteTransition(label = "spin")
    val angle by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "angle")
    val pulse by transition.animateFloat(0.92f, 1.06f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    val pop = remember { Animatable(0.6f) }
    LaunchedEffect(done, failed) {
        if (done || failed) {
            pop.snapTo(0.6f)
            pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 380f))
        }
    }
    val ringColor = when {
        done -> c.success
        failed -> c.error
        else -> c.brand
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size).scale(if (done || failed) pop.value else 1f)) {
            val stroke = 5.dp.toPx()
            val radius = this.size.minDimension / 2 - stroke
            if (done || failed) {
                drawCircle(ringColor.copy(alpha = 0.14f), radius = radius + stroke)
                drawCircle(ringColor, radius = radius, style = Stroke(stroke))
            } else {
                drawCircle(c.border, radius = radius, style = Stroke(stroke))
                drawArc(
                    brush = Brush.sweepGradient(listOf(c.brand.copy(alpha = 0f), c.brand), center = center),
                    startAngle = angle,
                    sweepAngle = 280f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                drawCircle(c.brand.copy(alpha = 0.10f), radius = radius * 0.62f * pulse)
            }
        }
        when {
            done -> Icon(Icons.Rounded.Check, null, tint = c.success, modifier = Modifier.size(52.dp).scale(pop.value))
            failed -> Icon(Icons.Rounded.Close, null, tint = c.error, modifier = Modifier.size(52.dp).scale(pop.value))
            else -> Icon(Icons.Rounded.Shield, null, tint = c.brand, modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
private fun StepList(phase: SendPhase) {
    val c = Dawny.colors
    val stage = when (phase) {
        is SendPhase.Signing -> 0
        is SendPhase.Broadcasting -> 1
        is SendPhase.Pending -> if (phase.answered) 2 else 1
        is SendPhase.Confirmed -> 3
        is SendPhase.Failed -> if (phase.hash == null) -1 else 2
    }
    val steps = listOf("Signed on this device", "Broadcast to the network", "Confirmed on chain")
    DawnyCard(padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
        steps.forEachIndexed { i, label ->
            val state = when {
                phase is SendPhase.Failed && (i == stage || (stage == -1 && i == 0)) -> 3
                i < stage -> 2
                i == stage -> 1
                else -> 0
            }
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(
                            when (state) {
                                2 -> c.success
                                3 -> c.error
                                1 -> c.brandSoft
                                else -> c.surfaceRaised
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    when (state) {
                        2 -> Icon(Icons.Rounded.Check, null, tint = c.background, modifier = Modifier.size(14.dp))
                        3 -> Icon(Icons.Rounded.Close, null, tint = c.background, modifier = Modifier.size(14.dp))
                        1 -> Box(Modifier.size(8.dp).clip(CircleShape).background(c.brand))
                        else -> Unit
                    }
                }
                HSpace(12.dp)
                Text(
                    label,
                    style = Dawny.type.bodySmall,
                    color = if (state == 0) c.textTertiary else c.textPrimary,
                )
            }
        }
    }
}

package app.dawny.wallet.ui.screens.agent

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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.agent.AddressRedactor
import app.dawny.wallet.core.agent.AgentException
import app.dawny.wallet.core.agent.AgentRole
import app.dawny.wallet.core.agent.AgentTransferRequest
import app.dawny.wallet.core.agent.AgentTurn
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.data.Token
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.IconCircleButton
import app.dawny.wallet.ui.components.TabHeader
import app.dawny.wallet.ui.components.TokenLogo
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.screens.main.MainActions
import app.dawny.wallet.ui.screens.send.SendPrefill
import app.dawny.wallet.ui.screens.settings.OPENAI_KEY
import app.dawny.wallet.ui.theme.Dawny
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

sealed interface ChatItem {
    data class User(val text: String) : ChatItem
    data class Assistant(val text: String) : ChatItem
    data class Draft(
        val token: Token,
        val amountText: String,
        val recipient: String,
        val recipientLabel: String,
        val network: ChainNetwork,
        var dismissed: Boolean = false,
    ) : ChatItem
    data class Problem(val text: String) : ChatItem
}

class AgentViewModel(private val container: AppContainer) : ViewModel() {
    val items = mutableStateListOf<ChatItem>()
    var busy by mutableStateOf(false)
        private set
    private val redactor = AddressRedactor()
    private val turns = mutableListOf<AgentTurn>()

    fun clear() {
        items.clear()
        turns.clear()
    }

    fun send(text: String, wallet: WalletAccount, network: ChainNetwork) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || busy) return
        items.add(ChatItem.User(trimmed))
        turns.add(AgentTurn(AgentRole.USER, redactor.redact(trimmed)))
        busy = true
        viewModelScope.launch {
            try {
                val key = container.walletService.apiKey(OPENAI_KEY)
                    ?: throw AgentException("Connect OpenAI in Settings to use the agent.")
                val model = container.settings.agentModel.first()
                val reply = container.agent.reply(key, model, systemPrompt(wallet, network), turns)
                reply.text?.let { answer ->
                    turns.add(AgentTurn(AgentRole.ASSISTANT, answer))
                    items.add(ChatItem.Assistant(redactor.restore(answer)))
                }
                reply.transfer?.let { request ->
                    when (val result = resolve(request, wallet, network)) {
                        is ChatItem.Draft -> {
                            items.add(result)
                            turns.add(
                                AgentTurn(
                                    AgentRole.ASSISTANT,
                                    "Drafted a transfer of ${result.amountText} ${result.token.symbol} to ${request.recipient}. " +
                                        "The user will review and approve it in the app.",
                                ),
                            )
                        }
                        is ChatItem.Problem -> {
                            items.add(result)
                            turns.add(AgentTurn(AgentRole.ASSISTANT, "I couldn't prepare that transfer: ${result.text}"))
                        }
                        else -> Unit
                    }
                }
            } catch (e: AgentException) {
                items.add(ChatItem.Problem(e.message ?: "The agent couldn't answer"))
            } catch (e: Exception) {
                items.add(ChatItem.Problem(e.message ?: "The agent couldn't answer"))
            } finally {
                busy = false
            }
        }
    }

    private suspend fun resolve(request: AgentTransferRequest, wallet: WalletAccount, network: ChainNetwork): ChatItem {
        val token = container.tokens.findBySymbol(network, request.token)
            ?: return ChatItem.Problem("${request.token} isn't in your token list on ${network.displayName}.")

        val wallets = container.wallets.wallets.value
        val placeholder = redactor.address(request.recipient)
        val own = wallets.firstOrNull { it.name.equals(request.recipient.trim(), ignoreCase = true) }
        val recipient = placeholder ?: own?.address
            ?: request.recipient.takeIf { EthAddress.isValid(it) }
            ?: return ChatItem.Problem("I need a full 0x address or the name of one of your wallets as the recipient.")
        if (!EthAddress.isValid(recipient)) return ChatItem.Problem("The recipient address isn't valid.")
        val checksum = EthAddress.toChecksum(recipient)
        val label = wallets.firstOrNull { it.address.equals(checksum, ignoreCase = true) }?.name ?: EthAddress.short(checksum)

        val amountText = if (request.amount.trim().equals("max", ignoreCase = true)) {
            val max = if (token.isNative) {
                runCatching { container.transfers.maxNative(wallet, network) }.getOrNull()
            } else {
                container.portfolio.state(wallet.address, network).value.holding(token.key)?.raw
            } ?: return ChatItem.Problem("I couldn't read your ${token.symbol} balance. Try again.")
            Units.plain(max, token.decimals)
        } else {
            val parsed = Units.parse(request.amount, token.decimals)
                ?: return ChatItem.Problem("\"${request.amount}\" isn't an amount I can use.")
            Units.plain(parsed, token.decimals)
        }
        return ChatItem.Draft(token, amountText, checksum, label, network)
    }

    private fun systemPrompt(wallet: WalletAccount, network: ChainNetwork): String {
        val state = container.portfolio.state(wallet.address, network).value
        val holdings = state.visible.joinToString("\n") { h ->
            "- ${h.token.symbol} (${h.token.name}): ${Units.plain(h.raw, h.token.decimals)}" +
                (h.valueUsd?.let { ", about ${Units.usd(it)}" } ?: "")
        }.ifEmpty { "- Balances are still loading" }
        val tokens = container.tokens.tokensFor(network).joinToString(", ") { it.symbol }
        val others = container.wallets.wallets.value.filter { it.id != wallet.id }.joinToString(", ") { it.name }
        return """
            You are Dawny Agent, the assistant inside Dawny, a non-custodial wallet for BNB Chain that routes its traffic through the Nym mixnet.
            You help the user understand their wallet and prepare transfers. You can never sign or send anything yourself.
            When the user asks to send or transfer tokens, call draft_transfer. The app then shows the draft and the user reviews and approves it with their passcode.
            Wallet addresses in this conversation are replaced with placeholders like ADDRESS_1 for privacy. Use placeholders exactly as written and never invent addresses.
            If the token, amount or recipient is missing or unclear, ask a short question instead of guessing.
            Keep replies brief: one to three sentences, plain text, no markdown, no emojis.

            Active wallet: "${wallet.name}" on ${network.displayName} (chain ${network.chainId}).
            Balances:
            $holdings
            Tokens available to send: $tokens
            The user's other wallets (valid recipients by name): ${others.ifEmpty { "none" }}
        """.trimIndent()
    }
}

@Composable
fun AgentTab(container: AppContainer, wallet: WalletAccount, network: ChainNetwork, actions: MainActions) {
    val c = Dawny.colors
    val vm: AgentViewModel = viewModel { AgentViewModel(container) }
    val keySet by container.settings.agentKeySet.collectAsStateWithLifecycle(initialValue = false)
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(vm.items.size, vm.busy) {
        val count = vm.items.size + if (vm.busy) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    Column(
        Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        TabHeader("Agent") {
            if (vm.items.isNotEmpty()) IconCircleButton(Icons.Rounded.DeleteOutline, "Clear conversation", onClick = { vm.clear() })
            IconCircleButton(Icons.Rounded.Tune, "Agent settings", onClick = actions.agentSettings)
        }
        Box(Modifier.weight(1f)) {
            if (vm.items.isEmpty()) {
                EmptyAgent(
                    connected = keySet,
                    onConnect = actions.agentSettings,
                    onSuggestion = { suggestion ->
                        if (suggestion.endsWith(" ")) input = suggestion else vm.send(suggestion, wallet, network)
                    },
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(vm.items) { index, item ->
                        when (item) {
                            is ChatItem.User -> UserBubble(item.text)
                            is ChatItem.Assistant -> AssistantBubble(item.text)
                            is ChatItem.Problem -> ProblemLine(item.text)
                            is ChatItem.Draft -> DraftCard(
                                item,
                                onReview = {
                                    actions.sendPrefilled(
                                        SendPrefill(item.token.key, item.recipient, item.amountText, viaAgent = true),
                                    )
                                },
                                onDiscard = { vm.items[index] = item.copy(dismissed = true) },
                            )
                        }
                    }
                    if (vm.busy) item { TypingIndicator() }
                }
            }
        }
        InputBar(
            value = input,
            enabled = keySet,
            busy = vm.busy,
            onChange = { input = it },
            onSend = {
                vm.send(input, wallet, network)
                input = ""
            },
        )
    }
}

@Composable
private fun EmptyAgent(connected: Boolean, onConnect: () -> Unit, onSuggestion: (String) -> Unit) {
    val c = Dawny.colors
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(c.brandSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = c.brand, modifier = Modifier.size(30.dp))
        }
        VSpace(18.dp)
        Text("Ask in plain words", style = Dawny.type.title, color = c.textPrimary)
        VSpace(8.dp)
        Text(
            "The agent drafts transfers and answers questions about your wallet. It never sends anything: you review and approve every transaction.",
            style = Dawny.type.bodySmall,
            color = c.textSecondary,
            textAlign = TextAlign.Center,
        )
        VSpace(24.dp)
        if (!connected) {
            DawnyButton("Connect OpenAI", onClick = onConnect)
        } else {
            listOf(
                "What's in my wallet?",
                "How much is my BNB worth?",
                "Send 0.01 BNB to ",
            ).forEach { suggestion ->
                Text(
                    suggestion.trim() + if (suggestion.endsWith(" ")) "…" else "",
                    style = Dawny.type.label,
                    color = c.textPrimary,
                    modifier = Modifier
                        .padding(vertical = 4.dp)
                        .clip(CircleShape)
                        .border(1.dp, c.border, CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSuggestion(suggestion) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
        VSpace(60.dp)
    }
}

@Composable
private fun UserBubble(text: String) {
    val c = Dawny.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text,
            style = Dawny.type.body,
            color = c.textPrimary,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                .background(c.surfaceRaised)
                .padding(horizontal = 16.dp, vertical = 11.dp),
        )
    }
}

@Composable
private fun AssistantBubble(text: String) {
    val c = Dawny.colors
    Row(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(28.dp)
                .clip(CircleShape)
                .background(c.brandSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = c.brand, modifier = Modifier.size(15.dp))
        }
        HSpace(10.dp)
        Text(text, style = Dawny.type.body, color = c.textPrimary, modifier = Modifier.padding(top = 3.dp, end = 32.dp))
    }
}

@Composable
private fun ProblemLine(text: String) {
    val c = Dawny.colors
    Text(
        text,
        style = Dawny.type.bodySmall,
        color = c.error,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.errorSoft)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

@Composable
private fun DraftCard(draft: ChatItem.Draft, onReview: () -> Unit, onDiscard: () -> Unit) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 38.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, if (draft.dismissed) c.border else c.brand.copy(alpha = 0.5f), shape)
            .padding(16.dp),
    ) {
        Text("DRAFT TRANSFER", style = Dawny.type.overline, color = if (draft.dismissed) c.textTertiary else c.brand)
        VSpace(12.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TokenLogo(draft.token, size = 40.dp)
            HSpace(12.dp)
            Column {
                Text("${draft.amountText} ${draft.token.symbol}", style = Dawny.type.titleSmall, color = c.textPrimary)
                Text("To ${draft.recipientLabel}  ·  ${draft.network.shortName}", style = Dawny.type.caption, color = c.textSecondary)
            }
        }
        VSpace(14.dp)
        if (draft.dismissed) {
            Text("Discarded", style = Dawny.type.caption, color = c.textTertiary)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DawnyButton("Review", onClick = onReview, modifier = Modifier.weight(1f))
                DawnyButton("Discard", onClick = onDiscard, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TypingIndicator() {
    val c = Dawny.colors
    val transition = rememberInfiniteTransition(label = "typing")
    Row(Modifier.padding(start = 38.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { i ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(520, delayMillis = i * 160), RepeatMode.Reverse),
                label = "dot$i",
            )
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(c.brand.copy(alpha = alpha)),
            )
        }
    }
}

@Composable
private fun InputBar(value: String, enabled: Boolean, busy: Boolean, onChange: (String) -> Unit, onSend: () -> Unit) {
    val c = Dawny.colors
    val canSend = enabled && !busy && value.isNotBlank()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Box(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(c.surface)
                .border(1.dp, c.border, RoundedCornerShape(24.dp))
                .padding(horizontal = 18.dp, vertical = 13.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                enabled = enabled,
                maxLines = 5,
                textStyle = Dawny.type.body.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.brand),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            Text(
                                if (enabled) "Ask Dawny Agent" else "Connect OpenAI to chat",
                                style = Dawny.type.body,
                                color = c.textTertiary,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        HSpace(8.dp)
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (canSend) c.brand else c.surfaceRaised)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = canSend,
                    onClick = onSend,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.ArrowUpward,
                "Send message",
                tint = if (canSend) androidx.compose.ui.graphics.Color.Black else c.textTertiary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

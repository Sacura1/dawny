package app.dawny.wallet.ui.screens.agent

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.agent.AddressRedactor
import app.dawny.wallet.core.agent.AgentException
import app.dawny.wallet.core.agent.AgentIdentity
import app.dawny.wallet.core.agent.AgentRole
import app.dawny.wallet.core.agent.AgentTransferRequest
import app.dawny.wallet.core.agent.AgentTurn
import app.dawny.wallet.core.agent.Chat
import app.dawny.wallet.core.agent.IdentityState
import app.dawny.wallet.core.agent.ReportReason
import app.dawny.wallet.core.agent.SavedItem
import app.dawny.wallet.core.agent.SavedTurn
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.data.Token
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.components.BotMood
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyBot
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnySheet
import app.dawny.wallet.ui.components.DetailRow
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.IconCircleButton
import app.dawny.wallet.ui.components.MiniIconButton
import app.dawny.wallet.ui.components.ScreenPadding
import app.dawny.wallet.ui.components.TokenLogo
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.pressScale
import app.dawny.wallet.ui.screens.main.MainActions
import app.dawny.wallet.ui.screens.send.SendPrefill
import app.dawny.wallet.ui.theme.Dawny
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.launch

sealed interface ChatItem {
    data class User(val text: String) : ChatItem
    data class Assistant(val text: String, val reported: Boolean = false) : ChatItem
    data class Draft(
        val token: Token,
        val amountText: String,
        val recipient: String,
        val recipientLabel: String,
        val network: ChainNetwork,
        val dismissed: Boolean = false,
        val id: String = UUID.randomUUID().toString(),
        /** Set once the user approved and sent it. */
        val sentHash: String? = null,
    ) : ChatItem
    data class Problem(val text: String) : ChatItem
}

class AgentViewModel(private val container: AppContainer) : ViewModel() {
    val items = mutableStateListOf<ChatItem>()
    var busy by mutableStateOf(false)
        private set

    /** A transfer just drafted, to open on the send screen right away. */
    var toReview by mutableStateOf<ChatItem.Draft?>(null)

    /** The open chat, or null for a new one that hasn't been saved yet. */
    var chatId by mutableStateOf<String?>(null)
        private set
    private var createdAt = 0L
    private var redactor = AddressRedactor()
    private val turns = mutableListOf<AgentTurn>()

    init {
        viewModelScope.launch {
            container.chats.load()
            // Sending happens on another screen; pick up its result for the open chat.
            launch {
                container.chats.chats.collect { list ->
                    val saved = list.firstOrNull { it.id == chatId } ?: return@collect
                    val sent = saved.items.filterIsInstance<SavedItem.Draft>()
                        .mapNotNull { d -> d.sentHash?.let { d.id to it } }.toMap()
                    items.forEachIndexed { i, item ->
                        if (item is ChatItem.Draft && item.sentHash == null) {
                            sent[item.id]?.let { items[i] = item.copy(sentHash = it) }
                        }
                    }
                }
            }
            container.agent.refreshCredits()
            // Earlier builds asked for an OpenAI key; it isn't used any more.
            runCatching {
                if (container.walletService.apiKey(LEGACY_OPENAI_KEY) != null) {
                    container.walletService.setApiKey(LEGACY_OPENAI_KEY, null)
                }
            }
        }
    }

    fun newChat() {
        if (busy) return
        items.clear()
        turns.clear()
        redactor = AddressRedactor()
        chatId = null
    }

    fun open(chat: Chat) {
        if (busy) return
        items.clear()
        items.addAll(chat.items.map(::restoreItem))
        turns.clear()
        turns.addAll(chat.turns.map { AgentTurn(if (it.user) AgentRole.USER else AgentRole.ASSISTANT, it.text) })
        redactor = AddressRedactor(chat.addresses)
        chatId = chat.id
        createdAt = chat.createdAt
    }

    fun delete(id: String) {
        if (chatId == id) newChat()
        container.scope.launch { container.chats.delete(id) }
    }

    fun discard(index: Int) {
        val draft = items.getOrNull(index) as? ChatItem.Draft ?: return
        items[index] = draft.copy(dismissed = true)
        persist()
    }

    fun send(text: String, wallet: WalletAccount, network: ChainNetwork) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || busy) return
        items.add(ChatItem.User(trimmed))
        val turn = AgentTurn(AgentRole.USER, redactor.redact(trimmed))
        turns.add(turn)
        busy = true
        viewModelScope.launch {
            try {
                val reply = container.agent.reply(redactor.redact(context(wallet, network)), turns)
                reply.text?.let { answer ->
                    turns.add(AgentTurn(AgentRole.ASSISTANT, answer))
                    items.add(ChatItem.Assistant(redactor.restore(answer)))
                }
                reply.transfer?.let { request ->
                    when (val result = resolve(request, wallet, network)) {
                        is ChatItem.Draft -> {
                            items.add(result)
                            // Go straight to the send screen; the card stays for coming back to it.
                            toReview = result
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
                // The message got no answer, so the model shouldn't see it next time either.
                turns.remove(turn)
                items.add(
                    ChatItem.Problem(
                        if (e.outOfCredits) outOfCreditsText() else e.message ?: "The agent couldn't answer",
                    ),
                )
            } catch (e: Exception) {
                turns.remove(turn)
                items.add(ChatItem.Problem(e.message ?: "The agent couldn't answer"))
            } finally {
                busy = false
                persist()
            }
        }
    }

    /**
     * Sends a reply the user flagged, and the question that led to it, for review. Wallet
     * addresses go back to placeholders first. Returns an error to show, or null when sent.
     */
    suspend fun report(index: Int, reason: ReportReason): String? {
        val item = items.getOrNull(index) as? ChatItem.Assistant ?: return "That reply is no longer here."
        val question = items.take(index).lastOrNull { it is ChatItem.User } as? ChatItem.User
        return try {
            container.agent.report(reason, redactor.redact(item.text), question?.let { redactor.redact(it.text) })
            val now = items.indexOf(item)
            if (now >= 0) items[now] = item.copy(reported = true)
            persist()
            null
        } catch (e: AgentException) {
            e.message ?: "Couldn't send the report."
        } catch (e: Exception) {
            "Couldn't send the report. Try again in a moment."
        }
    }

    private fun outOfCreditsText(): String {
        val reset = container.agent.credits.value?.resetAt
        return if (reset != null) {
            "You've used today's free messages. They refill at ${clock.format(Date(reset))}."
        } else {
            "You've used today's free messages. They refill tomorrow."
        }
    }

    /** Saves the open chat; a new chat gets its id and title from the first message. */
    private fun persist() {
        if (items.isEmpty()) return
        val id = chatId ?: UUID.randomUUID().toString().also {
            chatId = it
            createdAt = System.currentTimeMillis()
        }
        val title = items.firstNotNullOfOrNull { (it as? ChatItem.User)?.text }
            ?.replace('\n', ' ')
            ?.let { if (it.length > 48) it.take(47).trimEnd() + "…" else it }
            ?: "New chat"
        val chat = Chat(
            id = id,
            title = title,
            createdAt = createdAt,
            updatedAt = System.currentTimeMillis(),
            items = items.map(::saveItem),
            turns = turns.map { SavedTurn(it.role == AgentRole.USER, it.text) },
            addresses = redactor.addresses(),
        )
        container.scope.launch { container.chats.save(chat) }
    }

    private fun saveItem(item: ChatItem): SavedItem = when (item) {
        is ChatItem.User -> SavedItem.User(item.text)
        is ChatItem.Assistant -> SavedItem.Assistant(item.text, item.reported)
        is ChatItem.Problem -> SavedItem.Problem(item.text)
        is ChatItem.Draft -> SavedItem.Draft(
            item.token.key, item.amountText, item.recipient, item.recipientLabel, item.network.chainId, item.dismissed,
            item.id, item.sentHash,
        )
    }

    private fun restoreItem(item: SavedItem): ChatItem = when (item) {
        is SavedItem.User -> ChatItem.User(item.text)
        is SavedItem.Assistant -> ChatItem.Assistant(item.text, item.reported)
        is SavedItem.Problem -> ChatItem.Problem(item.text)
        is SavedItem.Draft -> {
            val token = container.tokens.find(item.tokenKey)
            val network = ChainNetwork.byChainId(item.chainId)
            if (token != null && network != null) {
                ChatItem.Draft(
                    token, item.amountText, item.recipient, item.recipientLabel, network, item.dismissed,
                    id = item.id.ifEmpty { UUID.randomUUID().toString() },
                    sentHash = item.sentHash,
                )
            } else {
                ChatItem.Assistant("Drafted a transfer of ${item.amountText} to ${item.recipientLabel}.")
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

    /** What the agent knows about the wallet. The service adds its own instructions. */
    private fun context(wallet: WalletAccount, network: ChainNetwork): String {
        val state = container.portfolio.state(wallet.address, network).value
        val holdings = state.visible.joinToString("\n") { h ->
            "- ${h.token.symbol} (${h.token.name}): ${Units.plain(h.raw, h.token.decimals)}" +
                (h.valueUsd?.let { ", about ${Units.usd(it)}" } ?: "")
        }.ifEmpty { "- Balances are still loading" }
        val tokens = container.tokens.tokensFor(network).joinToString(", ") { it.symbol }
        val others = container.wallets.wallets.value.filter { it.id != wallet.id }.joinToString(", ") { it.name }
        return """
            Active wallet: "${wallet.name}" on ${network.displayName} (chain ${network.chainId}).
            Balances:
            $holdings
            Tokens available to send: $tokens
            The user's other wallets (valid recipients by name): ${others.ifEmpty { "none" }}
        """.trimIndent()
    }

    private companion object {
        const val LEGACY_OPENAI_KEY = "openai"
    }
}

private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())

@Composable
fun AgentTab(container: AppContainer, wallet: WalletAccount, network: ChainNetwork, actions: MainActions) {
    val vm: AgentViewModel = viewModel { AgentViewModel(container) }
    LaunchedEffect(vm.toReview) {
        val draft = vm.toReview ?: return@LaunchedEffect
        vm.toReview = null
        actions.sendPrefilled(draft.prefill())
    }
    val credits by container.agent.credits.collectAsStateWithLifecycle()
    val chats by container.chats.chats.collectAsStateWithLifecycle()
    val available = container.agent.available
    var input by remember { mutableStateOf("") }
    var showChats by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()
    val outOfCredits = credits?.left == 0
    val lastAssistant = vm.items.indexOfLast { it is ChatItem.Assistant }

    val identity by container.agentIdentity.state.collectAsStateWithLifecycle()
    val verified = identity == IdentityState.VERIFIED
    var showRecord by remember { mutableStateOf(false) }
    val openRecord: () -> Unit = { showRecord = true }

    // Look the agent up while the user is still typing.
    LaunchedEffect(Unit) { if (available) container.agentIdentity.check() }

    LaunchedEffect(vm.items.size, vm.busy) {
        val count = vm.items.size + if (vm.busy) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    if (showChats) {
        ChatsSheet(
            chats = chats,
            openId = vm.chatId,
            onDismiss = { showChats = false },
            onNew = {
                vm.newChat()
                showChats = false
            },
            onOpen = {
                vm.open(it)
                showChats = false
            },
            onDelete = { vm.delete(it.id) },
        )
    }

    if (showRecord) {
        RecordSheet(
            identity = container.agentIdentity,
            onDismiss = { showRecord = false },
            onOpen = {
                showRecord = false
                container.browserRequest.value = it
            },
        )
    }

    reporting?.let { index ->
        ReportSheet(
            onDismiss = { reporting = null },
            onSend = { reason -> vm.report(index, reason) },
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        AgentHeader(
            chatting = vm.items.isNotEmpty(),
            busy = vm.busy,
            available = available,
            verified = verified,
            onVerified = openRecord,
            onChats = { if (!vm.busy) showChats = true },
            onNew = { vm.newChat() },
        )
        Box(Modifier.weight(1f)) {
            if (vm.items.isEmpty()) {
                EmptyAgent(
                    available = available,
                    limit = credits?.limit,
                    left = credits?.left,
                    verified = verified,
                    onVerified = openRecord,
                    onSuggestion = { suggestion ->
                        if (suggestion.endsWith(" ")) input = suggestion else vm.send(suggestion, wallet, network)
                    },
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(vm.items) { index, item ->
                        when (item) {
                            is ChatItem.User -> UserBubble(item.text)
                            is ChatItem.Assistant -> AssistantBubble(
                                item.text,
                                liveBot = index == lastAssistant && !vm.busy,
                                reported = item.reported,
                                onReport = { reporting = index },
                            )
                            is ChatItem.Problem -> ProblemLine(item.text)
                            is ChatItem.Draft -> DraftCard(
                                item,
                                onReview = {
                                    actions.sendPrefilled(item.prefill())
                                },
                                onDiscard = { vm.discard(index) },
                                onView = { item.sentHash?.let(actions.openTx) },
                            )
                        }
                    }
                    if (vm.busy) item { TypingIndicator() }
                }
            }
        }
        val left = credits?.left
        if (available && left != null && left in 1..5) {
            Text(
                "$left free ${if (left == 1) "message" else "messages"} left today",
                style = Dawny.type.caption,
                color = Dawny.colors.textTertiary,
                modifier = Modifier.padding(start = 30.dp, top = 6.dp),
            )
        }
        InputBar(
            value = input,
            enabled = available && !outOfCredits,
            busy = vm.busy,
            placeholder = when {
                !available -> "Dawny is offline in this build"
                outOfCredits -> credits?.resetAt?.let { "More free messages at ${clock.format(Date(it))}" } ?: "More free messages tomorrow"
                else -> "Message Dawny"
            },
            onChange = { input = it },
            onSend = {
                vm.send(input, wallet, network)
                input = ""
            },
        )
    }
}

/** While chatting, the robot sits in the header and shows what it's doing. */
@Composable
private fun AgentHeader(
    chatting: Boolean,
    busy: Boolean,
    available: Boolean,
    verified: Boolean,
    onVerified: () -> Unit,
    onChats: () -> Unit,
    onNew: () -> Unit,
) {
    val c = Dawny.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (chatting) {
            DawnyBot(40.dp, mood = if (busy) BotMood.Thinking else BotMood.Idle)
            HSpace(10.dp)
            Column(Modifier.weight(1f)) {
                Text("Dawny", style = Dawny.type.titleSmall, color = c.textPrimary)
                if (verified && !busy) {
                    VerifiedLabel(onVerified)
                } else {
                    Text(
                        when {
                            busy -> "Thinking…"
                            !available -> "Offline"
                            else -> "Your wallet sidekick"
                        },
                        style = Dawny.type.caption,
                        color = if (busy) c.brand else c.textTertiary,
                    )
                }
            }
        } else {
            Box(Modifier.weight(1f))
        }
        IconCircleButton(Icons.Rounded.Forum, "Chats", onClick = onChats)
        if (chatting) {
            HSpace(4.dp)
            IconCircleButton(Icons.Rounded.Add, "New chat", onClick = onNew)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyAgent(
    available: Boolean,
    limit: Int?,
    left: Int?,
    verified: Boolean,
    onVerified: () -> Unit,
    onSuggestion: (String) -> Unit,
) {
    val c = Dawny.colors
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        DawnyBot(148.dp, floating = true, mood = if (available) BotMood.Idle else BotMood.Sleeping)
        VSpace(14.dp)
        Text(
            if (available) "Hey, I'm Dawny" else "Dawny is offline",
            style = Dawny.type.headline,
            color = c.textPrimary,
        )
        VSpace(8.dp)
        Text(
            if (available) {
                "Ask me about your money, or tell me who to pay. I set it up, you approve it."
            } else {
                "This build doesn't have the agent switched on."
            },
            style = Dawny.type.body,
            color = c.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (available) {
            VSpace(24.dp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "What do I have?",
                    "What's my BNB worth?",
                    "Send BNB to ",
                ).forEach { suggestion -> SuggestionChip(suggestion) { onSuggestion(suggestion) } }
            }
            VSpace(22.dp)
            Text(
                when {
                    limit == null -> "Free, and private through the Nym mixnet"
                    left != null && left < limit -> "$left of $limit free messages left today"
                    else -> "$limit free messages a day, private through Nym"
                },
                style = Dawny.type.caption,
                color = c.textTertiary,
            )
            if (verified) {
                VSpace(4.dp)
                VerifiedLabel(onVerified)
            }
        }
        VSpace(40.dp)
    }
}

/** What the agent's record on BNB Chain says, as the app read it. */
@Composable
private fun RecordSheet(identity: AgentIdentity, onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    DawnySheet(onDismiss = onDismiss, title = "Verified on BNB Chain") {
        Column(Modifier.padding(horizontal = ScreenPadding)) {
            Text(
                "Dawny's agent is listed in BNB Chain's public agent registry. The app read this record through " +
                    "the mixnet, and it names the service your messages go to.",
                style = Dawny.type.bodySmall,
                color = Dawny.colors.textSecondary,
            )
            VSpace(12.dp)
            DetailRow("Agent ID", identity.agentId?.toString().orEmpty())
            DetailRow("Service", identity.serviceUrl.removePrefix("https://"))
            DetailRow("Network", ChainNetwork.BSC.displayName)
            DetailRow("Registry", EthAddress.short(AgentIdentity.REGISTRY), mono = true)
            identity.pageUrl?.let { url ->
                VSpace(16.dp)
                DawnyButton("View on bscscan.com", onClick = { onOpen(url) }, kind = ButtonKind.Secondary)
            }
            VSpace(12.dp)
        }
    }
}

/** Shown once the agent's record on BNB Chain matches; opens that record. */
@Composable
private fun VerifiedLabel(onClick: () -> Unit) {
    val c = Dawny.colors
    Row(
        Modifier
            .clip(CircleShape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "See the record", onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Verified, contentDescription = null, tint = c.brand, modifier = Modifier.size(14.dp))
        HSpace(5.dp)
        Text("Verified on BNB Chain", style = Dawny.type.caption, color = c.textSecondary)
    }
}

@Composable
private fun SuggestionChip(text: String, onClick: () -> Unit) {
    val c = Dawny.colors
    val interaction = remember { MutableInteractionSource() }
    Text(
        text.trimEnd() + if (text.endsWith(" ")) "…" else "",
        style = Dawny.type.label,
        color = c.textPrimary,
        modifier = Modifier
            .pressScale(interaction, 0.95f)
            .clip(CircleShape)
            .background(c.surface)
            .border(1.dp, c.border, CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/** Saved conversations, newest first. */
@Composable
private fun ChatsSheet(
    chats: List<Chat>,
    openId: String?,
    onDismiss: () -> Unit,
    onNew: () -> Unit,
    onOpen: (Chat) -> Unit,
    onDelete: (Chat) -> Unit,
) {
    val c = Dawny.colors
    DawnySheet(onDismiss = onDismiss, title = "Chats") {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onNew)
                .padding(horizontal = ScreenPadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(c.brandSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Add, null, tint = c.brand, modifier = Modifier.size(20.dp))
            }
            HSpace(12.dp)
            Text("New chat", style = Dawny.type.bodyStrong, color = c.textPrimary)
        }
        Hairline(Modifier.padding(horizontal = ScreenPadding))
        if (chats.isEmpty()) {
            Text(
                "Your conversations are saved here, encrypted on this phone.",
                style = Dawny.type.bodySmall,
                color = c.textTertiary,
                modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 20.dp),
            )
        } else {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(chats, key = { it.id }) { chat ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onOpen(chat) }
                            .padding(start = ScreenPadding, end = 16.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                chat.title,
                                style = Dawny.type.label,
                                color = if (chat.id == openId) c.brand else c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            VSpace(2.dp)
                            Text(whenText(chat.updatedAt), style = Dawny.type.caption, color = c.textTertiary)
                        }
                        HSpace(10.dp)
                        MiniIconButton(Icons.Rounded.DeleteOutline, "Delete chat") { onDelete(chat) }
                    }
                }
            }
        }
        VSpace(8.dp)
    }
}

private fun whenText(time: Long): String {
    val then = Calendar.getInstance().apply { timeInMillis = time }
    val now = Calendar.getInstance()
    val sameYear = then.get(Calendar.YEAR) == now.get(Calendar.YEAR)
    val days = now.get(Calendar.DAY_OF_YEAR) - then.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && days == 0 -> "Today, ${clock.format(Date(time))}"
        sameYear && days == 1 -> "Yesterday, ${clock.format(Date(time))}"
        sameYear -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(time))
        else -> SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(time))
    }
}

@Composable
private fun UserBubble(text: String) {
    val c = Dawny.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text,
            style = Dawny.type.body,
            color = Color.Black,
            modifier = Modifier
                .padding(start = 48.dp)
                .clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                .background(Brush.linearGradient(listOf(Color(0xFFFFA25A), c.brand)))
                .padding(horizontal = 16.dp, vertical = 11.dp),
        )
    }
}

@Composable
private fun BotRow(liveBot: Boolean, mood: BotMood = BotMood.Idle, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        DawnyBot(30.dp, mood = mood, animated = liveBot)
        HSpace(8.dp)
        Box(Modifier.weight(1f, fill = false).padding(end = 40.dp)) { content() }
    }
}

@Composable
private fun AssistantBubble(text: String, liveBot: Boolean, reported: Boolean, onReport: () -> Unit) {
    val c = Dawny.colors
    Column {
        BotRow(liveBot) {
            Text(
                text,
                style = Dawny.type.body,
                color = c.textPrimary,
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp))
                    .background(c.surfaceRaised)
                    .padding(horizontal = 16.dp, vertical = 11.dp),
            )
        }
        // Every reply can be flagged for review, right where it's read.
        Row(
            Modifier
                .padding(start = 38.dp, top = 2.dp)
                .clip(RoundedCornerShape(10.dp))
                .then(
                    if (reported) {
                        Modifier
                    } else {
                        Modifier.clickable(onClickLabel = "Report this reply", onClick = onReport)
                    },
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (reported) Icons.Rounded.Check else Icons.Outlined.Flag,
                contentDescription = null,
                tint = c.textTertiary,
                modifier = Modifier.size(14.dp),
            )
            HSpace(5.dp)
            Text(if (reported) "Reported" else "Report", style = Dawny.type.caption, color = c.textTertiary)
        }
    }
}

/** Lets the user flag a reply as harmful, wrong or otherwise out of place. */
@Composable
private fun ReportSheet(onDismiss: () -> Unit, onSend: suspend (ReportReason) -> String?) {
    val c = Dawny.colors
    val scope = rememberCoroutineScope()
    var reason by remember { mutableStateOf<ReportReason?>(null) }
    var sending by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    DawnySheet(onDismiss = { if (!sending) onDismiss() }, title = "Report this reply") {
        Text(
            "Tell us what's wrong. Dawny receives this reply and the question before it, " +
                "sent through the mixnet with wallet addresses removed, and reviews it to improve the assistant.",
            style = Dawny.type.bodySmall,
            color = c.textSecondary,
            modifier = Modifier.padding(horizontal = ScreenPadding),
        )
        VSpace(12.dp)
        ReportReason.entries.forEach { option ->
            val selected = option == reason
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !sending) {
                        reason = option
                        problem = null
                    }
                    .padding(horizontal = ScreenPadding, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .border(2.dp, if (selected) c.brand else c.textTertiary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(c.brand),
                        )
                    }
                }
                HSpace(14.dp)
                Column(Modifier.weight(1f)) {
                    Text(option.label, style = Dawny.type.bodyStrong, color = c.textPrimary)
                    Text(option.detail, style = Dawny.type.caption, color = c.textTertiary)
                }
            }
        }
        problem?.let {
            Text(
                it,
                style = Dawny.type.bodySmall,
                color = c.error,
                modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 6.dp),
            )
        }
        VSpace(12.dp)
        DawnyButton(
            text = "Send report",
            enabled = reason != null && !sending,
            loading = sending,
            onClick = {
                val chosen = reason ?: return@DawnyButton
                sending = true
                problem = null
                scope.launch {
                    val error = onSend(chosen)
                    sending = false
                    if (error == null) onDismiss() else problem = error
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ScreenPadding),
        )
        VSpace(16.dp)
    }
}

@Composable
private fun ProblemLine(text: String) {
    val c = Dawny.colors
    BotRow(liveBot = false) {
        Text(
            text,
            style = Dawny.type.bodySmall,
            color = c.error,
            modifier = Modifier
                .clip(RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp))
                .background(c.errorSoft)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

private fun ChatItem.Draft.prefill() =
    SendPrefill(token.key, recipient, amountText, viaAgent = true, agentDraftId = id)

@Composable
private fun DraftCard(draft: ChatItem.Draft, onReview: () -> Unit, onDiscard: () -> Unit, onView: () -> Unit) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(22.dp)
    val sent = draft.sentHash != null
    val open = !sent && !draft.dismissed
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 38.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, if (open) c.brand.copy(alpha = 0.5f) else c.border, shape)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (sent) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = c.success, modifier = Modifier.size(14.dp))
                HSpace(5.dp)
            }
            Text(
                when {
                    sent -> "Transfer sent"
                    draft.dismissed -> "Transfer discarded"
                    else -> "Ready when you are"
                },
                style = Dawny.type.caption,
                color = when {
                    sent -> c.success
                    draft.dismissed -> c.textTertiary
                    else -> c.brand
                },
            )
        }
        VSpace(12.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TokenLogo(draft.token, size = 40.dp)
            HSpace(12.dp)
            Column {
                Text("${draft.amountText} ${draft.token.symbol}", style = Dawny.type.titleSmall, color = c.textPrimary)
                Text("To ${draft.recipientLabel}  ·  ${draft.network.shortName}", style = Dawny.type.caption, color = c.textSecondary)
            }
        }
        if (open) {
            VSpace(14.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DawnyButton("Review", onClick = onReview, modifier = Modifier.weight(1f))
                DawnyButton("Discard", onClick = onDiscard, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
            }
        } else if (sent) {
            VSpace(14.dp)
            DawnyButton("View transaction", onClick = onView, kind = ButtonKind.Secondary, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun TypingIndicator() {
    val c = Dawny.colors
    val transition = rememberInfiniteTransition(label = "typing")
    BotRow(liveBot = true, mood = BotMood.Thinking) {
        Row(
            Modifier
                .clip(RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp))
                .background(c.surfaceRaised)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            repeat(3) { i ->
                val lift by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(420, delayMillis = i * 140), RepeatMode.Reverse),
                    label = "dot$i",
                )
                Box(
                    Modifier
                        .offset(y = (-3).dp * lift)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(c.textSecondary.copy(alpha = 0.4f + 0.6f * lift)),
                )
            }
        }
    }
}

/** One rounded field with the send button tucked inside it. */
@Composable
private fun InputBar(value: String, enabled: Boolean, busy: Boolean, placeholder: String, onChange: (String) -> Unit, onSend: () -> Unit) {
    val c = Dawny.colors
    val canSend = enabled && !busy && value.isNotBlank()
    val sendColor by animateColorAsState(if (canSend) c.brand else c.surfaceRaised, tween(160), label = "send")
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(c.surface)
            .border(1.dp, c.border, RoundedCornerShape(26.dp))
            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Bottom,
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
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 9.dp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            style = Dawny.type.body,
                            color = c.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        HSpace(8.dp)
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(sendColor)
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
                tint = if (canSend) Color.Black else c.textTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

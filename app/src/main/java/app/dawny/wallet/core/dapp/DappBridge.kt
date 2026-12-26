package app.dawny.wallet.core.dapp

import app.dawny.wallet.core.net.forWallet
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.WalletException
import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.LegacyTransaction
import app.dawny.wallet.core.chain.RpcException
import app.dawny.wallet.core.chain.TransactionSigner
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.chain.toQuantity
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.core.crypto.Hex
import app.dawny.wallet.data.Token
import app.dawny.wallet.data.TokenApproval
import app.dawny.wallet.data.TxRecord
import app.dawny.wallet.data.TxStatus
import app.dawny.wallet.data.WalletAccount
import java.math.BigInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** An EIP-1193 error: 4001 rejected, 4100 unauthorized, 4200 unsupported, 4902 unknown chain. */
class ProviderError(val code: Int, message: String, val data: JsonElement? = null) : Exception(message)

/** Plain-language summary of what a transaction does. */
data class CallSummary(val title: String, val detail: String?, val warning: String?)

data class DappTx(
    val to: String,
    val value: BigInteger,
    val data: ByteArray,
    val nonce: BigInteger,
    val gasPrice: BigInteger,
    val gasLimit: BigInteger,
    val nativeBalance: BigInteger,
    val summary: CallSummary,
) {
    val fee: BigInteger get() = gasPrice.multiply(gasLimit)
    val affordable: Boolean get() = nativeBalance >= fee + value
}

/** Something a site asked for that needs the user's say-so. */
sealed interface DappApproval {
    val origin: String
    val wallet: WalletAccount

    data class Connect(override val origin: String, override val wallet: WalletAccount, val network: ChainNetwork) : DappApproval

    data class SignMessage(override val origin: String, override val wallet: WalletAccount, val text: String) : DappApproval

    data class SignTyped(
        override val origin: String,
        override val wallet: WalletAccount,
        val primaryType: String,
        val domainName: String?,
        val pretty: String,
    ) : DappApproval

    data class SendTx(
        override val origin: String,
        override val wallet: WalletAccount,
        val network: ChainNetwork,
        val tx: DappTx,
    ) : DappApproval

    /** Approvals that move funds or sign need the passcode too. */
    val needsPasscode: Boolean get() = this !is Connect
}

/**
 * Answers a web page's EIP-1193 requests for the in-app browser. Reads go to the chain
 * through Dawny's own network gateway (so through the mixnet), connecting asks first, and
 * every signature or transaction waits for the user to approve it with their passcode.
 */
class DappBridge(private val container: AppContainer) {
    /**
     * Sites the user connected, per wallet ("address origin"). A site connected to one
     * wallet knows nothing of the others: switching wallets never hands it the new address.
     */
    private val connected = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun key(origin: String, wallet: String) = "${wallet.lowercase()} $origin"
    private val approvalLock = Mutex()
    private var waiting: CompletableDeferred<Boolean>? = null

    private val _pending = MutableStateFlow<DappApproval?>(null)
    val pending: StateFlow<DappApproval?> = _pending.asStateFlow()

    fun isConnected(origin: String, wallet: String) = key(origin, wallet) in connected

    fun disconnect(origin: String, wallet: String) {
        connected -= key(origin, wallet)
    }

    /** Called by the approval sheet. */
    fun resolve(approved: Boolean) {
        waiting?.complete(approved)
    }

    private suspend fun ask(approval: DappApproval): Boolean = approvalLock.withLock {
        val deferred = CompletableDeferred<Boolean>()
        waiting = deferred
        _pending.value = approval
        try {
            deferred.await()
        } finally {
            _pending.value = null
            waiting = null
        }
    }

    suspend fun handle(
        origin: String,
        mainFrame: Boolean,
        method: String,
        params: JsonArray,
        wallet: WalletAccount,
        network: ChainNetwork,
        switchNetwork: suspend (ChainNetwork) -> Unit,
    ): JsonElement = forWallet(wallet.address) { answer(origin, mainFrame, method, params, wallet, network, switchNetwork) }

    /** [handle], inside the wallet's own tunnel: the site's node queries are this wallet's traffic. */
    private suspend fun answer(
        origin: String,
        mainFrame: Boolean,
        method: String,
        params: JsonArray,
        wallet: WalletAccount,
        network: ChainNetwork,
        switchNetwork: suspend (ChainNetwork) -> Unit,
    ): JsonElement = when (method) {
        "eth_chainId" -> JsonPrimitive(BigInteger.valueOf(network.chainId).toQuantity())
        "net_version" -> JsonPrimitive(network.chainId.toString())
        "web3_clientVersion" -> JsonPrimitive("Dawny")
        "net_listening" -> JsonPrimitive(true)
        "eth_mining" -> JsonPrimitive(false)
        "eth_hashrate" -> JsonPrimitive("0x0")
        "eth_accounts" -> accounts(origin, wallet)
        "eth_coinbase" -> accounts(origin, wallet).firstOrNull() ?: JsonNull
        // MetaMask's own housekeeping calls; answering them keeps MetaMask-first sites happy.
        "metamask_getProviderState" -> buildJsonObject {
            put("isUnlocked", true)
            put("chainId", BigInteger.valueOf(network.chainId).toQuantity())
            put("networkVersion", network.chainId.toString())
            put("accounts", accounts(origin, wallet))
        }
        "metamask_sendDomainMetadata", "metamask_logWeb3ShimUsage", "wallet_registerOnboarding" -> JsonPrimitive(true)
        // EIP-5792: no batching or sponsored gas, so sites fall back to plain transactions.
        "wallet_getCapabilities" -> buildJsonObject {}
        "wallet_sendCalls", "wallet_getCallsStatus", "wallet_showCallsStatus" ->
            throw ProviderError(4200, "Dawny sends one transaction at a time")
        "eth_subscribe", "eth_unsubscribe" ->
            throw ProviderError(4200, "Subscriptions aren't available; the page can poll instead")
        "eth_requestAccounts" -> {
            connect(origin, mainFrame, wallet, network)
            accounts(origin, wallet)
        }
        "wallet_requestPermissions" -> {
            connect(origin, mainFrame, wallet, network)
            permissions(origin, wallet)
        }
        "wallet_getPermissions" -> permissions(origin, wallet)
        "wallet_revokePermissions" -> {
            connected -= key(origin, wallet.address)
            JsonNull
        }
        "wallet_switchEthereumChain", "wallet_addEthereumChain" -> {
            val target = params.firstOrNull()?.jsonObject?.get("chainId")?.jsonPrimitive?.contentOrNull
                ?.let { runCatching { BigInteger(it.removePrefix("0x"), 16).toLong() }.getOrNull() }
                ?.let { ChainNetwork.byChainId(it) }
                ?: throw ProviderError(4902, "Dawny supports BNB Smart Chain, opBNB and BSC Testnet")
            // A site can add a network just to swap its nodes for others, to promise
            // protection from trading bots, say. Dawny keeps using its own, so saying yes
            // would make that promise false.
            if (method == "wallet_addEthereumChain" && wantsOtherNodes(target, params)) {
                throw ProviderError(4200, "Dawny uses its own nodes for ${target.displayName}, so this site's nodes weren't added")
            }
            if (target != network) switchNetwork(target)
            JsonNull
        }
        "wallet_watchAsset" -> {
            requireConnected(origin, wallet)
            val address = params.firstOrNull()?.jsonObject?.get("options")?.jsonObject?.get("address")?.jsonPrimitive?.contentOrNull
                ?: (params.firstOrNull() as? JsonObject)?.get("options")?.jsonObject?.get("address")?.jsonPrimitive?.contentOrNull
                ?: throw ProviderError(-32602, "Missing token address")
            val token = runCatching { container.tokens.lookup(network, address) }.getOrElse {
                throw ProviderError(-32602, "That isn't a token contract on ${network.displayName}")
            }
            container.tokens.add(token)
            JsonPrimitive(true)
        }
        "personal_sign" -> personalSign(origin, mainFrame, params, wallet)
        "eth_signTypedData_v4", "eth_signTypedData_v3" -> signTyped(origin, mainFrame, params, wallet, network)
        "eth_sendTransaction" -> sendTransaction(origin, mainFrame, params, wallet, network)
        "eth_sign", "eth_signTypedData", "eth_signTransaction" ->
            throw ProviderError(4200, "$method is disabled in Dawny because it can be used to sign away funds blindly")
        in READ_METHODS -> try {
            container.rpc.call(network, method, params)
        } catch (e: RpcException) {
            // Keep the node's code and revert data: dApps decode them to explain the failure.
            throw ProviderError(e.code ?: -32603, e.message ?: "RPC error", e.data)
        }
        else -> throw ProviderError(4200, "Dawny doesn't support $method")
    }

    private fun accounts(origin: String, wallet: WalletAccount): JsonArray =
        if (key(origin, wallet.address) in connected) buildJsonArray { add(JsonPrimitive(wallet.address.lowercase())) } else JsonArray(emptyList())

    private fun permissions(origin: String, wallet: WalletAccount): JsonArray =
        if (key(origin, wallet.address) in connected) buildJsonArray { add(buildJsonObject { put("parentCapability", "eth_accounts") }) }
        else JsonArray(emptyList())

    private suspend fun connect(origin: String, mainFrame: Boolean, wallet: WalletAccount, network: ChainNetwork) {
        if (key(origin, wallet.address) in connected) return
        if (!mainFrame) throw ProviderError(4100, "Embedded frames can't connect to Dawny")
        if (!ask(DappApproval.Connect(origin, wallet, network))) throw ProviderError(4001, "The user rejected the request")
        connected += key(origin, wallet.address)
    }

    private fun requireConnected(origin: String, wallet: WalletAccount) {
        if (key(origin, wallet.address) !in connected) throw ProviderError(4100, "Connect to Dawny first")
    }

    private fun checkSigner(requested: String?, wallet: WalletAccount) {
        if (requested != null && !requested.equals(wallet.address, ignoreCase = true)) {
            throw ProviderError(4100, "That account isn't the one connected to this site")
        }
    }

    private suspend fun personalSign(origin: String, mainFrame: Boolean, params: JsonArray, wallet: WalletAccount): JsonElement {
        requireConnected(origin, wallet)
        if (!mainFrame) throw ProviderError(4100, "Embedded frames can't request signatures")
        val values = params.mapNotNull { it.jsonPrimitive.contentOrNull }
        // Sites disagree on the order of [message, address]; take whichever is our address.
        val address = values.firstOrNull { it.equals(wallet.address, ignoreCase = true) }
        checkSigner(address ?: values.getOrNull(1), wallet)
        val message = values.firstOrNull { !it.equals(wallet.address, ignoreCase = true) } ?: ""
        val bytes = decodeMessage(message)
        val text = bytes.decodeToString().takeIf { decoded -> decoded.all { it == '\n' || it == '\t' || !it.isISOControl() } }
            ?: ("0x" + Hex.encode(bytes))
        if (!ask(DappApproval.SignMessage(origin, wallet, text))) throw ProviderError(4001, "The user rejected the request")
        return withKey(wallet) { key -> JsonPrimitive(TransactionSigner.signMessageHash(TransactionSigner.personalMessageHash(bytes), key)) }
    }

    private suspend fun signTyped(
        origin: String,
        mainFrame: Boolean,
        params: JsonArray,
        wallet: WalletAccount,
        network: ChainNetwork,
    ): JsonElement {
        requireConnected(origin, wallet)
        if (!mainFrame) throw ProviderError(4100, "Embedded frames can't request signatures")
        checkSigner(params.getOrNull(0)?.jsonPrimitive?.contentOrNull, wallet)
        val raw = params.getOrNull(1) ?: throw ProviderError(-32602, "Missing typed data")
        val data = try {
            if (raw is JsonObject) TypedData.from(raw) else TypedData.parse(raw.jsonPrimitive.content)
        } catch (e: Exception) {
            throw ProviderError(-32602, "Couldn't read the typed data: ${e.message}")
        }
        data.chainId?.let {
            if (it != network.chainId) throw ProviderError(-32602, "This signature is for chain $it, but Dawny is on ${network.displayName}")
        }
        val digest = try {
            data.digest()
        } catch (e: Exception) {
            throw ProviderError(-32602, "Couldn't read the typed data: ${e.message}")
        }
        val approval = DappApproval.SignTyped(
            origin = origin,
            wallet = wallet,
            primaryType = data.primaryType,
            domainName = data.domain["name"]?.jsonPrimitive?.contentOrNull,
            pretty = prettyJson(data.message),
        )
        if (!ask(approval)) throw ProviderError(4001, "The user rejected the request")
        return withKey(wallet) { key -> JsonPrimitive(TransactionSigner.signMessageHash(digest, key)) }
    }

    private suspend fun sendTransaction(
        origin: String,
        mainFrame: Boolean,
        params: JsonArray,
        wallet: WalletAccount,
        network: ChainNetwork,
    ): JsonElement {
        requireConnected(origin, wallet)
        if (!mainFrame) throw ProviderError(4100, "Embedded frames can't send transactions")
        val request = params.firstOrNull()?.jsonObject ?: throw ProviderError(-32602, "Missing transaction")
        fun field(name: String) = request[name]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        checkSigner(field("from"), wallet)
        val to = field("to")?.takeIf { it.length == 42 }
            ?: throw ProviderError(4200, "Dawny can't deploy contracts")
        val value = field("value")?.let(::quantity) ?: BigInteger.ZERO
        val data = field("data")?.let { Hex.decode(it.removePrefix("0x").let { h -> if (h.length % 2 == 1) "0$h" else h }) }
            ?: field("input")?.let { Hex.decode(it.removePrefix("0x")) }
            ?: ByteArray(0)

        val tx = try {
            val rpc = container.rpc
            val nonce = rpc.pendingNonce(network, wallet.address)
            val gasPrice = rpc.gasPrice(network)
            val gasLimit = field("gas")?.let(::quantity)
                ?: rpc.estimateGas(network, wallet.address, to, value, field("data") ?: field("input"))
                    .multiply(BigInteger.valueOf(125)).divide(BigInteger.valueOf(100))
            val balance = rpc.getBalance(network, wallet.address)
            DappTx(to, value, data, nonce, gasPrice, gasLimit.max(BigInteger.valueOf(21_000)), balance, summarize(network, to, value, data))
        } catch (e: RpcException) {
            throw ProviderError(-32603, "The network says this transaction would fail: ${e.message}")
        }

        if (!ask(DappApproval.SendTx(origin, wallet, network, tx))) throw ProviderError(4001, "The user rejected the request")

        val signed = withKey(wallet) { key ->
            TransactionSigner.sign(LegacyTransaction(tx.nonce, tx.gasPrice, tx.gasLimit, to, value, data, network.chainId), key)
        }
        // Saved before sending: if the answer gets lost, the approval may still go through.
        Abi.approvedSpender(data)?.let { spender ->
            val token = container.tokens.tokensFor(network).firstOrNull { it.address.equals(to, ignoreCase = true) }
            container.approvals.add(
                TokenApproval(network.chainId, wallet.address, to, spender, origin, System.currentTimeMillis(), token?.symbol, token?.decimals),
            )
        }
        val hash = try {
            container.rpc.sendTransaction(network, signed).hash
        } catch (e: RpcException) {
            throw ProviderError(-32603, e.message ?: "The network rejected the transaction")
        }
        val native = Token.native(network)
        container.activity.add(
            TxRecord(
                hash = hash,
                chainId = network.chainId,
                from = wallet.address,
                to = to,
                tokenKey = native.key,
                symbol = native.symbol,
                decimals = native.decimals,
                amountRaw = value.toString(),
                feeRaw = tx.fee.toString(),
                nonce = tx.nonce.toLong(),
                status = TxStatus.PENDING,
                createdAt = System.currentTimeMillis(),
                label = tx.summary.title,
                origin = origin,
            ),
        )
        return JsonPrimitive(hash)
    }

    private suspend fun <T> withKey(wallet: WalletAccount, block: (ByteArray) -> T): T {
        val key = try {
            container.walletService.privateKeyFor(wallet)
        } catch (e: WalletException) {
            throw ProviderError(4100, e.message ?: "Dawny is locked")
        }
        return try {
            block(key)
        } finally {
            key.fill(0)
        }
    }

    private fun summarize(network: ChainNetwork, to: String, value: BigInteger, data: ByteArray): CallSummary {
        val native = network.symbol
        if (data.isEmpty()) {
            return CallSummary("Send $native", "${Units.amount(value, 18)} $native to ${EthAddress.short(to)}", null)
        }
        val selector = Hex.encode(data.copyOfRange(0, minOf(4, data.size)))
        val token = container.tokens.tokensFor(network).firstOrNull { it.address.equals(to, ignoreCase = true) }
        val symbol = token?.symbol ?: "token"
        fun word(i: Int): BigInteger? =
            if (data.size >= 4 + 32 * (i + 1)) BigInteger(1, data.copyOfRange(4 + 32 * i, 4 + 32 * (i + 1))) else null
        fun addressAt(i: Int): String? = word(i)?.let { "0x" + it.toString(16).padStart(40, '0') }
        fun amountAt(i: Int): String? = word(i)?.let { amount ->
            if (Abi.isUnlimited(amount)) "unlimited" else if (token != null) "${Units.amount(amount, token.decimals)} $symbol" else amount.toString()
        }
        return when (selector) {
            "095ea7b3" -> {
                val unlimited = word(1)?.let(Abi::isUnlimited) == true
                CallSummary(
                    "Allow spending of $symbol",
                    "Spender ${addressAt(0)?.let { EthAddress.short(it) }}  ·  ${amountAt(1)}",
                    if (unlimited) "Unlimited approval: this contract can move all your $symbol until you revoke it." else null,
                )
            }
            "a9059cbb" -> CallSummary("Transfer $symbol", "${amountAt(1)} to ${addressAt(0)?.let { EthAddress.short(it) }}", null)
            "23b872dd" -> CallSummary("Transfer $symbol from an address", "${amountAt(2)} to ${addressAt(1)?.let { EthAddress.short(it) }}", null)
            "a22cb465" -> CallSummary(
                "Allow access to all your NFTs",
                "Operator ${addressAt(0)?.let { EthAddress.short(it) }}",
                if (word(1) == BigInteger.ONE) "This lets the operator move every NFT you hold in this collection." else null,
            )
            else -> CallSummary(
                "Contract interaction",
                "Function 0x$selector on ${EthAddress.short(to)}" +
                    if (value.signum() > 0) "  ·  sends ${Units.amount(value, 18)} $native" else "",
                null,
            )
        }
    }

    private fun decodeMessage(message: String): ByteArray =
        if (message.startsWith("0x") && message.length % 2 == 0 && message.drop(2).all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            Hex.decode(message.removePrefix("0x"))
        } else {
            message.toByteArray(Charsets.UTF_8)
        }

    private fun quantity(text: String): BigInteger =
        if (text.startsWith("0x")) BigInteger(text.removePrefix("0x").ifEmpty { "0" }, 16) else BigInteger(text)

    private fun prettyJson(element: JsonElement, indent: String = ""): String = when (element) {
        is JsonObject -> element.entries.joinToString("\n") { (k, v) ->
            if (v is JsonObject || v is JsonArray) "$indent$k:\n" + prettyJson(v, "$indent  ") else "$indent$k: ${prettyJson(v)}"
        }
        is JsonArray -> element.joinToString("\n") { prettyJson(it, "$indent- ") }
        is JsonPrimitive -> element.contentOrNull ?: "null"
        else -> "null"
    }

    private companion object {
        val READ_METHODS = setOf(
            "eth_blockNumber", "eth_call", "eth_estimateGas", "eth_gasPrice", "eth_getBalance",
            "eth_getBlockByNumber", "eth_getBlockByHash", "eth_getCode", "eth_getLogs", "eth_getStorageAt",
            "eth_getTransactionByHash", "eth_getTransactionCount", "eth_getTransactionReceipt",
            "eth_feeHistory", "eth_maxPriorityFeePerGas", "eth_syncing", "eth_getBlockTransactionCountByNumber",
            "eth_getBlockTransactionCountByHash", "eth_getTransactionByBlockHashAndIndex",
            "eth_getTransactionByBlockNumberAndIndex", "eth_getUncleCountByBlockHash", "eth_getUncleCountByBlockNumber",
            "eth_getBlockReceipts", "eth_getProof", "eth_createAccessList", "eth_blobBaseFee", "eth_protocolVersion",
            "eth_newFilter", "eth_newBlockFilter", "eth_newPendingTransactionFilter", "eth_getFilterChanges",
            "eth_getFilterLogs", "eth_uninstallFilter", "net_peerCount",
            // Already signed elsewhere; Dawny only relays it, the same as any node would.
            "eth_sendRawTransaction",
        )
    }
}

/** Public nodes that serve the plain network, the same as Dawny's own. */
private val PLAIN_NODES = listOf("bnbchain.org", "binance.org", "defibit.io", "ninicoin.io", "publicnode.com")

/** Whether a wallet_addEthereumChain request asks for nodes that aren't just the plain network's. */
internal fun wantsOtherNodes(network: ChainNetwork, params: JsonArray): Boolean {
    val urls = ((params.firstOrNull() as? JsonObject)?.get("rpcUrls") as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .orEmpty()
    fun host(url: String) = runCatching { java.net.URI(url.trim()).host?.lowercase() }.getOrNull()
    val own = network.rpcUrls.mapNotNull(::host)
    return urls.isNotEmpty() && urls.map(::host).none { h ->
        h != null && (h in own || PLAIN_NODES.any { h == it || h.endsWith(".$it") })
    }
}

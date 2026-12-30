package app.dawny.wallet.core

import app.dawny.wallet.core.net.forWallet
import app.dawny.wallet.core.net.WalletRoute
import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.JsonRpcClient
import app.dawny.wallet.core.chain.LegacyTransaction
import app.dawny.wallet.core.chain.RpcException
import app.dawny.wallet.core.chain.TransactionSigner
import app.dawny.wallet.core.crypto.Hex
import app.dawny.wallet.core.net.friendlyNetworkMessage
import app.dawny.wallet.data.ActivityRepository
import app.dawny.wallet.data.PortfolioRepository
import app.dawny.wallet.data.Token
import app.dawny.wallet.data.TokenApproval
import app.dawny.wallet.data.TxRecord
import app.dawny.wallet.data.TxStatus
import app.dawny.wallet.data.WalletAccount
import java.math.BigInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class TransferDraft(
    val wallet: WalletAccount,
    val network: ChainNetwork,
    val token: Token,
    val recipient: String,
    val amount: BigInteger,
    val viaAgent: Boolean = false,
    /** The agent's transfer card this came from, if any. */
    val agentDraftId: String? = null,
    /** Set when this takes back an approval instead of sending: [recipient] can no longer spend [token]. */
    val revoke: TokenApproval? = null,
) {
    companion object {
        fun revoking(wallet: WalletAccount, network: ChainNetwork, approval: TokenApproval) =
            TransferDraft(wallet, network, approval.asToken(), approval.spender, BigInteger.ZERO, revoke = approval)
    }
}

/** The call a token's contract gets. */
private fun TransferDraft.tokenCall(): String =
    if (revoke != null) Abi.approve(recipient, BigInteger.ZERO) else Abi.transfer(recipient, amount)

data class TransferQuote(
    val draft: TransferDraft,
    val nonce: BigInteger,
    val gasPrice: BigInteger,
    val gasLimit: BigInteger,
    val nativeBalance: BigInteger,
    /** Dawny pays the network fee, so [gasPrice] is zero. */
    val sponsored: Boolean = false,
) {
    val fee: BigInteger get() = gasPrice.multiply(gasLimit)
    val txTo: String get() = draft.token.address ?: draft.recipient
    val txValue: BigInteger get() = if (draft.token.isNative) draft.amount else BigInteger.ZERO
    val txData: ByteArray
        get() = if (draft.token.isNative) ByteArray(0)
        else Hex.decode(draft.tokenCall().removePrefix("0x"))
}

sealed interface SendPhase {
    val quote: TransferQuote
    data class Signing(override val quote: TransferQuote) : SendPhase
    data class Broadcasting(override val quote: TransferQuote) : SendPhase
    /** [answered] is false while no node has said it has the transaction. */
    data class Pending(override val quote: TransferQuote, val hash: String, val answered: Boolean = true) : SendPhase
    data class Confirmed(override val quote: TransferQuote, val hash: String) : SendPhase
    data class Failed(override val quote: TransferQuote, val message: String, val hash: String?) : SendPhase
}

/** Builds, signs and broadcasts transfers, and tracks the one in flight. */
class TransferService(
    private val rpc: JsonRpcClient,
    private val walletService: WalletService,
    private val activity: ActivityRepository,
    private val portfolio: PortfolioRepository,
    private val scope: CoroutineScope,
    private val gas: SponsoredGas,
    private val freeTransfers: suspend () -> Boolean,
) {
    /** When the sponsor last turned a signed transfer down; the next tries pay the normal fee. */
    @Volatile private var refusedAt: Long? = null

    /** The draft being reviewed; set by the send screen or the agent. */
    var draft: TransferDraft? = null
    var quote: TransferQuote? = null

    private val _phase = MutableStateFlow<SendPhase?>(null)
    val phase: StateFlow<SendPhase?> = _phase.asStateFlow()

    /** Largest native amount sendable after a simple transfer's fee. */
    suspend fun maxNative(wallet: WalletAccount, network: ChainNetwork): BigInteger = forWallet(wallet.address) {
        val balance = rpc.getBalance(network, wallet.address)
        val fee = rpc.gasPrice(network).multiply(BigInteger.valueOf(21_000))
        (balance - fee).max(BigInteger.ZERO)
    }

    suspend fun quote(draft: TransferDraft): TransferQuote = forWallet(draft.wallet.address) { quoteNow(draft) }

    private suspend fun quoteNow(draft: TransferDraft): TransferQuote {
        val network = draft.network
        val from = draft.wallet.address
        try {
            val facts = gather(draft)
            val nativeBalance = facts.nativeBalance
            val gasPrice = facts.gasPrice
            val nonce = facts.nonce
            val gasLimit = facts.gasLimit

            val covered = if (mayBeCovered(draft)) {
                val onlyOption = gasPrice.multiply(gasLimit) > nativeBalance
                gas.offer(network, from, draft.token, draft.tokenCall(), gasLimit, onlyOption)
            } else {
                null
            }
            val q = if (covered != null) {
                TransferQuote(draft, covered, BigInteger.ZERO, gasLimit, nativeBalance, sponsored = true)
            } else {
                TransferQuote(draft, nonce, gasPrice, gasLimit, nativeBalance)
            }
            val needed = if (draft.token.isNative) draft.amount + q.fee else q.fee
            if (needed > nativeBalance) {
                throw WalletException(
                    if (draft.token.isNative) "Not enough ${network.symbol} to cover the amount and network fee"
                    else "Not enough ${network.symbol} to pay the network fee",
                )
            }
            this.draft = draft
            this.quote = q
            return q
        } catch (e: WalletException) {
            throw e
        } catch (e: RpcException) {
            throw WalletException(rpcMessage(e.message))
        } catch (e: Exception) {
            throw WalletException(e.friendlyNetworkMessage())
        }
    }

    private class Facts(val nativeBalance: BigInteger, val gasPrice: BigInteger, val nonce: BigInteger, val gasLimit: BigInteger)

    /**
     * What the chain says about [draft]. Asked all at once: over the mixnet each answer
     * takes a second or more, and none of these depends on another.
     */
    private suspend fun gather(draft: TransferDraft): Facts = coroutineScope {
        val network = draft.network
        val from = draft.wallet.address
        val native = async { runCatching { rpc.getBalance(network, from) } }
        val price = async { runCatching { rpc.gasPrice(network) } }
        val nonce = async { runCatching { rpc.pendingNonce(network, from) } }
        val holding = if (draft.token.isNative || draft.revoke != null) null else async {
            runCatching { Abi.decodeUint(rpc.ethCall(network, draft.token.address!!, Abi.balanceOf(from))) }
        }
        val estimate = async {
            runCatching {
                if (draft.token.isNative) rpc.estimateGas(network, from, draft.recipient, draft.amount, null)
                else rpc.estimateGas(network, from, draft.token.address!!, BigInteger.ZERO, draft.tokenCall())
            }
        }
        // Read in this order, so a wallet that's short of the token hears that first.
        val nativeBalance = native.await().getOrThrow()
        val gasPrice = price.await().getOrThrow()
        val nextNonce = nonce.await().getOrThrow()
        if (holding != null && draft.amount > holding.await().getOrThrow()) {
            throw WalletException("Not enough ${draft.token.symbol} in this wallet")
        }
        val gasLimit = if (draft.token.isNative) {
            estimate.await().getOrDefault(BigInteger.valueOf(21_000)).max(BigInteger.valueOf(21_000))
        } else {
            estimate.await().getOrThrow().multiply(BigInteger.valueOf(12)).divide(BigInteger.TEN)
        }
        Facts(nativeBalance, gasPrice, nextNonce, gasLimit)
    }

    /** Gets a possible free transfer of [token] ready while the user fills in the rest. */
    suspend fun prepare(wallet: WalletAccount, network: ChainNetwork, token: Token) {
        if (mayBeCovered(network, token)) gas.prepare(wallet.address)
    }

    private suspend fun mayBeCovered(draft: TransferDraft): Boolean =
        draft.revoke == null && mayBeCovered(draft.network, draft.token)

    private suspend fun mayBeCovered(network: ChainNetwork, token: Token): Boolean {
        val refused = refusedAt
        return gas.covers(network, token) &&
            (refused == null || System.currentTimeMillis() - refused > REFUSED_MS) &&
            freeTransfers()
    }

    private val _agentSent = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8)

    /** (agent draft id, transaction hash) each time a transfer the agent drafted is broadcast. */
    val agentSent: SharedFlow<Pair<String, String>> = _agentSent.asSharedFlow()

    /** Signs and broadcasts [quote]. Progress is published on [phase]. */
    fun send(quote: TransferQuote) {
        _phase.value = SendPhase.Signing(quote)
        scope.launch(WalletRoute(quote.draft.wallet.address)) {
            val draft = quote.draft
            var key: ByteArray? = null
            try {
                key = walletService.privateKeyFor(draft.wallet)
                val signed = TransactionSigner.sign(
                    LegacyTransaction(
                        nonce = quote.nonce,
                        gasPrice = quote.gasPrice,
                        gasLimit = quote.gasLimit,
                        to = quote.txTo,
                        value = quote.txValue,
                        data = quote.txData,
                        chainId = draft.network.chainId,
                    ),
                    key,
                )
                key.fill(0)
                key = null

                _phase.value = SendPhase.Broadcasting(quote)
                val broadcast =
                    if (quote.sponsored) gas.send(draft.wallet.address, signed) else rpc.sendTransaction(draft.network, signed)
                val hash = broadcast.hash
                activity.add(
                    TxRecord(
                        hash = hash,
                        chainId = draft.network.chainId,
                        from = draft.wallet.address,
                        to = if (draft.revoke != null) quote.txTo else draft.recipient,
                        tokenKey = draft.token.key,
                        symbol = draft.token.symbol,
                        decimals = draft.token.decimals,
                        amountRaw = draft.amount.toString(),
                        feeRaw = quote.fee.toString(),
                        nonce = quote.nonce.toLong(),
                        status = TxStatus.PENDING,
                        createdAt = System.currentTimeMillis(),
                        viaAgent = draft.viaAgent,
                        label = draft.revoke?.let { "Revoke ${draft.token.symbol} approval" },
                        origin = draft.revoke?.origin,
                        revokes = draft.revoke?.spender,
                        sponsored = quote.sponsored,
                    ),
                )
                _phase.value = SendPhase.Pending(quote, hash, broadcast.confirmed)
                draft.agentDraftId?.let { _agentSent.tryEmit(it to hash) }

                val final = activity.records
                    .map { list -> list.firstOrNull { it.hash == hash } }
                    .first { it == null || it.status != TxStatus.PENDING }
                _phase.value = if (final == null || final.status == TxStatus.CONFIRMED) {
                    SendPhase.Confirmed(quote, hash)
                } else {
                    SendPhase.Failed(quote, final.error ?: "The transaction failed on chain", hash)
                }
                portfolio.refresh(draft.wallet.address, draft.network)
            } catch (_: SponsorRefusedException) {
                refusedAt = System.currentTimeMillis()
                _phase.value = SendPhase.Failed(quote, NOT_COVERED_MESSAGE, null)
            } catch (e: RpcException) {
                _phase.value = SendPhase.Failed(quote, rpcMessage(e.message), null)
            } catch (e: WalletException) {
                _phase.value = SendPhase.Failed(quote, e.message ?: "Couldn't send", null)
            } catch (e: Exception) {
                _phase.value = SendPhase.Failed(quote, e.friendlyNetworkMessage(), null)
            } finally {
                key?.fill(0)
            }
        }
    }

    fun clear() {
        _phase.value = null
        draft = null
        quote = null
    }

    private companion object {
        const val REFUSED_MS = 10 * 60 * 1000L
    }

    private fun rpcMessage(raw: String?): String {
        val text = raw.orEmpty().lowercase()
        return when {
            "insufficient funds" in text -> "Not enough balance to cover the amount and network fee"
            "nonce too low" in text -> "A previous transaction is still settling. Try again in a moment."
            "underpriced" in text -> "The network fee was too low. Try again."
            "execution reverted" in text -> "The token contract rejected this transaction"
            else -> raw?.take(140) ?: "The network rejected the transaction"
        }
    }
}

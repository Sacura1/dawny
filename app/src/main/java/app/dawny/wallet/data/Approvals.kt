package app.dawny.wallet.data

import android.util.AtomicFile
import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.JsonRpcClient
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.core.net.forWallet
import java.io.File
import java.io.IOException
import java.math.BigInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive

/** A contract that was allowed to spend one of a wallet's tokens, from a transaction signed here. */
@Serializable
data class TokenApproval(
    val chainId: Long,
    val owner: String,
    val token: String,
    val spender: String,
    /** The site that asked for it. */
    val origin: String?,
    val approvedAt: Long,
    /** Null when the token isn't in the wallet's list; read from the contract later. */
    val symbol: String? = null,
    val decimals: Int? = null,
) {
    val key: String get() = "$chainId:$owner:$token:$spender".lowercase()
    val network: ChainNetwork? get() = ChainNetwork.byChainId(chainId)
    val site: String? get() = origin?.substringAfter("://")

    fun asToken() = Token(chainId, token, symbol ?: EthAddress.short(token), symbol ?: "Token", decimals ?: 0)
}

/** What the contract says now. A null [amount] means it couldn't be read, never "nothing". */
data class ApprovalCheck(val approval: TokenApproval, val amount: BigInteger?) {
    val open: Boolean get() = amount == null || amount.signum() > 0
}

/** The newest approval for each token and spender, newest first. */
internal fun List<TokenApproval>.with(approval: TokenApproval): List<TokenApproval> =
    listOf(approval) + filterNot { it.key == approval.key }

internal fun List<TokenApproval>.ownedBy(wallet: String): List<TokenApproval> =
    filter { it.owner.equals(wallet, ignoreCase = true) }

/**
 * Reads what each of one wallet's [approvals] still allows, one batched request per network.
 * One that can't be read comes back without an amount.
 */
internal suspend fun checkApprovals(
    rpc: JsonRpcClient,
    wallet: String,
    approvals: List<TokenApproval>,
): List<ApprovalCheck> = forWallet(wallet) {
    val checked = approvals.ownedBy(wallet).groupBy { it.network }.flatMap { (network, list) ->
        if (network == null) return@flatMap list.map { ApprovalCheck(it, null) }
        val unnamed = list.filter { it.symbol == null || it.decimals == null }.distinctBy { it.token.lowercase() }
        val calls = list.map { rpc.ethCallCall(it.token, Abi.allowance(it.owner, it.spender)) } +
            unnamed.flatMap { listOf(rpc.ethCallCall(it.token, "0x${Abi.SYMBOL}"), rpc.ethCallCall(it.token, "0x${Abi.DECIMALS}")) }
        val answers = try {
            rpc.batch(network, calls).map { answer -> answer.mapCatching { it.jsonPrimitive.content }.getOrNull() }
        } catch (_: IOException) {
            return@flatMap list.map { ApprovalCheck(it, null) }
        }
        val details = unnamed.withIndex().associate { (i, it) ->
            val at = list.size + i * 2
            it.token.lowercase() to
                (answers[at]?.let(Abi::decodeString) to answers[at + 1]?.let(Abi::decodeWord)?.toInt()?.takeIf { d -> d in 0..36 })
        }
        list.mapIndexed { i, it ->
            val found = details[it.token.lowercase()]
            ApprovalCheck(
                it.copy(symbol = it.symbol ?: found?.first, decimals = it.decimals ?: found?.second),
                answers[i]?.let(Abi::decodeWord),
            )
        }
    }
    checked.sortedByDescending { it.approval.approvedAt }
}

/** The token approvals signed in Dawny, kept on this phone. */
class ApprovalRepository(file: File, private val rpc: JsonRpcClient) {
    private val atomic = AtomicFile(file)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(TokenApproval.serializer())

    private val _approvals = MutableStateFlow(load())
    val approvals: StateFlow<List<TokenApproval>> = _approvals.asStateFlow()

    suspend fun add(approval: TokenApproval) = withContext(Dispatchers.IO) {
        _approvals.update { it.with(approval).also(::persist) }
    }

    /** The approvals of [wallet] that are still open, or couldn't be checked. */
    suspend fun check(wallet: String): List<ApprovalCheck> =
        checkApprovals(rpc, wallet, _approvals.value).filter { it.open }

    private fun load(): List<TokenApproval> =
        if (!atomic.baseFile.exists()) emptyList()
        else runCatching { json.decodeFromString(serializer, atomic.readFully().decodeToString()) }.getOrDefault(emptyList())

    private fun persist(list: List<TokenApproval>) {
        val stream = atomic.startWrite()
        try {
            stream.write(json.encodeToString(serializer, list).toByteArray())
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }
}

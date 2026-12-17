package app.dawny.wallet.data

import android.util.AtomicFile
import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.JsonRpcClient
import app.dawny.wallet.core.crypto.EthAddress
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class Token(
    val chainId: Long,
    /** Contract address, or null for the network's native coin. */
    val address: String?,
    val symbol: String,
    val name: String,
    val decimals: Int,
    val custom: Boolean = false,
    /** Shown even with a zero balance. */
    val pinned: Boolean = false,
) {
    val isNative: Boolean get() = address == null
    val key: String get() = keyOf(chainId, address)
    val network: ChainNetwork? get() = ChainNetwork.byChainId(chainId)

    companion object {
        fun keyOf(chainId: Long, address: String?) = "$chainId:${address?.lowercase() ?: "native"}"

        fun native(network: ChainNetwork) = Token(
            chainId = network.chainId,
            address = null,
            symbol = network.symbol,
            name = if (network == ChainNetwork.BSC_TESTNET) "Test BNB" else "BNB",
            decimals = 18,
            pinned = true,
        )
    }
}

private fun bep20(chain: ChainNetwork, address: String, symbol: String, name: String, decimals: Int = 18, pinned: Boolean = false) =
    Token(chain.chainId, EthAddress.toChecksum(address), symbol, name, decimals, pinned = pinned)

/** Well-known tokens per network. Custom tokens are added by contract address. */
private val defaultTokens: Map<ChainNetwork, List<Token>> = mapOf(
    ChainNetwork.BSC to listOf(
        bep20(ChainNetwork.BSC, "0x55d398326f99059fF775485246999027B3197955", "USDT", "Tether USD", pinned = true),
        bep20(ChainNetwork.BSC, "0x8AC76a51cc950d9822D68b83fE1Ad97B32Cd580d", "USDC", "USD Coin", pinned = true),
        bep20(ChainNetwork.BSC, "0x2170Ed0880ac9A755fd29B2688956BD959F933F8", "ETH", "Ethereum"),
        bep20(ChainNetwork.BSC, "0x7130d2A12B9BCbFAe4f2634d864A1Ee1Ce3Ead9c", "BTCB", "Bitcoin BEP2"),
        bep20(ChainNetwork.BSC, "0x0E09FaBB73Bd3Ade0a17ECC321fD13a19e81cE82", "CAKE", "PancakeSwap"),
        bep20(ChainNetwork.BSC, "0xc5f0f7b66764F6ec8C8Dff7BA683102295E16409", "FDUSD", "First Digital USD"),
    ),
    ChainNetwork.OPBNB to listOf(
        bep20(ChainNetwork.OPBNB, "0x9e5AAC1Ba1a2e6aEd6b32689DFcF62A509Ca96f3", "USDT", "Tether USD", pinned = true),
    ),
    ChainNetwork.BSC_TESTNET to listOf(
        bep20(ChainNetwork.BSC_TESTNET, "0x337610d27c682E347C9cD60BD4b3b107C9d34dDd", "USDT", "Tether USD (test)", pinned = true),
    ),
)

class TokenRepository(file: File, private val rpc: JsonRpcClient) {
    private val atomic = AtomicFile(file)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Token.serializer())

    private val _custom = MutableStateFlow(load())
    val custom: StateFlow<List<Token>> = _custom.asStateFlow()

    fun tokensFor(network: ChainNetwork, custom: List<Token> = _custom.value): List<Token> {
        val defaults = defaultTokens[network].orEmpty()
        val extra = custom.filter { it.chainId == network.chainId && defaults.none { d -> d.key == it.key } }
        return listOf(Token.native(network)) + defaults + extra
    }

    fun find(key: String): Token? {
        val chainId = key.substringBefore(':').toLongOrNull() ?: return null
        val network = ChainNetwork.byChainId(chainId) ?: return null
        return tokensFor(network).firstOrNull { it.key == key }
    }

    fun findBySymbol(network: ChainNetwork, symbol: String): Token? =
        tokensFor(network).firstOrNull { it.symbol.equals(symbol.trim(), ignoreCase = true) }

    /** Reads name, symbol and decimals from the contract. */
    suspend fun lookup(network: ChainNetwork, address: String): Token = coroutineScope {
        val checksum = EthAddress.toChecksum(address)
        val name = async { runCatching { Abi.decodeString(rpc.ethCall(network, checksum, "0x${Abi.NAME}")) }.getOrNull() }
        val symbol = async { runCatching { Abi.decodeString(rpc.ethCall(network, checksum, "0x${Abi.SYMBOL}")) }.getOrNull() }
        val decimals = async { rpc.ethCall(network, checksum, "0x${Abi.DECIMALS}") }
        val decimalsHex = decimals.await()
        if (decimalsHex.removePrefix("0x").isEmpty()) {
            throw IllegalStateException("No BEP-20 token found at this address on ${network.displayName}")
        }
        val dec = Abi.decodeUint(decimalsHex).toInt()
        require(dec in 0..36) { "This contract reports an invalid number of decimals" }
        val sym = symbol.await() ?: throw IllegalStateException("This contract doesn't report a token symbol")
        Token(network.chainId, checksum, sym, name.await() ?: sym, dec, custom = true)
    }

    suspend fun add(token: Token) = mutate { list -> list.filterNot { it.key == token.key } + token.copy(custom = true) }

    suspend fun remove(key: String) = mutate { list -> list.filterNot { it.key == key } }

    private suspend fun mutate(transform: (List<Token>) -> List<Token>) = withContext(Dispatchers.IO) {
        _custom.update { transform(it).also(::persist) }
    }

    private fun load(): List<Token> =
        if (!atomic.baseFile.exists()) emptyList()
        else runCatching { json.decodeFromString(serializer, atomic.readFully().decodeToString()) }.getOrDefault(emptyList())

    private fun persist(list: List<Token>) {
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

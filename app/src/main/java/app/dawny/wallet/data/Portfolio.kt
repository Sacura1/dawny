package app.dawny.wallet.data

import app.dawny.wallet.core.net.forWallet
import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.JsonRpcClient
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.chain.quantity
import kotlinx.serialization.json.jsonPrimitive
import app.dawny.wallet.core.net.friendlyNetworkMessage
import java.math.BigDecimal
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

data class Holding(
    val token: Token,
    val raw: BigInteger,
    val price: Price?,
) {
    val amount: BigDecimal get() = Units.toDecimal(raw, token.decimals)
    val valueUsd: BigDecimal? get() = price?.let { amount.multiply(it.usd) }
}

data class PortfolioState(
    val holdings: List<Holding> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val updatedAt: Long = 0,
) {
    val totalUsd: BigDecimal?
        get() = if (holdings.none { it.price != null }) null
        else holdings.mapNotNull { it.valueUsd }.fold(BigDecimal.ZERO, BigDecimal::add)

    /** Dollar change over 24 hours, from each asset's percentage move. */
    val change24hUsd: BigDecimal?
        get() {
            val priced = holdings.filter { it.price?.change24h != null && it.valueUsd != null }
            if (priced.isEmpty()) return null
            return priced.fold(BigDecimal.ZERO) { acc, h ->
                val pct = h.price!!.change24h!!
                val now = h.valueUsd!!
                // value_then = now / (1 + pct/100); change = now - value_then
                val then = now.toDouble() / (1 + pct / 100.0)
                acc + BigDecimal(now.toDouble() - then)
            }
        }

    /** Tokens worth showing on the home screen: pinned ones, custom ones, and anything held. */
    val visible: List<Holding>
        get() = holdings
            .filter { it.token.pinned || it.token.custom || it.raw.signum() > 0 }
            .sortedWith(
                compareByDescending<Holding> { it.token.isNative }
                    .thenByDescending { it.valueUsd ?: BigDecimal.ZERO }
                    .thenByDescending { it.raw.signum() }
                    .thenBy { it.token.symbol },
            )

    fun holding(key: String): Holding? = holdings.firstOrNull { it.token.key == key }
}

/** Balances and prices per wallet and network, refreshed on demand. */
class PortfolioRepository(
    private val rpc: JsonRpcClient,
    private val prices: PriceService,
    private val tokens: TokenRepository,
    private val activity: ActivityRepository,
    private val cache: PortfolioCache? = null,
    /**
     * Debug builds only: balances by token symbol to show instead of the chain's, for store
     * screenshots. Prices stay real. Never cached and never turned into activity.
     */
    private val demoBalances: () -> Map<String, BigDecimal>? = { null },
) {
    private val states = ConcurrentHashMap<String, MutableStateFlow<PortfolioState>>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val rpcLimit = Semaphore(4)

    /**
     * All balances in one batched RPC request. The native balance must answer; a token
     * whose contract call fails counts as zero.
     */
    private suspend fun balances(address: String, network: ChainNetwork, list: List<Token>): List<BigInteger> {
        val calls = list.map { token ->
            if (token.isNative) rpc.balanceCall(address) else rpc.ethCallCall(token.address!!, Abi.balanceOf(address))
        }
        val results = try {
            rpc.batch(network, calls)
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            if (e is app.dawny.wallet.core.net.BlockedByPrivacyModeException) throw e
            // Fall back to one call per token if the node rejects batches.
            return coroutineScope {
                list.map { token ->
                    async {
                        if (token.isNative) {
                            rpc.getBalance(network, address)
                        } else {
                            runCatching { Abi.decodeUint(rpc.ethCall(network, token.address!!, Abi.balanceOf(address))) }
                                .getOrElse { if (it is CancellationException) throw it else BigInteger.ZERO }
                        }
                    }
                }.awaitAll()
            }
        }
        return list.mapIndexed { i, token ->
            val result = results[i]
            if (token.isNative) {
                result.getOrThrow().quantity()
            } else {
                result.mapCatching { Abi.decodeUint(it.jsonPrimitive.content) }.getOrDefault(BigInteger.ZERO)
            }
        }
    }

    private fun key(address: String, network: ChainNetwork) = "${network.chainId}:${address.lowercase()}"

    /** Starts from the cached balances when there are some, so screens never open empty. */
    fun state(address: String, network: ChainNetwork): StateFlow<PortfolioState> {
        val k = key(address, network)
        return states.getOrPut(k) { MutableStateFlow(cache?.get(k) ?: PortfolioState()) }
    }

    /** Once the cache file has been read, fills any screen that opened before it was ready. */
    fun seedFromCache() {
        val cache = cache ?: return
        states.forEach { (k, flow) ->
            if (!flow.value.loaded) cache.get(k)?.let { cached -> flow.update { if (it.loaded) it else cached.copy(loading = it.loading) } }
        }
    }

    suspend fun refresh(address: String, network: ChainNetwork): Unit = forWallet(address) { refreshNow(address, network) }

    private suspend fun refreshNow(address: String, network: ChainNetwork) {
        val k = key(address, network)
        val flow = states.getOrPut(k) { MutableStateFlow(cache?.get(k) ?: PortfolioState()) }
        val lock = locks.getOrPut(k) { Mutex() }
        if (lock.isLocked) return
        lock.withLock {
            flow.update { it.copy(loading = true, error = null) }
            try {
                val list = tokens.tokensFor(network)
                val holdings = coroutineScope {
                    val priceJob = async { runCatching { prices.prices(list) }.getOrDefault(emptyMap()) }
                    val balances = rpcLimit.withPermit { balances(address, network, list) }
                    val priceMap = priceJob.await()
                    list.mapIndexed { i, token -> Holding(token, balances[i], priceMap[token.key]) }
                }
                val demo = demoBalances()
                if (demo != null) {
                    flow.value = PortfolioState(
                        holdings.map { h ->
                            demo[h.token.symbol.uppercase()]?.let { h.copy(raw = it.movePointRight(h.token.decimals).toBigInteger()) } ?: h
                        },
                        loading = false, loaded = true, updatedAt = System.currentTimeMillis(),
                    )
                    return@withLock
                }
                val fresh = PortfolioState(holdings, loading = false, loaded = true, updatedAt = System.currentTimeMillis())
                flow.value = fresh
                cache?.put(k, fresh)
                activity.observeBalances(address, network, holdings.map { it.token to it.raw })
            } catch (e: CancellationException) {
                flow.update { it.copy(loading = false) }
                throw e
            } catch (e: Exception) {
                flow.update { it.copy(loading = false, error = e.friendlyNetworkMessage()) }
            }
        }
    }
}

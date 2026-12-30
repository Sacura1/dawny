package app.dawny.wallet.data

import app.dawny.wallet.core.net.forWallet
import app.dawny.wallet.core.net.OtherWalletRouteException
import android.util.AtomicFile
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.JsonRpcClient
import java.io.File
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

@Serializable
enum class TxStatus { PENDING, CONFIRMED, FAILED }

@Serializable
enum class TxKind {
    /** Signed and broadcast from this phone. */
    SENT,
    /** Noticed as a balance increase; sender and hash are unknown. */
    DETECTED,
}

@Serializable
data class TxRecord(
    val hash: String,
    val chainId: Long,
    val from: String,
    val to: String,
    val tokenKey: String,
    val symbol: String,
    val decimals: Int,
    val amountRaw: String,
    val feeRaw: String,
    val nonce: Long,
    val status: TxStatus,
    val createdAt: Long,
    val confirmedAt: Long? = null,
    val blockNumber: Long? = null,
    val error: String? = null,
    val viaAgent: Boolean = false,
    val kind: TxKind = TxKind.SENT,
    /** What a dApp transaction did, e.g. "Allow spending of USDT". */
    val label: String? = null,
    /** The site that asked for it, for dApp transactions. */
    val origin: String? = null,
    /** The contract whose approval this transaction takes back, if that's what it does. */
    val revokes: String? = null,
    /** Dawny paid the network fee. */
    val sponsored: Boolean = false,
) {
    val detected: Boolean get() = kind == TxKind.DETECTED

    /** Whether this record is money coming in to [address]. */
    fun incomingFor(address: String): Boolean =
        detected || (to.equals(address, ignoreCase = true) && !from.equals(address, ignoreCase = true))

    fun involves(address: String): Boolean =
        from.equals(address, ignoreCase = true) || to.equals(address, ignoreCase = true)

    val amount: BigInteger get() = BigInteger(amountRaw)
    val fee: BigInteger get() = BigInteger(feeRaw)
    val network: ChainNetwork? get() = ChainNetwork.byChainId(chainId)
}

/**
 * Transactions sent from this device. Dawny keeps its own history instead of asking
 * an indexer, so no third party learns which addresses belong together.
 */
class ActivityRepository(
    file: File,
    balancesFile: File,
    private val rpc: JsonRpcClient,
    private val scope: CoroutineScope,
) {
    private val atomic = AtomicFile(file)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(TxRecord.serializer())
    private val watchers = ConcurrentHashMap<String, Job>()
    private val balancesAtomic = AtomicFile(balancesFile)
    private val balanceSerializer = MapSerializer(String.serializer(), String.serializer())
    private val baselines: MutableMap<String, String> by lazy { loadBaselines().toMutableMap() }
    private val baselineLock = Mutex()

    private val _records = MutableStateFlow(load())
    val records: StateFlow<List<TxRecord>> = _records.asStateFlow()

    /** Called once at start-up so transactions still pending when the app closed get resolved. */
    fun resumeWatching() {
        _records.value.filter { it.status == TxStatus.PENDING }.forEach { watch(it.hash) }
    }

    /**
     * Compares fresh balances with the last ones seen. A rise that no transfer between the
     * user's own wallets explains becomes a "received" entry. This stands in for an indexer,
     * which would learn every address the user owns.
     */
    suspend fun observeBalances(
        address: String,
        network: ChainNetwork,
        balances: List<Pair<Token, BigInteger>>,
    ) = baselineLock.withLock {
        val now = System.currentTimeMillis()
        val found = mutableListOf<TxRecord>()
        var changed = false
        for ((token, raw) in balances) {
            val key = "${network.chainId}:${address.lowercase()}:${token.key}"
            val previous = baselines[key]?.toBigIntegerOrNull()
            if (previous == raw) continue
            baselines[key] = raw.toString()
            changed = true
            if (previous == null || raw <= previous) continue
            val delta = raw - previous
            val explained = _records.value.any {
                it.kind == TxKind.SENT &&
                    it.chainId == network.chainId &&
                    it.tokenKey == token.key &&
                    it.to.equals(address, ignoreCase = true) &&
                    it.amount == delta &&
                    now - it.createdAt < 6 * 60 * 60 * 1000L
            }
            if (explained) continue
            found += TxRecord(
                hash = "detected:${network.chainId}:${address.lowercase()}:${token.key}:$now",
                chainId = network.chainId,
                from = "",
                to = address,
                tokenKey = token.key,
                symbol = token.symbol,
                decimals = token.decimals,
                amountRaw = delta.toString(),
                feeRaw = "0",
                nonce = -1,
                status = TxStatus.CONFIRMED,
                createdAt = now,
                confirmedAt = now,
                kind = TxKind.DETECTED,
            )
        }
        if (changed) withContext(Dispatchers.IO) { persistBaselines() }
        if (found.isNotEmpty()) mutate { list -> found + list }
    }

    private fun loadBaselines(): Map<String, String> =
        runCatching { json.decodeFromString(balanceSerializer, balancesAtomic.readFully().decodeToString()) }
            .getOrDefault(emptyMap())

    private fun persistBaselines() {
        val stream = balancesAtomic.startWrite()
        try {
            stream.write(json.encodeToString(balanceSerializer, baselines.toMap()).toByteArray())
            balancesAtomic.finishWrite(stream)
        } catch (e: Exception) {
            balancesAtomic.failWrite(stream)
        }
    }

    fun find(hash: String): TxRecord? = _records.value.firstOrNull { it.hash.equals(hash, ignoreCase = true) }

    suspend fun add(record: TxRecord) {
        mutate { list -> listOf(record) + list.filterNot { it.hash == record.hash } }
        watch(record.hash)
    }

    fun watch(hash: String) {
        if (watchers[hash]?.isActive == true) return
        watchers[hash] = scope.launch {
            var attempt = 0
            var overtaken = 0
            while (attempt < 120) {
                val record = find(hash) ?: return@launch
                if (record.status != TxStatus.PENDING) return@launch
                val network = record.network ?: return@launch
                // Asked through the sending wallet's own tunnel; while another wallet's is
                // open the check waits, rather than tie the two wallets together.
                val answer = runCatching { forWallet(record.from) { rpc.receipt(network, hash) } }
                if (answer.exceptionOrNull() is OtherWalletRouteException) {
                    delay(6_000)
                    continue
                }
                val receipt = answer.getOrNull()
                if (receipt != null) {
                    val fee = receipt.effectiveGasPrice?.let { receipt.gasUsed.multiply(it) }
                    mutate { list ->
                        list.map {
                            if (it.hash != hash) it else it.copy(
                                status = if (receipt.status) TxStatus.CONFIRMED else TxStatus.FAILED,
                                blockNumber = receipt.blockNumber,
                                confirmedAt = System.currentTimeMillis(),
                                feeRaw = fee?.toString() ?: it.feeRaw,
                                error = if (receipt.status) null else "The transaction was reverted on chain",
                            )
                        }
                    }
                    return@launch
                }
                // Once a later transaction has settled under the same number, this one never
                // can. Nodes can lag behind each other, so that has to hold several times.
                if (answer.isSuccess && record.nonce >= 0 && attempt >= 10) {
                    val settled = runCatching { forWallet(record.from) { rpc.settledNonce(network, record.from) } }.getOrNull()
                    if (settled != null) overtaken = if (settled.toLong() > record.nonce) overtaken + 1 else 0
                    if (overtaken >= 5) {
                        markFailed(hash, "Another transaction was sent in its place, so this one didn't happen")
                        return@launch
                    }
                }
                attempt++
                delay(if (attempt < 20) 2_000 else 6_000)
            }
        }
    }

    suspend fun markFailed(hash: String, reason: String) = mutate { list ->
        list.map { if (it.hash == hash) it.copy(status = TxStatus.FAILED, error = reason) else it }
    }

    private suspend fun mutate(transform: (List<TxRecord>) -> List<TxRecord>) = withContext(Dispatchers.IO) {
        _records.update { transform(it).also(::persist) }
    }

    private fun load(): List<TxRecord> =
        if (!atomic.baseFile.exists()) emptyList()
        else runCatching { json.decodeFromString(serializer, atomic.readFully().decodeToString()) }.getOrDefault(emptyList())

    private fun persist(list: List<TxRecord>) {
        val stream = atomic.startWrite()
        try {
            stream.write(json.encodeToString(serializer, list.take(500)).toByteArray())
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }
}

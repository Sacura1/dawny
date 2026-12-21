package app.dawny.wallet.data

import app.dawny.wallet.core.vault.KeystoreCipher
import app.dawny.wallet.core.vault.SealedBox
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class CachedHolding(val token: String, val raw: String, val usd: String? = null, val change: Double? = null)

@Serializable
private data class CachedPortfolio(val updatedAt: Long, val holdings: List<CachedHolding>)

@Serializable
private data class PortfolioFile(val entries: Map<String, CachedPortfolio> = emptyMap())

/**
 * The last balances seen for each wallet and network, so the home screen opens with real
 * numbers instead of placeholders while fresh ones load. Encrypted with a key that never
 * leaves the phone's keystore, like the chats.
 */
class PortfolioCache(
    private val file: File,
    private val tokens: TokenRepository,
    private val cipher: KeystoreCipher = KeystoreCipher("dawny_portfolio_cache"),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    @Volatile
    private var entries: Map<String, CachedPortfolio> = emptyMap()

    @Volatile
    var loaded = false
        private set

    /** Reads the file once; [keep] lists the addresses still in the app, others are dropped. */
    suspend fun load(keep: Set<String>) = lock.withLock {
        withContext(Dispatchers.IO) {
            val all = read()
            entries = all.filterKeys { key -> key.substringAfter(':') in keep }
            if (entries.size != all.size) write(entries)
        }
        loaded = true
    }

    fun get(key: String): PortfolioState? {
        val cached = entries[key] ?: return null
        val holdings = cached.holdings.mapNotNull { h ->
            val token = tokens.find(h.token) ?: return@mapNotNull null
            val raw = h.raw.toBigIntegerOrNull() ?: return@mapNotNull null
            Holding(token, raw, h.usd?.toBigDecimalOrNull()?.let { Price(it, h.change) })
        }
        if (holdings.isEmpty()) return null
        return PortfolioState(holdings, loading = false, loaded = true, updatedAt = cached.updatedAt)
    }

    suspend fun put(key: String, state: PortfolioState) = lock.withLock {
        val entry = CachedPortfolio(
            updatedAt = state.updatedAt,
            holdings = state.holdings.map {
                CachedHolding(it.token.key, it.raw.toString(), it.price?.usd?.toPlainString(), it.price?.change24h)
            },
        )
        entries = entries + (key to entry)
        withContext(Dispatchers.IO) { write(entries) }
    }

    private fun read(): Map<String, CachedPortfolio> = runCatching {
        if (!file.exists()) return emptyMap()
        val box = json.decodeFromString(SealedBox.serializer(), file.readText())
        json.decodeFromString(PortfolioFile.serializer(), cipher.open(box).decodeToString()).entries
    }.getOrElse { emptyMap() }

    private fun write(map: Map<String, CachedPortfolio>) {
        runCatching {
            val plain = json.encodeToString(PortfolioFile.serializer(), PortfolioFile(map)).toByteArray()
            val sealed = json.encodeToString(SealedBox.serializer(), cipher.seal(plain))
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(sealed)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    private fun String.toBigIntegerOrNull(): BigInteger? = runCatching { BigInteger(this) }.getOrNull()
    private fun String.toBigDecimalOrNull(): BigDecimal? = runCatching { BigDecimal(this) }.getOrNull()
}

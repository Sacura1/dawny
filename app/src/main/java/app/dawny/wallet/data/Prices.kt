package app.dawny.wallet.data

import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.net.HttpRequest
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.Purpose
import java.math.BigDecimal
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class Price(val usd: BigDecimal, val change24h: Double?)

data class ChartPoint(val time: Long, val price: Double)

enum class ChartRange(val label: String, val interval: String, val limit: Int) {
    DAY("1D", "15m", 96),
    WEEK("1W", "2h", 84),
    MONTH("1M", "12h", 60),
    YEAR("1Y", "1w", 52),
}

/**
 * Market prices and charts. Major assets come from CoinGecko in one request, with
 * Binance's public market-data API as a fallback; custom tokens are priced by
 * contract address through CoinGecko.
 */
class PriceService(private val net: NetworkClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = ConcurrentHashMap<String, Pair<Long, Price?>>()

    /** Binance spot base asset for tokens we know. USDT is the quote currency itself. */
    private fun binanceBase(token: Token): String? {
        if (token.custom) return null
        return when (token.symbol.uppercase()) {
            "BNB" -> "BNB"
            "ETH" -> "ETH"
            "BTCB" -> "BTC"
            "CAKE" -> "CAKE"
            "USDC" -> "USDC"
            "FDUSD" -> "FDUSD"
            else -> null
        }
    }

    /** CoinGecko coin id for tokens we know. */
    private fun geckoId(token: Token): String? {
        if (token.custom) return null
        return when (token.symbol.uppercase()) {
            "BNB" -> "binancecoin"
            "ETH" -> "ethereum"
            "BTCB" -> "bitcoin"
            "CAKE" -> "pancakeswap-token"
            "USDC" -> "usd-coin"
            "USDT" -> "tether"
            "FDUSD" -> "first-digital-usd"
            else -> null
        }
    }

    /** Set when an endpoint is unreachable (some regions block Binance), so we stop waiting on it. */
    @Volatile private var binanceDownUntil = 0L

    fun hasChart(token: Token): Boolean =
        token.network?.isTestnet == false && (geckoId(token) != null || binanceBase(token) != null)

    suspend fun prices(tokens: List<Token>): Map<String, Price> {
        val now = System.currentTimeMillis()
        val result = mutableMapOf<String, Price>()
        val wanted = tokens.filter { it.network?.isTestnet == false }

        val stale = wanted.filter { token ->
            val cached = cache[token.key]
            if (cached != null && now - cached.first < CACHE_MS) {
                cached.second?.let { result[token.key] = it }
                false
            } else true
        }
        if (stale.isEmpty()) return result

        val known = stale.filter { geckoId(it) != null || binanceBase(it) != null }
        if (known.isNotEmpty()) {
            val fromGecko = runCatching { geckoPrices(known) }.getOrDefault(emptyMap())
            val missing = known.filter { it.key !in fromGecko }
            val fromBinance = if (missing.isNotEmpty() && now > binanceDownUntil) {
                runCatching { binancePrices(missing) }.getOrElse {
                    binanceDownUntil = now + 10 * 60_000L
                    emptyMap()
                }
            } else emptyMap()
            known.forEach { token ->
                val price = fromGecko[token.key] ?: fromBinance[token.key]
                    ?: if (token.symbol.uppercase() == "USDT") Price(BigDecimal.ONE, null) else null
                if (price != null || fromGecko.isNotEmpty() || fromBinance.isNotEmpty()) cache[token.key] = now to price
                if (price != null) result[token.key] = price
            }
        }

        stale.filter { it.custom && it.network == ChainNetwork.BSC && it.address != null }.forEach { token ->
            runCatching {
                val address = token.address!!.lowercase()
                val url = "https://api.coingecko.com/api/v3/simple/token_price/binance-smart-chain" +
                    "?contract_addresses=$address&vs_currencies=usd&include_24hr_change=true"
                val response = net.get(url, Purpose.PRICES)
                val price = if (response.isSuccessful) {
                    json.parseToJsonElement(response.text()).jsonObject[address]?.jsonObject?.let { obj ->
                        val usd = obj["usd"]?.jsonPrimitive?.content ?: return@let null
                        Price(BigDecimal(usd), obj["usd_24h_change"]?.jsonPrimitive?.doubleOrNull)
                    }
                } else null
                cache[token.key] = now to price
                if (price != null) result[token.key] = price
            }
        }
        return result
    }

    private suspend fun geckoPrices(tokens: List<Token>): Map<String, Price> {
        val ids = tokens.mapNotNull { geckoId(it) }.distinct()
        if (ids.isEmpty()) return emptyMap()
        val url = "https://api.coingecko.com/api/v3/simple/price?ids=${ids.joinToString(",")}" +
            "&vs_currencies=usd&include_24hr_change=true"
        val response = net.get(url, Purpose.PRICES)
        if (!response.isSuccessful) return emptyMap()
        val root = json.parseToJsonElement(response.text()).jsonObject
        return tokens.mapNotNull { token ->
            val obj = geckoId(token)?.let { root[it]?.jsonObject } ?: return@mapNotNull null
            val usd = obj["usd"]?.jsonPrimitive?.content ?: return@mapNotNull null
            token.key to Price(BigDecimal(usd), obj["usd_24h_change"]?.jsonPrimitive?.doubleOrNull)
        }.toMap()
    }

    private suspend fun binancePrices(tokens: List<Token>): Map<String, Price> {
        val pairs = tokens.mapNotNull { token -> binanceBase(token)?.let { token to "${it}USDT" } }
        if (pairs.isEmpty()) return emptyMap()
        val symbols = pairs.map { it.second }.distinct().joinToString(",", "[", "]") { "\"$it\"" }
        val url = "https://data-api.binance.vision/api/v3/ticker/24hr?symbols=" + URLEncoder.encode(symbols, "UTF-8")
        val response = net.execute(HttpRequest(url, Purpose.PRICES, timeoutMs = 6_000))
        if (!response.isSuccessful) return emptyMap()
        val byPair = json.parseToJsonElement(response.text()).jsonArray.associate { element ->
            val obj = element.jsonObject
            obj["symbol"]!!.jsonPrimitive.content to Price(
                BigDecimal(obj["lastPrice"]!!.jsonPrimitive.content),
                obj["priceChangePercent"]?.jsonPrimitive?.content?.toDoubleOrNull(),
            )
        }
        return pairs.mapNotNull { (token, pair) -> byPair[pair]?.let { token.key to it } }.toMap()
    }

    private val charts = ConcurrentHashMap<String, Pair<Long, List<ChartPoint>>>()

    /** The last chart fetched for this token and range, if any, to show at once. */
    fun cachedChart(token: Token, range: ChartRange): List<ChartPoint>? = charts["${token.key}:$range"]?.second

    /** The chart, from memory when it is recent; otherwise fetched (through the mixnet). */
    suspend fun chart(token: Token, range: ChartRange): List<ChartPoint> {
        val key = "${token.key}:$range"
        charts[key]?.let { (at, points) ->
            if (System.currentTimeMillis() - at < CHART_FRESH_MS) return points
        }
        val points = fetchChart(token, range)
        if (points.isNotEmpty()) charts[key] = System.currentTimeMillis() to points
        return points.ifEmpty { charts[key]?.second.orEmpty() }
    }

    private suspend fun fetchChart(token: Token, range: ChartRange): List<ChartPoint> {
        geckoId(token)?.let { id ->
            val days = when (range) {
                ChartRange.DAY -> 1
                ChartRange.WEEK -> 7
                ChartRange.MONTH -> 30
                ChartRange.YEAR -> 365
            }
            val points = runCatching {
                val response = net.get("https://api.coingecko.com/api/v3/coins/$id/market_chart?vs_currency=usd&days=$days", Purpose.CHART)
                if (!response.isSuccessful) return@runCatching emptyList()
                json.parseToJsonElement(response.text()).jsonObject["prices"]!!.jsonArray.map { row ->
                    val cells = row.jsonArray
                    ChartPoint(cells[0].jsonPrimitive.content.toDouble().toLong(), cells[1].jsonPrimitive.content.toDouble())
                }
            }.getOrDefault(emptyList())
            if (points.size >= 2) return downsample(points, 160)
        }
        val base = binanceBase(token) ?: return emptyList()
        if (System.currentTimeMillis() < binanceDownUntil) return emptyList()
        val url = "https://data-api.binance.vision/api/v3/klines?symbol=${base}USDT" +
            "&interval=${range.interval}&limit=${range.limit}"
        val response = runCatching { net.execute(HttpRequest(url, Purpose.CHART, timeoutMs = 6_000)) }.getOrElse {
            binanceDownUntil = System.currentTimeMillis() + 10 * 60_000L
            return emptyList()
        }
        if (!response.isSuccessful) return emptyList()
        return json.parseToJsonElement(response.text()).jsonArray.map { row ->
            val cells = row.jsonArray
            ChartPoint(cells[0].jsonPrimitive.content.toLong(), cells[4].jsonPrimitive.content.toDouble())
        }
    }

    private fun downsample(points: List<ChartPoint>, max: Int): List<ChartPoint> {
        if (points.size <= max) return points
        val step = points.size.toDouble() / max
        return (0 until max).map { points[(it * step).toInt()] } + points.last()
    }

    private companion object {
        const val CACHE_MS = 60_000L
        const val CHART_FRESH_MS = 5 * 60_000L
    }
}

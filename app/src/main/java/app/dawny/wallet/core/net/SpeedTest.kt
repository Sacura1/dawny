package app.dawny.wallet.core.net

import app.dawny.wallet.core.chain.ChainNetwork
import java.io.IOException
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Every attempt at one request over one route, answered or not. Times are in milliseconds. */
data class Timing(
    /** The first request, which often has to open a connection. Null when it wasn't answered. */
    val first: Long? = null,
    /** The attempts after that which were answered, in order. */
    val answered: List<Long> = emptyList(),
    /** Why the others weren't. */
    val failures: List<String> = emptyList(),
) {
    val attempts: Int get() = answered.size + failures.size

    val medianMs: Long? get() {
        val sorted = answered.sorted()
        val middle = sorted.size / 2
        return when {
            sorted.isEmpty() -> null
            sorted.size % 2 == 1 -> sorted[middle]
            else -> (sorted[middle - 1] + sorted[middle]) / 2
        }
    }

    /** 95% of the answered attempts were at least this fast. */
    val p95Ms: Long? get() = answered.sorted().let { if (it.isEmpty()) null else it[ceil(it.size * 0.95).toInt() - 1] }
}

/** How long one of the wallet's requests took each way. */
data class FlowSpeed(val label: String, val host: String, val mixnet: Timing, val direct: Timing) {
    /** Both ways answered, so the two can be compared. */
    val compared: Boolean get() = mixnet.answered.isNotEmpty() && direct.answered.isNotEmpty()
}

data class SpeedReport(val ranAt: Long, val mode: SpeedMode, val flows: List<FlowSpeed>)

enum class SpeedMode(val warmUps: Int, val attempts: Int) {
    QUICK(warmUps = 1, attempts = 3),
    FULL(warmUps = 2, attempts = 20),
}

/**
 * Times requests the wallet really makes, through the mixnet and directly, taking turns so a
 * change in the network affects both alike. The user starts it. The direct half shows the
 * phone's address to these services, so it only asks for public data: nothing in it names a
 * wallet.
 */
class SpeedTest(private val net: NetworkClient, private val pace: suspend (Long) -> Unit = { delay(it) }) {
    private class Flow(
        val label: String,
        val url: String,
        /** The JSON-RPC method and its parameters, for a blockchain request. */
        val rpc: String? = null,
        /** Pause between rounds of a full run, for services that limit how often they answer. */
        val pauseMs: Long = 300,
    )

    private val _last = MutableStateFlow<SpeedReport?>(null)
    val last: StateFlow<SpeedReport?> = _last.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _stage = MutableStateFlow<String?>(null)
    val stage: StateFlow<String?> = _stage.asStateFlow()

    suspend fun run(mode: SpeedMode = SpeedMode.QUICK): SpeedReport {
        _running.value = true
        try {
            val flows = FLOWS.mapIndexed { i, flow -> compare(flow, mode, "${flow.label} (${i + 1} of ${FLOWS.size})") }
            return SpeedReport(System.currentTimeMillis(), mode, flows).also { _last.value = it }
        } finally {
            _stage.value = null
            _running.value = false
        }
    }

    private suspend fun compare(flow: Flow, mode: SpeedMode, stage: String): FlowSpeed {
        val body = flow.rpc?.let { """{"jsonrpc":"2.0","id":1,$it}""".toByteArray() }
        val method = if (body == null) "GET" else "POST"
        val headers = if (body == null) emptyMap() else mapOf("Content-Type" to "application/json")
        val mixnet = Attempts(flow.rpc != null) { net.probeMixnet(flow.url, Purpose.SPEED_TEST, method, body, headers) }
        val direct = Attempts(flow.rpc != null) { net.probeDirect(flow.url, Purpose.SPEED_TEST, method, body, headers) }
        repeat(mode.warmUps + mode.attempts) { round ->
            val measured = round >= mode.warmUps
            _stage.value = if (measured) "$stage, ${round - mode.warmUps + 1} of ${mode.attempts}" else stage
            // Neither way always goes first.
            val order = if (round % 2 == 0) listOf(mixnet, direct) else listOf(direct, mixnet)
            order.forEach { it.attempt(measured, first = round == 0) }
            if (mode == SpeedMode.FULL) pace(flow.pauseMs)
        }
        return FlowSpeed(flow.label, java.net.URI(flow.url).host, mixnet.timing, direct.timing)
    }

    private class Attempts(private val rpc: Boolean, private val request: suspend () -> HttpResponse) {
        var timing = Timing()
            private set

        suspend fun attempt(measured: Boolean, first: Boolean) {
            val started = System.nanoTime()
            val failure = try {
                val response = request()
                when {
                    !response.isSuccessful -> "HTTP ${response.code}"
                    // A node can answer 200 with an error inside.
                    rpc && "\"result\"" !in response.text() -> "RPC error"
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                when (e) {
                    is java.net.UnknownHostException -> "address not found"
                    is java.net.SocketTimeoutException -> "timed out"
                    else -> e.message ?: "no answer"
                }
            }
            val ms = (System.nanoTime() - started) / 1_000_000
            if (first && failure == null) timing = timing.copy(first = ms)
            if (!measured) return
            timing = if (failure == null) timing.copy(answered = timing.answered + ms) else timing.copy(failures = timing.failures + failure)
        }
    }

    companion object {
        private const val FEE = "\"method\":\"eth_gasPrice\",\"params\":[]"

        /** USDT's total supply: a contract read like the ones behind a token balance, naming no wallet. */
        private const val TOKEN_READ =
            "\"method\":\"eth_call\",\"params\":[{\"to\":\"0x55d398326f99059fF775485246999027B3197955\",\"data\":\"0x18160ddd\"},\"latest\"]"

        private val FLOWS = listOf(
            Flow("BSC fee", ChainNetwork.BSC.rpcUrls.first(), FEE),
            Flow("BSC token read", ChainNetwork.BSC.rpcUrls.first(), TOKEN_READ),
            Flow("opBNB fee", ChainNetwork.OPBNB.rpcUrls.first(), FEE),
            Flow(
                "BNB price",
                "https://api.coingecko.com/api/v3/simple/price?ids=binancecoin&vs_currencies=usd&include_24hr_change=true",
                pauseMs = 15_000,
            ),
            Flow(
                "Token logo",
                "https://raw.githubusercontent.com/trustwallet/assets/master/blockchains/smartchain/assets/0x0E09FaBB73Bd3Ade0a17ECC321fD13a19e81cE82/logo.png",
            ),
        )
    }
}

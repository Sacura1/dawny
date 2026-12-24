package app.dawny.wallet.core.net

import app.dawny.wallet.core.chain.ChainNetwork
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How long one of the wallet's requests took each way, in milliseconds per attempt. */
data class FlowSpeed(
    val label: String,
    val host: String,
    val mixnet: List<Long>,
    val direct: List<Long>,
) {
    val mixnetMs: Long? get() = median(mixnet)
    val directMs: Long? get() = median(direct)

    /** Both ways answered, so the two can be compared. */
    val compared: Boolean get() = mixnet.isNotEmpty() && direct.isNotEmpty()

    private fun median(values: List<Long>): Long? = values.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
}

data class SpeedReport(val ranAt: Long, val attempts: Int, val flows: List<FlowSpeed>)

/**
 * Times requests the wallet really makes, through the mixnet and directly. The user starts it.
 * The direct half shows the phone's address to these services, so it only asks for public
 * data: nothing in it names a wallet.
 */
class SpeedTest(private val net: NetworkClient) {
    private class Flow(val label: String, val url: String, val rpcMethod: String? = null)

    private val _last = MutableStateFlow<SpeedReport?>(null)
    val last: StateFlow<SpeedReport?> = _last.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _stage = MutableStateFlow<String?>(null)
    val stage: StateFlow<String?> = _stage.asStateFlow()

    suspend fun run(): SpeedReport {
        _running.value = true
        try {
            val flows = FLOWS.mapIndexed { i, flow ->
                _stage.value = "${flow.label} (${i + 1} of ${FLOWS.size})"
                val body = flow.rpcMethod?.let { """{"jsonrpc":"2.0","id":1,"method":"$it","params":[]}""".toByteArray() }
                val method = if (body == null) "GET" else "POST"
                val headers = if (body == null) emptyMap() else mapOf("Content-Type" to "application/json")
                FlowSpeed(
                    label = flow.label,
                    host = java.net.URI(flow.url).host,
                    mixnet = time { net.probeMixnet(flow.url, Purpose.SPEED_TEST, method, body, headers) },
                    direct = time { net.probeDirect(flow.url, Purpose.SPEED_TEST, method, body, headers) },
                )
            }
            return SpeedReport(System.currentTimeMillis(), ATTEMPTS, flows).also { _last.value = it }
        } finally {
            _stage.value = null
            _running.value = false
        }
    }

    /** Times [ATTEMPTS] requests one after another, keeping only the ones that were answered. */
    private suspend fun time(request: suspend () -> HttpResponse): List<Long> = buildList {
        repeat(ATTEMPTS) {
            val started = System.nanoTime()
            val answered = try {
                request().isSuccessful
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                false
            }
            if (answered) add((System.nanoTime() - started) / 1_000_000)
        }
    }

    companion object {
        const val ATTEMPTS = 3

        private val FLOWS = listOf(
            Flow("BSC fee", ChainNetwork.BSC.rpcUrls.first(), "eth_gasPrice"),
            Flow("opBNB fee", ChainNetwork.OPBNB.rpcUrls.first(), "eth_gasPrice"),
            Flow("BNB price", "https://api.coingecko.com/api/v3/simple/price?ids=binancecoin&vs_currencies=usd&include_24hr_change=true"),
            Flow(
                "Token logo",
                "https://raw.githubusercontent.com/trustwallet/assets/master/blockchains/smartchain/assets/0x0E09FaBB73Bd3Ade0a17ECC321fD13a19e81cE82/logo.png",
            ),
        )
    }
}

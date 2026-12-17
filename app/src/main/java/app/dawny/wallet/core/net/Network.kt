package app.dawny.wallet.core.net

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How a request left the device. */
enum class Route { MIXNET, DIRECT, BLOCKED }

/** Why Dawny made a request. Every outbound flow has exactly one purpose. */
enum class Purpose(val label: String) {
    RPC("Blockchain RPC"),
    BROADCAST("Transaction broadcast"),
    PRICES("Market prices"),
    CHART("Price chart"),
    LOGOS("Token logos"),
    AGENT("AI agent"),
    LEAK_TEST("Leak test"),
    DAPP("dApp browser"),
}

data class LedgerEntry(
    val id: Long,
    val startedAt: Long,
    val host: String,
    val purpose: Purpose,
    val route: Route,
    val method: String,
    val bytesOut: Int,
    val bytesIn: Int,
    val durationMs: Long,
    val ok: Boolean,
    val error: String?,
)

/**
 * Record of every network request Dawny makes: where it went, why, and which route it
 * took. Feeds the Privacy tab and the exported routing report.
 */
class TrafficLedger(private val capacity: Int = 500) {
    private val counter = AtomicLong()
    private val _entries = MutableStateFlow<List<LedgerEntry>>(emptyList())
    val entries: StateFlow<List<LedgerEntry>> = _entries.asStateFlow()

    fun record(entry: LedgerEntry) {
        _entries.update { (listOf(entry) + it).take(capacity) }
    }

    fun nextId(): Long = counter.incrementAndGet()

    fun clear() {
        _entries.value = emptyList()
    }
}

/** State of the Nym mixnet path. */
enum class MixnetState {
    /** The user turned mixnet routing off. */
    OFF,
    CONNECTING,
    CONNECTED,
    /** The last attempt failed; Dawny retries on its own. */
    ERROR,
    /** The native Nym core isn't present on this device. */
    UNAVAILABLE,
}

class HttpRequest(
    val url: String,
    val purpose: Purpose,
    val method: String = "GET",
    val body: ByteArray? = null,
    val headers: Map<String, String> = emptyMap(),
    val timeoutMs: Int = 15_000,
)

class HttpResponse(val code: Int, val body: ByteArray) {
    val isSuccessful: Boolean get() = code in 200..299
    fun text(): String = body.decodeToString()
}

/** Thrown when privacy mode forbids a request that cannot go through the mixnet. */
class BlockedByPrivacyModeException :
    IOException("Blocked: strict privacy mode is on and the mixnet isn't connected")

/** One way of carrying an HTTP request off the device. */
interface Transport {
    suspend fun execute(request: HttpRequest): HttpResponse
}

/** Plain HTTPS from the phone. Sends no identifying headers and keeps no cookies. */
class DirectTransport : Transport {
    override suspend fun execute(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        val connection = URL(request.url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = request.method
            connection.connectTimeout = request.timeoutMs
            connection.readTimeout = request.timeoutMs
            connection.useCaches = false
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "Dawny")
            connection.setRequestProperty("Accept-Language", "en")
            request.headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (request.body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(request.body.size)
                connection.outputStream.use { it.write(request.body) }
            }
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            HttpResponse(code, bytes)
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * The single choke point for all of Dawny's network traffic. Nothing else in the app
 * opens a connection. Requests go through the mixnet when it is connected; otherwise
 * they go direct, or are refused when strict privacy mode is on. Every attempt is
 * written to the [TrafficLedger].
 */
class NetworkClient(
    val ledger: TrafficLedger,
    private val direct: Transport = DirectTransport(),
) {
    private val _mixnet = MutableStateFlow(MixnetState.CONNECTING)
    val mixnet: StateFlow<MixnetState> = _mixnet.asStateFlow()

    private var mixnetTransport: Transport? = null

    private val _strict = MutableStateFlow(false)
    val strict: StateFlow<Boolean> = _strict.asStateFlow()

    fun setStrict(enabled: Boolean) {
        _strict.value = enabled
    }

    /** Called by the mixnet controller whenever the tunnel comes up or goes away. */
    fun attachMixnet(transport: Transport?, state: MixnetState) {
        mixnetTransport = transport
        _mixnet.value = state
    }

    /**
     * While the tunnel is still being built, requests wait for it instead of quietly going
     * direct, so nothing leaks during start-up.
     */
    private suspend fun routeWhenReady(): Route {
        if (_mixnet.value == MixnetState.CONNECTING) {
            withTimeoutOrNull(CONNECT_WAIT_MS) { _mixnet.first { it != MixnetState.CONNECTING } }
        }
        return currentRoute()
    }

    /** The route the next request would take. */
    fun currentRoute(): Route = when {
        _mixnet.value == MixnetState.CONNECTED && mixnetTransport != null -> Route.MIXNET
        _strict.value -> Route.BLOCKED
        else -> Route.DIRECT
    }

    suspend fun execute(request: HttpRequest): HttpResponse {
        val route = routeWhenReady()
        val host = runCatching { URI(request.url).host }.getOrNull() ?: "unknown"
        val started = System.currentTimeMillis()
        val id = ledger.nextId()

        if (route == Route.BLOCKED) {
            ledger.record(
                LedgerEntry(id, started, host, request.purpose, route, request.method, 0, 0, 0, false, "Blocked by strict mode"),
            )
            throw BlockedByPrivacyModeException()
        }

        val transport = if (route == Route.MIXNET) mixnetTransport ?: direct else direct
        return send(transport, request, route, host, started, id)
    }

    /**
     * One deliberate direct request for the leak test, so the phone's real address can be
     * compared with what sites see through the mixnet. Recorded like any other request.
     */
    suspend fun probeDirect(url: String): HttpResponse {
        val host = runCatching { URI(url).host }.getOrNull() ?: "unknown"
        return send(direct, HttpRequest(url, Purpose.LEAK_TEST, timeoutMs = 10_000), Route.DIRECT, host, System.currentTimeMillis(), ledger.nextId())
    }

    /** The same probe, forced through the mixnet. Fails if the tunnel isn't up. */
    suspend fun probeMixnet(url: String): HttpResponse {
        val transport = mixnetTransport.takeIf { _mixnet.value == MixnetState.CONNECTED }
            ?: throw IOException("The mixnet isn't connected")
        val host = runCatching { URI(url).host }.getOrNull() ?: "unknown"
        return send(transport, HttpRequest(url, Purpose.LEAK_TEST, timeoutMs = 20_000), Route.MIXNET, host, System.currentTimeMillis(), ledger.nextId())
    }

    private suspend fun send(
        transport: Transport,
        request: HttpRequest,
        route: Route,
        host: String,
        started: Long,
        id: Long,
    ): HttpResponse {
        return try {
            val response = transport.execute(request)
            ledger.record(
                LedgerEntry(
                    id, started, host, request.purpose, route, request.method,
                    request.body?.size ?: 0, response.body.size,
                    System.currentTimeMillis() - started, response.isSuccessful,
                    if (response.isSuccessful) null else "HTTP ${response.code}",
                ),
            )
            response
        } catch (e: IOException) {
            ledger.record(
                LedgerEntry(
                    id, started, host, request.purpose, route, request.method,
                    request.body?.size ?: 0, 0, System.currentTimeMillis() - started, false,
                    e.message ?: e.javaClass.simpleName,
                ),
            )
            throw e
        }
    }

    private companion object {
        const val CONNECT_WAIT_MS = 60_000L
    }

    suspend fun get(url: String, purpose: Purpose, headers: Map<String, String> = emptyMap()): HttpResponse =
        execute(HttpRequest(url, purpose, headers = headers))

    suspend fun postJson(
        url: String,
        json: String,
        purpose: Purpose,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15_000,
    ): HttpResponse = execute(
        HttpRequest(
            url = url,
            purpose = purpose,
            method = "POST",
            body = json.toByteArray(),
            headers = headers + ("Content-Type" to "application/json"),
            timeoutMs = timeoutMs,
        ),
    )
}

/** Short, human error for network failures, suitable for a toast or inline notice. */
fun Throwable.friendlyNetworkMessage(): String = when (this) {
    is BlockedByPrivacyModeException -> "Strict privacy mode is on and the mixnet isn't connected yet"
    is MixnetException -> message ?: "The mixnet request failed"
    is java.net.UnknownHostException -> "No internet connection"
    is java.net.SocketTimeoutException -> "The network took too long to respond"
    is java.net.ConnectException -> "Couldn't connect to the network"
    else -> message?.takeIf { it.length < 120 } ?: "Something went wrong on the network"
}

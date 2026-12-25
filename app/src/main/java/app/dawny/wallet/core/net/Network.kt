package app.dawny.wallet.core.net

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    SPEED_TEST("Speed comparison"),
    DAPP("dApp browser");

    /** Tests the user starts, which send a few direct requests on purpose to compare. */
    val isTest: Boolean get() = this == LEAK_TEST || this == SPEED_TEST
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
    /**
     * How long to wait inside the mixnet, in place of the usual generous allowance; for
     * probes that should give up quickly so a dead exit can be replaced.
     */
    val mixnetTimeoutMs: Int? = null,
)

class HttpResponse(val code: Int, val body: ByteArray) {
    val isSuccessful: Boolean get() = code in 200..299
    fun text(): String = body.decodeToString()
}

/** Thrown when privacy mode forbids a request that cannot go through the mixnet. */
class BlockedByPrivacyModeException :
    IOException("Waiting for the mixnet: Dawny doesn't send requests outside it")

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
 * opens a connection. Requests go through the mixnet, or wait for it; if it doesn't come up
 * they are refused. They go direct only in the short window the user opens on purpose, and
 * for the comparisons in a test the user starts. Every attempt is written to the
 * [TrafficLedger].
 */
class NetworkClient(
    val ledger: TrafficLedger,
    private val direct: Transport = DirectTransport(),
    private val lookups: NameLookups = NameLookups.None,
    private val connectWaitMs: Long = CONNECT_WAIT_MS,
) {
    /**
     * The tunnel as it stood at one moment. It is replaced as a whole, so a request can't
     * pair one tunnel's state with another's transport or wallet.
     */
    private class Tunnel(
        val transport: Transport?,
        val state: MixnetState,
        /** The wallet the open (or opening) tunnel belongs to; "" when it serves none yet. */
        val wallet: String,
    ) {
        /** What carries requests, only while the tunnel is up. */
        val open: Transport? get() = transport.takeIf { state == MixnetState.CONNECTED }
    }

    private val tunnel = MutableStateFlow(Tunnel(null, MixnetState.CONNECTING, ""))

    /**
     * Set by the browser: holds its pages still (true) while a test sends a direct request,
     * so they can't use the moment the phone may look names up.
     */
    @Volatile var holdPages: (suspend (Boolean) -> Unit)? = null

    private val probing = Mutex()

    private val _mixnet = MutableStateFlow(MixnetState.CONNECTING)
    val mixnet: StateFlow<MixnetState> = _mixnet.asStateFlow()

    /**
     * Dawny never falls back to a direct connection on its own. The only way out is a short
     * window the user opens on purpose while the mixnet is down; it closes itself when the
     * time is up or the tunnel comes back. Zero means no window is open.
     */
    private val _directUntil = MutableStateFlow(0L)
    val directUntil: StateFlow<Long> = _directUntil.asStateFlow()

    fun setDirectUntil(until: Long) {
        _directUntil.value = until
        lookups.set(until > 0)
    }

    fun directAllowed(): Boolean = System.currentTimeMillis() < _directUntil.value

    /** Called by the mixnet controller whenever the tunnel comes up or goes away. */
    fun attachMixnet(transport: Transport?, state: MixnetState, wallet: String) {
        tunnel.value = Tunnel(transport, state, wallet)
        _mixnet.value = state
    }

    /**
     * While the tunnel is still being built, requests wait for it instead of quietly going
     * direct, so nothing leaks during start-up. A wallet's request also waits while the
     * tunnel is being switched over to that wallet. Returns the tunnel to decide by.
     */
    private suspend fun tunnelWhenReady(wallet: String): Tunnel {
        fun ready(t: Tunnel) =
            t.state != MixnetState.CONNECTING && (wallet.isEmpty() || t.state != MixnetState.CONNECTED || t.wallet == wallet)
        val now = tunnel.value
        if (ready(now) || directAllowed()) return now
        return withTimeoutOrNull(connectWaitMs) { tunnel.first(::ready) } ?: tunnel.value
    }

    /** The route the next request would take. */
    fun currentRoute(): Route = when {
        tunnel.value.open != null -> Route.MIXNET
        directAllowed() -> Route.DIRECT
        else -> Route.BLOCKED
    }

    suspend fun execute(request: HttpRequest): HttpResponse {
        val wallet = currentWalletLabel()
        // Read once: the route, the wallet check and the transport all come from this.
        val tunnel = tunnelWhenReady(wallet)
        val open = tunnel.open
        val host = runCatching { URI(request.url).host }.getOrNull() ?: "unknown"
        val started = System.currentTimeMillis()
        val id = ledger.nextId()

        fun refuse(why: String) = ledger.record(
            LedgerEntry(id, started, host, request.purpose, Route.BLOCKED, request.method, 0, 0, 0, false, why),
        )

        return when {
            open != null && wallet.isNotEmpty() && tunnel.wallet != wallet -> {
                refuse("Held: another wallet's route is open")
                throw OtherWalletRouteException()
            }
            // A tunnel that closes from here on fails the request; it never moves it elsewhere.
            open != null -> send(open, request, Route.MIXNET, host, started, id)
            directAllowed() -> send(direct, request, Route.DIRECT, host, started, id)
            else -> {
                refuse("Blocked: the mixnet isn't connected")
                throw BlockedByPrivacyModeException()
            }
        }
    }

    /**
     * One deliberate direct request for a test the user started, to compare with the same
     * request through the mixnet. Only tests may use it, and it is recorded like any other
     * request.
     */
    suspend fun probeDirect(
        url: String,
        purpose: Purpose = Purpose.LEAK_TEST,
        method: String = "GET",
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        require(purpose.isTest) { "Only tests may send direct requests" }
        val host = runCatching { URI(url).host }.getOrNull() ?: "unknown"
        val request = HttpRequest(url, purpose, method, body, headers, timeoutMs = 10_000)
        return probing.withLock {
            holdPages?.invoke(true)
            lookups.set(true)
            try {
                send(direct, request, Route.DIRECT, host, System.currentTimeMillis(), ledger.nextId())
            } finally {
                lookups.set(directAllowed())
                withContext(NonCancellable) { holdPages?.invoke(false) }
            }
        }
    }

    /** The same probe, forced through the mixnet. Fails if the tunnel isn't up. */
    suspend fun probeMixnet(
        url: String,
        purpose: Purpose = Purpose.LEAK_TEST,
        method: String = "GET",
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val transport = tunnel.value.open ?: throw IOException("The mixnet isn't connected")
        val host = runCatching { URI(url).host }.getOrNull() ?: "unknown"
        val request = HttpRequest(url, purpose, method, body, headers, PROBE_MIXNET_MS, PROBE_MIXNET_MS)
        return send(transport, request, Route.MIXNET, host, System.currentTimeMillis(), ledger.nextId())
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
        /** A healthy route answers the leak test's probe in a few seconds. */
        const val PROBE_MIXNET_MS = 20_000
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
    is BlockedByPrivacyModeException -> "The mixnet isn't connected yet"
    is MixnetException -> message ?: "The mixnet request failed"
    is java.net.UnknownHostException -> "No internet connection"
    is java.net.SocketTimeoutException -> "The network took too long to respond"
    is java.net.ConnectException -> "Couldn't connect to the network"
    else -> message?.takeIf { it.length < 120 } ?: "Something went wrong on the network"
}

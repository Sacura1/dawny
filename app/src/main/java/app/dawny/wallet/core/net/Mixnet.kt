package app.dawny.wallet.core.net

import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * JNI bridge to the Rust Nym core (`libdawny_nym.so`, built from `nymcore/`). The core runs
 * a nym-smolmix tunnel and carries TLS + HTTP/1.1 through it, resolving DNS with
 * DNS lookups inside the tunnel (UDP, with DNS-over-HTTPS as fallback).
 */
object NymNative {
    /** False when the native library isn't packaged for this device's ABI. */
    val loaded: Boolean = runCatching { System.loadLibrary("dawny_nym") }.isSuccess

    /** Gives the core the app context it needs for Android's certificate checks. */
    @JvmStatic external fun init(context: android.content.Context): Boolean

    /**
     * Opens the tunnel for one wallet ([wallet] is a label that stays on the phone; "" for
     * none). Another wallet's tunnel is closed first, and the new one gets a fresh Nym
     * identity and an exit the other wallets didn't use.
     */
    @JvmStatic external fun connect(timeoutMs: Int, wallet: String): String

    /** Refused, without sending anything, when [wallet] isn't "" and isn't the tunnel's wallet. */
    @JvmStatic external fun request(
        method: String,
        url: String,
        headers: Array<String>,
        body: ByteArray?,
        timeoutMs: Int,
        wallet: String,
    ): ByteArray

    @JvmStatic external fun disconnect()

    @JvmStatic external fun isConnected(): Boolean

    /** Opens connections to these URLs' hosts in the background; returns at once. */
    @JvmStatic external fun prewarm(urls: Array<String>)

    /** One DNS round trip through the tunnel: false if the exit stopped answering. */
    @JvmStatic external fun probe(timeoutMs: Int): Boolean

    /**
     * Makes Android refuse this app any UDP socket until the process ends, so a web page
     * can't use WebRTC to go around the mixnet. Call before the first WebView exists.
     */
    @JvmStatic external fun blockUdp(): Boolean

    /** Whether UDP sockets are refused, checked by trying to open one. Nothing is sent. */
    @JvmStatic external fun udpBlocked(): Boolean

    /** Starts the local CONNECT proxy the in-app browser uses; returns its port. */
    @JvmStatic external fun startProxy(): Int
}

/** The core's message for a request refused because another wallet's tunnel is open. */
internal const val OTHER_WALLET_REFUSAL = "This wallet's private route isn't open; the request wasn't sent"

/** A request that failed inside the mixnet (as opposed to an HTTP error from the server). */
class MixnetException(message: String?) : IOException(message)

/** Carries requests through the native tunnel. */
class NymTransport(
    private val onSuccess: () -> Unit,
    private val onFailure: () -> Unit,
    /** A transaction has had no answer for a while. */
    private val onSlow: () -> Unit,
) : Transport {
    override suspend fun execute(request: HttpRequest): HttpResponse {
        if (request.purpose != Purpose.BROADCAST) return carry(request)
        return coroutineScope {
            val slow = launch {
                delay(SLOW_BROADCAST_MS)
                onSlow()
            }
            try {
                carry(request)
            } finally {
                slow.cancel()
            }
        }
    }

    private suspend fun carry(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        var url = request.url
        var method = request.method
        var body = request.body
        // The core doesn't follow redirects; do it here, the same way HttpURLConnection would.
        repeat(MAX_REDIRECTS + 1) {
            val headers = buildList {
                add("Accept-Language"); add("en")
                request.headers.forEach { (k, v) -> add(k); add(v) }
            }.toTypedArray()
            val wallet = currentWalletLabel()
            val frame = try {
                NymNative.request(method, url, headers, body, request.mixnetTimeoutMs ?: mixnetTimeout(request.timeoutMs), wallet)
            } catch (e: IOException) {
                // Refused before anything was sent: the tunnel itself is fine.
                if (e.message == OTHER_WALLET_REFUSAL) throw OtherWalletRouteException()
                onFailure()
                throw MixnetException(e.message)
            }
            onSuccess()
            val parsed = parseFrame(frame)
            val location = parsed.headers["location"]
            if (parsed.code in 301..308 && parsed.code != 304 && location != null) {
                url = java.net.URI(url).resolve(location).toString()
                if (parsed.code == 303 || ((parsed.code == 301 || parsed.code == 302) && method == "POST")) {
                    method = "GET"
                    body = null
                }
            } else {
                return@withContext HttpResponse(parsed.code, parsed.body)
            }
        }
        throw MixnetException("Too many redirects")
    }

    private class Frame(val code: Int, val headers: Map<String, String>, val body: ByteArray)

    private fun parseFrame(frame: ByteArray): Frame {
        val buffer = ByteBuffer.wrap(frame)
        val code = buffer.int
        val headerLength = buffer.int
        val headers = String(frame, 8, headerLength, Charsets.UTF_8)
            .lineSequence()
            .mapNotNull { line ->
                val i = line.indexOf(':')
                if (i <= 0) null else line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
            }
            .toMap()
        return Frame(code, headers, frame.copyOfRange(8 + headerLength, frame.size))
    }

    private companion object {
        const val MAX_REDIRECTS = 3

        /** Most transactions are answered in 1 to 4 seconds. */
        const val SLOW_BROADCAST_MS = 8_000L

        /** Mixnet round trips add seconds of deliberate delay; give requests room for it. */
        fun mixnetTimeout(requested: Int): Int = maxOf(requested * 3, 45_000)
    }
}

data class MixnetInfo(
    /** Nym address of the IP Packet Router acting as exit. */
    val exit: String,
    /** Address the exit assigned to this tunnel inside the mixnet. */
    val tunnelIpv4: String,
    val tunnelIpv6: String,
    val connectMs: Long,
    val connectedAt: Long,
) {
    /** The exit's public identity on the Nym network. */
    val exitId: String get() = exit.substringAfterLast('@')

    /** The same, shortened for display. */
    val exitGateway: String
        get() = exitId.let { if (it.length > 14) it.take(6) + "…" + it.takeLast(6) else it }
}

data class MixnetStatus(
    val state: MixnetState,
    val info: MixnetInfo? = null,
    val error: String? = null,
    val attempt: Int = 0,
    val nextRetryAt: Long? = null,
    /** True when a tunnel was up earlier and Dawny is replacing it. */
    val rerouting: Boolean = false,
    /** True while the tunnel is being replaced because the user switched wallets. */
    val switchingWallet: Boolean = false,
)

/**
 * Owns the lifecycle of the Nym tunnel: connects when mixnet routing is on, retries with
 * backoff when it fails, reconnects when requests keep failing, and tells the
 * [NetworkClient] which route is available.
 */
class MixnetController(
    private val net: NetworkClient,
    private val context: android.content.Context,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow(
        // Assume the core is there; start() finds out off the main thread (the library is large).
        MixnetStatus(MixnetState.CONNECTING),
    )
    val status: StateFlow<MixnetStatus> = _status.asStateFlow()

    /**
     * What the screens show. Same as [status], except that a working tunnel being replaced
     * keeps showing as connected for a few seconds, so a quick switch doesn't flash.
     * Routing always follows [status]: during those seconds requests wait, never go direct.
     */
    private val _shown = MutableStateFlow(_status.value)
    val shown: StateFlow<MixnetStatus> = _shown.asStateFlow()
    private var graceJob: Job? = null
    @Volatile private var everConnected = false

    private var job: Job? = null

    /**
     * The wallet the tunnel is for (its lowercase address), "" before any wallet exists.
     * Each wallet gets its own tunnel; see [useWallet].
     */
    @Volatile private var wallet = ""

    /** The wallet (lowercase address) the tunnel is for, or "" before any wallet exists. */
    val currentWallet: String get() = wallet

    private val _routes = MutableStateFlow<Map<String, String>>(emptyMap())

    /** The exit gateway each wallet's latest tunnel used this session, by wallet. */
    val routes: StateFlow<Map<String, String>> = _routes.asStateFlow()
    private val consecutiveFailures = AtomicInteger()
    private val lastSuccess = java.util.concurrent.atomic.AtomicLong()
    private val checking = java.util.concurrent.atomic.AtomicBoolean()
    private var watchdog: Job? = null
    private val transport = NymTransport(
        onSuccess = {
            consecutiveFailures.set(0)
            lastSuccess.set(System.currentTimeMillis())
        },
        onFailure = {
            // Requests cut off while a tunnel is being replaced say nothing about the new one.
            if (_status.value.state != MixnetState.CONNECTED) return@NymTransport
            if (consecutiveFailures.incrementAndGet() >= FAILURES_BEFORE_RECONNECT) {
                reconnect()
            } else {
                checkTunnel()
            }
        },
        onSlow = ::checkTunnel,
    )

    /**
     * Exits sometimes stop answering without an error. A failed request (or a quiet spell)
     * triggers one quick round trip through the tunnel; no answer means a new tunnel now,
     * instead of after several 45-second timeouts.
     */
    private fun checkTunnel() {
        if (_status.value.state != MixnetState.CONNECTED || !checking.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                val started = System.currentTimeMillis()
                // The probe is one small round trip; on a busy tunnel a single one can get lost.
                // Ask twice before tearing down a tunnel that may be carrying a page's traffic.
                val alive = (1..2).any {
                    _status.value.state != MixnetState.CONNECTED ||
                        runCatching { NymNative.probe(PROBE_TIMEOUT_MS) }.getOrDefault(false)
                }
                // Real traffic that got through meanwhile beats a lost probe.
                if (!alive && lastSuccess.get() < started && _status.value.state == MixnetState.CONNECTED) reconnect()
            } finally {
                checking.set(false)
            }
        }
    }

    /**
     * The browser's connections failed: check the route now, the same way a failed wallet
     * request does, and replace it if it doesn't answer. A route that is bad for web pages
     * would otherwise stay up as long as the wallet's own requests get through.
     */
    fun noteBrowserFailures() = checkTunnel()

    /** Traffic seen outside the wallet's own requests (the browser's pages) also proves the tunnel works. */
    fun noteTraffic() {
        if (_status.value.state == MixnetState.CONNECTED) lastSuccess.set(System.currentTimeMillis())
    }

    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                if (_status.value.state != MixnetState.CONNECTED) break
                // Only check when nothing has gone through recently; live traffic is proof enough.
                if (System.currentTimeMillis() - lastSuccess.get() > WATCHDOG_INTERVAL_MS) checkTunnel()
            }
        }
    }

    /**
     * Points the tunnel at [address]'s wallet. Switching to another wallet closes the
     * current tunnel and opens a new one with a fresh Nym identity and a different exit,
     * so the network never sees two wallets use the same route. Until it is up, that
     * wallet's requests wait; the other wallet's requests are refused, not sent.
     */
    fun useWallet(address: String) {
        val label = address.lowercase()
        if (label == wallet) return
        val first = wallet.isEmpty()
        wallet = label
        if (!NymNative.loaded || _status.value.state == MixnetState.UNAVAILABLE) return
        // The very first wallet takes over a tunnel opened before it existed: nothing on it
        // belonged to any wallet. Any later switch builds a new one.
        if (!first) publish(MixnetStatus(MixnetState.CONNECTING, rerouting = everConnected, switchingWallet = true))
        if (started) connectLoop()
    }

    @Volatile private var started = false

    fun start() {
        scope.launch(Dispatchers.IO) {
            // Loading the native library takes a moment; never do it on the main thread.
            if (!NymNative.loaded) {
                publish(MixnetStatus(MixnetState.UNAVAILABLE))
                return@launch
            }
            val ready = runCatching { NymNative.init(context.applicationContext) }
            if (ready.getOrDefault(false)) {
                started = true
                connectLoop()
            } else {
                publish(
                    MixnetStatus(
                        MixnetState.ERROR,
                        error = ready.exceptionOrNull()?.message ?: "Couldn't set up the mixnet core",
                    ),
                )
            }
        }
    }

    private var directJob: Job? = null

    /**
     * Lets requests go direct for [durationMs] while the mixnet is down. The user asks for
     * this explicitly; it ends by itself, or as soon as the tunnel connects.
     */
    fun allowDirect(durationMs: Long = DIRECT_WINDOW_MS) {
        val until = System.currentTimeMillis() + durationMs
        net.setDirectUntil(until)
        directJob?.cancel()
        directJob = scope.launch {
            delay(durationMs)
            net.setDirectUntil(0)
        }
    }

    fun endDirect() {
        directJob?.cancel()
        directJob = null
        net.setDirectUntil(0)
    }

    /** Tears the tunnel down and builds a fresh one. */
    fun reconnect() {
        if (_status.value.state == MixnetState.UNAVAILABLE) return
        consecutiveFailures.set(0)
        scope.launch(Dispatchers.IO) {
            if (!NymNative.loaded) return@launch
            // First, so requests cut off by the disconnect wait for the new tunnel.
            publish(MixnetStatus(MixnetState.CONNECTING, rerouting = everConnected, switchingWallet = _status.value.switchingWallet))
            runCatching { NymNative.disconnect() }
            connectLoop()
        }
    }

    /** Called when the app returns to the foreground: rebuild the tunnel if it died. */
    fun ensureConnected() {
        when (_status.value.state) {
            MixnetState.CONNECTED -> scope.launch(Dispatchers.IO) {
                if (!runCatching { NymNative.isConnected() }.getOrDefault(false)) reconnect()
            }
            MixnetState.ERROR -> connectLoop()
            // Still starting, or nothing to connect: leave it alone.
            else -> Unit
        }
    }

    private fun connectLoop() {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            var attempt = 0
            val label = wallet
            val switching = _status.value.switchingWallet
            while (isActive) {
                attempt++
                publish(MixnetStatus(MixnetState.CONNECTING, attempt = attempt, rerouting = everConnected, switchingWallet = switching))
                val result = runCatching { NymNative.connect(CONNECT_TIMEOUT_MS, label) }
                // Replaced while the core was connecting (the user switched wallets again).
                if (!isActive || label != wallet) return@launch
                val info = result.getOrNull()?.let(::parseInfo)
                if (info != null) {
                    everConnected = true
                    consecutiveFailures.set(0)
                    lastSuccess.set(System.currentTimeMillis())
                    if (label.isNotEmpty()) _routes.value = _routes.value + (label to info.exitGateway)
                    publish(MixnetStatus(MixnetState.CONNECTED, info = info))
                    // The tunnel usually comes up while the lock screen shows: open the
                    // first connections now so balances and prices load right after unlock.
                    runCatching { NymNative.prewarm(PREWARM_URLS) }
                    startWatchdog()
                    return@launch
                }
                val wait = backoff(attempt)
                val message = result.exceptionOrNull()?.message ?: "Couldn't connect to the Nym mixnet"
                publish(
                    MixnetStatus(
                        MixnetState.ERROR,
                        error = message,
                        attempt = attempt,
                        nextRetryAt = System.currentTimeMillis() + wait,
                        rerouting = everConnected,
                        switchingWallet = switching,
                    ),
                )
                delay(wait)
            }
        }
    }

    private fun publish(status: MixnetStatus) {
        if (status.state == MixnetState.CONNECTED) endDirect()
        _status.value = status
        net.attachMixnet(if (status.state == MixnetState.CONNECTED) transport else null, status.state, wallet)
        updateShown(status)
    }

    @Synchronized
    private fun updateShown(status: MixnetStatus) {
        when {
            status.state == MixnetState.CONNECTED || _shown.value.state != MixnetState.CONNECTED -> {
                graceJob?.cancel()
                graceJob = null
                _shown.value = status
            }
            // A working tunnel just went away: give its replacement a moment first.
            graceJob == null -> graceJob = scope.launch {
                delay(REROUTE_GRACE_MS)
                synchronized(this@MixnetController) {
                    graceJob = null
                    _shown.value = _status.value
                }
            }
            // Still within the grace period; it ends by showing the latest status.
            else -> Unit
        }
    }

    private fun parseInfo(json: String): MixnetInfo? = runCatching {
        val o = JSONObject(json)
        MixnetInfo(
            exit = o.getString("exit"),
            tunnelIpv4 = o.optString("ipv4"),
            tunnelIpv6 = o.optString("ipv6"),
            connectMs = o.optLong("connectMs"),
            connectedAt = System.currentTimeMillis(),
        )
    }.getOrNull()

    private companion object {
        const val CONNECT_TIMEOUT_MS = 300_000
        const val DIRECT_WINDOW_MS = 10 * 60_000L
        const val FAILURES_BEFORE_RECONNECT = 4
        const val PROBE_TIMEOUT_MS = 12_000
        const val REROUTE_GRACE_MS = 8_000L
        val PREWARM_URLS = arrayOf(
            app.dawny.wallet.core.chain.ChainNetwork.BSC.rpcUrls.first(),
            "https://api.coingecko.com",
            "https://data-api.binance.vision",
        )
        const val WATCHDOG_INTERVAL_MS = 60_000L

        fun backoff(attempt: Int): Long = when (attempt) {
            1 -> 5_000L
            2 -> 15_000L
            3 -> 30_000L
            else -> 60_000L
        }
    }
}

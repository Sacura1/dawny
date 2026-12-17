package app.dawny.wallet.core.net

import app.dawny.wallet.data.SettingsRepository
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * JNI bridge to the Rust Nym core (`libdawny_nym.so`, built from `nymcore/`). The core runs
 * a nym-smolmix tunnel and carries TLS + HTTP/1.1 through it, resolving DNS with
 * DNS-over-HTTPS inside the tunnel.
 */
object NymNative {
    /** False when the native library isn't packaged for this device's ABI. */
    val loaded: Boolean = runCatching { System.loadLibrary("dawny_nym") }.isSuccess

    @JvmStatic external fun connect(timeoutMs: Int): String

    @JvmStatic external fun request(
        method: String,
        url: String,
        headers: Array<String>,
        body: ByteArray?,
        timeoutMs: Int,
    ): ByteArray

    @JvmStatic external fun disconnect()

    @JvmStatic external fun isConnected(): Boolean

    /** Starts the local CONNECT proxy the in-app browser uses; returns its port. */
    @JvmStatic external fun startProxy(): Int
}

/** A request that failed inside the mixnet (as opposed to an HTTP error from the server). */
class MixnetException(message: String?) : IOException(message)

/** Carries requests through the native tunnel. */
class NymTransport(
    private val onSuccess: () -> Unit,
    private val onFailure: () -> Unit,
) : Transport {
    override suspend fun execute(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        var url = request.url
        var method = request.method
        var body = request.body
        // The core doesn't follow redirects; do it here, the same way HttpURLConnection would.
        repeat(MAX_REDIRECTS + 1) {
            val headers = buildList {
                add("Accept-Language"); add("en")
                request.headers.forEach { (k, v) -> add(k); add(v) }
            }.toTypedArray()
            val frame = try {
                NymNative.request(method, url, headers, body, mixnetTimeout(request.timeoutMs))
            } catch (e: IOException) {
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
    /** The gateway part of the exit address, shortened for display. */
    val exitGateway: String
        get() = exit.substringAfterLast('@').let { if (it.length > 14) it.take(6) + "…" + it.takeLast(6) else it }
}

data class MixnetStatus(
    val state: MixnetState,
    val info: MixnetInfo? = null,
    val error: String? = null,
    val attempt: Int = 0,
    val nextRetryAt: Long? = null,
)

/**
 * Owns the lifecycle of the Nym tunnel: connects when mixnet routing is on, retries with
 * backoff when it fails, reconnects when requests keep failing, and tells the
 * [NetworkClient] which route is available.
 */
class MixnetController(
    private val net: NetworkClient,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow(
        MixnetStatus(if (NymNative.loaded) MixnetState.CONNECTING else MixnetState.UNAVAILABLE),
    )
    val status: StateFlow<MixnetStatus> = _status.asStateFlow()

    private var job: Job? = null
    private val consecutiveFailures = AtomicInteger()
    private val transport = NymTransport(
        onSuccess = { consecutiveFailures.set(0) },
        onFailure = {
            if (consecutiveFailures.incrementAndGet() >= FAILURES_BEFORE_RECONNECT) reconnect()
        },
    )

    fun start() {
        if (!NymNative.loaded) {
            publish(MixnetStatus(MixnetState.UNAVAILABLE))
            return
        }
        scope.launch {
            settings.mixnetEnabled.distinctUntilChanged().collect { enabled ->
                if (enabled) connectLoop() else stop()
            }
        }
    }

    /** Tears the tunnel down and builds a fresh one. */
    fun reconnect() {
        if (!NymNative.loaded) return
        consecutiveFailures.set(0)
        scope.launch(Dispatchers.IO) {
            runCatching { NymNative.disconnect() }
            connectLoop()
        }
    }

    /** Called when the app returns to the foreground: rebuild the tunnel if it died. */
    fun ensureConnected() {
        val current = _status.value
        if (!NymNative.loaded || current.state == MixnetState.OFF) return
        if (current.state == MixnetState.CONNECTED && !runCatching { NymNative.isConnected() }.getOrDefault(false)) {
            reconnect()
        } else if (current.state == MixnetState.ERROR) {
            connectLoop()
        }
    }

    private fun connectLoop() {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive) {
                attempt++
                publish(MixnetStatus(MixnetState.CONNECTING, attempt = attempt))
                val result = runCatching { NymNative.connect(CONNECT_TIMEOUT_MS) }
                val info = result.getOrNull()?.let(::parseInfo)
                if (info != null) {
                    consecutiveFailures.set(0)
                    publish(MixnetStatus(MixnetState.CONNECTED, info = info))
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
                    ),
                )
                delay(wait)
            }
        }
    }

    private suspend fun stop() {
        job?.cancel()
        withContext(Dispatchers.IO) { runCatching { NymNative.disconnect() } }
        publish(MixnetStatus(MixnetState.OFF))
    }

    private fun publish(status: MixnetStatus) {
        _status.value = status
        net.attachMixnet(if (status.state == MixnetState.CONNECTED) transport else null, status.state)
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
        const val CONNECT_TIMEOUT_MS = 120_000
        const val FAILURES_BEFORE_RECONNECT = 4

        fun backoff(attempt: Int): Long = when (attempt) {
            1 -> 5_000L
            2 -> 15_000L
            3 -> 30_000L
            else -> 60_000L
        }
    }
}

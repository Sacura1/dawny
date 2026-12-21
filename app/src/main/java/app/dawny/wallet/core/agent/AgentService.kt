package app.dawny.wallet.core.agent

import app.dawny.wallet.BuildConfig
import app.dawny.wallet.core.WalletService
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.Purpose
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Replaces wallet addresses with placeholders before text leaves the device, so the
 * agent service never sees which addresses the user deals with.
 */
class AddressRedactor(known: List<String> = emptyList()) {
    private val toPlaceholder = LinkedHashMap<String, String>()
    private val toAddress = HashMap<String, String>()
    private val pattern = Regex("0x[0-9a-fA-F]{40}")

    init {
        known.forEach { remember(it) }
    }

    private fun remember(address: String): String = toPlaceholder.getOrPut(address.lowercase()) {
        val placeholder = "ADDRESS_${toPlaceholder.size + 1}"
        toAddress[placeholder] = address
        placeholder
    }

    fun redact(text: String): String = pattern.replace(text) { remember(it.value) }

    fun restore(text: String): String =
        Regex("ADDRESS_\\d+").replace(text) { toAddress[it.value] ?: it.value }

    fun address(placeholder: String): String? = toAddress[placeholder.trim()]

    /** Every address seen, in placeholder order, so a saved chat can rebuild the mapping. */
    fun addresses(): List<String> = toPlaceholder.values.map { toAddress.getValue(it) }
}

enum class AgentRole { USER, ASSISTANT }

data class AgentTurn(val role: AgentRole, val text: String)

/** A transfer the model asked to prepare. Nothing is sent until the user approves it. */
data class AgentTransferRequest(val token: String, val amount: String, val recipient: String)

/** Free messages left today; [resetAt] is when they refill (epoch millis). */
data class AgentCredits(val left: Int, val limit: Int, val resetAt: Long)

data class AgentReply(val text: String?, val transfer: AgentTransferRequest?)

class AgentException(message: String, val outOfCredits: Boolean = false) : Exception(message)

/** Why someone flagged a reply. [wire] is what the service stores. */
enum class ReportReason(val wire: String, val label: String, val detail: String) {
    HARMFUL("harmful", "Harmful or offensive", "Hateful, abusive, dangerous or inappropriate"),
    WRONG("wrong", "Wrong or misleading", "Incorrect facts, figures or advice"),
    OTHER("other", "Something else", "Anything else that shouldn't be there"),
}

/**
 * Talks to Dawny's agent service (backend/), which runs the model and hands out free
 * daily messages. The app holds an anonymous token, earned once with a proof of work and
 * kept in the encrypted vault. Every request goes through the mixnet like all other traffic.
 */
class AgentService(
    private val net: NetworkClient,
    private val wallet: WalletService,
    private val baseUrl: String = BuildConfig.AGENT_URL,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val tokenLock = Mutex()
    private val _credits = MutableStateFlow<AgentCredits?>(null)

    /** Latest known allowance, or null until the service has been asked. */
    val credits: StateFlow<AgentCredits?> = _credits.asStateFlow()

    /** False in builds made without an agent service URL. */
    val available: Boolean get() = baseUrl.isNotBlank()

    suspend fun reply(context: String, history: List<AgentTurn>): AgentReply {
        if (!available) throw AgentException("The agent isn't available in this build.")
        val body = buildJsonObject {
            put("context", context)
            putJsonArray("messages") {
                history.takeLast(MAX_TURNS).forEach { turn ->
                    addJsonObject {
                        put("role", if (turn.role == AgentRole.USER) "user" else "assistant")
                        put("text", turn.text)
                    }
                }
            }
        }.toString()

        val response = authorized { token -> post("/v1/chat", body, token) }
        val answer = parse(response)
        answer.credits()?.let { _credits.value = it }
        when {
            response.isSuccessful -> Unit
            response.code == 429 -> throw AgentException("You've used today's free messages.", outOfCredits = true)
            else -> throw AgentException(answer.errorMessage() ?: "The agent couldn't answer (HTTP ${response.code}).")
        }
        val text = answer["text"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
        val transfer = (answer["transfer"] as? JsonObject)?.let { t ->
            AgentTransferRequest(
                token = t.string("token") ?: return@let null,
                amount = t.string("amount") ?: return@let null,
                recipient = t.string("recipient") ?: return@let null,
            )
        }
        if (text == null && transfer == null) throw AgentException("The agent returned an empty answer.")
        return AgentReply(text, transfer)
    }

    /**
     * Sends a reply the user flagged, with the question before it, for review. Both are
     * already redacted: wallet addresses stay as placeholders.
     */
    suspend fun report(reason: ReportReason, reply: String, question: String?) {
        if (!available) throw AgentException("The agent isn't available in this build.")
        val body = buildJsonObject {
            put("reason", reason.wire)
            put("reply", reply.take(MAX_REPORT_CHARS))
            question?.let { put("question", it.take(MAX_REPORT_CHARS)) }
        }.toString()
        val response = authorized { token -> post("/v1/reports", body, token) }
        if (!response.isSuccessful) {
            throw AgentException(parse(response).errorMessage() ?: "Couldn't send the report (HTTP ${response.code}).")
        }
    }

    /** Asks how many free messages are left, quietly. */
    suspend fun refreshCredits() {
        if (!available) return
        runCatching {
            val response = authorized { token ->
                net.get("$baseUrl/v1/credits", Purpose.AGENT, mapOf("Authorization" to "Bearer $token"))
            }
            if (response.isSuccessful) parse(response).credits()?.let { _credits.value = it }
        }
    }

    /** The mixnet's own error text stays in the Privacy request log; the chat gets plain words. */
    private fun unreachable() =
        AgentException("Couldn't reach the agent through the mixnet. Try again in a moment.")

    /** Runs [call] with the stored token; a rejected token is replaced once. */
    private suspend fun authorized(call: suspend (String) -> HttpResponse): HttpResponse {
        val response = try {
            call(token())
        } catch (_: IOException) {
            throw unreachable()
        }
        if (response.code != 401) return response
        tokenLock.withLock { wallet.setApiKey(TOKEN_KEY, null) }
        return try {
            call(token())
        } catch (_: IOException) {
            throw unreachable()
        }
    }

    private suspend fun post(path: String, body: String, token: String): HttpResponse =
        net.postJson(
            url = baseUrl + path,
            json = body,
            purpose = Purpose.AGENT,
            headers = mapOf("Authorization" to "Bearer $token"),
            timeoutMs = 75_000,
        )

    private suspend fun token(): String = tokenLock.withLock {
        wallet.apiKey(TOKEN_KEY) ?: mint().also { wallet.setApiKey(TOKEN_KEY, it) }
    }

    /** Earns an anonymous token: solve the service's puzzle, trade the answer for a token. */
    private suspend fun mint(): String {
        val challenge = try {
            net.get("$baseUrl/v1/challenge", Purpose.AGENT)
        } catch (_: IOException) {
            throw unreachable()
        }
        val puzzle = parse(challenge)
        if (!challenge.isSuccessful) throw AgentException(puzzle.errorMessage() ?: "Couldn't set up the agent.")
        val text = puzzle["challenge"]?.jsonPrimitive?.contentOrNull ?: throw AgentException("Couldn't set up the agent.")
        val bits = puzzle["bits"]?.jsonPrimitive?.intOrNull ?: throw AgentException("Couldn't set up the agent.")
        val nonce = withContext(Dispatchers.Default) { ProofOfWork.solve(text, bits) }

        val request = buildJsonObject {
            put("challenge", text)
            put("nonce", nonce)
        }.toString()
        val issued = try {
            net.postJson("$baseUrl/v1/token", request, Purpose.AGENT)
        } catch (_: IOException) {
            throw unreachable()
        }
        val answer = parse(issued)
        if (!issued.isSuccessful) throw AgentException(answer.errorMessage() ?: "Couldn't set up the agent.")
        return answer["token"]?.jsonPrimitive?.contentOrNull ?: throw AgentException("Couldn't set up the agent.")
    }

    private fun parse(response: HttpResponse): JsonObject =
        runCatching { json.parseToJsonElement(response.text()).jsonObject }.getOrElse { JsonObject(emptyMap()) }

    private fun JsonObject.errorMessage(): String? =
        (this["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull

    private fun JsonObject.credits(): AgentCredits? {
        val c = this["credits"] as? JsonObject ?: return null
        return AgentCredits(
            left = c["left"]?.jsonPrimitive?.intOrNull ?: return null,
            limit = c["limit"]?.jsonPrimitive?.intOrNull ?: return null,
            resetAt = c["resetAt"]?.jsonPrimitive?.longOrNull ?: return null,
        )
    }

    private fun JsonObject.string(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull?.trim()

    private companion object {
        const val TOKEN_KEY = "agent_token"
        const val MAX_TURNS = 30
        const val MAX_REPORT_CHARS = 4_000
    }
}

/** The service's puzzle: find a nonce so that sha256("challenge:nonce") starts with enough zero bits. */
object ProofOfWork {
    suspend fun solve(challenge: String, bits: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val prefix = "$challenge:".toByteArray()
        var n = 0L
        while (true) {
            val nonce = n.toString(36)
            digest.update(prefix)
            if (leadingZeroBits(digest.digest(nonce.toByteArray())) >= bits) return nonce
            n++
            if (n and 0xFFF == 0L) coroutineContext.ensureActive()
        }
    }

    fun leadingZeroBits(bytes: ByteArray): Int {
        var bits = 0
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v == 0) {
                bits += 8
                continue
            }
            return bits + Integer.numberOfLeadingZeros(v) - 24
        }
        return bits
    }
}

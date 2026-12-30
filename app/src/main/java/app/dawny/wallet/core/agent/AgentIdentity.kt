package app.dawny.wallet.core.agent

import app.dawny.wallet.BuildConfig
import app.dawny.wallet.core.chain.Abi
import java.math.BigInteger
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

enum class IdentityState {
    /** Not looked up yet, or the record couldn't be read. */
    UNKNOWN,

    /** The record on BNB Chain names the service this app talks to. */
    VERIFIED,

    /** The record names another service, or says the agent is switched off. */
    MISMATCH,
}

/**
 * The agent's entry in BNB Chain's Identity Registry (ERC-8004). Its profile is stored on
 * the chain itself, including the address of the service that answers, so the app can check
 * that address before it sends a message. Changing the entry cuts off an old service
 * without an app update.
 */
class AgentIdentity(
    val agentId: Long? = BuildConfig.AGENT_ID.toLongOrNull(),
    val serviceUrl: String = BuildConfig.AGENT_URL,
    private val now: () -> Long = System::currentTimeMillis,
    /** Reads a contract on BNB Smart Chain: address and call data in, result out. */
    private val read: suspend (contract: String, data: String) -> String,
) {
    private val lock = Mutex()
    private val _state = MutableStateFlow(IdentityState.UNKNOWN)
    private var verifiedAt: Long? = null

    val state: StateFlow<IdentityState> = _state.asStateFlow()

    /** The public page for this record, or null in builds without a registered agent. */
    val pageUrl: String? get() = agentId?.let { "https://bscscan.com/nft/$REGISTRY/$it" }

    /** Looks the agent up, unless that worked within the last hour. Never fails. */
    suspend fun check(): IdentityState {
        val id = agentId ?: return IdentityState.UNKNOWN
        return lock.withLock {
            val last = verifiedAt
            if (last != null && now() - last in 0 until VALID_MS) return@withLock _state.value
            val result = withTimeoutOrNull(LOOKUP_MS) { lookUp(id) } ?: IdentityState.UNKNOWN
            verifiedAt = if (result == IdentityState.VERIFIED) now() else null
            // One lookup that got no answer doesn't clear a record that said no.
            if (result != IdentityState.UNKNOWN || _state.value == IdentityState.VERIFIED) _state.value = result
            _state.value
        }
    }

    private suspend fun lookUp(id: Long): IdentityState = try {
        val result = read(REGISTRY, "0x$TOKEN_URI${Abi.word(BigInteger.valueOf(id))}")
        val profile = profileFrom(Abi.decodeText(result))
        when {
            profile == null -> IdentityState.UNKNOWN
            names(profile, serviceUrl) -> IdentityState.VERIFIED
            else -> IdentityState.MISMATCH
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        IdentityState.UNKNOWN
    }

    companion object {
        /** BNB Chain's Identity Registry on BNB Smart Chain. */
        const val REGISTRY = "0x8004A169FB4a3325136EB29fA0ceB6D2e539a432"
        private const val TOKEN_URI = "c87b56dd"
        private const val DATA_PREFIX = "data:application/json;base64,"
        private const val VALID_MS = 60 * 60_000L
        private const val LOOKUP_MS = 10_000L

        /** The profile kept on the chain, or null if there's nothing readable. */
        private fun profileFrom(uri: String?): JsonObject? {
            if (uri == null || !uri.startsWith(DATA_PREFIX)) return null
            return runCatching {
                Json.parseToJsonElement(Base64.getDecoder().decode(uri.removePrefix(DATA_PREFIX)).decodeToString())
            }.getOrNull() as? JsonObject
        }

        private fun names(profile: JsonObject, service: String): Boolean {
            if ((profile["active"] as? JsonPrimitive)?.booleanOrNull == false) return false
            val services = profile["services"] as? JsonArray ?: return false
            return services.any {
                val endpoint = ((it as? JsonObject)?.get("endpoint") as? JsonPrimitive)?.contentOrNull
                endpoint != null && endpoint.trimEnd('/').equals(service.trimEnd('/'), ignoreCase = true)
            }
        }
    }
}

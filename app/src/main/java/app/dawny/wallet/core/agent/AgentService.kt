package app.dawny.wallet.core.agent

import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.Purpose
import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Replaces wallet addresses with placeholders before text leaves the device, so the
 * AI provider never sees which addresses the user deals with.
 */
class AddressRedactor {
    private val toPlaceholder = LinkedHashMap<String, String>()
    private val toAddress = HashMap<String, String>()
    private val pattern = Regex("0x[0-9a-fA-F]{40}")

    fun redact(text: String): String = pattern.replace(text) { match ->
        val address = match.value
        toPlaceholder.getOrPut(address.lowercase()) {
            val placeholder = "ADDRESS_${toPlaceholder.size + 1}"
            toAddress[placeholder] = address
            placeholder
        }
    }

    fun restore(text: String): String =
        Regex("ADDRESS_\\d+").replace(text) { toAddress[it.value] ?: it.value }

    fun address(placeholder: String): String? = toAddress[placeholder.trim()]
}

enum class AgentRole { USER, ASSISTANT }

data class AgentTurn(val role: AgentRole, val text: String)

/** A transfer the model asked to prepare. Nothing is sent until the user approves it. */
data class AgentTransferRequest(val token: String, val amount: String, val recipient: String)

data class AgentReply(val text: String?, val transfer: AgentTransferRequest?)

class AgentException(message: String) : Exception(message)

/** Talks to OpenAI's Chat Completions API through Dawny's [NetworkClient]. */
class AgentService(private val net: NetworkClient) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun reply(
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<AgentTurn>,
    ): AgentReply {
        val body = buildJsonObject {
            put("model", model)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                }
                history.takeLast(16).forEach { turn ->
                    addJsonObject {
                        put("role", if (turn.role == AgentRole.USER) "user" else "assistant")
                        put("content", turn.text)
                    }
                }
            }
            put("tools", tools)
        }.toString()

        val response = try {
            net.postJson(
                url = "https://api.openai.com/v1/chat/completions",
                json = body,
                purpose = Purpose.AGENT,
                headers = mapOf("Authorization" to "Bearer $apiKey"),
                timeoutMs = 60_000,
            )
        } catch (e: IOException) {
            throw AgentException(e.message ?: "Couldn't reach OpenAI")
        }

        if (!response.isSuccessful) {
            val apiMessage = runCatching {
                json.parseToJsonElement(response.text()).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            throw AgentException(
                when (response.code) {
                    401 -> "OpenAI rejected the API key. Check it in Settings."
                    404 -> "The model \"$model\" isn't available on this API key."
                    429 -> "OpenAI rate limit or quota reached. Try again shortly."
                    else -> apiMessage?.take(160) ?: "OpenAI returned an error (HTTP ${response.code})"
                },
            )
        }

        val message = json.parseToJsonElement(response.text()).jsonObject["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")?.jsonObject
            ?: throw AgentException("OpenAI returned an empty answer")

        val text = message["content"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
        val call = (message["tool_calls"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("function")?.jsonObject
        val transfer = call?.takeIf { it["name"]?.jsonPrimitive?.contentOrNull == "draft_transfer" }?.let { fn ->
            val args = fn["arguments"]?.jsonPrimitive?.contentOrNull ?: return@let null
            val obj = runCatching { json.parseToJsonElement(args).jsonObject }.getOrNull() ?: return@let null
            AgentTransferRequest(
                token = obj.string("token") ?: return@let null,
                amount = obj.string("amount") ?: return@let null,
                recipient = obj.string("recipient") ?: return@let null,
            )
        }
        if (text == null && transfer == null) throw AgentException("OpenAI returned an empty answer")
        return AgentReply(text, transfer)
    }

    private fun JsonObject.string(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull?.trim()

    private val tools = buildJsonArray {
        addJsonObject {
            put("type", "function")
            putJsonObject("function") {
                put("name", "draft_transfer")
                put(
                    "description",
                    "Prepare a token transfer for the user to review. This does not send anything: " +
                        "the user checks the details and approves with their passcode.",
                )
                putJsonObject("parameters") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("token") {
                            put("type", "string")
                            put("description", "Token symbol from the user's token list, e.g. BNB or USDT")
                        }
                        putJsonObject("amount") {
                            put("type", "string")
                            put("description", "Decimal amount in whole tokens, e.g. \"50\" or \"0.25\", or \"max\"")
                        }
                        putJsonObject("recipient") {
                            put("type", "string")
                            put("description", "An address placeholder such as ADDRESS_1, or the exact name of one of the user's own wallets")
                        }
                    }
                    put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("token")); add(kotlinx.serialization.json.JsonPrimitive("amount")); add(kotlinx.serialization.json.JsonPrimitive("recipient")) })
                    put("additionalProperties", false)
                }
            }
        }
    }
}

package app.dawny.wallet.core.agent

import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.Purpose
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Dawny's service answered, but wouldn't hand out a token. */
class TokenRefusedException(message: String?) : Exception(message)

/** Earns an anonymous token: solve the service's puzzle, trade the answer for a token. */
internal suspend fun mintToken(net: NetworkClient, baseUrl: String, purpose: Purpose): String {
    val challenge = net.get("$baseUrl/v1/challenge", purpose)
    val puzzle = challenge.json()
    val text = puzzle["challenge"]?.jsonPrimitive?.contentOrNull
    val bits = puzzle["bits"]?.jsonPrimitive?.intOrNull
    if (!challenge.isSuccessful || text == null || bits == null) throw TokenRefusedException(puzzle.errorMessage())
    val nonce = withContext(Dispatchers.Default) { ProofOfWork.solve(text, bits) }

    val request = buildJsonObject {
        put("challenge", text)
        put("nonce", nonce)
    }.toString()
    val issued = net.postJson("$baseUrl/v1/token", request, purpose)
    val answer = issued.json()
    return answer["token"]?.jsonPrimitive?.contentOrNull?.takeIf { issued.isSuccessful }
        ?: throw TokenRefusedException(answer.errorMessage())
}

private val lenient = Json { ignoreUnknownKeys = true }

/** The body as a JSON object, or an empty one when it's anything else. */
internal fun HttpResponse.json(): JsonObject =
    runCatching { lenient.parseToJsonElement(text()).jsonObject }.getOrElse { JsonObject(emptyMap()) }

internal fun JsonObject.errorMessage(): String? =
    (this["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull

internal fun JsonObject.errorCode(): String? =
    (this["error"] as? JsonObject)?.get("code")?.jsonPrimitive?.contentOrNull

package app.dawny.wallet.core.chain

import app.dawny.wallet.core.net.BlockedByPrivacyModeException
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.Purpose
import java.io.IOException
import java.math.BigInteger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json

/** A JSON-RPC error returned by the node, e.g. "insufficient funds for gas". */
/** A node's error answer; [code] and [data] (revert data, say) are passed on to dApps as-is. */
class RpcException(message: String, val code: Int? = null, val data: JsonElement? = null) : IOException(message)

data class TxReceipt(
    val status: Boolean,
    val blockNumber: Long,
    val gasUsed: BigInteger,
    val effectiveGasPrice: BigInteger?,
)

/** Ethereum JSON-RPC over the [NetworkClient], with fallback across a network's endpoints. */
class JsonRpcClient(private val net: NetworkClient) {

    private val json = Json { ignoreUnknownKeys = true }
    private var counter = 0L

    suspend fun call(
        network: ChainNetwork,
        method: String,
        params: JsonArray,
        purpose: Purpose = Purpose.RPC,
    ): JsonElement {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", ++counter)
            put("method", method)
            put("params", params)
        }.toString()

        var lastError: IOException? = null
        for (url in network.rpcUrls) {
            try {
                val response = net.postJson(url, body, purpose)
                if (!response.isSuccessful) {
                    lastError = IOException("Node returned HTTP ${response.code}")
                    continue
                }
                val obj = json.parseToJsonElement(response.text()).jsonObject
                val error = obj["error"]
                if (error != null && error !is JsonNull) {
                    val message = (error as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: error.toString()
                    val code = (error as? JsonObject)?.get("code")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    // A node-level error is the answer, not a reason to try another endpoint.
                    throw RpcException(message, code, (error as? JsonObject)?.get("data"))
                }
                return obj["result"] ?: JsonNull
            } catch (e: RpcException) {
                throw e
            } catch (e: BlockedByPrivacyModeException) {
                throw e
            } catch (e: IOException) {
                lastError = e
            } catch (e: IllegalArgumentException) {
                lastError = IOException("Unexpected response from ${network.shortName} node")
            }
        }
        throw lastError ?: IOException("No RPC endpoint reachable")
    }

    /**
     * Several calls in one HTTP request. Over the mixnet every request costs seconds, so a
     * balance refresh goes out as a single batch. Each call succeeds or fails on its own.
     */
    suspend fun batch(
        network: ChainNetwork,
        calls: List<Pair<String, JsonArray>>,
    ): List<Result<JsonElement>> {
        if (calls.isEmpty()) return emptyList()
        val firstId = counter + 1
        counter += calls.size
        val body = buildJsonArray {
            calls.forEachIndexed { i, (method, params) ->
                add(
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", firstId + i)
                        put("method", method)
                        put("params", params)
                    },
                )
            }
        }.toString()

        var lastError: IOException? = null
        for (url in network.rpcUrls) {
            try {
                val response = net.postJson(url, body, Purpose.RPC)
                if (!response.isSuccessful) {
                    lastError = IOException("Node returned HTTP ${response.code}")
                    continue
                }
                val answers = (json.parseToJsonElement(response.text()) as? JsonArray)
                    ?.mapNotNull { it as? JsonObject }
                    ?.associateBy { it["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() }
                if (answers == null) {
                    lastError = IOException("${network.shortName} node doesn't support batched calls")
                    continue
                }
                return calls.indices.map { i ->
                    val answer = answers[firstId + i]
                    val error = answer?.get("error")
                    when {
                        answer == null -> Result.failure(IOException("No answer for call ${i + 1}"))
                        error != null && error !is JsonNull -> Result.failure(
                            RpcException((error as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: error.toString()),
                        )
                        else -> Result.success(answer["result"] ?: JsonNull)
                    }
                }
            } catch (e: BlockedByPrivacyModeException) {
                throw e
            } catch (e: IOException) {
                lastError = e
            } catch (e: IllegalArgumentException) {
                lastError = IOException("Unexpected response from ${network.shortName} node")
            }
        }
        throw lastError ?: IOException("No RPC endpoint reachable")
    }

    fun balanceCall(address: String): Pair<String, JsonArray> = "eth_getBalance" to params(address, "latest")

    fun ethCallCall(to: String, data: String): Pair<String, JsonArray> = "eth_call" to buildJsonArray {
        add(buildJsonObject { put("to", to); put("data", data) })
        add(JsonPrimitive("latest"))
    }

    suspend fun getBalance(network: ChainNetwork, address: String): BigInteger =
        call(network, "eth_getBalance", params(address, "latest")).quantity()

    suspend fun ethCall(network: ChainNetwork, to: String, data: String): String =
        call(
            network,
            "eth_call",
            buildJsonArray {
                add(buildJsonObject { put("to", to); put("data", data) })
                add(JsonPrimitive("latest"))
            },
        ).jsonPrimitive.content

    suspend fun gasPrice(network: ChainNetwork): BigInteger = call(network, "eth_gasPrice", JsonArray(emptyList())).quantity()

    suspend fun pendingNonce(network: ChainNetwork, address: String): BigInteger =
        call(network, "eth_getTransactionCount", params(address, "pending")).quantity()

    suspend fun estimateGas(
        network: ChainNetwork,
        from: String,
        to: String,
        value: BigInteger,
        data: String?,
    ): BigInteger = call(
        network,
        "eth_estimateGas",
        buildJsonArray {
            add(
                buildJsonObject {
                    put("from", from)
                    put("to", to)
                    put("value", value.toQuantity())
                    if (data != null) put("data", data)
                },
            )
        },
    ).quantity()

    /**
     * Broadcasts [signed] and returns its hash. When a node takes it but its answer gets
     * lost, the next node refuses the same transaction as a repeat. That is still a sent
     * transaction: calling it failed could make someone pay twice.
     */
    suspend fun sendTransaction(network: ChainNetwork, signed: SignedTransaction): String =
        try {
            call(network, "eth_sendRawTransaction", params(signed.rawHex), Purpose.BROADCAST).jsonPrimitive.content
        } catch (e: BlockedByPrivacyModeException) {
            throw e // Held before it left the phone.
        } catch (e: IOException) {
            val repeat = e is RpcException && listOf("already known", "known transaction").any { it in e.message.orEmpty().lowercase() }
            if (!repeat && !isOnNetwork(network, signed.hash)) throw e
            signed.hash
        }

    private suspend fun isOnNetwork(network: ChainNetwork, hash: String): Boolean =
        try {
            call(network, "eth_getTransactionByHash", params(hash)) !is JsonNull
        } catch (_: IOException) {
            false
        }

    suspend fun receipt(network: ChainNetwork, hash: String): TxReceipt? {
        val result = call(network, "eth_getTransactionReceipt", params(hash))
        if (result is JsonNull) return null
        val obj = result.jsonObject
        return TxReceipt(
            status = obj["status"]?.jsonPrimitive?.contentOrNull == "0x1",
            blockNumber = obj["blockNumber"]?.quantity()?.toLong() ?: 0L,
            gasUsed = obj["gasUsed"]?.quantity() ?: BigInteger.ZERO,
            effectiveGasPrice = obj["effectiveGasPrice"]?.takeIf { it !is JsonNull }?.quantity(),
        )
    }

    private fun params(vararg values: String) = JsonArray(values.map { JsonPrimitive(it) })
}

fun BigInteger.toQuantity(): String = "0x" + toString(16)

fun JsonElement.quantity(): BigInteger {
    val text = jsonPrimitive.content.removePrefix("0x")
    return if (text.isEmpty()) BigInteger.ZERO else BigInteger(text, 16)
}

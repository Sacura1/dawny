package app.dawny.wallet.core.chain

import app.dawny.wallet.core.net.BlockedByPrivacyModeException
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.OtherWalletRouteException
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

/** A transaction that went out. Not [confirmed] when no node has said it has it yet. */
data class Broadcast(val hash: String, val confirmed: Boolean)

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
                return ask(network, url, body, purpose)
            } catch (e: RpcException) {
                // A node-level error is the answer, not a reason to try another endpoint.
                throw e
            } catch (e: BlockedByPrivacyModeException) {
                throw e
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("No RPC endpoint reachable")
    }

    /** One call to one node. */
    private suspend fun ask(network: ChainNetwork, url: String, body: String, purpose: Purpose): JsonElement {
        val response = net.postJson(url, body, purpose)
        if (!response.isSuccessful) throw IOException("Node returned HTTP ${response.code}")
        val obj = try {
            json.parseToJsonElement(response.text()).jsonObject
        } catch (_: IllegalArgumentException) {
            throw IOException("Unexpected response from ${network.shortName} node")
        }
        val error = obj["error"]
        if (error != null && error !is JsonNull) {
            val fields = error as? JsonObject
            throw RpcException(
                fields?.get("message")?.jsonPrimitive?.contentOrNull ?: error.toString(),
                fields?.get("code")?.jsonPrimitive?.contentOrNull?.toIntOrNull(),
                fields?.get("data"),
            )
        }
        return obj["result"] ?: JsonNull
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

    /** The latest nonce settled on chain. */
    suspend fun settledNonce(network: ChainNetwork, address: String): BigInteger =
        call(network, "eth_getTransactionCount", params(address, "latest")).quantity()

    /**
     * Broadcasts [signed]. When the tunnel drops on the way, the same signed transaction
     * goes out again through the new one. It has one hash and one nonce, so however many
     * nodes get it, it can only happen once.
     *
     * A node may also have taken it and its answer got lost. That is still a sent
     * transaction: calling it failed could make someone pay twice. So this only throws when
     * the transaction was refused or never left the phone; when nobody can tell, the
     * result says so.
     */
    suspend fun sendTransaction(network: ChainNetwork, signed: SignedTransaction): Broadcast {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", ++counter)
            put("method", "eth_sendRawTransaction")
            put("params", params(signed.rawHex))
        }.toString()
        // Set once a try ended without an answer: from then on a node may have it.
        var mayBeSent = false
        rounds@ for (round in 1..BROADCAST_ROUNDS) {
            for (url in network.rpcUrls) {
                try {
                    ask(network, url, body, Purpose.BROADCAST)
                    return Broadcast(signed.hash, confirmed = true)
                } catch (e: RpcException) {
                    val message = e.message.orEmpty().lowercase()
                    val known = "already known" in message || "known transaction" in message
                    if (known || isOnNetwork(network, signed.hash)) return Broadcast(signed.hash, confirmed = true)
                    if (!mayBeSent) throw e
                    break@rounds
                } catch (e: IOException) {
                    // These two are refused inside the app, before anything is sent.
                    val held = e is BlockedByPrivacyModeException || e is OtherWalletRouteException
                    if (held && !mayBeSent) throw e
                    if (held) break@rounds
                    mayBeSent = true
                }
            }
        }
        return Broadcast(signed.hash, confirmed = isOnNetwork(network, signed.hash))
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

    private companion object {
        /** Times every node is tried with a transaction nobody answers for. */
        const val BROADCAST_ROUNDS = 2
    }

    private fun params(vararg values: String) = JsonArray(values.map { JsonPrimitive(it) })
}

fun BigInteger.toQuantity(): String = "0x" + toString(16)

fun JsonElement.quantity(): BigInteger {
    val text = jsonPrimitive.content.removePrefix("0x")
    return if (text.isEmpty()) BigInteger.ZERO else BigInteger(text, 16)
}

package app.dawny.wallet.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** What Nym's public directory says about a gateway. */
data class ExitNode(
    /** The node's public identity key. */
    val id: String,
    val name: String?,
    val country: String?,
    val addresses: List<String>,
    /** Registered on the Nym network, with a deposit behind it. */
    val registered: Boolean,
    /** Offers the exit service Dawny uses. */
    val isExit: Boolean,
) {
    companion object {
        fun directoryUrl(id: String) = "https://mainnet-node-status-api.nymtech.cc/v2/gateways/$id"

        /** Null unless the answer describes the node that was asked for. */
        fun parse(id: String, json: String): ExitNode? {
            val root = runCatching { Json.parseToJsonElement(json) }.getOrNull() ?: return null
            if (root.at("gateway_identity_key").text() != id) return null
            val described = root.at("self_described")
            return ExitNode(
                id = id,
                name = root.at("description", "moniker").text()?.let(::plain),
                country = described.at("auxiliary_details", "location").text(),
                addresses = (described.at("host_information", "ip_address") as? JsonArray).orEmpty().mapNotNull { it.text() },
                registered = (root.at("bonded") as? JsonPrimitive)?.booleanOrNull == true,
                isExit = (described.at("declared_role", "exit_ipr") as? JsonPrimitive)?.booleanOrNull == true,
            )
        }

        /** Operators pick their node's name freely, so only plain characters of it are shown. */
        private fun plain(name: String): String? =
            name.map { if (it.isLetterOrDigit() || it in "-_.#") it else ' ' }.joinToString("")
                .replace(Regex(" +"), " ").trim().take(40).trim().ifEmpty { null }

        private fun JsonElement?.at(vararg path: String): JsonElement? =
            path.fold(this) { element, key -> (element as? JsonObject)?.get(key) }

        private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
    }
}

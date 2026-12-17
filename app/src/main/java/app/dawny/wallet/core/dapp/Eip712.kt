package app.dawny.wallet.core.dapp

import app.dawny.wallet.core.crypto.Hex
import app.dawny.wallet.core.crypto.keccak256
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.BigInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class TypedDataException(message: String) : IllegalArgumentException(message)

/** EIP-712 typed structured data hashing (what `eth_signTypedData_v4` signs). */
class TypedData private constructor(
    private val types: Map<String, List<Pair<String, String>>>,
    val primaryType: String,
    val domain: JsonObject,
    val message: JsonObject,
) {
    /** keccak256(0x19 0x01 ‖ domainSeparator ‖ hashStruct(message)). */
    fun digest(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x19, 0x01))
        out.write(hashStruct("EIP712Domain", domain))
        if (primaryType != "EIP712Domain") out.write(hashStruct(primaryType, message))
        return keccak256(out.toByteArray())
    }

    /** Chain id the signer asked for, if any. */
    val chainId: Long?
        get() = domain["chainId"]?.let { runCatching { number(it).toLong() }.getOrNull() }

    fun hashStruct(type: String, value: JsonObject): ByteArray =
        keccak256(typeHash(type) + encodeData(type, value))

    private fun typeHash(type: String): ByteArray = keccak256(encodeType(type).toByteArray(Charsets.UTF_8))

    fun encodeType(type: String): String {
        val deps = dependencies(type, mutableSetOf()).filter { it != type }.sorted()
        return (listOf(type) + deps).joinToString("") { name ->
            val fields = types[name] ?: throw TypedDataException("Unknown type $name")
            "$name(" + fields.joinToString(",") { "${it.second} ${it.first}" } + ")"
        }
    }

    private fun dependencies(type: String, found: MutableSet<String>): Set<String> {
        val base = type.substringBefore('[')
        if (base in found || base !in types) return found
        found += base
        types.getValue(base).forEach { (_, fieldType) -> dependencies(fieldType, found) }
        return found
    }

    private fun encodeData(type: String, value: JsonObject): ByteArray {
        val out = ByteArrayOutputStream()
        types[type]?.forEach { (name, fieldType) ->
            out.write(encodeValue(fieldType, value[name] ?: JsonNull))
        } ?: throw TypedDataException("Unknown type $type")
        return out.toByteArray()
    }

    private fun encodeValue(type: String, value: JsonElement): ByteArray {
        if (type.endsWith("]")) {
            val inner = type.substring(0, type.lastIndexOf('['))
            val items = (value as? JsonArray) ?: throw TypedDataException("Expected an array for $type")
            val out = ByteArrayOutputStream()
            items.forEach { out.write(encodeValue(inner, it)) }
            return keccak256(out.toByteArray())
        }
        if (type in types) {
            return if (value is JsonNull) ByteArray(32) else hashStruct(type, value.jsonObject)
        }
        return when {
            type == "string" -> keccak256((value.jsonPrimitive.contentOrNull ?: "").toByteArray(Charsets.UTF_8))
            type == "bytes" -> keccak256(bytes(value))
            type == "bool" -> word(if (bool(value)) BigInteger.ONE else BigInteger.ZERO)
            type == "address" -> word(BigInteger(1, Hex.decode((value.jsonPrimitive.contentOrNull ?: "0x0").removePrefix("0x").padStart(40, '0'))))
            type.startsWith("uint") -> word(number(value))
            type.startsWith("int") -> {
                val n = number(value)
                word(if (n.signum() < 0) BigInteger.ONE.shiftLeft(256).add(n) else n)
            }
            type.startsWith("bytes") -> {
                val raw = bytes(value)
                val size = type.removePrefix("bytes").toIntOrNull() ?: throw TypedDataException("Bad type $type")
                if (raw.size > size) throw TypedDataException("$type value is too long")
                raw + ByteArray(32 - raw.size)
            }
            else -> throw TypedDataException("Unsupported type $type")
        }
    }

    private fun word(value: BigInteger): ByteArray {
        val raw = value.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        return ByteArray(32 - raw.size) + raw
    }

    private fun bool(value: JsonElement): Boolean {
        val p = value.jsonPrimitive
        return p.booleanOrNull ?: (p.contentOrNull == "true" || p.contentOrNull == "1")
    }

    private fun bytes(value: JsonElement): ByteArray {
        val text = value.jsonPrimitive.contentOrNull ?: return ByteArray(0)
        return if (text.startsWith("0x")) Hex.decode(text.removePrefix("0x").let { if (it.length % 2 == 1) "0$it" else it })
        else text.toByteArray(Charsets.UTF_8)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): TypedData = from(json.parseToJsonElement(text).jsonObject)

        fun from(root: JsonObject): TypedData {
            val types = root["types"]?.jsonObject ?: throw TypedDataException("Missing types")
            val parsed = types.mapValues { (_, fields) ->
                fields.jsonArray.map { field ->
                    val o = field.jsonObject
                    (o["name"]?.jsonPrimitive?.content ?: "") to (o["type"]?.jsonPrimitive?.content ?: "")
                }
            }.toMutableMap()
            if ("EIP712Domain" !in parsed) parsed["EIP712Domain"] = emptyList()
            return TypedData(
                types = parsed,
                primaryType = root["primaryType"]?.jsonPrimitive?.content ?: throw TypedDataException("Missing primaryType"),
                domain = root["domain"]?.jsonObject ?: JsonObject(emptyMap()),
                message = root["message"]?.jsonObject ?: JsonObject(emptyMap()),
            )
        }

        internal fun number(value: JsonElement): BigInteger {
            val p = value as? JsonPrimitive ?: throw TypedDataException("Expected a number")
            val text = p.content.trim()
            return when {
                text.startsWith("0x") || text.startsWith("0X") -> BigInteger(text.substring(2).ifEmpty { "0" }, 16)
                text.startsWith("-0x") -> BigInteger(text.substring(3), 16).negate()
                else -> BigDecimal(text).toBigIntegerExact()
            }
        }
    }
}

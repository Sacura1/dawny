package app.dawny.wallet.core.crypto

/** EVM addresses (BNB Smart Chain and opBNB share the Ethereum address format). */
object EthAddress {

    fun fromPrivateKey(privateKey: ByteArray): String {
        val publicKey = Secp256k1.publicKey(privateKey, compressed = false)
        val hash = keccak256(publicKey.copyOfRange(1, publicKey.size))
        return toChecksum(Hex.encode(hash.copyOfRange(12, 32)))
    }

    fun fromMnemonic(words: List<String>, index: Int = 0): String {
        val seed = Bip39.toSeed(words)
        val key = Bip32.derive(seed, Bip32.ethereumPath(index))
        seed.fill(0)
        return try {
            fromPrivateKey(key.key)
        } finally {
            key.wipe()
        }
    }

    /** EIP-55 mixed-case checksum encoding. */
    fun toChecksum(address: String): String {
        val lower = address.removePrefix("0x").removePrefix("0X").lowercase()
        require(lower.length == 40 && lower.all { it in '0'..'9' || it in 'a'..'f' }) { "Invalid address" }
        val hash = Hex.encode(keccak256(lower.toByteArray(Charsets.US_ASCII)))
        val out = StringBuilder("0x")
        lower.forEachIndexed { i, c ->
            out.append(if (c.isLetter() && Character.digit(hash[i], 16) >= 8) c.uppercaseChar() else c)
        }
        return out.toString()
    }

    fun isValid(address: String): Boolean {
        if (!address.startsWith("0x") || address.length != 42) return false
        val body = address.substring(2)
        if (!body.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return false
        val allLower = body == body.lowercase()
        val allUpper = body == body.uppercase()
        return allLower || allUpper || toChecksum(address) == address
    }

    fun short(address: String, lead: Int = 6, tail: Int = 4): String =
        if (address.length <= lead + tail) address else "${address.take(lead)}…${address.takeLast(tail)}"
}

object PrivateKeys {
    /** Parses a 32-byte hex private key, with or without a 0x prefix. */
    fun parse(input: String): ByteArray? {
        val trimmed = input.trim()
        val body = trimmed.removePrefix("0x").removePrefix("0X")
        if (body.length != 64) return null
        val bytes = Hex.decodeOrNull(body) ?: return null
        return if (Secp256k1.isValidPrivateKey(bytes)) bytes else null
    }
}

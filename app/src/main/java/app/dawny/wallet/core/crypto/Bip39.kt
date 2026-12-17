package app.dawny.wallet.core.crypto

import java.security.SecureRandom
import java.text.Normalizer
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.KeyParameter

/** BIP-39 mnemonics using the official English word list (bundled from bitcoin/bips). */
object Bip39 {

    val VALID_WORD_COUNTS = setOf(12, 15, 18, 21, 24)

    val wordList: List<String> by lazy {
        val stream = requireNotNull(Bip39::class.java.getResourceAsStream("/bip39/english.txt")) {
            "BIP-39 word list missing from resources"
        }
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() }.toList()
        }.also { check(it.size == 2048) { "BIP-39 word list must have 2048 words" } }
    }

    private val wordIndex: Map<String, Int> by lazy {
        wordList.withIndex().associate { it.value to it.index }
    }

    fun isWord(word: String): Boolean = word in wordIndex

    fun suggestions(prefix: String, limit: Int = 4): List<String> {
        if (prefix.isEmpty()) return emptyList()
        return wordList.asSequence().filter { it.startsWith(prefix) }.take(limit).toList()
    }

    fun generate(wordCount: Int = 12, random: SecureRandom = SecureRandom()): List<String> {
        require(wordCount == 12 || wordCount == 24) { "Only 12 or 24 words are offered" }
        val entropy = ByteArray(wordCount * 4 / 3)
        random.nextBytes(entropy)
        return try {
            fromEntropy(entropy)
        } finally {
            entropy.fill(0)
        }
    }

    fun fromEntropy(entropy: ByteArray): List<String> {
        require(entropy.size in 16..32 && entropy.size % 4 == 0) { "Invalid entropy length" }
        val hash = sha256(entropy)
        val entBits = entropy.size * 8
        val totalBits = entBits + entBits / 32

        fun bit(i: Int): Int =
            if (i < entBits) (entropy[i / 8].toInt() shr (7 - i % 8)) and 1
            else (hash[(i - entBits) / 8].toInt() shr (7 - (i - entBits) % 8)) and 1

        return (0 until totalBits / 11).map { w ->
            var index = 0
            for (j in 0 until 11) index = (index shl 1) or bit(w * 11 + j)
            wordList[index]
        }
    }

    /** Splits free text (pasted or typed) into normalised, lower-case words. */
    fun normalize(input: String): List<String> =
        Normalizer.normalize(input, Normalizer.Form.NFKD)
            .lowercase()
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }

    sealed interface Validation {
        data object Valid : Validation
        data class WrongLength(val count: Int) : Validation
        data class UnknownWords(val positions: List<Int>) : Validation
        data object BadChecksum : Validation
    }

    fun validate(words: List<String>): Validation {
        val unknown = words.indices.filter { !isWord(words[it]) }
        if (unknown.isNotEmpty()) return Validation.UnknownWords(unknown)
        if (words.size !in VALID_WORD_COUNTS) return Validation.WrongLength(words.size)

        val totalBits = words.size * 11
        val bits = BooleanArray(totalBits)
        words.forEachIndexed { w, word ->
            val index = wordIndex.getValue(word)
            for (j in 0 until 11) bits[w * 11 + j] = (index shr (10 - j)) and 1 == 1
        }
        val entBits = totalBits * 32 / 33
        val entropy = ByteArray(entBits / 8)
        for (i in 0 until entBits) {
            if (bits[i]) entropy[i / 8] = (entropy[i / 8].toInt() or (1 shl (7 - i % 8))).toByte()
        }
        val hash = sha256(entropy)
        for (i in 0 until totalBits - entBits) {
            val expected = (hash[i / 8].toInt() shr (7 - i % 8)) and 1 == 1
            if (bits[entBits + i] != expected) return Validation.BadChecksum
        }
        entropy.fill(0)
        return Validation.Valid
    }

    fun toSeed(words: List<String>, passphrase: String = ""): ByteArray {
        val password = Normalizer.normalize(words.joinToString(" "), Normalizer.Form.NFKD)
            .toByteArray(Charsets.UTF_8)
        val salt = Normalizer.normalize("mnemonic$passphrase", Normalizer.Form.NFKD)
            .toByteArray(Charsets.UTF_8)
        val generator = PKCS5S2ParametersGenerator(SHA512Digest())
        generator.init(password, salt, 2048)
        val seed = (generator.generateDerivedParameters(512) as KeyParameter).key
        password.fill(0)
        return seed
    }
}

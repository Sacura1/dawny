package app.dawny.wallet.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Published test vectors, so Dawny stays compatible with every other BIP-39/44 wallet. */
class CryptoVectorsTest {

    private val abandonAbout = (List(11) { "abandon" } + "about")

    @Test
    fun wordListIsOfficial() {
        assertEquals(2048, Bip39.wordList.size)
        assertEquals("abandon", Bip39.wordList.first())
        assertEquals("zoo", Bip39.wordList.last())
    }

    @Test
    fun zeroEntropyGivesAbandonAbout() {
        assertEquals(abandonAbout, Bip39.fromEntropy(ByteArray(16)))
    }

    @Test
    fun trezorSeedVector() {
        val seed = Bip39.toSeed(abandonAbout, "TREZOR")
        assertEquals(
            "c55257c360c07c72029aebc1b53c05ed0362ada38ead3e3e9efa3708e53495531f09a6987599d18264c1e1c92f2cf141630c7a3c4ab7c81b2f001698e7463b04",
            Hex.encode(seed),
        )
    }

    @Test
    fun checksumValidation() {
        assertEquals(Bip39.Validation.Valid, Bip39.validate(abandonAbout))
        assertEquals(Bip39.Validation.BadChecksum, Bip39.validate(List(12) { "abandon" }))
        assertTrue(Bip39.validate(abandonAbout.dropLast(1) + "notaword") is Bip39.Validation.UnknownWords)
        assertTrue(Bip39.validate(abandonAbout.dropLast(1)) is Bip39.Validation.WrongLength)
    }

    @Test
    fun generatedMnemonicsValidate() {
        repeat(20) {
            assertEquals(Bip39.Validation.Valid, Bip39.validate(Bip39.generate(12)))
            assertEquals(Bip39.Validation.Valid, Bip39.validate(Bip39.generate(24)))
        }
    }

    @Test
    fun bip44EthereumAddress() {
        assertEquals("0x9858EfFD232B4033E47d90003D41EC34EcaEda94", EthAddress.fromMnemonic(abandonAbout, 0))
    }

    @Test
    fun eip55Checksum() {
        val address = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
        assertEquals(address, EthAddress.toChecksum(address.lowercase()))
        assertTrue(EthAddress.isValid(address))
        assertFalse(EthAddress.isValid("0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAeD"))
    }

    @Test
    fun privateKeyParsing() {
        assertEquals(null, PrivateKeys.parse("0x00"))
        assertEquals(null, PrivateKeys.parse("0".repeat(64)))
        assertTrue(PrivateKeys.parse("0x" + "1".repeat(64)) != null)
    }
}

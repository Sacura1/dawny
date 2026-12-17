package app.dawny.wallet

import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.chain.LegacyTransaction
import app.dawny.wallet.core.chain.TransactionSigner
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.crypto.Hex
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransactionTest {

    /** The worked example from EIP-155. */
    @Test
    fun eip155ExampleSignature() {
        val key = Hex.decode("4646464646464646464646464646464646464646464646464646464646464646")
        val tx = LegacyTransaction(
            nonce = BigInteger.valueOf(9),
            gasPrice = BigInteger("20000000000"),
            gasLimit = BigInteger.valueOf(21000),
            to = "0x3535353535353535353535353535353535353535",
            value = BigInteger("1000000000000000000"),
            data = ByteArray(0),
            chainId = 1,
        )
        val signed = TransactionSigner.sign(tx, key)
        assertEquals(
            "0xf86c098504a817c800825208943535353535353535353535353535353535353535880de0b6b3a76400008025a028ef61340bd939bc2195fe537567866003e1a15d3c71ff63e1590620aa636276a067cbe9d8997f761aecb703304b3800ccf555c9f3dc64214b297fb1966a3b6d83",
            signed.rawHex,
        )
    }

    @Test
    fun bep20TransferCalldata() {
        val data = Abi.transfer("0x3535353535353535353535353535353535353535", BigInteger.valueOf(1_000_000))
        assertEquals(
            "0xa9059cbb" +
                "0000000000000000000000003535353535353535353535353535353535353535" +
                "00000000000000000000000000000000000000000000000000000000000f4240",
            data,
        )
    }

    @Test
    fun decodesStringReturnValues() {
        val encoded = "0x" +
            "0000000000000000000000000000000000000000000000000000000000000020" +
            "0000000000000000000000000000000000000000000000000000000000000004" +
            "5553445400000000000000000000000000000000000000000000000000000000"
        assertEquals("USDT", Abi.decodeString(encoded))
        val bytes32 = "0x4d4b520000000000000000000000000000000000000000000000000000000000"
        assertEquals("MKR", Abi.decodeString(bytes32))
    }

    @Test
    fun parsesAndFormatsUnits() {
        assertEquals(BigInteger("1250000000000000000"), Units.parse("1.25", 18))
        assertEquals(BigInteger("1000000"), Units.parse("1", 6))
        assertNull(Units.parse("1.0000001", 6))
        assertNull(Units.parse("abc", 18))
        assertEquals("1.25", Units.plain(BigInteger("1250000000000000000"), 18))
        assertEquals("1,234.5", Units.amount(Units.toDecimal(BigInteger("1234500000000000000000"), 18)))
        assertEquals("$1,234.57", Units.usd(java.math.BigDecimal("1234.567")))
    }
}

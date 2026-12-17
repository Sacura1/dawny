package app.dawny.wallet

import app.dawny.wallet.core.chain.TransactionSigner
import app.dawny.wallet.core.crypto.Hex
import app.dawny.wallet.core.crypto.keccak256
import app.dawny.wallet.core.dapp.TypedData
import org.junit.Assert.assertEquals
import org.junit.Test

class Eip712Test {
    // The example from the EIP-712 specification.
    private val mail = """
        {"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],
        "Person":[{"name":"name","type":"string"},{"name":"wallet","type":"address"}],
        "Mail":[{"name":"from","type":"Person"},{"name":"to","type":"Person"},{"name":"contents","type":"string"}]},
        "primaryType":"Mail",
        "domain":{"name":"Ether Mail","version":"1","chainId":1,"verifyingContract":"0xCcCCccccCCCCcCCCCCCcCcCccCcCCCcCcccccccC"},
        "message":{"from":{"name":"Cow","wallet":"0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826"},"to":{"name":"Bob","wallet":"0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB"},"contents":"Hello, Bob!"}}
    """.trimIndent()

    @Test
    fun specExampleDigest() {
        val data = TypedData.parse(mail)
        assertEquals("Mail(Person from,Person to,string contents)Person(string name,address wallet)", data.encodeType("Mail"))
        assertEquals("be609aee343fb3c4b28e1df9e632fca64fcfaede20f02e86244efddf30957bd2", Hex.encode(data.digest()))
    }

    @Test
    fun specExampleSignature() {
        // Private key of "Cow" in the spec: keccak256("cow").
        val key = keccak256("cow".toByteArray())
        val signature = TransactionSigner.signMessageHash(TypedData.parse(mail).digest(), key)
        assertEquals(
            "0x4355c47d63924e8a72e509b65029052eb6c299d53a04e167c5775fd466751c9d07299936d304c153f6443dfa05f40ff007d72911b6f72307f996231605b915621c",
            signature,
        )
    }
}

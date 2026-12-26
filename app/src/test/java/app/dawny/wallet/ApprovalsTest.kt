package app.dawny.wallet

import app.dawny.wallet.core.TransferDraft
import app.dawny.wallet.core.TransferQuote
import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.JsonRpcClient
import app.dawny.wallet.core.crypto.Hex
import app.dawny.wallet.core.net.HttpRequest
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.core.net.Transport
import app.dawny.wallet.data.TokenApproval
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.data.WalletKind
import app.dawny.wallet.data.checkApprovals
import app.dawny.wallet.data.with
import java.io.IOException
import java.math.BigInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalsTest {
    private val walletA = "0xaaaa000000000000000000000000000000000001"
    private val walletB = "0xbbbb000000000000000000000000000000000002"
    private val usdt = "0x55d398326f99059ff775485246999027b3197955"
    private val spender = "0x1111111111111111111111111111111111111111"
    private val other = "0x2222222222222222222222222222222222222222"
    private val max = BigInteger.ONE.shiftLeft(256) - BigInteger.ONE

    private fun approval(owner: String = walletA, spender: String = this.spender, at: Long = 1, network: ChainNetwork = ChainNetwork.BSC) =
        TokenApproval(network.chainId, owner, usdt, spender, "https://site.example", at, "USDT", 18)

    /** A node that answers each call in a batch with [answer]; null fails that call. */
    private val requests = mutableListOf<String>()

    private fun rpc(answer: (String) -> String?): JsonRpcClient {
        val tunnel = object : Transport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                val body = request.body!!.decodeToString()
                requests += body
                val answers = Json.parseToJsonElement(body).jsonArray.joinToString(",", "[", "]") { call ->
                    val id = call.jsonObject["id"]!!.jsonPrimitive.content
                    val data = call.jsonObject["params"]!!.jsonArray[0].jsonObject["data"]!!.jsonPrimitive.content
                    answer(data)?.let { """{"id":$id,"result":"$it"}""" } ?: """{"id":$id,"error":{"code":3,"message":"execution reverted"}}"""
                }
                return HttpResponse(200, answers.toByteArray())
            }
        }
        val net = NetworkClient(
            TrafficLedger(),
            direct = object : Transport {
                override suspend fun execute(request: HttpRequest): HttpResponse = throw AssertionError("went direct")
            },
            connectWaitMs = 20,
        )
        net.attachMixnet(tunnel, MixnetState.CONNECTED, walletA)
        return JsonRpcClient(net)
    }

    private fun number(value: BigInteger) = "0x" + Abi.word(value)

    @Test
    fun encodesAllowanceAndApprove() {
        assertEquals(
            "0xdd62ed3e000000000000000000000000aaaa000000000000000000000000000000000001" +
                "0000000000000000000000001111111111111111111111111111111111111111",
            Abi.allowance(walletA, spender),
        )
        assertEquals(
            "0x095ea7b30000000000000000000000001111111111111111111111111111111111111111" + "0".repeat(64),
            Abi.approve(spender, BigInteger.ZERO),
        )
    }

    @Test
    fun recognisesApprovals() {
        fun spenderOf(call: String) = Abi.approvedSpender(Hex.decode(call.removePrefix("0x")))
        assertEquals(spender, spenderOf(Abi.approve(spender, max)))
        assertEquals(spender, spenderOf(Abi.approve(spender, BigInteger.ONE).replace(Abi.APPROVE, Abi.INCREASE_ALLOWANCE)))
        assertNull("taking an approval back isn't giving one", spenderOf(Abi.approve(spender, BigInteger.ZERO)))
        assertNull(spenderOf(Abi.transfer(spender, BigInteger.ONE)))
        assertNull("cut short", spenderOf(Abi.approve(spender, max).dropLast(2)))
        assertNull(Abi.approvedSpender(ByteArray(0)))
    }

    @Test
    fun recognisesUnlimited() {
        assertTrue(Abi.isUnlimited(max))
        // Some tokens count spending off even the largest amount, and some sites use 160 bits.
        assertTrue(Abi.isUnlimited(max - BigInteger.TEN.pow(30)))
        assertTrue(Abi.isUnlimited(BigInteger.ONE.shiftLeft(160) - BigInteger.ONE))
        assertFalse(Abi.isUnlimited(BigInteger.TEN.pow(27)))
        assertFalse(Abi.isUnlimited(BigInteger.ZERO))
    }

    @Test
    fun readsWhatIsStillAllowed() = runBlocking {
        val rpc = rpc { data -> if (other.drop(2) in data) number(BigInteger.ZERO) else number(max) }
        val checks = checkApprovals(rpc, walletA, listOf(approval(at = 1), approval(spender = other, at = 2)))
        assertEquals(listOf(other, spender), checks.map { it.approval.spender })
        assertEquals(listOf(false, true), checks.map { it.open })
        assertEquals(max, checks[1].amount)
        assertEquals("one batch", 1, requests.size)
    }

    @Test
    fun aFailedReadIsNotNoApproval() = runBlocking {
        // One call refused, one answered with nothing.
        val some = checkApprovals(
            rpc { data -> if (other.drop(2) in data) null else "0x" }, walletA, listOf(approval(), approval(spender = other)),
        )
        assertTrue(some.all { it.amount == null && it.open })

        // No answer at all.
        val none = checkApprovals(rpc { throw IOException("timed out") }, walletA, listOf(approval()))
        assertNull(none.single().amount)
        assertTrue(none.single().open)
    }

    @Test
    fun namesTokensNotInTheList() = runBlocking {
        val rpc = rpc { data ->
            when (data) {
                "0x${Abi.SYMBOL}" -> "0x" + Abi.word(BigInteger.valueOf(32)) + Abi.word(BigInteger.valueOf(3)) + Hex.encode("ABC".toByteArray()).padEnd(64, '0')
                "0x${Abi.DECIMALS}" -> number(BigInteger.valueOf(6))
                else -> number(BigInteger.ONE)
            }
        }
        val check = checkApprovals(rpc, walletA, listOf(approval().copy(symbol = null, decimals = null))).single()
        assertEquals("ABC", check.approval.symbol)
        assertEquals(6, check.approval.decimals)
        assertEquals(BigInteger.ONE, check.amount)
    }

    @Test
    fun walletsAreCheckedApart() = runBlocking {
        val both = listOf(approval(walletA), approval(walletB))
        val checks = checkApprovals(rpc { number(max) }, walletA.uppercase().replace("0X", "0x"), both)
        assertEquals(listOf(walletA), checks.map { it.approval.owner })
        assertFalse("the other wallet's address was sent", requests.any { walletB.drop(2) in it })

        // Wallet A's route is open, so nothing is asked about wallet B.
        requests.clear()
        val held = checkApprovals(rpc { number(max) }, walletB, both)
        assertNull(held.single().amount)
        assertEquals(0, requests.size)
    }

    @Test
    fun keepsTheLatestForEachSpender() {
        val list = listOf(approval(at = 1)).with(approval(spender = other, at = 2)).with(approval(at = 3)).with(approval(walletB, at = 4))
        assertEquals(listOf(4L, 3L, 2L), list.map { it.approvedAt })
    }

    @Test
    fun revokingSetsTheAllowanceToZero() {
        val wallet = WalletAccount(id = "a", name = "A", address = walletA, kind = WalletKind.HD, secretId = "s", createdAt = 0)
        val quote = TransferQuote(
            TransferDraft.revoking(wallet, ChainNetwork.BSC, approval()), BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ONE,
        )
        assertEquals("the token's contract, not the spender", usdt, quote.txTo)
        assertEquals(BigInteger.ZERO, quote.txValue)
        assertEquals(Abi.approve(spender, BigInteger.ZERO), "0x" + Hex.encode(quote.txData))
    }

    @Test
    fun sendingATokenIsStillATransfer() {
        val wallet = WalletAccount(id = "a", name = "A", address = walletA, kind = WalletKind.HD, secretId = "s", createdAt = 0)
        val quote = TransferQuote(
            TransferDraft(wallet, ChainNetwork.BSC, approval().asToken(), other, BigInteger.TEN), BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ONE,
        )
        assertEquals(usdt, quote.txTo)
        assertEquals(Abi.transfer(other, BigInteger.TEN), "0x" + Hex.encode(quote.txData))
    }
}

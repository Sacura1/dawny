package app.dawny.wallet.core

import app.dawny.wallet.BuildConfig
import app.dawny.wallet.core.agent.errorCode
import app.dawny.wallet.core.agent.errorMessage
import app.dawny.wallet.core.agent.json
import app.dawny.wallet.core.agent.mintToken
import app.dawny.wallet.core.chain.Broadcast
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.SignedTransaction
import app.dawny.wallet.core.chain.quantity
import app.dawny.wallet.core.chain.toQuantity
import app.dawny.wallet.core.net.BlockedByPrivacyModeException
import app.dawny.wallet.core.net.HttpResponse
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.OtherWalletRouteException
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.WalletRoute
import app.dawny.wallet.data.Token
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The sponsor said no to a signed transfer, so it wasn't sent. */
class SponsorRefusedException : IOException("The sponsor didn't take this transfer")

/** Keeps each wallet's anonymous token; the encrypted vault in the app. */
interface TokenStore {
    suspend fun read(name: String): String?
    suspend fun write(name: String, value: String?)
}

/**
 * Transfers whose network fee Dawny pays, so a wallet can send tokens without holding BNB.
 *
 * The transfer is signed here with a gas price of zero and handed to Dawny's service
 * (backend/), which passes it to the sponsor. Everything travels through the wallet's own
 * mixnet tunnel. Each wallet has its own anonymous token, never shared with the agent or
 * another wallet, so the service can't tell which wallets belong to one person.
 */
class SponsoredGas(
    private val net: NetworkClient,
    private val tokens: TokenStore,
    /** Setting up a token carries on here, so giving up on one offer doesn't waste the work. */
    private val scope: CoroutineScope,
    private val baseUrl: String = BuildConfig.AGENT_URL,
) {
    private val tokenLocks = ConcurrentHashMap<String, Mutex>()

    /** Whether Dawny pays for [token] on [network] at all; nothing is asked for the rest. */
    fun covers(network: ChainNetwork, token: Token): Boolean =
        baseUrl.isNotBlank() && token.address != null && token.address.lowercase() in COVERED[network].orEmpty()

    /**
     * Gets [wallet]'s token ready ahead of its first covered transfer. That takes a few
     * round trips and a small puzzle, which is too long to wait for on the review screen.
     */
    fun prepare(wallet: String) {
        scope.launch(WalletRoute(wallet)) { runCatching { token(wallet) } }
    }

    /**
     * The nonce to use if this transfer's fee is covered, or null to pay the normal fee.
     * Never fails: without a clear yes in good time the user pays as usual. When they
     * can't ([onlyOption]) it waits longer.
     */
    suspend fun offer(
        network: ChainNetwork,
        from: String,
        token: Token,
        data: String,
        gasLimit: BigInteger,
        onlyOption: Boolean = false,
    ): BigInteger? {
        if (!covers(network, token)) return null
        val body = buildJsonObject {
            put("chainId", network.chainId)
            put("from", from)
            put("token", token.address)
            put("data", data)
            put("gas", gasLimit.toQuantity())
        }.toString()
        return withTimeoutOrNull(if (onlyOption) LONG_OFFER_MS else OFFER_MS) {
            try {
                val response = authorized(from) { net.postJson("$baseUrl/v1/gas/quote", body, Purpose.GAS, it) }
                val answer = response.json()
                if (response.isSuccessful && answer["sponsored"]?.jsonPrimitive?.booleanOrNull == true) {
                    answer["nonce"]?.quantity()
                } else {
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Hands over [signed]. Like a normal broadcast, this only throws when the transfer was
     * refused or never left the phone. When nobody can tell, the result says so. Trying
     * again sends the same transaction, which can only happen once.
     */
    suspend fun send(from: String, signed: SignedTransaction): Broadcast {
        val body = buildJsonObject { put("raw", signed.rawHex) }.toString()
        // Set once a try ended without an answer: from then on the sponsor may have it.
        var mayBeSent = false
        repeat(SEND_TRIES) {
            try {
                val response = authorized(from) { net.postJson("$baseUrl/v1/gas/send", body, Purpose.BROADCAST, it, timeoutMs = 30_000) }
                if (response.isSuccessful) return Broadcast(signed.hash, confirmed = true)
                val answer = response.json()
                if ("already known" in answer.errorMessage().orEmpty().lowercase()) return Broadcast(signed.hash, confirmed = true)
                if (response.code in 400..499 && answer.errorCode() != null) {
                    if (!mayBeSent) throw SponsorRefusedException()
                    return Broadcast(signed.hash, confirmed = false)
                }
                mayBeSent = true
            } catch (e: SponsorRefusedException) {
                throw e
            } catch (e: IOException) {
                // These two are refused inside the app, before anything is sent.
                val held = e is BlockedByPrivacyModeException || e is OtherWalletRouteException
                if (held && !mayBeSent) throw e
                if (held) return Broadcast(signed.hash, confirmed = false)
                mayBeSent = true
            }
        }
        return Broadcast(signed.hash, confirmed = false)
    }

    /** Runs [call] with the wallet's token; a rejected token is replaced once. */
    private suspend fun authorized(wallet: String, call: suspend (Map<String, String>) -> HttpResponse): HttpResponse {
        val token = token(wallet)
        val response = call(bearer(token))
        if (response.code != 401) return response
        return call(bearer(token(wallet, rejected = token)))
    }

    private fun bearer(token: String) = mapOf("Authorization" to "Bearer $token")

    private suspend fun token(wallet: String, rejected: String? = null): String {
        val name = tokenName(wallet)
        val route = currentCoroutineContext()[WalletRoute] ?: EmptyCoroutineContext
        return scope.async(route) {
            tokenLocks.getOrPut(name) { Mutex() }.withLock {
                tokens.read(name)?.takeIf { it != rejected }
                    ?: mintToken(net, baseUrl, Purpose.GAS).also { tokens.write(name, it) }
            }
        }.await()
    }

    companion object {
        fun tokenName(wallet: String) = "gas_token:${wallet.lowercase()}"

        /** Token contracts Dawny pays for. The service has the final say on each transfer. */
        private val COVERED: Map<ChainNetwork, Set<String>> = mapOf(
            ChainNetwork.BSC to setOf("0x55d398326f99059ff775485246999027b3197955"),
        )
        private const val OFFER_MS = 20_000L
        private const val LONG_OFFER_MS = 60_000L
        private const val SEND_TRIES = 2
    }
}

/** Shown when a covered transfer didn't go out. */
internal const val NOT_COVERED_MESSAGE =
    "Dawny couldn't cover the network fee this time, so nothing was sent. Try again to pay it yourself."

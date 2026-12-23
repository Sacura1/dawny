package app.dawny.wallet.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import app.dawny.wallet.R
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.Purpose
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Token logos from the Trust Wallet assets repository, fetched through the
 * [NetworkClient] like every other request and kept on disk, so each logo is
 * downloaded once.
 */
class LogoRepository(private val dir: File, private val net: NetworkClient) {
    private val memory = LruCache<String, Bitmap>(64)
    private val misses = ConcurrentHashMap<String, Long>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    init {
        dir.mkdirs()
    }

    fun cached(token: Token): Bitmap? = memory.get(token.key)

    /** Art shipped with the app. Matched by contract, so a look-alike token can't use it. */
    @DrawableRes
    fun bundled(token: Token): Int? = BUNDLED[token.address?.lowercase()]

    /** The logo, or null when there is none or it couldn't be fetched right now. */
    suspend fun logo(token: Token): Bitmap? {
        if (token.isNative) return null
        memory.get(token.key)?.let { return it }
        val missAt = misses[token.key]
        if (missAt != null && System.currentTimeMillis() - missAt < MISS_RETRY_MS) return null

        return locks.getOrPut(token.key) { Mutex() }.withLock {
            memory.get(token.key)?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                val file = File(dir, token.key.replace(':', '_') + ".png")
                if (file.exists()) {
                    BitmapFactory.decodeFile(file.absolutePath)?.let {
                        memory.put(token.key, it)
                        return@withContext it
                    }
                }
                val chain = token.network?.logoChain
                val address = token.address
                if (chain == null || address == null) return@withContext null
                val url = "https://raw.githubusercontent.com/trustwallet/assets/master/blockchains/$chain/assets/$address/logo.png"
                val bitmap = runCatching {
                    val response = net.get(url, Purpose.LOGOS)
                    // Only "no such logo" is remembered; a failed request may work next time.
                    if (response.code == 404) misses[token.key] = System.currentTimeMillis()
                    if (!response.isSuccessful) return@runCatching null
                    BitmapFactory.decodeByteArray(response.body, 0, response.body.size)?.also {
                        file.writeBytes(response.body)
                    }
                }.getOrNull()
                if (bitmap != null) memory.put(token.key, bitmap)
                bitmap
            }
        }
    }

    private companion object {
        const val MISS_RETRY_MS = 30 * 60_000L

        val BUNDLED = mapOf(
            "0x55d398326f99059ff775485246999027b3197955" to R.drawable.token_usdt, // BSC
            "0x9e5aac1ba1a2e6aed6b32689dfcf62a509ca96f3" to R.drawable.token_usdt, // opBNB
            "0x337610d27c682e347c9cd60bd4b3b107c9d34ddd" to R.drawable.token_usdt, // BSC testnet
            "0x8ac76a51cc950d9822d68b83fe1ad97b32cd580d" to R.drawable.token_usdc, // BSC
        )
    }
}

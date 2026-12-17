package app.dawny.wallet.data

import android.util.AtomicFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class WalletKind { HD, PRIVATE_KEY, WATCH_ONLY }

/** Public wallet metadata. Secrets live only in the [app.dawny.wallet.core.vault.Vault]. */
@Serializable
data class WalletAccount(
    val id: String,
    val name: String,
    val address: String,
    val kind: WalletKind,
    val secretId: String? = null,
    val derivationIndex: Int? = null,
    val createdAt: Long,
)

class WalletRepository(file: File) {

    private val atomic = AtomicFile(file)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    private val _wallets = MutableStateFlow(load())
    val wallets: StateFlow<List<WalletAccount>> = _wallets.asStateFlow()

    fun hasWallets(): Boolean = _wallets.value.isNotEmpty()

    fun find(id: String?): WalletAccount? = _wallets.value.firstOrNull { it.id == id }

    fun nextDefaultName(): String {
        val count = _wallets.value.size
        return if (count == 0) "Main wallet" else "Wallet ${count + 1}"
    }

    suspend fun add(account: WalletAccount) = mutate { it + account }

    suspend fun rename(id: String, name: String) = mutate { list ->
        list.map { if (it.id == id) it.copy(name = name.trim()) else it }
    }

    suspend fun remove(id: String) = mutate { list -> list.filterNot { it.id == id } }

    suspend fun clear() = mutate { emptyList() }

    private suspend fun mutate(transform: (List<WalletAccount>) -> List<WalletAccount>) =
        withContext(Dispatchers.IO) {
            _wallets.update { current ->
                transform(current).also(::persist)
            }
        }

    private fun load(): List<WalletAccount> =
        if (!atomic.baseFile.exists()) emptyList()
        else runCatching {
            json.decodeFromString<List<WalletAccount>>(atomic.readFully().decodeToString())
        }.getOrDefault(emptyList())

    private fun persist(list: List<WalletAccount>) {
        val stream = atomic.startWrite()
        try {
            stream.write(json.encodeToString(list).toByteArray())
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }
}

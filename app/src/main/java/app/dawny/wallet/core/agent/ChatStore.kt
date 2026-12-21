package app.dawny.wallet.core.agent

import app.dawny.wallet.core.vault.KeystoreCipher
import app.dawny.wallet.core.vault.SealedBox
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One saved conversation with the agent. */
@Serializable
data class Chat(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New chat",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    /** What the screen shows, with real addresses. */
    val items: List<SavedItem> = emptyList(),
    /** What the model sees, with addresses replaced by placeholders. */
    val turns: List<SavedTurn> = emptyList(),
    /** Addresses in placeholder order (ADDRESS_1 is the first). */
    val addresses: List<String> = emptyList(),
)

@Serializable
data class SavedTurn(val user: Boolean, val text: String)

@Serializable
sealed interface SavedItem {
    @Serializable
    @SerialName("user")
    data class User(val text: String) : SavedItem

    @Serializable
    @SerialName("assistant")
    data class Assistant(val text: String, val reported: Boolean = false) : SavedItem

    @Serializable
    @SerialName("problem")
    data class Problem(val text: String) : SavedItem

    @Serializable
    @SerialName("draft")
    data class Draft(
        val tokenKey: String,
        val amountText: String,
        val recipient: String,
        val recipientLabel: String,
        val chainId: Long,
        val dismissed: Boolean = false,
        /** Links the card to the transfer it started; empty in chats from older builds. */
        val id: String = "",
        /** The transaction hash, once the user approved and sent it. */
        val sentHash: String? = null,
    ) : SavedItem
}

@Serializable
private data class ChatFile(val chats: List<Chat>)

/**
 * Agent conversations, newest first, kept on this phone only. The file is encrypted with
 * a key held by the Android Keystore, so it can't be read off the device.
 */
class ChatStore(private val file: File, private val cipher: KeystoreCipher = KeystoreCipher("dawny_agent_chats")) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val _chats = MutableStateFlow<List<Chat>>(emptyList())
    private var loaded = false

    val chats: StateFlow<List<Chat>> = _chats.asStateFlow()

    suspend fun load() = lock.withLock {
        if (loaded) return@withLock
        _chats.value = withContext(Dispatchers.IO) { read() }
        loaded = true
    }

    /** Saves [chat], moving it to the top. */
    suspend fun save(chat: Chat) = lock.withLock {
        val next = (listOf(chat) + _chats.value.filter { it.id != chat.id }).take(MAX_CHATS)
        _chats.value = next
        withContext(Dispatchers.IO) { write(next) }
    }

    /** Marks the drafted transfer [draftId] as sent, in whichever chat holds it. */
    suspend fun markDraftSent(draftId: String, hash: String) = lock.withLock {
        var changed = false
        val next = _chats.value.map { chat ->
            if (chat.items.none { it is SavedItem.Draft && it.id == draftId }) return@map chat
            changed = true
            chat.copy(items = chat.items.map { if (it is SavedItem.Draft && it.id == draftId) it.copy(sentHash = hash) else it })
        }
        if (!changed) return@withLock
        _chats.value = next
        withContext(Dispatchers.IO) { write(next) }
    }

    suspend fun delete(id: String) = lock.withLock {
        val next = _chats.value.filter { it.id != id }
        _chats.value = next
        withContext(Dispatchers.IO) { write(next) }
    }

    suspend fun deleteAll() = lock.withLock {
        _chats.value = emptyList()
        withContext(Dispatchers.IO) { file.delete() }
    }

    private fun read(): List<Chat> = runCatching {
        if (!file.exists()) return emptyList()
        val box = json.decodeFromString(SealedBox.serializer(), file.readText())
        json.decodeFromString(ChatFile.serializer(), cipher.open(box).decodeToString()).chats
    }.getOrElse { emptyList() }

    private fun write(chats: List<Chat>) {
        val plain = json.encodeToString(ChatFile.serializer(), ChatFile(chats)).toByteArray()
        val sealed = json.encodeToString(SealedBox.serializer(), cipher.seal(plain))
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(sealed)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private companion object {
        const val MAX_CHATS = 50
    }
}

package app.dawny.wallet.core.session

import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the passcode-derived vault key in memory while Dawny is unlocked.
 * The key is zeroed as soon as the session locks.
 */
class Session {
    private var key: ByteArray? = null
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    @Synchronized
    fun unlock(vaultKey: ByteArray) {
        key?.fill(0)
        key = vaultKey.copyOf()
        _unlocked.value = true
    }

    @Synchronized
    fun lock() {
        key?.fill(0)
        key = null
        _unlocked.value = false
    }

    /** A copy of the key; the caller should zero it when done. */
    @Synchronized
    fun keyCopy(): ByteArray? = key?.copyOf()
}

/** Locks the session when Dawny has been in the background longer than [timeoutMs]. */
class AutoLock(
    private val session: Session,
    private val timeoutMs: Long = 60_000L,
) : DefaultLifecycleObserver {

    private var backgroundedAt: Long? = null

    override fun onStop(owner: LifecycleOwner) {
        backgroundedAt = SystemClock.elapsedRealtime()
    }

    override fun onStart(owner: LifecycleOwner) {
        val since = backgroundedAt ?: return
        backgroundedAt = null
        if (SystemClock.elapsedRealtime() - since >= timeoutMs) session.lock()
    }
}

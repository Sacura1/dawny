package app.dawny.wallet.core.vault

import app.dawny.wallet.data.SettingsRepository
import app.dawny.wallet.data.SettingsRepository.PinAttempts

/**
 * Rate-limits passcode guesses: 5 free attempts, then lock-outs that grow
 * from 30 seconds to an hour.
 */
class PinGuard(private val settings: SettingsRepository) {

    val attempts = settings.pinAttempts

    fun remainingLockMs(attempts: PinAttempts, now: Long = System.currentTimeMillis()): Long =
        (attempts.lockedUntil - now).coerceAtLeast(0L)

    fun freeAttemptsLeft(attempts: PinAttempts): Int = (FREE_ATTEMPTS - attempts.failures).coerceAtLeast(0)

    suspend fun recordFailure(now: Long = System.currentTimeMillis()): PinAttempts {
        val current = settings.currentPinAttempts()
        val failures = current.failures + 1
        val lockedUntil = if (failures >= FREE_ATTEMPTS) {
            now + LOCK_STEPS_MS[(failures - FREE_ATTEMPTS).coerceAtMost(LOCK_STEPS_MS.lastIndex)]
        } else {
            0L
        }
        return PinAttempts(failures, lockedUntil).also { settings.setPinAttempts(it) }
    }

    suspend fun recordSuccess() {
        settings.setPinAttempts(PinAttempts(0, 0L))
    }

    companion object {
        const val FREE_ATTEMPTS = 5
        private val LOCK_STEPS_MS = longArrayOf(
            30_000L, 60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L, 60 * 60_000L,
        )
    }
}

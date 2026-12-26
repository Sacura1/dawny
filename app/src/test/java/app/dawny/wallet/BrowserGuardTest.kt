package app.dawny.wallet

import app.dawny.wallet.core.net.safeToBrowse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserGuardTest {
    private var retries = 0

    private fun retry(result: Boolean): () -> Boolean = { retries++; result }

    @Test
    fun opensWhenTheBlockIsAlreadyOn() {
        assertTrue(safeToBrowse({ true }, retry(false)))
        assertEquals("nothing to retry", 0, retries)
    }

    @Test
    fun opensWhenTheRetryWorks() {
        assertTrue(safeToBrowse({ false }, retry(true)))
        assertEquals(1, retries)
    }

    @Test
    fun staysClosedWhenBothFail() {
        assertFalse(safeToBrowse({ false }, retry(false)))
        assertEquals("tried once, not over and over", 1, retries)
    }

    @Test
    fun aCallThatThrowsCountsAsNotBlocked() {
        // What calling into the native core does when it couldn't be loaded.
        val missing = { throw UnsatisfiedLinkError("no core") }
        assertFalse(safeToBrowse(missing, missing))
        assertFalse(safeToBrowse({ false }, missing))
        assertTrue(safeToBrowse(missing, retry(true)))
        assertEquals(1, retries)
    }
}

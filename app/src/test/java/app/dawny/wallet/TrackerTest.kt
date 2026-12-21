package app.dawny.wallet

import app.dawny.wallet.ui.screens.browser.isTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerTest {
    @Test
    fun blocksTrackersAndTheirSubdomains() {
        assertTrue(isTracker("www.googletagmanager.com"))
        assertTrue(isTracker("us.i.posthog.com"))
        assertTrue(isTracker("o1092725.ingest.sentry.io"))
        assertTrue(isTracker("browser-intake-us3-datadoghq.com"))
        assertTrue(isTracker("GOOGLE-ANALYTICS.COM."))
        assertTrue(isTracker("static.cloudflareinsights.com"))
        assertTrue(isTracker("pulse.walletconnect.org"))
    }

    @Test
    fun leavesSitesAndLookalikesAlone() {
        assertFalse(isTracker("pancake.xyz"))
        assertFalse(isTracker("bsc-dataseed.bnbchain.org"))
        assertFalse(isTracker("notposthog.com"))
        assertFalse(isTracker("sentry.io.example.org"))
        // WalletConnect's relay carries real wallet sessions; only its analytics host is blocked.
        assertFalse(isTracker("relay.walletconnect.org"))
        assertFalse(isTracker("verify.walletconnect.com"))
    }
}

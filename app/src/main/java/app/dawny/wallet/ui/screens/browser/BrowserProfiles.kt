package app.dawny.wallet.ui.screens.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Each wallet browses in its own WebView profile, with its own cookies, site storage, cache
 * and service workers. A site visited with two wallets sees two strangers: nothing it
 * stored for one wallet is there for the other.
 *
 * Where the phone's WebView has no profiles, the browser wipes all its data whenever it
 * moves to another wallet, which keeps wallets apart the same way (at the cost of logging
 * the user out of sites).
 */
object BrowserProfiles {
    private fun name(walletId: String) = "wallet-$walletId"

    val separateProfiles: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** Binds a new WebView to [walletId]'s browsing data. Call before anything else on it. */
    fun attach(view: WebView, context: Context, walletId: String) {
        if (separateProfiles) {
            ProfileStore.getInstance().getOrCreateProfile(name(walletId))
            WebViewCompat.setProfile(view, name(walletId))
            return
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(OWNER, null) != walletId) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            view.clearCache(true)
            prefs.edit().putString(OWNER, walletId).apply()
        }
    }

    /**
     * Deletes a removed wallet's browsing data. Main thread only. A profile still open in
     * the browser can't be deleted yet; it holds nothing another wallet can see.
     */
    fun forget(walletId: String) {
        if (!separateProfiles) return
        runCatching { ProfileStore.getInstance().deleteProfile(name(walletId)) }
    }

    private const val PREFS = "browser"
    private const val OWNER = "owner"
}

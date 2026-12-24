package app.dawny.wallet.core.net

import android.system.Os
import java.net.InetAddress

/** Whether this app may ask the phone, and so its carrier or Wi-Fi, to look up a host name. */
interface NameLookups {
    fun set(allowed: Boolean)

    object None : NameLookups {
        override fun set(allowed: Boolean) = Unit
    }
}

/**
 * Pages can make WebView look names up through the phone (a `dns-prefetch` link does it),
 * past the proxy that carries them through the mixnet, which would tell the carrier what the
 * page uses. Android's C library skips its lookup service while this variable says "local",
 * so with it set no lookup made by this process, WebView's included, gets out. Names the
 * wallet and its pages need are looked up inside the tunnel instead.
 */
object SystemLookups : NameLookups {
    private const val VARIABLE = "ANDROID_DNS_MODE"
    private const val BLOCKED = "local"

    // As long as BLOCKED, so changing between them rewrites the value in place and can't
    // disturb another thread that is reading it.
    private const val ALLOWED = "phone"

    override fun set(allowed: Boolean) {
        runCatching { Os.setenv(VARIABLE, if (allowed) ALLOWED else BLOCKED, true) }
    }

    /** Tries to look up [host], which must exist. True when the phone wouldn't. */
    fun refused(host: String): Boolean = runCatching { InetAddress.getAllByName(host) }.isFailure
}

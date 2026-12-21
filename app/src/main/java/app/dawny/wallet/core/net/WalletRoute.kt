package app.dawny.wallet.core.net

import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Marks work done for one wallet. Each wallet has its own mixnet tunnel (its own Nym
 * identity, entry gateway and exit), and requests made inside [forWallet] only travel
 * through that wallet's tunnel, so nobody on the network can see two wallets' traffic
 * come from the same place. Requests outside it (prices, token logos) carry nothing about
 * any wallet and use whichever tunnel is open.
 *
 * The label stays on the phone: it only tells the native core which tunnel may carry a
 * request.
 */
class WalletRoute(address: String) : AbstractCoroutineContextElement(Key) {
    val label: String = address.lowercase()

    companion object Key : CoroutineContext.Key<WalletRoute>
}

/** Runs [block] with its requests bound to [address]'s own tunnel. */
suspend fun <T> forWallet(address: String, block: suspend CoroutineScope.() -> T): T =
    withContext(WalletRoute(address), block)

/** The wallet the current work is bound to, or "" when none. */
suspend fun currentWalletLabel(): String = currentCoroutineContext()[WalletRoute]?.label ?: ""

/** A wallet's request while another wallet's tunnel is open: it isn't sent at all. */
class OtherWalletRouteException :
    IOException("This wallet's private route isn't open, so nothing was sent")

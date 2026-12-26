package app.dawny.wallet.ui.screens.browser

import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import app.dawny.wallet.R
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.core.dapp.DappApproval
import app.dawny.wallet.core.dapp.ProviderError
import app.dawny.wallet.core.net.LedgerEntry
import app.dawny.wallet.core.net.MixnetState
import app.dawny.wallet.core.net.NymNative
import app.dawny.wallet.core.net.Purpose
import app.dawny.wallet.core.net.Route
import app.dawny.wallet.core.net.safeToBrowse
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DawnySheet
import app.dawny.wallet.ui.components.DetailRow
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.IconCircleButton
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.Notice
import app.dawny.wallet.ui.components.ScreenPadding
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.WalletAvatar
import app.dawny.wallet.ui.components.pressScale
import app.dawny.wallet.ui.screens.lock.ConfirmPinScreen
import app.dawny.wallet.ui.theme.Dawny
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A site on the start page. [icon] is the site's own icon, shipped with the app so the
 * start page loads nothing; the first letter on [tint] stands in if there is none.
 */
/** Longest the loading line waits for a finished page to draw something. */
private const val PAINT_WAIT_MS = 15_000L

/** How long a page loads before [SlowLoadCard] explains the wait, and before it says more. */
private const val SLOW_LOAD_MS = 3_000L
private const val LONG_LOAD_MS = 75_000L

/** A loading page with no progress for this long has its route checked. */
private const val STALLED_PAGE_MS = 15_000L

/** How long [SlowLoadCard] stays once the page has drawn: some sites never finish loading. */
private const val SETTLE_MS = 10_000L

/**
 * True once the page has drawn real content (text, an image, an SVG or a canvas) and is
 * no longer parsing: the browser's own first-contentful-paint mark.
 */
private const val PAINTED_JS = """(function(){try{
if(document.readyState==='loading')return false;
return performance.getEntriesByType('paint').some(function(p){return p.name==='first-contentful-paint';});
}catch(e){return true;}})()"""

private data class Featured(
    val name: String,
    val kind: String,
    val url: String,
    val tint: Color,
    @DrawableRes val icon: Int? = null,
)

private val featured = listOf(
    Featured("PancakeSwap", "Exchange", "https://pancake.xyz", Color(0xFF1FC7D4), R.drawable.dapp_pancakeswap),
    Featured("Lista DAO", "Staking", "https://lista.org", Color(0xFFE8C27A), R.drawable.dapp_lista),
    Featured("opBNB Bridge", "Bridge", "https://opbnb-bridge.bnbchain.org", Color(0xFFF0B90B), R.drawable.dapp_opbnb),
)

/**
 * The Browser tab: an in-app browser with an injected EIP-1193 provider (also announced
 * through EIP-6963). Page traffic goes through the mixnet via the native core's local
 * proxy; the dApp's chain reads always go through Dawny's own gateway. The tab stays
 * composed while hidden so the page survives tab switches; [active] says whether it's
 * on screen.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    container: AppContainer,
    wallet: WalletAccount,
    network: ChainNetwork,
    active: Boolean,
) {
    val c = Dawny.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val bridge = container.dapps
    val mixnet by container.mixnet.status.collectAsStateWithLifecycle()
    val pending by bridge.pending.collectAsStateWithLifecycle()

    var address by remember { mutableStateOf("") }
    var page by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var loading by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    // Set when the current navigation failed, so a finished error page doesn't clear [failure].
    var navFailed by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var paintJob by remember { mutableStateOf<Job?>(null) }
    // True once the page being opened has replaced the previous one.
    var committed by remember { mutableStateOf(false) }
    // True once a page has been on screen for a while, even if its last requests are pending.
    var settled by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    var routed by remember { mutableStateOf(false) }
    // True while the WebView's proxy is Dawny's mixnet proxy. While the tunnel is down that
    // proxy holds connections for a short while, then refuses them: nothing leaks direct.
    var armed by remember { mutableStateOf(false) }
    var connections by remember { mutableIntStateOf(0) }
    val proxySupported = remember { WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) }
    // Pages wait for the mixnet like everything else.
    val blocked = !routed
    // An open page rides out a mixnet reconnect instead of being torn down and reloaded,
    // which would throw away whatever the site was doing (a wallet connect, say).
    val reconnecting = blocked && armed && webView != null
    // Null until checked. No WebView is created before it's true.
    var safe by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        safe = withContext(Dispatchers.IO) { safeToBrowse(NymNative::udpBlocked, NymNative::blockUdp) }
    }
    val showPage = page != null && safe == true && (!blocked || reconnecting)
    val currentWallet by rememberUpdatedState(wallet)
    val currentNetwork by rememberUpdatedState(network)
    val replies = remember { ConcurrentHashMap<String, JavaScriptReplyProxy>() }
    val seenHosts = remember { ConcurrentHashMap.newKeySet<String>() }
    // Hosts that failed on this page, logged once each.
    val failedHosts = remember { ConcurrentHashMap.newKeySet<String>() }
    val siteOrigin = page?.let { origin(address.ifEmpty { it }) }
    val siteConnected = remember(siteOrigin, connections, pending) { siteOrigin != null && bridge.isConnected(siteOrigin, wallet.address) }

    // Page traffic through the mixnet: point every WebView at the core's CONNECT proxy. It
    // stays pointed there while the mixnet reconnects.
    LaunchedEffect(mixnet.state, proxySupported) {
        if (!proxySupported) {
            routed = false
            armed = false
            return@LaunchedEffect
        }
        val executor = ContextCompat.getMainExecutor(context)
        val connected = mixnet.state == MixnetState.CONNECTED
        val port = withContext(Dispatchers.IO) { runCatching { NymNative.startProxy() }.getOrDefault(0) }
        val ready = port > 0
        if (!ready || !connected) routed = false
        if (!ready) armed = false
        // Without the core's proxy, a port nothing listens on: pages reach nobody.
        ProxyController.getInstance().setProxyOverride(
            ProxyConfig.Builder().addProxyRule("127.0.0.1:${if (ready) port else NO_PROXY_PORT}").build(),
            executor,
        ) {
            armed = ready
            routed = ready && connected
        }
    }

    // Tell connected pages when the account or network changes.
    LaunchedEffect(wallet.address, network) {
        replies.forEach { (origin, reply) ->
            runCatching {
                reply.postMessage(event("chainChanged", "\"0x${network.chainId.toString(16)}\""))
                if (bridge.isConnected(origin, wallet.address)) reply.postMessage(event("accountsChanged", "[\"${wallet.address.lowercase()}\"]"))
            }
        }
    }

    /**
     * WebView only reports a page as started once its first bytes arrive, which through the
     * mixnet can take seconds. Every navigation we start or allow marks loading right away.
     */
    fun startLoading() {
        paintJob?.cancel()
        loading = true
        committed = false
        progress = 0f
        navFailed = false
    }

    suspend fun isPainted(view: WebView): Boolean = suspendCancellableCoroutine { cont ->
        view.evaluateJavascript(PAINTED_JS) { result -> if (cont.isActive) cont.resume(result == "true") }
    }

    LaunchedEffect(loading, committed, webView) {
        settled = false
        val view = webView
        if (!loading || !committed || view == null) return@LaunchedEffect
        while (!isPainted(view)) delay(1_000)
        delay(SETTLE_MS)
        settled = true
    }

    /**
     * A page reports itself finished once its files are in, but many dApps then spend
     * seconds building the screen in script. Keep the line up until something is drawn.
     */
    fun finishWhenPainted(view: WebView) {
        if (!loading || paintJob?.isActive == true) return
        paintJob = scope.launch {
            val until = System.currentTimeMillis() + PAINT_WAIT_MS
            while (System.currentTimeMillis() < until) {
                if (isPainted(view)) break
                delay(250)
            }
            loading = false
        }
    }

    fun home() {
        paintJob?.cancel()
        webView?.stopLoading()
        page = null
        address = ""
        loading = false
        failure = null
    }

    fun goBack() {
        val view = webView
        if (view != null && view.canGoBack()) {
            startLoading()
            view.goBack()
        } else {
            home()
        }
    }

    BackHandler(enabled = active && page != null) { goBack() }

    fun open(input: String) {
        val url = normalize(input)
        if (url == null) {
            toast.show("Enter a site address, like pancake.xyz", ToastKind.Info)
            return
        }
        focus.clearFocus()
        address = url
        failure = null
        startLoading()
        val view = webView
        if (page != null && view != null) view.loadUrl(url) else page = url
    }

    // A page that stops making progress may be on an exit that went quiet. Check the route
    // now; waiting for the page's own timeouts takes over a minute.
    LaunchedEffect(loading, progress, routed, settled) {
        while (loading && routed && !settled) {
            delay(STALLED_PAGE_MS)
            container.mixnet.noteBrowserFailures()
        }
    }

    // A page that was still loading when its route was replaced lost its connections, and
    // would stay half-drawn. Load it again on the new route. Finished pages are left alone.
    var interrupted by remember { mutableStateOf(false) }
    LaunchedEffect(mixnet.state, routed) {
        if (mixnet.state != MixnetState.CONNECTED) {
            if (page != null && webView != null && (loading || failure != null)) interrupted = true
        } else if (routed && interrupted) {
            interrupted = false
            val view = webView
            if (view != null && page != null && bridge.pending.value == null) {
                startLoading()
                failure = null
                view.loadUrl(address)
            }
        }
    }

    // Pages other screens ask for, such as the privacy policy from Settings.
    // Taken only once this browser is the one on screen, so a copy composed while the app
    // is switching screens can't use it up.
    val requested by container.browserRequest.collectAsStateWithLifecycle()
    LaunchedEffect(requested, active) {
        val url = requested ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        container.browserRequest.value = null
        open(url)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .imePadding(),
    ) {
        // The bar and the line are drawn after the page (zIndex), so a WebView repaint can't cover them.
        TopBar(
            modifier = Modifier.zIndex(1f),
            address = address,
            open = page != null,
            routed = routed,
            connectedWallet = if (siteConnected) wallet else null,
            canGoBack = canGoBack,
            canGoForward = canGoForward,
            onBack = { goBack() },
            onGo = { open(it) },
            onForward = {
                startLoading()
                webView?.goForward()
            },
            onReload = {
                startLoading()
                webView?.reload()
            },
            onHome = { home() },
            onCopy = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("Link", address))
                toast.show("Link copied", ToastKind.Success)
            },
            onDisconnect = {
                siteOrigin?.let { bridge.disconnect(it, wallet.address) }
                connections++
                toast.show("Disconnected", ToastKind.Info)
                webView?.reload()
            },
        )
        // Waiting for the mixnet counts as loading too: the line sweeps until the page starts arriving.
        LoadingLine(
            modifier = Modifier.zIndex(1f),
            visible = page != null && safe != false && (blocked || loading),
            progress = if (blocked && !reconnecting) 0f else progress.coerceAtMost(0.9f),
        )

        Box(Modifier.weight(1f)) {
            when {
                safe == false -> CenteredNote(
                    icon = Icons.Rounded.Shield,
                    title = "The browser is off",
                    body = "The browser is off because Dawny couldn't protect your IP address on this phone.",
                )
                page == null -> StartPage(routed = routed, onOpen = { open(it) })
                !showPage -> BlockedPanel(proxySupported)
                else -> AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            // Without this the view counts as wrap-content, and WebView then gives
                            // pages a screen height of 0 (100vh = 0px), hiding whatever they size by it.
                            layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                            // First, before anything can load: this wallet's own cookies and storage.
                            BrowserProfiles.attach(this, ctx, currentWallet.id)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.setSupportMultipleWindows(false)
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setGeolocationEnabled(false)
                            // MetaMask's SDK (behind the "MetaMask" button on RainbowKit, Web3Modal and
                            // many other dApps) only uses the wallet in the page when it sees MetaMask's
                            // in-app browser; otherwise it deep-links to the MetaMask app. This marker,
                            // with the ReactNativeWebView stub in the provider script, makes it use Dawny.
                            settings.userAgentString = WebSettings.getDefaultUserAgent(ctx) + " $IN_APP_BROWSER_UA"
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            setBackgroundColor(android.graphics.Color.BLACK)

                            var script: ScriptHandler? = null
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                                WebViewCompat.addDocumentStartJavaScript(this, NO_WEBRTC_JS, setOf("*"))
                                WebViewCompat.addDocumentStartJavaScript(this, HUGE_READS_JS, setOf("*"))
                                EARLY_CONNECTIONS.forEach { site ->
                                    WebViewCompat.addDocumentStartJavaScript(this, connectEarlyScript(site), setOf(site.origin))
                                }
                                script = WebViewCompat.addDocumentStartJavaScript(this, providerScript(currentNetwork.chainId), setOf("*"))
                            }
                            tag = script

                            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                                WebViewCompat.addWebMessageListener(this, "DawnyBridge", setOf("*")) { _, message, sourceOrigin, isMainFrame, reply ->
                                    val origin = sourceOrigin.toString().trimEnd('/')
                                    // The wallet only talks to secure pages.
                                    if (!origin.startsWith("https://")) return@addWebMessageListener
                                    if (isMainFrame) replies[origin] = reply
                                    val request = runCatching { Json.parseToJsonElement(message.data ?: "").jsonObject }.getOrNull()
                                        ?: return@addWebMessageListener
                                    val id = request["id"]?.jsonPrimitive?.contentOrNull ?: return@addWebMessageListener
                                    val method = request["method"]?.jsonPrimitive?.contentOrNull ?: ""
                                    val params = runCatching { request["params"]?.jsonArray }.getOrNull() ?: JsonArray(emptyList())
                                    scope.launch {
                                        val answer = try {
                                            val result = bridge.handle(
                                                origin = origin,
                                                mainFrame = isMainFrame,
                                                method = method,
                                                params = params,
                                                wallet = currentWallet,
                                                network = currentNetwork,
                                                switchNetwork = { target ->
                                                    container.settings.setNetwork(target)
                                                    toast.show("Switched to ${target.displayName} for this site", ToastKind.Info)
                                                },
                                            )
                                            connections++
                                            buildJsonObject {
                                                put("id", id)
                                                put("result", result)
                                            }
                                        } catch (e: ProviderError) {
                                            errorReply(id, e.code, e.message, e.data)
                                        } catch (e: Exception) {
                                            errorReply(id, -32603, e.message ?: "Internal error")
                                        }
                                        runCatching { reply.postMessage(answer.toString()) }
                                    }
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    if (!navFailed) address = url
                                    paintJob?.cancel()
                                    loading = true
                                    committed = false
                                    seenHosts.clear()
                                    failedHosts.clear()
                                }

                                override fun onPageCommitVisible(view: WebView, url: String) {
                                    committed = true
                                    if (!navFailed) failure = null
                                }

                                override fun onPageFinished(view: WebView, url: String) {
                                    if (navFailed) loading = false else finishWhenPainted(view)
                                    if (!navFailed) failure = null
                                }

                                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                                    address = url
                                    canGoBack = view.canGoBack()
                                    canGoForward = view.canGoForward()
                                }

                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    // Log what didn't load, so the traffic log shows it.
                                    val failedHost = request.url.host
                                    if (armed && failedHost != null && !isTracker(failedHost)) {
                                        if (failedHosts.add(failedHost)) {
                                            container.ledger.record(
                                                LedgerEntry(
                                                    container.ledger.nextId(), System.currentTimeMillis(), failedHost, Purpose.DAPP,
                                                    Route.MIXNET, request.method ?: "GET", 0, 0, 0, false,
                                                    error.description?.toString()?.removePrefix("net::")?.let { "Didn't load ($it)" }
                                                        ?: "Didn't load",
                                                ),
                                            )
                                        }
                                        // Only the page itself failing gets the route checked: heavy dApps
                                        // often have parts that fail on their own (hosts that don't
                                        // exist, requests the page aborts), and a check that replaces a
                                        // working route restarts everything loading through it.
                                        if (request.isForMainFrame) container.mixnet.noteBrowserFailures()
                                    }
                                    if (request.isForMainFrame) {
                                        navFailed = true
                                        paintJob?.cancel()
                                        loading = false
                                        failure = friendlyError(error.description?.toString())
                                    }
                                }

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val scheme = request.url.scheme?.lowercase()
                                    // Keep pages on the web; refuse intents, files and app links.
                                    val refuse = scheme != "https" && scheme != "http"
                                    if (!refuse && request.isForMainFrame) startLoading()
                                    return refuse
                                }

                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    val host = request.url.host ?: return null
                                    // Trackers never leave the phone: no data for them, and less load on the tunnel.
                                    if (isTracker(host)) return blockedTracker()
                                    // With the proxy armed, requests wait in it for the tunnel (and fail
                                    // closed there), so a reconnect doesn't break half-loaded pages.
                                    if (!armed) {
                                        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream())
                                    }
                                    if (seenHosts.add(host)) {
                                        container.ledger.record(
                                            LedgerEntry(
                                                container.ledger.nextId(), System.currentTimeMillis(), host, Purpose.DAPP,
                                                Route.MIXNET, request.method ?: "GET",
                                                0, 0, 0, true, null,
                                            ),
                                        )
                                    }
                                    return null
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView, newProgress: Int) {
                                    if (routed && newProgress > (progress * 100).toInt()) container.mixnet.noteTraffic()
                                    progress = newProgress / 100f
                                    if (newProgress >= 100 && !navFailed) finishWhenPainted(view)
                                }
                            }
                            webView = this
                            page?.let { loadUrl(it) }
                        }
                    },
                    onRelease = { view ->
                        view.stopLoading()
                        view.destroy()
                        if (webView === view) webView = null
                    },
                )
            }
            if (reconnecting) ReconnectingPill(Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
            SlowLoadCard(
                loading = loading,
                visible = showPage && routed && failure == null && !settled,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            )
            failure?.let { reason ->
                if (showPage) {
                    // Stays up while retrying, so the old error page never shows through.
                    PageError(reason, retrying = loading, onRetry = {
                        startLoading()
                        webView?.reload()
                    })
                }
            }
        }
    }

    // Stop pages while a test sends its direct requests. Timers are shared by every WebView.
    DisposableEffect(webView) {
        val view = webView
        container.net.holdPages = view?.let {
            { hold -> withContext(Dispatchers.Main) { if (hold) it.pauseTimers() else it.resumeTimers() } }
        }
        onDispose {
            container.net.holdPages = null
            view?.resumeTimers()
        }
    }

    // Keep the injected chain id in step with the selected network.
    LaunchedEffect(network, webView) {
        val view = webView ?: return@LaunchedEffect
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return@LaunchedEffect
        (view.tag as? ScriptHandler)?.remove()
        view.tag = WebViewCompat.addDocumentStartJavaScript(view, providerScript(network.chainId), setOf("*"))
    }

    if (active) pending?.let { approval -> ApprovalSheet(container, approval, onResult = bridge::resolve) }
}

/** Back, the address, and a menu with the rest. */
@Composable
private fun TopBar(
    modifier: Modifier,
    address: String,
    open: Boolean,
    routed: Boolean,
    connectedWallet: WalletAccount?,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onBack: () -> Unit,
    onGo: (String) -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onHome: () -> Unit,
    onCopy: () -> Unit,
    onDisconnect: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .background(Dawny.colors.background)
            .height(60.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (open) {
            IconCircleButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = onBack)
            HSpace(6.dp)
        }
        AddressField(
            address = address,
            open = open,
            routed = routed,
            connectedWallet = connectedWallet,
            onGo = onGo,
            modifier = Modifier.weight(1f),
        )
        if (open) {
            HSpace(6.dp)
            Box {
                IconCircleButton(Icons.Rounded.MoreVert, "More", onClick = { menu = true })
                PageMenu(
                    expanded = menu,
                    onDismiss = { menu = false },
                    canGoBack = canGoBack,
                    canGoForward = canGoForward,
                    connected = connectedWallet != null,
                    onBack = onBack,
                    onForward = onForward,
                    onReload = onReload,
                    onHome = onHome,
                    onCopy = onCopy,
                    onDisconnect = onDisconnect,
                )
            }
        }
    }
}

/**
 * Shows the site's host while browsing; tap to edit the full address. The shield is green
 * when the page loads through the mixnet.
 */
@Composable
private fun AddressField(
    address: String,
    open: Boolean,
    routed: Boolean,
    connectedWallet: WalletAccount?,
    onGo: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Dawny.colors
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    val shape = CircleShape
    Row(
        modifier
            .height(44.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, if (editing) c.borderStrong else c.border, shape)
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (open && !editing) Icons.Rounded.Lock else Icons.Rounded.Shield,
            null,
            tint = if (routed) c.success else c.textTertiary,
            modifier = Modifier.size(15.dp),
        )
        HSpace(8.dp)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (!editing && field.text.isEmpty()) {
                Text(
                    if (open) displayHost(address) else "Enter a site address",
                    style = Dawny.type.bodySmall,
                    color = if (open) c.textPrimary else c.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = field,
                onValueChange = { field = it },
                singleLine = true,
                textStyle = Dawny.type.bodySmall.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.brand),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = {
                    val text = field.text
                    focus.clearFocus()
                    onGo(text)
                }),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { state ->
                        if (state.isFocused && !editing) {
                            // Start with the whole address selected, ready to replace.
                            val text = if (open) address else ""
                            field = TextFieldValue(text, TextRange(0, text.length))
                        }
                        if (!state.isFocused) field = TextFieldValue("")
                        editing = state.isFocused
                    },
            )
        }
        if (connectedWallet != null && !editing) {
            HSpace(6.dp)
            WalletAvatar(connectedWallet.name, connectedWallet.address, size = 24.dp)
        }
        if (editing && field.text.isNotEmpty()) {
            Icon(
                Icons.Rounded.Close,
                "Clear",
                tint = c.textTertiary,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable { field = TextFieldValue("") }
                    .padding(7.dp),
            )
        }
    }
}

@Composable
private fun PageMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    canGoBack: Boolean,
    canGoForward: Boolean,
    connected: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onHome: () -> Unit,
    onCopy: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val c = Dawny.colors
    fun run(action: () -> Unit) {
        onDismiss()
        action()
    }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = c.surfaceRaised,
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, c.border),
        modifier = Modifier.width(232.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            MenuIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", enabled = canGoBack) { run(onBack) }
            MenuIcon(Icons.AutoMirrored.Rounded.ArrowForward, "Forward", enabled = canGoForward) { run(onForward) }
            MenuIcon(Icons.Rounded.Refresh, "Reload", enabled = true) { run(onReload) }
        }
        Hairline(Modifier.padding(vertical = 4.dp))
        MenuRow(Icons.Rounded.Home, "Home") { run(onHome) }
        MenuRow(Icons.Rounded.ContentCopy, "Copy link") { run(onCopy) }
        if (connected) MenuRow(Icons.Rounded.LinkOff, "Disconnect wallet", tint = c.error) { run(onDisconnect) }
    }
}

@Composable
private fun MenuIcon(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Dawny.colors
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (enabled) c.textPrimary else c.textTertiary.copy(alpha = 0.5f), modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, tint: Color = Dawny.colors.textPrimary, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (tint == Dawny.colors.textPrimary) Dawny.colors.textSecondary else tint, modifier = Modifier.size(20.dp))
        HSpace(14.dp)
        Text(label, style = Dawny.type.label, color = tint)
    }
}

@Composable
private fun Sweep(width: androidx.compose.ui.unit.Dp, color: Color) {
    val sweep = rememberInfiniteTransition(label = "sweep")
    val offset by sweep.animateFloat(
        initialValue = -0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "offset",
    )
    Box(
        Modifier
            .offset { androidx.compose.ui.unit.IntOffset((width * offset).roundToPx(), 0) }
            .width(width * 0.35f)
            .height(2.dp)
            .background(color),
    )
}

/**
 * A thin line under the address, like other browsers: it sweeps while the page hasn't
 * started arriving (the mixnet can take a few seconds), then fills with the real progress.
 */
@Composable
private fun LoadingLine(modifier: Modifier, visible: Boolean, progress: Float) {
    val c = Dawny.colors
    val shown by animateFloatAsState(if (visible) progress.coerceAtLeast(0.08f) else 1f, tween(240), label = "progress")
    val fade by animateFloatAsState(if (visible) 1f else 0f, tween(if (visible) 120 else 420), label = "fade")
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(2.dp),
    ) {
        if (fade > 0f) {
            if (visible && progress < 0.12f) {
                // Its own composable, so the endless sweep only runs while it is on screen.
                Sweep(maxWidth, c.brand.copy(alpha = fade))
            } else {
                Box(
                    Modifier
                        .fillMaxWidth(shown)
                        .height(2.dp)
                        .background(c.brand.copy(alpha = fade)),
                )
            }
        }
    }
}

@Composable
private fun StartPage(routed: Boolean, onOpen: (String) -> Unit) {
    val c = Dawny.colors
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        VSpace(20.dp)
        Text("POPULAR ON BNB CHAIN", style = Dawny.type.overline, color = c.textTertiary, modifier = Modifier.padding(start = 4.dp))
        VSpace(12.dp)
        featured.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { app -> AppTile(app, Modifier.weight(1f)) { onOpen(app.url) } }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
            VSpace(10.dp)
        }
        VSpace(14.dp)
        Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, null, tint = if (routed) c.success else c.textTertiary, modifier = Modifier.size(14.dp))
            HSpace(6.dp)
            Text(
                if (routed) "Sites load through the Nym mixnet" else "Sites load once the Nym mixnet connects",
                style = Dawny.type.caption,
                color = c.textTertiary,
            )
        }
        VSpace(24.dp)
    }
}

@Composable
private fun AppTile(app: Featured, modifier: Modifier, onClick: () -> Unit) {
    val c = Dawny.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .pressScale(interaction, 0.96f)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = 16.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (app.icon != null) {
            Image(
                painter = painterResource(app.icon),
                contentDescription = null,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp)),
            )
        } else {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(app.tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(app.name.take(1), style = Dawny.type.titleSmall, color = app.tint)
            }
        }
        VSpace(10.dp)
        Text(app.name, style = Dawny.type.label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(app.kind, style = Dawny.type.caption, color = c.textTertiary, maxLines = 1)
    }
}

@Composable
private fun BlockedPanel(proxySupported: Boolean) {
    CenteredNote(
        icon = Icons.Rounded.Shield,
        title = if (proxySupported) "Waiting for the mixnet" else "Update your WebView",
        body = if (proxySupported) {
            "The page opens as soon as Nym connects."
        } else {
            "This phone's WebView can't load pages through the mixnet. Update Android System WebView from the Play Store."
        },
    )
}

@Composable
private fun ReconnectingPill(modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(Dawny.colors.surfaceRaised, RoundedCornerShape(50))
            .border(1.dp, Dawny.colors.border, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = Dawny.colors.brand,
        )
        Spacer(Modifier.width(10.dp))
        Text("Reconnecting to the mixnet", style = Dawny.type.bodySmall, color = Dawny.colors.textPrimary)
    }
}

/**
 * Says why a page is slow, so people wait instead of giving up. Quick loads never show it,
 * and it sits at the bottom so a half-drawn page stays visible.
 */
@Composable
private fun SlowLoadCard(loading: Boolean, visible: Boolean, modifier: Modifier = Modifier) {
    val c = Dawny.colors
    var shown by remember { mutableStateOf(false) }
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        shown = false
        if (!loading) return@LaunchedEffect
        long = false
        delay(SLOW_LOAD_MS)
        shown = true
        delay(LONG_LOAD_MS - SLOW_LOAD_MS)
        long = true
    }
    AnimatedVisibility(visible = shown && visible, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(c.surfaceRaised, RoundedCornerShape(18.dp))
                .border(1.dp, c.border, RoundedCornerShape(18.dp))
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = c.brand)
            HSpace(14.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    if (long) "Still loading" else "Loading through the mixnet",
                    style = Dawny.type.bodySmall,
                    color = c.textPrimary,
                )
                VSpace(2.dp)
                Text(
                    if (long) {
                        "This one is taking longer than usual. You can keep waiting, or reload from the menu."
                    } else {
                        "It hides your IP address from the site, so a first visit can take a minute or so."
                    },
                    style = Dawny.type.caption,
                    color = c.textTertiary,
                )
            }
            IconButton(onClick = { shown = false }) {
                Icon(Icons.Rounded.Close, "Hide", tint = c.textTertiary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun PageError(reason: String, retrying: Boolean, onRetry: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Dawny.colors.background),
    ) {
        CenteredNote(
            icon = Icons.Rounded.WarningAmber,
            title = "Couldn't open this page",
            body = reason,
            action = "Try again",
            busy = retrying,
            onAction = onRetry,
        )
    }
}

@Composable
private fun CenteredNote(
    icon: ImageVector,
    title: String,
    body: String,
    action: String? = null,
    busy: Boolean = false,
    onAction: () -> Unit = {},
) {
    val c = Dawny.colors
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(32.dp))
        VSpace(14.dp)
        Text(title, style = Dawny.type.titleSmall, color = c.textPrimary)
        VSpace(6.dp)
        Text(body, style = Dawny.type.bodySmall, color = c.textSecondary, textAlign = TextAlign.Center)
        if (action != null) {
            VSpace(18.dp)
            DawnyButton(action, onClick = { if (!busy) onAction() }, kind = ButtonKind.Secondary, loading = busy)
        }
        VSpace(48.dp)
    }
}

/** Chromium's error codes, in words. */
private fun friendlyError(description: String?): String {
    val code = description.orEmpty().removePrefix("net::")
    return when (code) {
        "ERR_TIMED_OUT", "ERR_CONNECTION_TIMED_OUT" -> "The site took too long to answer through the mixnet."
        "ERR_NAME_NOT_RESOLVED", "ERR_NAME_RESOLUTION_FAILED" -> "No site was found at that address."
        "ERR_PROXY_CONNECTION_FAILED", "ERR_TUNNEL_CONNECTION_FAILED" -> "The mixnet connection dropped. Try again in a moment."
        "ERR_INTERNET_DISCONNECTED" -> "You're offline."
        "ERR_CONNECTION_REFUSED", "ERR_CONNECTION_RESET", "ERR_CONNECTION_CLOSED", "ERR_EMPTY_RESPONSE" ->
            "The site closed the connection."
        "ERR_CERT_COMMON_NAME_INVALID", "ERR_CERT_DATE_INVALID", "ERR_CERT_AUTHORITY_INVALID", "ERR_SSL_PROTOCOL_ERROR" ->
            "The site's security certificate isn't valid."
        else -> "The site didn't answer."
    }
}

/** "lista.org" for "https://lista.org/#/staking": what most people need to see. */
private fun displayHost(url: String): String = Uri.parse(url).host?.removePrefix("www.") ?: url

@Composable
private fun ApprovalSheet(container: AppContainer, approval: DappApproval, onResult: (Boolean) -> Unit) {
    val c = Dawny.colors
    var confirming by remember(approval) { mutableStateOf(false) }
    val host = Uri.parse(approval.origin).host ?: approval.origin

    if (confirming) {
        Dialog(
            onDismissRequest = { confirming = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            ConfirmPinScreen(
                container = container,
                title = when (approval) {
                    is DappApproval.SendTx -> "Approve transaction"
                    else -> "Approve signature"
                },
                subtitle = "Enter your passcode to approve the request from $host.",
                onBack = { confirming = false },
                onConfirmed = {
                    confirming = false
                    onResult(true)
                },
            )
        }
    }

    DawnySheet(
        onDismiss = { onResult(false) },
        title = when (approval) {
            is DappApproval.Connect -> "Connect to $host"
            is DappApproval.SignMessage -> "Sign message"
            is DappApproval.SignTyped -> "Sign data"
            is DappApproval.SendTx -> approval.tx.summary.title
        },
    ) {
        Column(Modifier.padding(horizontal = ScreenPadding)) {
            Text(approval.origin, style = Dawny.type.monoSmall, color = c.textSecondary)
            VSpace(14.dp)
            when (approval) {
                is DappApproval.Connect -> {
                    DawnyCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                        DetailRow("Wallet", approval.wallet.name)
                        Hairline()
                        DetailRow("Address", EthAddress.short(approval.wallet.address, 8, 6), mono = true)
                        Hairline()
                        DetailRow("Network", approval.network.displayName)
                    }
                    VSpace(12.dp)
                    Text(
                        "The site will see this address and its balances, and can ask you to approve transactions. It can't move funds without your passcode.",
                        style = Dawny.type.caption,
                        color = c.textSecondary,
                    )
                }
                is DappApproval.SignMessage -> {
                    MessageBox(approval.text)
                    VSpace(10.dp)
                    Text(
                        "Signing proves you own ${approval.wallet.name}. It doesn't send a transaction or cost a fee.",
                        style = Dawny.type.caption,
                        color = c.textSecondary,
                    )
                }
                is DappApproval.SignTyped -> {
                    DawnyCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                        approval.domainName?.let {
                            DetailRow("App", it)
                            Hairline()
                        }
                        DetailRow("Type", approval.primaryType)
                    }
                    VSpace(10.dp)
                    MessageBox(approval.pretty)
                    if (approval.primaryType.contains("Permit", ignoreCase = true)) {
                        VSpace(10.dp)
                        Notice(
                            text = "This is a permit: it lets a contract spend your tokens without another approval. Only sign it for apps you trust.",
                            kind = ToastKind.Error,
                            icon = Icons.Rounded.WarningAmber,
                        )
                    }
                }
                is DappApproval.SendTx -> {
                    val tx = approval.tx
                    val symbol = approval.network.symbol
                    DawnyCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                        tx.summary.detail?.let {
                            DetailRow("Details", it)
                            Hairline()
                        }
                        DetailRow("Contract", EthAddress.short(tx.to, 8, 6), mono = true)
                        Hairline()
                        if (tx.value.signum() > 0) {
                            DetailRow("Sends", "${Units.amount(tx.value, 18)} $symbol")
                            Hairline()
                        }
                        DetailRow("Network fee", "${Units.amount(tx.fee, 18)} $symbol")
                        Hairline()
                        DetailRow("From", approval.wallet.name)
                    }
                    tx.summary.warning?.let {
                        VSpace(10.dp)
                        Notice(text = it, kind = ToastKind.Error, icon = Icons.Rounded.WarningAmber)
                    }
                    if (!tx.affordable) {
                        VSpace(10.dp)
                        Notice(text = "Not enough $symbol to cover this and the network fee.", kind = ToastKind.Error)
                    }
                }
            }
            VSpace(20.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DawnyButton("Reject", onClick = { onResult(false) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
                DawnyButton(
                    if (approval is DappApproval.Connect) "Connect" else "Approve",
                    onClick = { if (approval.needsPasscode) confirming = true else onResult(true) },
                    enabled = approval !is DappApproval.SendTx || approval.tx.affordable,
                    modifier = Modifier.weight(1f),
                )
            }
            VSpace(16.dp)
        }
    }
}

@Composable
private fun MessageBox(text: String) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp)
            .clip(shape)
            .background(c.surfaceRaised)
            .border(1.dp, c.border, shape)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
    ) {
        Text(text, style = Dawny.type.monoSmall, color = c.textPrimary)
    }
}

private fun normalize(input: String): String? {
    val text = input.trim()
    if (text.isEmpty() || ' ' in text) return null
    val withScheme = when {
        text.startsWith("https://", ignoreCase = true) -> text
        text.startsWith("http://", ignoreCase = true) -> "https://" + text.substring(7)
        else -> "https://$text"
    }
    val host = Uri.parse(withScheme).host ?: return null
    return if ('.' in host) withScheme else null
}

/** The "discard" port, where no phone app answers. */
private const val NO_PROXY_PORT = 9

/** Ends the user agent, like MetaMask's in-app browser does; see where it is set. */
private const val IN_APP_BROWSER_UA = "MetaMaskMobile"

/** Analytics and ad hosts that dApps load; blocked in the in-app browser. */
private val trackerDomains = setOf(
    "google-analytics.com", "googletagmanager.com", "analytics.google.com", "doubleclick.net",
    "googlesyndication.com", "googleadservices.com", "posthog.com", "i.posthog.com", "segment.io",
    "segment.com", "mixpanel.com", "amplitude.com", "hotjar.com", "hotjar.io", "fullstory.com",
    "datadoghq.com", "datadoghq.eu", "browser-intake-datadoghq.com", "sentry.io", "ingest.sentry.io",
    "clarity.ms", "facebook.net", "connect.facebook.net", "intercom.io", "heapanalytics.com",
    "mouseflow.com", "smartlook.com", "logrocket.io", "lr-ingest.io", "plausible.io",
    "matomo.cloud", "bugsnag.com", "newrelic.com", "nr-data.net", "rudderstack.com",
    "sentry-cdn.com", "cloudflareinsights.com", "pulse.walletconnect.org", "pulse.walletconnect.com",
    "analytics.tiktok.com", "ads-twitter.com", "analytics.twitter.com", "bat.bing.com",
    "snap.licdn.com", "px.ads.linkedin.com", "alb.reddit.com",
)

internal fun isTracker(host: String): Boolean {
    val h = host.lowercase().trimEnd('.')
    if (h.startsWith("browser-intake-") && h.contains("datadoghq")) return true
    var dot = -1
    do {
        if (h.substring(dot + 1) in trackerDomains) return true
        dot = h.indexOf('.', dot + 1)
    } while (dot >= 0)
    return false
}

/** An empty answer that scripts accept quietly, so a blocked tracker doesn't break the page. */
private fun blockedTracker() = WebResourceResponse(
    "text/plain", "utf-8", 204, "No Content",
    // Answer the CORS preflight too, so the page treats the call as done instead of retrying it.
    mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Headers" to "*",
        "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
        "Cache-Control" to "no-store",
    ),
    "".byteInputStream(),
)

private fun origin(url: String): String? = Uri.parse(url).let { u -> u.host?.let { "${u.scheme}://$it" } }

private fun event(name: String, json: String) = """{"event":"$name","data":$json}"""

private fun errorReply(id: String, code: Int, message: String?, data: kotlinx.serialization.json.JsonElement? = null) = buildJsonObject {
    put("id", id)
    put(
        "error",
        buildJsonObject {
            put("code", code)
            put("message", message ?: "Request failed")
            if (data != null) put("data", data)
        },
    )
}

/**
 * Tells pages there is no WebRTC, so they don't try it. It sends UDP straight from the phone,
 * ignoring the proxy that carries pages through the mixnet, which would show them the real IP
 * address. What stops a page that tries anyway is [NymNative.blockUdp]; this only keeps
 * well-behaved pages from waiting on something that can't work.
 */
internal const val NO_WEBRTC_JS = """
(function () {
  ['RTCPeerConnection', 'webkitRTCPeerConnection', 'RTCDataChannel', 'RTCIceTransport', 'RTCIceGatherer'].forEach(function (name) {
    try {
      delete window[name];
      Object.defineProperty(window, name, { value: undefined, configurable: false, writable: false, enumerable: false });
    } catch (e) {}
  });
})();
"""

/**
 * Answers a blockchain read too big for the mixnet at once, as nodes with a size limit do.
 * To compare routes, PancakeSwap sends a node 2 MB of reads and waits 10 s. The mixnet's
 * steady rate can't carry that in time, so none of it was ever answered, and it held up
 * everything else the page asked. Told no, the page prices the swap with small reads.
 * Only `eth_call` reads are refused, never a transaction.
 */
internal const val HUGE_READS_JS = """
(function () {
  var LIMIT = 60000, send = window.fetch;
  if (typeof send !== 'function') return;
  window.fetch = function (url, options) {
    var body = options && options.body;
    if (typeof body === 'string' && body.length > LIMIT && body.slice(0, 200).indexOf('"eth_call"') >= 0) {
      var answer = '{"jsonrpc":"2.0","id":null,"error":{"code":-32600,"message":"request too large"}}';
      return Promise.resolve(new Response(answer, { status: 413, headers: { 'content-type': 'application/json' } }));
    }
    return send.apply(this, arguments);
  };
})();
"""

/**
 * Servers a site asks as soon as it opens, and the ones it asks a little later. Sites give a
 * server about 10 s to answer, counted from before the connection exists, and the first one
 * through the mixnet takes most of that. Opened when the page starts, they are ready in time.
 * The connections go through the mixnet like the rest of the page, to servers it asks anyway.
 */
internal class EarlyConnections(val origin: String, val first: List<String>, val later: List<String>)

internal val EARLY_CONNECTIONS = listOf(
    EarlyConnections(
        origin = "https://pancake.xyz",
        first = listOf(
            "https://nodes.pancakeswap.info", "https://bsc-mainnet.nodereal.io",
            "https://wallet-api.pancakeswap.com", "https://explorer.pancakeswap.com",
        ),
        later = listOf(
            "https://configs.pancakeswap.com", "https://routing-api.pancakeswap.com",
            "https://thegraph.pancakeswap.com", "https://lb.nodies.app",
        ),
    ),
)

internal fun connectEarlyScript(site: EarlyConnections): String {
    fun list(servers: List<String>) = servers.joinToString(",", "[", "]") { "'$it'" }
    return """
(function () {
  if (window.top !== window) return;
  function open(servers) {
    servers.forEach(function (server) {
      var hint = document.createElement('link');
      hint.rel = 'preconnect'; hint.href = server; hint.crossOrigin = 'anonymous';
      var parent = document.head || document.documentElement;
      if (!parent) return;
      parent.appendChild(hint);
      setTimeout(function () { hint.remove(); }, 500);
    });
  }
  open(${list(site.first)});
  setTimeout(function () { open(${list(site.later)}); }, 10000);
})();
""".trimIndent()
}

/** The window.ethereum provider, injected before any page script runs. */
private fun providerScript(chainId: Long): String {
    val chainHex = "0x" + chainId.toString(16)
    return """
(function () {
  if (window.ethereum && window.ethereum.isDawny) return;
  var bridge = window.DawnyBridge;
  if (!bridge) return;
  // MetaMask's SDK treats a page as its in-app browser only when this object exists (and the
  // user agent ends with MetaMaskMobile); it then talks to window.ethereum, which is Dawny.
  if (!window.ReactNativeWebView) {
    Object.defineProperty(window, 'ReactNativeWebView', {
      value: Object.freeze({ postMessage: function () {} }),
      configurable: true, enumerable: false, writable: false
    });
  }
  var nextId = 0, pending = {}, listeners = {};
  function emit(name, data) { (listeners[name] || []).slice().forEach(function (f) { try { f(data); } catch (e) {} }); }
  bridge.onmessage = function (e) {
    var m; try { m = JSON.parse(e.data); } catch (err) { return; }
    if (m.event) {
      if (m.event === 'chainChanged') { provider.chainId = m.data; provider.networkVersion = String(parseInt(m.data, 16)); }
      if (m.event === 'accountsChanged') { provider.selectedAddress = m.data[0] || null; }
      emit(m.event, m.data);
      return;
    }
    var p = pending[m.id]; if (!p) return; delete pending[m.id];
    if (m.error) {
      var err = new Error(m.error.message); err.code = m.error.code; err.data = m.error.data;
      p.reject(err);
    }
    else {
      if (p.method === 'eth_requestAccounts' || p.method === 'eth_accounts') {
        var before = provider.selectedAddress;
        provider.selectedAddress = (m.result && m.result[0]) || null;
        if (p.method === 'eth_requestAccounts' && before !== provider.selectedAddress) emit('accountsChanged', m.result || []);
      }
      p.resolve(m.result);
    }
  };
  var provider = {
    isDawny: true,
    // Many dApps only offer "MetaMask" or "Injected"; other wallets set this flag too.
    isMetaMask: true,
    chainId: '$chainHex',
    networkVersion: '$chainId',
    selectedAddress: null,
    _metamask: { isUnlocked: function () { return Promise.resolve(true); } },
    isConnected: function () { return true; },
    request: function (args) {
      if (!args || typeof args.method !== 'string') return Promise.reject(new Error('Invalid request'));
      // EIP-1193 allows params as an object (wallet_watchAsset does this); the wallet reads a list.
      var params = args.params == null ? [] : (Array.isArray(args.params) ? args.params : [args.params]);
      return new Promise(function (resolve, reject) {
        var id = String(++nextId);
        pending[id] = { resolve: resolve, reject: reject, method: args.method };
        bridge.postMessage(JSON.stringify({ id: id, method: args.method, params: params }));
      });
    },
    enable: function () { return provider.request({ method: 'eth_requestAccounts' }); },
    send: function (a, b) {
      if (typeof a === 'string') return provider.request({ method: a, params: b });
      if (typeof b === 'function') { provider.sendAsync(a, b); return; }
      return provider.request(a);
    },
    sendAsync: function (payload, cb) {
      provider.request(payload).then(
        function (r) { cb(null, { id: payload.id, jsonrpc: '2.0', result: r }); },
        function (e) { cb(e, null); });
    },
    on: function (name, f) { (listeners[name] = listeners[name] || []).push(f); return provider; },
    once: function (name, f) { var w = function (d) { provider.removeListener(name, w); f(d); }; return provider.on(name, w); },
    removeListener: function (name, f) { listeners[name] = (listeners[name] || []).filter(function (x) { return x !== f; }); return provider; },
    off: function (name, f) { return provider.removeListener(name, f); },
    removeAllListeners: function (name) { if (name) delete listeners[name]; else listeners = {}; return provider; }
  };
  // Readable like any injected wallet. A page that assigns window.ethereum (some bundles do)
  // gets no error, which would crash it, but can't swap Dawny out either.
  Object.defineProperty(window, 'ethereum', {
    get: function () { return provider; },
    set: function () {},
    configurable: true,
    enumerable: true
  });
  var info = Object.freeze({
    uuid: '4f1c3f2e-6c7d-4a7e-9a8b-0d4a1e5d7c21',
    name: 'Dawny',
    icon: 'data:image/svg+xml;base64,PHN2ZyB4bWxucz0naHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmcnIHZpZXdCb3g9JzAgMCA5NiA5Nic+PHJlY3Qgd2lkdGg9Jzk2JyBoZWlnaHQ9Jzk2JyByeD0nMjQnIGZpbGw9JyMwMDAnLz48Y2lyY2xlIGN4PSc0OCcgY3k9JzU2JyByPScyMicgZmlsbD0nI0ZGOEEzRCcvPjxyZWN0IHg9JzE2JyB5PSc1OCcgd2lkdGg9JzY0JyBoZWlnaHQ9JzIwJyBmaWxsPScjMDAwJy8+PC9zdmc+',
    rdns: 'app.dawny.wallet'
  });
  function announce() { window.dispatchEvent(new CustomEvent('eip6963:announceProvider', { detail: Object.freeze({ info: info, provider: provider }) })); }
  window.addEventListener('eip6963:requestProvider', announce);
  announce();
  window.dispatchEvent(new Event('ethereum#initialized'));
  setTimeout(function () { emit('connect', { chainId: provider.chainId }); }, 0);
})();
""".trimIndent()
}

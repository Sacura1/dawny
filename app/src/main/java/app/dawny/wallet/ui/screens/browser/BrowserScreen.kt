package app.dawny.wallet.ui.screens.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
import app.dawny.wallet.ui.screens.lock.ConfirmPinScreen
import app.dawny.wallet.ui.theme.Dawny
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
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

private data class Featured(val name: String, val blurb: String, val url: String, val tint: Color)

private val featured = listOf(
    Featured("PancakeSwap", "Swap, earn and provide liquidity", "https://pancakeswap.finance", Color(0xFF1FC7D4)),
    Featured("Venus", "Lend and borrow on BNB Chain", "https://app.venus.io", Color(0xFFF5B93A)),
    Featured("Lista DAO", "Liquid staking and lisUSD", "https://lista.org", Color(0xFFE8C27A)),
    Featured("opBNB Bridge", "Move BNB between BSC and opBNB", "https://opbnb-bridge.bnbchain.org", Color(0xFFF0B90B)),
    Featured("BscScan", "Explore blocks, tokens and contracts", "https://bscscan.com", Color(0xFF9AA4B2)),
)

/**
 * In-app browser with an injected EIP-1193 provider (also announced through EIP-6963).
 * Page traffic goes through the mixnet via the native core's local proxy when the tunnel is
 * up; the dApp's chain reads always go through Dawny's own gateway.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    container: AppContainer,
    wallet: WalletAccount,
    network: ChainNetwork,
    initialUrl: String?,
    onBack: () -> Unit,
) {
    val c = Dawny.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val bridge = container.dapps
    val mixnet by container.mixnet.status.collectAsStateWithLifecycle()
    val strict by container.settings.strictPrivacy.collectAsStateWithLifecycle(initialValue = false)
    val pending by bridge.pending.collectAsStateWithLifecycle()

    var address by remember { mutableStateOf(initialUrl.orEmpty()) }
    var page by remember { mutableStateOf(initialUrl) }
    var title by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var routed by remember { mutableStateOf(false) }
    val proxySupported = remember { WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) }
    val blocked = strict && !routed
    val currentWallet by rememberUpdatedState(wallet)
    val currentNetwork by rememberUpdatedState(network)
    val replies = remember { ConcurrentHashMap<String, JavaScriptReplyProxy>() }
    val seenHosts = remember { ConcurrentHashMap.newKeySet<String>() }

    // Page traffic through the mixnet: point every WebView at the core's CONNECT proxy.
    LaunchedEffect(mixnet.state, proxySupported) {
        if (!proxySupported) {
            routed = false
            return@LaunchedEffect
        }
        val executor = ContextCompat.getMainExecutor(context)
        if (mixnet.state == MixnetState.CONNECTED) {
            val port = withContext(Dispatchers.IO) { runCatching { NymNative.startProxy() }.getOrDefault(0) }
            if (port > 0) {
                ProxyController.getInstance().setProxyOverride(
                    ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").build(),
                    executor,
                ) { routed = true }
                return@LaunchedEffect
            }
        }
        ProxyController.getInstance().clearProxyOverride(executor) { routed = false }
    }

    // Tell connected pages when the account or network changes.
    LaunchedEffect(wallet.address, network) {
        replies.forEach { (origin, reply) ->
            runCatching {
                reply.postMessage(event("chainChanged", "\"0x${network.chainId.toString(16)}\""))
                if (bridge.isConnected(origin)) reply.postMessage(event("accountsChanged", "[\"${wallet.address.lowercase()}\"]"))
            }
        }
    }

    val goBack: () -> Unit = {
        val view = webView
        when {
            view != null && view.canGoBack() -> view.goBack()
            page != null -> {
                page = null
                title = null
                address = ""
            }
            else -> onBack()
        }
    }
    BackHandler(onBack = goBack)

    fun open(input: String) {
        val url = normalize(input)
        if (url == null) {
            toast.show("Enter a web address, like pancakeswap.finance", ToastKind.Info)
            return
        }
        address = url
        val view = webView
        if (page != null && view != null) view.loadUrl(url) else page = url
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconCircleButton(
                if (page == null) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                if (page == null) "Close browser" else "Back",
                onClick = { if (page == null) onBack() else goBack() },
            )
            HSpace(8.dp)
            AddressBar(
                value = address,
                secure = page?.startsWith("https://") == true,
                onChange = { address = it },
                onGo = { open(address) },
                modifier = Modifier.weight(1f),
            )
            if (page != null) {
                HSpace(8.dp)
                IconCircleButton(Icons.Rounded.Refresh, "Reload", onClick = { webView?.reload() })
            }
        }
        RouteStrip(routed = routed, blocked = blocked, proxySupported = proxySupported, connectedAccount = page?.let { origin(it) }?.takeIf { bridge.isConnected(it) }, wallet = wallet, network = network)
        AnimatedVisibility(page != null && progress in 0.01f..0.99f) {
            LinearProgressIndicator(
                progress = { progress },
                color = c.brand,
                trackColor = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            )
        }

        Box(Modifier.weight(1f)) {
            when {
                page == null -> StartPage(onOpen = { open(it) })
                blocked -> BlockedPanel()
                else -> AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.setSupportMultipleWindows(false)
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setGeolocationEnabled(false)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            setBackgroundColor(android.graphics.Color.BLACK)

                            var script: ScriptHandler? = null
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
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
                                            buildJsonObject {
                                                put("id", id)
                                                put("result", result)
                                            }
                                        } catch (e: ProviderError) {
                                            errorReply(id, e.code, e.message)
                                        } catch (e: Exception) {
                                            errorReply(id, -32603, e.message ?: "Internal error")
                                        }
                                        runCatching { reply.postMessage(answer.toString()) }
                                    }
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    address = url
                                    seenHosts.clear()
                                }

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val scheme = request.url.scheme?.lowercase()
                                    // Keep pages on the web; refuse intents, files and app links.
                                    return scheme != "https" && scheme != "http"
                                }

                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    val host = request.url.host ?: return null
                                    if (strict && !routed) {
                                        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream())
                                    }
                                    if (seenHosts.add(host)) {
                                        container.ledger.record(
                                            LedgerEntry(
                                                container.ledger.nextId(), System.currentTimeMillis(), host, Purpose.DAPP,
                                                if (routed) Route.MIXNET else Route.DIRECT, request.method ?: "GET",
                                                0, 0, 0, true, null,
                                            ),
                                        )
                                    }
                                    return null
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView, newProgress: Int) {
                                    progress = newProgress / 100f
                                }

                                override fun onReceivedTitle(view: WebView, value: String?) {
                                    title = value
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
        }
    }

    // Keep the injected chain id in step with the selected network.
    LaunchedEffect(network, webView) {
        val view = webView ?: return@LaunchedEffect
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return@LaunchedEffect
        (view.tag as? ScriptHandler)?.remove()
        view.tag = WebViewCompat.addDocumentStartJavaScript(view, providerScript(network.chainId), setOf("*"))
    }

    pending?.let { approval -> ApprovalSheet(container, approval, onResult = bridge::resolve) }
}

@Composable
private fun AddressBar(
    value: String,
    secure: Boolean,
    onChange: (String) -> Unit,
    onGo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Dawny.colors
    val shape = CircleShape
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Row(
        modifier
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (secure) Icons.Rounded.Lock else Icons.Rounded.Public,
            null,
            tint = if (secure) c.success else c.textTertiary,
            modifier = Modifier.size(16.dp),
        )
        HSpace(8.dp)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text("Search or enter a dApp address", style = Dawny.type.bodySmall, color = c.textTertiary)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = Dawny.type.bodySmall.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.brand),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = {
                    focus.clearFocus()
                    onGo()
                }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun RouteStrip(
    routed: Boolean,
    blocked: Boolean,
    proxySupported: Boolean,
    connectedAccount: String?,
    wallet: WalletAccount,
    network: ChainNetwork,
) {
    val c = Dawny.colors
    val (label, color) = when {
        routed -> "Pages load through the Nym mixnet" to c.success
        blocked -> "Strict mode: pages are blocked until the mixnet connects" to c.error
        !proxySupported -> "Pages load directly on this phone; wallet calls use the mixnet" to c.warning
        else -> "Pages load directly until the mixnet connects" to c.warning
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenPadding, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Shield, null, tint = color, modifier = Modifier.size(14.dp))
        HSpace(6.dp)
        Text(label, style = Dawny.type.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (connectedAccount != null) {
            HSpace(8.dp)
            WalletAvatar(wallet.name, wallet.address, size = 18.dp)
            HSpace(4.dp)
            Text(network.shortName, style = Dawny.type.caption, color = c.textSecondary)
        }
    }
    VSpace(4.dp)
}

@Composable
private fun StartPage(onOpen: (String) -> Unit) {
    val c = Dawny.colors
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScreenPadding),
    ) {
        VSpace(12.dp)
        Text("dApps", style = Dawny.type.headline, color = c.textPrimary)
        VSpace(4.dp)
        Text(
            "Use BNB Chain apps with your Dawny wallet. Sites only see your address after you connect, and every signature asks for your passcode.",
            style = Dawny.type.bodySmall,
            color = c.textSecondary,
        )
        VSpace(20.dp)
        DawnyCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            featured.forEachIndexed { i, app ->
                if (i > 0) Hairline(Modifier.padding(start = 56.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                        ) { onOpen(app.url) }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(app.tint.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(app.name.take(1), style = Dawny.type.titleSmall, color = app.tint)
                    }
                    HSpace(14.dp)
                    Column(Modifier.weight(1f)) {
                        Text(app.name, style = Dawny.type.bodyStrong, color = c.textPrimary)
                        Text(app.blurb, style = Dawny.type.caption, color = c.textSecondary)
                    }
                    Text(Uri.parse(app.url).host.orEmpty(), style = Dawny.type.caption, color = c.textTertiary)
                }
            }
        }
        VSpace(16.dp)
        Notice(
            text = "Only connect to sites you trust. Dawny shows what each transaction does before you approve it, and blocks blind signing.",
            kind = ToastKind.Info,
        )
        VSpace(24.dp)
    }
}

@Composable
private fun BlockedPanel() {
    val c = Dawny.colors
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Shield, null, tint = c.error, modifier = Modifier.size(40.dp))
        VSpace(14.dp)
        Text("Waiting for the mixnet", style = Dawny.type.titleSmall, color = c.textPrimary)
        VSpace(6.dp)
        Text(
            "Strict privacy mode is on, so pages won't load until the Nym mixnet is connected. Check the Privacy tab.",
            style = Dawny.type.bodySmall,
            color = c.textSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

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

private fun origin(url: String): String? = Uri.parse(url).let { u -> u.host?.let { "${u.scheme}://$it" } }

private fun event(name: String, json: String) = """{"event":"$name","data":$json}"""

private fun errorReply(id: String, code: Int, message: String?) = buildJsonObject {
    put("id", id)
    put(
        "error",
        buildJsonObject {
            put("code", code)
            put("message", message ?: "Request failed")
        },
    )
}

/** The window.ethereum provider, injected before any page script runs. */
private fun providerScript(chainId: Long): String {
    val chainHex = "0x" + chainId.toString(16)
    return """
(function () {
  if (window.ethereum && window.ethereum.isDawny) return;
  var bridge = window.DawnyBridge;
  if (!bridge) return;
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
    if (m.error) { var err = new Error(m.error.message); err.code = m.error.code; p.reject(err); }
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
    chainId: '$chainHex',
    networkVersion: '$chainId',
    selectedAddress: null,
    _metamask: { isUnlocked: function () { return Promise.resolve(true); } },
    isConnected: function () { return true; },
    request: function (args) {
      if (!args || typeof args.method !== 'string') return Promise.reject(new Error('Invalid request'));
      return new Promise(function (resolve, reject) {
        var id = String(++nextId);
        pending[id] = { resolve: resolve, reject: reject, method: args.method };
        bridge.postMessage(JSON.stringify({ id: id, method: args.method, params: args.params || [] }));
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
  Object.defineProperty(window, 'ethereum', { value: provider, writable: false, configurable: false });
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
})();
""".trimIndent()
}

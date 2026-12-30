package app.dawny.wallet

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.dawny.wallet.core.net.LeakTest
import app.dawny.wallet.core.net.NymNative
import app.dawny.wallet.core.net.SpeedTest
import app.dawny.wallet.core.net.SystemLookups
import app.dawny.wallet.core.net.MixnetController
import app.dawny.wallet.core.WalletService
import app.dawny.wallet.core.session.AutoLock
import app.dawny.wallet.core.session.Session
import app.dawny.wallet.core.vault.BiometricKeyStore
import app.dawny.wallet.core.vault.KeystoreCipher
import app.dawny.wallet.core.vault.PinGuard
import app.dawny.wallet.core.vault.Vault
import app.dawny.wallet.data.SettingsRepository
import app.dawny.wallet.data.WalletRepository
import app.dawny.wallet.core.SponsoredGas
import app.dawny.wallet.core.TokenStore
import app.dawny.wallet.core.TransferService
import app.dawny.wallet.core.agent.AgentIdentity
import app.dawny.wallet.core.agent.AgentService
import app.dawny.wallet.core.chain.ChainNetwork
import app.dawny.wallet.core.chain.JsonRpcClient
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.data.ActivityRepository
import app.dawny.wallet.data.ApprovalRepository
import app.dawny.wallet.data.LogoRepository
import app.dawny.wallet.data.PortfolioRepository
import app.dawny.wallet.data.PriceService
import app.dawny.wallet.data.TokenRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class DawnyApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Before anything else runs: nothing in the app may go around the mixnet.
        SystemLookups.set(allowed = false)
        if (NymNative.loaded) runCatching { NymNative.blockUdp() }
        // Debug builds only: lets Chrome's DevTools inspect the in-app browser while testing.
        if (BuildConfig.DEBUG) android.webkit.WebView.setWebContentsDebuggingEnabled(true)
        container = AppContainer(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(AutoLock(container.session))
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = container.mixnet.ensureConnected()
        })
        container.start()
    }
}

/** Hand-wired dependencies; small enough that a DI framework would only add weight. */
/** Dawny's privacy policy, opened in the in-app browser so the visit goes through the mixnet too. */
const val PRIVACY_POLICY_URL = "https://dawnywallet.com/privacy"

class AppContainer(context: Context) {
    private val dir = File(context.filesDir, "wallet").apply { mkdirs() }

    /** A page another screen wants the Browser tab to open; cleared once it's opened. */
    val browserRequest = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    val settings = SettingsRepository(context)
    val wallets = WalletRepository(File(dir, "wallets.json"))
    val session = Session()
    val pinGuard = PinGuard(settings)
    private val vault = Vault(File(dir, "vault.json"), KeystoreCipher("dawny_vault_key"))
    private val biometrics = BiometricKeyStore(File(dir, "biometric.json"))

    val walletService = WalletService(vault, wallets, settings, session, pinGuard, biometrics)

    /** Lives as long as the process; used for work that must survive screen changes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val ledger = TrafficLedger()
    val net = NetworkClient(ledger, lookups = SystemLookups)
    val mixnet = MixnetController(net, context, scope)
    val leakTest = LeakTest(net, mixnet, ledger)
    val speedTest = SpeedTest(net)
    val rpc = JsonRpcClient(net)
    val tokens = TokenRepository(File(dir, "tokens.json"), rpc)
    val approvals = ApprovalRepository(File(dir, "approvals.json"), rpc)
    val prices = PriceService(net)
    val logos = LogoRepository(File(context.cacheDir, "logos"), net)
    val activity = ActivityRepository(File(dir, "activity.json"), File(dir, "balances.json"), rpc, scope)
    private val portfolioCache = app.dawny.wallet.data.PortfolioCache(File(dir, "portfolio_cache.json"), tokens)
    val portfolio = PortfolioRepository(rpc, prices, tokens, activity, portfolioCache, ::demoBalances)

    /**
     * Debug builds only: lines like "BNB=4.82" in files/wallet/demo_balances (written with
     * `adb shell run-as`) replace the shown balances, for store screenshots.
     */
    private fun demoBalances(): Map<String, java.math.BigDecimal>? {
        if (!BuildConfig.DEBUG) return null
        val file = File(dir, "demo_balances").takeIf { it.exists() } ?: return null
        return file.readLines().mapNotNull { line ->
            val (symbol, amount) = line.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            amount.trim().toBigDecimalOrNull()?.let { symbol.trim().uppercase() to it }
        }.toMap()
    }
    private val sponsoredGas = SponsoredGas(
        net,
        object : TokenStore {
            override suspend fun read(name: String) = walletService.apiKey(name)
            override suspend fun write(name: String, value: String?) = walletService.setApiKey(name, value)
        },
        scope,
    )
    val transfers = TransferService(rpc, walletService, activity, portfolio, scope, sponsoredGas) { settings.freeTransfers.first() }
    val agentIdentity = AgentIdentity { contract, data -> rpc.ethCall(ChainNetwork.BSC, contract, data) }
    val agent = AgentService(net, walletService, identity = agentIdentity)
    val chats = app.dawny.wallet.core.agent.ChatStore(File(dir, "agent_chats.json"))
    val dapps by lazy { app.dawny.wallet.core.dapp.DappBridge(this) }

    fun start() {
        // A transfer the agent drafted was sent: mark its card, even if that chat isn't open.
        scope.launch {
            transfers.agentSent.collect { (draftId, hash) -> chats.markDraftSent(draftId, hash) }
        }
        // The tunnel belongs to the selected wallet: point it there before it first
        // connects, and move it whenever the user switches wallets.
        scope.launch {
            var first = true
            combine(wallets.wallets, settings.selectedWalletId) { list, id ->
                (list.firstOrNull { it.id == id } ?: list.firstOrNull())?.address
            }.distinctUntilChanged().collect { address ->
                address?.let(mixnet::useWallet)
                if (first) {
                    first = false
                    mixnet.start()
                }
            }
        }
        activity.resumeWatching()
        scope.launch {
            portfolioCache.load(wallets.wallets.value.map { it.address.lowercase() }.toSet())
            portfolio.seedFromCache()
        }
    }
}

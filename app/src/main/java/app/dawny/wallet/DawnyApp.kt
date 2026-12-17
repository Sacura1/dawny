package app.dawny.wallet

import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.dawny.wallet.core.net.LeakTest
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
import app.dawny.wallet.core.TransferService
import app.dawny.wallet.core.agent.AgentService
import app.dawny.wallet.core.chain.JsonRpcClient
import app.dawny.wallet.core.net.NetworkClient
import app.dawny.wallet.core.net.TrafficLedger
import app.dawny.wallet.data.ActivityRepository
import app.dawny.wallet.data.LogoRepository
import app.dawny.wallet.data.PortfolioRepository
import app.dawny.wallet.data.PriceService
import app.dawny.wallet.data.TokenRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class DawnyApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(AutoLock(container.session))
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = container.mixnet.ensureConnected()
        })
        container.start()
    }
}

/** Hand-wired dependencies; small enough that a DI framework would only add weight. */
class AppContainer(context: Context) {
    private val dir = File(context.filesDir, "wallet").apply { mkdirs() }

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
    val net = NetworkClient(ledger)
    val mixnet = MixnetController(net, settings, scope)
    val leakTest = LeakTest(net, mixnet, ledger)
    val rpc = JsonRpcClient(net)
    val tokens = TokenRepository(File(dir, "tokens.json"), rpc)
    val prices = PriceService(net)
    val logos = LogoRepository(File(context.cacheDir, "logos"), net)
    val activity = ActivityRepository(File(dir, "activity.json"), File(dir, "balances.json"), rpc, scope)
    val portfolio = PortfolioRepository(rpc, prices, tokens, activity)
    val transfers = TransferService(rpc, walletService, activity, portfolio, scope)
    val agent = AgentService(net)
    val dapps by lazy { app.dawny.wallet.core.dapp.DappBridge(this) }

    fun start() {
        scope.launch { settings.strictPrivacy.collect { net.setStrict(it) } }
        mixnet.start()
        activity.resumeWatching()
    }
}

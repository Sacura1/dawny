package app.dawny.wallet.ui

import app.dawny.wallet.ui.components.clearFocusOnTap
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.NewSecret
import app.dawny.wallet.data.ThemeMode
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.ToastController
import app.dawny.wallet.ui.components.ToastHost
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import app.dawny.wallet.ui.components.LocalAppContainer
import app.dawny.wallet.ui.screens.activity.TxDetailScreen
import app.dawny.wallet.ui.screens.lock.ConfirmPinScreen
import app.dawny.wallet.ui.screens.main.MainActions
import app.dawny.wallet.ui.screens.main.MainScreen
import app.dawny.wallet.ui.screens.main.activeNetwork
import app.dawny.wallet.ui.screens.main.activeWallet
import app.dawny.wallet.ui.screens.send.ReviewScreen
import app.dawny.wallet.ui.screens.send.SendPrefill
import app.dawny.wallet.ui.screens.send.SendScreen
import app.dawny.wallet.ui.screens.send.TxStatusScreen
import app.dawny.wallet.ui.screens.settings.AddWalletScreen
import app.dawny.wallet.ui.screens.settings.RevealSecretScreen
import app.dawny.wallet.ui.screens.settings.WalletsScreen
import app.dawny.wallet.ui.screens.token.ImportTokenScreen
import app.dawny.wallet.ui.screens.token.ReceiveScreen
import app.dawny.wallet.ui.screens.token.TokenDetailScreen
import kotlinx.coroutines.launch
import app.dawny.wallet.ui.screens.lock.PinCreateScreen
import app.dawny.wallet.ui.screens.lock.UnlockScreen
import app.dawny.wallet.ui.screens.onboarding.BackupIntroScreen
import app.dawny.wallet.ui.screens.onboarding.BiometricOptInScreen
import app.dawny.wallet.ui.screens.onboarding.ImportScreen
import app.dawny.wallet.ui.screens.onboarding.OnboardingPath
import app.dawny.wallet.ui.screens.onboarding.OnboardingViewModel
import app.dawny.wallet.ui.screens.onboarding.SeedRevealScreen
import app.dawny.wallet.ui.screens.onboarding.SeedVerifyScreen
import app.dawny.wallet.ui.screens.onboarding.WelcomeScreen
import app.dawny.wallet.ui.security.BiometricAuth
import app.dawny.wallet.ui.theme.Dawny
import app.dawny.wallet.ui.theme.DawnyTheme

private object Routes {
    const val WELCOME = "welcome"
    const val PIN_CREATE = "pin_create"
    // Backing up a wallet's recovery phrase after setup, from the home screen.
    const val BACKUP_INTRO = "backup_intro"
    const val BACKUP_PIN = "backup_pin"
    const val SEED_REVEAL = "seed_reveal"
    const val SEED_VERIFY = "seed_verify"
    const val IMPORT = "import"
    const val BIOMETRIC = "biometric"
    const val UNLOCK = "unlock"
    const val MAIN = "main"
    const val TOKEN = "token/{key}"
    const val SEND = "send"
    const val REVIEW = "review"
    const val CONFIRM_SEND = "confirm_send"
    const val TX_STATUS = "tx_status"
    const val TX_DETAIL = "tx/{hash}"
    const val RECEIVE = "receive"
    const val IMPORT_TOKEN = "import_token"
    const val WALLETS = "wallets"
    const val ADD_WALLET = "add_wallet"
    const val ADD_IMPORT = "add_import"
    const val CONFIRM_REVEAL = "confirm_reveal"
    const val REVEAL = "reveal"
    const val SETTINGS = "settings"
    const val TRAFFIC_LOG = "traffic_log"
    const val APPROVALS = "approvals"
    const val CHANGE_PIN_CONFIRM = "change_pin_confirm"
    const val CHANGE_PIN = "change_pin"
    const val NEW_PHRASE = "new_phrase"
    const val NEW_PHRASE_VERIFY = "new_phrase_verify"

    fun token(key: String) = "token/${Uri.encode(key)}"
    fun tx(hash: String) = "tx/$hash"

    /** Screens reachable while locked. Everything else needs an unlocked session. */
    val public = setOf(WELCOME, PIN_CREATE, IMPORT, UNLOCK)
}

@Composable
fun DawnyRoot(container: AppContainer) {
    val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.DARK)
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val toast = remember { ToastController() }

    DawnyTheme(darkTheme = dark) {
        CompositionLocalProvider(LocalToast provides toast, LocalAppContainer provides container) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Dawny.colors.background)
                    .clearFocusOnTap(),
            ) {
                DawnyNavHost(container)
                ToastHost(toast)
            }
        }
    }
}

@Composable
private fun DawnyNavHost(container: AppContainer) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val start = remember { if (container.wallets.hasWallets()) Routes.UNLOCK else Routes.WELCOME }
    val onboarding: OnboardingViewModel = viewModel { OnboardingViewModel(container.walletService) }
    var sendPrefill by remember { mutableStateOf(SendPrefill(null)) }

    /** Opens [url] in Dawny's own browser tab, through the mixnet, and leaves the screen it came from. */
    fun openInBrowser(url: String) {
        container.browserRequest.value = url
        nav.popBackStack(Routes.MAIN, inclusive = false)
    }
    var newPhrase by remember { mutableStateOf<List<String>?>(null) }
    // The phrase being backed up from the home screen, and the secret it belongs to.
    var backupWords by remember { mutableStateOf<List<String>?>(null) }
    var backupSecretId by remember { mutableStateOf<String?>(null) }

    // When the session locks (timeout or "Lock now"), cover the app with the lock screen.
    LaunchedEffect(nav) {
        container.session.unlocked.collect { unlocked ->
            val route = nav.currentDestination?.route
            if (!unlocked && container.wallets.hasWallets() && route != null && route !in Routes.public) {
                nav.navigate(Routes.UNLOCK) {
                    popUpTo(nav.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    fun NavHostController.finishOnboarding() {
        val next = if (BiometricAuth.isAvailable(context)) Routes.BIOMETRIC else Routes.MAIN
        navigate(next) {
            popUpTo(graph.id) { inclusive = true }
        }
    }

    NavHost(
        navController = nav,
        startDestination = start,
        enterTransition = { forwardEnter() },
        exitTransition = { forwardExit() },
        popEnterTransition = { backEnter() },
        popExitTransition = { backExit() },
    ) {
        composable(Routes.WELCOME) {
            WelcomeScreen(
                onCreate = {
                    onboarding.start(OnboardingPath.Create)
                    nav.navigate(Routes.PIN_CREATE)
                },
                onImport = {
                    onboarding.start(OnboardingPath.Import)
                    nav.navigate(Routes.PIN_CREATE)
                },
            )
        }
        composable(Routes.PIN_CREATE) {
            val toast = LocalToast.current
            LaunchedEffect(onboarding.error) { onboarding.error?.let { toast.show(it, ToastKind.Error) } }
            PinCreateScreen(
                onBack = { nav.popBackStack() },
                onCreated = { pin ->
                    onboarding.setPin(pin)
                    if (onboarding.path == OnboardingPath.Create) {
                        // Straight into the wallet; the home screen asks for the backup afterwards.
                        onboarding.ensureMnemonic()
                        onboarding.finish(NewSecret.Mnemonic(onboarding.mnemonic), backedUp = false) { nav.finishOnboarding() }
                    } else {
                        nav.navigate(Routes.IMPORT) {
                            popUpTo(Routes.PIN_CREATE) { inclusive = true }
                        }
                    }
                },
            )
        }
        composable(Routes.BACKUP_INTRO) {
            BackupIntroScreen(
                onBack = { nav.popBackStack() },
                onContinue = { nav.navigate(Routes.BACKUP_PIN) },
            )
        }
        composable(Routes.BACKUP_PIN) {
            val wallet = activeWallet(container) ?: return@composable
            val scope = rememberCoroutineScope()
            val toast = LocalToast.current
            ConfirmPinScreen(
                container = container,
                title = "Back up your wallet",
                subtitle = "Enter your passcode to see your recovery phrase.",
                onBack = { nav.popBackStack() },
                onConfirmed = {
                    scope.launch {
                        val secret = runCatching { container.walletService.revealSecret(wallet) }.getOrNull()
                        if (secret is app.dawny.wallet.core.RevealedSecret.Phrase) {
                            backupWords = secret.words
                            backupSecretId = wallet.secretId
                            nav.navigate(Routes.SEED_REVEAL) { popUpTo(Routes.BACKUP_PIN) { inclusive = true } }
                        } else {
                            toast.show("Couldn't read this wallet's recovery phrase", ToastKind.Error)
                            nav.popBackStack(Routes.MAIN, inclusive = false)
                        }
                    }
                },
            )
        }
        composable(Routes.SEED_REVEAL) {
            val words = backupWords
            if (words == null) {
                LaunchedEffect(Unit) { nav.popBackStack(Routes.MAIN, inclusive = false) }
                return@composable
            }
            SeedRevealScreen(
                words = words,
                onBack = {
                    backupWords = null
                    nav.popBackStack(Routes.MAIN, inclusive = false)
                },
                onContinue = { nav.navigate(Routes.SEED_VERIFY) },
            )
        }
        composable(Routes.SEED_VERIFY) {
            val words = backupWords ?: return@composable
            val scope = rememberCoroutineScope()
            val toast = LocalToast.current
            SeedVerifyScreen(
                words = words,
                busy = false,
                error = null,
                onBack = { nav.popBackStack() },
                onVerified = {
                    scope.launch {
                        backupSecretId?.let { container.settings.setBackupPending(it, false) }
                        backupWords = null
                        backupSecretId = null
                        toast.show("Wallet backed up")
                        nav.popBackStack(Routes.MAIN, inclusive = false)
                    }
                },
            )
        }
        composable(Routes.IMPORT) {
            ImportScreen(
                busy = onboarding.busy,
                error = onboarding.error,
                onBack = { nav.popBackStack() },
                onImport = { secret -> onboarding.finish(secret) { nav.finishOnboarding() } },
            )
        }
        composable(Routes.BIOMETRIC) {
            BiometricOptInScreen(
                service = container.walletService,
                onDone = {
                    nav.navigate(Routes.MAIN) { popUpTo(nav.graph.id) { inclusive = true } }
                },
            )
        }
        composable(
            Routes.UNLOCK,
            enterTransition = { fadeIn(tween(260)) },
            exitTransition = { fadeOut(tween(260)) },
        ) {
            UnlockScreen(
                container = container,
                onUnlocked = {
                    nav.navigate(Routes.MAIN) { popUpTo(nav.graph.id) { inclusive = true } }
                },
            )
        }
        composable(
            Routes.MAIN,
            enterTransition = { fadeIn(tween(420)) },
        ) {
            MainScreen(
                container = container,
                actions = MainActions(
                    openToken = { nav.navigate(Routes.token(it)) },
                    send = { key ->
                        sendPrefill = SendPrefill(key)
                        nav.navigate(Routes.SEND)
                    },
                    sendPrefilled = { prefill ->
                        sendPrefill = prefill
                        nav.navigate(Routes.SEND)
                    },
                    receive = { nav.navigate(Routes.RECEIVE) },
                    importToken = { nav.navigate(Routes.IMPORT_TOKEN) },
                    openTx = { nav.navigate(Routes.tx(it)) },
                    review = { nav.navigate(Routes.REVIEW) },
                    wallets = { nav.navigate(Routes.WALLETS) },
                    addWallet = { nav.navigate(Routes.ADD_WALLET) },
                    revealSecret = { nav.navigate(Routes.CONFIRM_REVEAL) },
                    backup = { nav.navigate(Routes.BACKUP_INTRO) },
                    changePin = { nav.navigate(Routes.CHANGE_PIN_CONFIRM) },
                    settings = { nav.navigate(Routes.SETTINGS) },
                    trafficLog = { nav.navigate(Routes.TRAFFIC_LOG) },
                ),
            )
        }
        composable(Routes.TOKEN) { entry ->
            val wallet = activeWallet(container) ?: return@composable
            val key = Uri.decode(entry.arguments?.getString("key").orEmpty())
            TokenDetailScreen(
                container = container,
                wallet = wallet,
                tokenKey = key,
                onBack = { nav.popBackStack() },
                onSend = { tokenKey ->
                    sendPrefill = SendPrefill(tokenKey)
                    nav.navigate(Routes.SEND)
                },
                onReceive = { nav.navigate(Routes.RECEIVE) },
                onOpenTx = { nav.navigate(Routes.tx(it)) },
            )
        }
        composable(Routes.SEND) {
            val wallet = activeWallet(container) ?: return@composable
            val network = activeNetwork(container)
            SendScreen(
                container = container,
                wallet = wallet,
                network = network,
                prefill = sendPrefill,
                onBack = { nav.popBackStack() },
                onReview = { nav.navigate(Routes.REVIEW) },
            )
        }
        composable(Routes.REVIEW) {
            ReviewScreen(
                container = container,
                onBack = { nav.popBackStack() },
                onConfirm = { nav.navigate(Routes.CONFIRM_SEND) },
            )
        }
        composable(Routes.CONFIRM_SEND) {
            val revoking = container.transfers.quote?.draft?.revoke != null
            ConfirmPinScreen(
                container = container,
                title = if (revoking) "Revoke approval" else "Approve transfer",
                subtitle = "Enter your passcode to sign and send.",
                onBack = { nav.popBackStack() },
                onConfirmed = {
                    val quote = container.transfers.quote
                    if (quote != null) {
                        container.transfers.send(quote)
                        nav.navigate(Routes.TX_STATUS) { popUpTo(if (revoking) Routes.APPROVALS else Routes.MAIN) }
                    } else {
                        nav.popBackStack(Routes.MAIN, inclusive = false)
                    }
                },
            )
        }
        composable(
            Routes.TX_STATUS,
            enterTransition = { fadeIn(tween(300)) },
        ) {
            TxStatusScreen(
                container = container,
                // Revoking an approval starts from the approvals list, so it ends there too.
                onDone = {
                    container.transfers.clear()
                    if (!nav.popBackStack(Routes.APPROVALS, inclusive = false)) nav.popBackStack(Routes.MAIN, inclusive = false)
                },
                onTryAgain = {
                    container.transfers.clear()
                    if (!nav.popBackStack(Routes.APPROVALS, inclusive = false)) nav.navigate(Routes.SEND) { popUpTo(Routes.MAIN) }
                },
                onDetails = { hash ->
                    container.transfers.clear()
                    nav.navigate(Routes.tx(hash)) { popUpTo(Routes.MAIN) }
                },
                onExplore = { url ->
                    container.transfers.clear()
                    openInBrowser(url)
                },
            )
        }
        composable(Routes.TX_DETAIL) { entry ->
            TxDetailScreen(
                container = container,
                hash = entry.arguments?.getString("hash").orEmpty(),
                onBack = { nav.popBackStack() },
                onExplore = { url -> openInBrowser(url) },
            )
        }
        composable(Routes.RECEIVE) {
            val wallet = activeWallet(container) ?: return@composable
            ReceiveScreen(wallet = wallet, network = activeNetwork(container), onBack = { nav.popBackStack() })
        }
        composable(Routes.IMPORT_TOKEN) {
            ImportTokenScreen(
                container = container,
                network = activeNetwork(container),
                onBack = { nav.popBackStack() },
                onImported = { key ->
                    nav.navigate(Routes.token(key)) { popUpTo(Routes.MAIN) }
                },
            )
        }
        composable(Routes.WALLETS) {
            WalletsScreen(
                container = container,
                onBack = { nav.popBackStack() },
                onAdd = { nav.navigate(Routes.ADD_WALLET) },
            )
        }
        composable(Routes.ADD_WALLET) {
            AddWalletScreen(
                container = container,
                current = activeWallet(container),
                onBack = { nav.popBackStack() },
                onImport = { nav.navigate(Routes.ADD_IMPORT) },
                onNewPhrase = {
                    newPhrase = app.dawny.wallet.core.crypto.Bip39.generate(12)
                    nav.navigate(Routes.NEW_PHRASE)
                },
                onAdded = { nav.popBackStack(Routes.MAIN, inclusive = false) },
            )
        }
        composable(Routes.NEW_PHRASE) {
            val words = newPhrase
            if (words == null) {
                LaunchedEffect(Unit) { nav.popBackStack() }
                return@composable
            }
            SeedRevealScreen(
                words = words,
                onBack = {
                    newPhrase = null
                    nav.popBackStack()
                },
                onContinue = { nav.navigate(Routes.NEW_PHRASE_VERIFY) },
            )
        }
        composable(Routes.NEW_PHRASE_VERIFY) {
            val words = newPhrase ?: return@composable
            val scope = rememberCoroutineScope()
            val toast = LocalToast.current
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            SeedVerifyScreen(
                words = words,
                busy = busy,
                error = error,
                onBack = { nav.popBackStack() },
                onVerified = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val account = container.walletService.importWallet(
                                app.dawny.wallet.core.NewSecret.Mnemonic(words),
                            )
                            newPhrase = null
                            toast.show("${account.name} created and backed up")
                            nav.popBackStack(Routes.MAIN, inclusive = false)
                        } catch (e: Exception) {
                            error = e.message ?: "Couldn't create the wallet"
                        } finally {
                            busy = false
                        }
                    }
                },
            )
        }
        composable(Routes.TRAFFIC_LOG) {
            app.dawny.wallet.ui.screens.privacy.TrafficLogScreen(container, onBack = { nav.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            app.dawny.wallet.ui.screens.settings.SettingsScreen(
                container = container,
                onBack = { nav.popBackStack() },
                onWallets = { nav.navigate(Routes.WALLETS) },
                onRevealSecret = { nav.navigate(Routes.CONFIRM_REVEAL) },
                onChangePin = { nav.navigate(Routes.CHANGE_PIN_CONFIRM) },
                onApprovals = { nav.navigate(Routes.APPROVALS) },
            )
        }
        composable(Routes.APPROVALS) {
            val wallet = activeWallet(container) ?: return@composable
            app.dawny.wallet.ui.screens.settings.ApprovalsScreen(
                container = container,
                wallet = wallet,
                onBack = { nav.popBackStack() },
                onReview = { nav.navigate(Routes.REVIEW) },
            )
        }
        composable(Routes.CHANGE_PIN_CONFIRM) {
            ConfirmPinScreen(
                container = container,
                title = "Change passcode",
                subtitle = "Enter your current passcode first.",
                onBack = { nav.popBackStack() },
                onConfirmed = {
                    nav.navigate(Routes.CHANGE_PIN) { popUpTo(Routes.CHANGE_PIN_CONFIRM) { inclusive = true } }
                },
            )
        }
        composable(Routes.CHANGE_PIN) {
            val scope = rememberCoroutineScope()
            val toast = LocalToast.current
            PinCreateScreen(
                onBack = { nav.popBackStack() },
                onCreated = { pin ->
                    scope.launch {
                        try {
                            val biometricReset = container.walletService.changePin(pin)
                            toast.show(
                                if (biometricReset) "Passcode changed. Turn fingerprint unlock on again in Settings."
                                else "Passcode changed",
                                ToastKind.Success,
                            )
                        } catch (e: Exception) {
                            toast.show(e.message ?: "Couldn't change the passcode", ToastKind.Error)
                        }
                        nav.popBackStack(Routes.MAIN, inclusive = false)
                    }
                },
            )
        }
        composable(Routes.ADD_IMPORT) {
            val scope = rememberCoroutineScope()
            val toast = LocalToast.current
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            ImportScreen(
                busy = busy,
                error = error,
                onBack = { nav.popBackStack() },
                onImport = { secret ->
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val account = container.walletService.importWallet(secret)
                            toast.show("${account.name} imported")
                            nav.popBackStack(Routes.MAIN, inclusive = false)
                        } catch (e: Exception) {
                            error = e.message ?: "Couldn't import this wallet"
                        } finally {
                            busy = false
                        }
                    }
                },
            )
        }
        composable(Routes.CONFIRM_REVEAL) {
            val wallet = activeWallet(container) ?: return@composable
            ConfirmPinScreen(
                container = container,
                title = if (wallet.kind == app.dawny.wallet.data.WalletKind.HD) "Show recovery phrase" else "Show private key",
                subtitle = "Enter your passcode to continue.",
                onBack = { nav.popBackStack() },
                onConfirmed = {
                    nav.navigate(Routes.REVEAL) { popUpTo(Routes.CONFIRM_REVEAL) { inclusive = true } }
                },
            )
        }
        composable(Routes.REVEAL) {
            val wallet = activeWallet(container) ?: return@composable
            RevealSecretScreen(container = container, wallet = wallet, onBack = { nav.popBackStack() })
        }
    }
}

private const val NAV_MS = 340

private fun AnimatedContentTransitionScope<NavBackStackEntry>.forwardEnter(): EnterTransition =
    slideInHorizontally(tween(NAV_MS, easing = FastOutSlowInEasing)) { it / 5 } + fadeIn(tween(NAV_MS))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.forwardExit(): ExitTransition =
    slideOutHorizontally(tween(NAV_MS, easing = FastOutSlowInEasing)) { -it / 10 } + fadeOut(tween(NAV_MS / 2))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.backEnter(): EnterTransition =
    slideInHorizontally(tween(NAV_MS, easing = FastOutSlowInEasing)) { -it / 10 } + fadeIn(tween(NAV_MS))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.backExit(): ExitTransition =
    slideOutHorizontally(tween(NAV_MS, easing = FastOutSlowInEasing)) { it / 5 } + fadeOut(tween(NAV_MS / 2))

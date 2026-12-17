package app.dawny.wallet.ui.screens.lock

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.UnlockResult
import app.dawny.wallet.data.SettingsRepository.PinAttempts
import app.dawny.wallet.ui.components.DawnyMark
import app.dawny.wallet.ui.components.DawnyTopBar
import app.dawny.wallet.ui.components.NumberPad
import app.dawny.wallet.ui.components.PIN_LENGTH
import app.dawny.wallet.ui.components.PadKey
import app.dawny.wallet.ui.components.PinDots
import app.dawny.wallet.ui.components.PinFeedback
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.formatCountdown
import app.dawny.wallet.ui.security.BiometricAuth
import app.dawny.wallet.ui.theme.Dawny
import app.dawny.wallet.ui.theme.findActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shared layout for every passcode screen. */
@Composable
fun PinEntryLayout(
    title: String,
    subtitle: String,
    subtitleIsError: Boolean,
    filled: Int,
    feedback: PinFeedback,
    onFeedbackFinished: () -> Unit,
    onDigit: (Int) -> Unit,
    onBackspace: () -> Unit,
    padEnabled: Boolean,
    onBack: (() -> Unit)? = null,
    leftAction: (@Composable () -> Unit)? = null,
    titleKey: Any = title,
) {
    val c = Dawny.colors
    val subtitleColor by animateColorAsState(
        if (subtitleIsError) c.error else c.textSecondary,
        tween(160),
        label = "subtitleColor",
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth()) {
            if (onBack != null) DawnyTopBar(onBack = onBack, title = null)
        }
        Spacer(Modifier.weight(0.7f))
        DawnyMark(size = 44.dp)
        VSpace(28.dp)
        AnimatedContent(
            targetState = titleKey,
            transitionSpec = {
                (slideInHorizontally(tween(320)) { it / 6 } + fadeIn(tween(320))) togetherWith
                    (slideOutHorizontally(tween(240)) { -it / 6 } + fadeOut(tween(200)))
            },
            label = "pinTitle",
        ) { _ ->
            Text(title, style = Dawny.type.title.copy(fontSize = 24.sp, lineHeight = 30.sp), color = c.textPrimary)
        }
        VSpace(10.dp)
        Text(
            text = subtitle,
            style = Dawny.type.bodySmall,
            color = subtitleColor,
            textAlign = TextAlign.Center,
            minLines = 2,
            modifier = Modifier.padding(horizontal = 40.dp),
        )
        VSpace(30.dp)
        PinDots(filled = filled, feedback = feedback, onFeedbackFinished = onFeedbackFinished)
        Spacer(Modifier.weight(1f))
        NumberPad(
            onDigit = onDigit,
            onBackspace = onBackspace,
            enabled = padEnabled,
            leftAction = leftAction,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        VSpace(28.dp)
    }
}

private fun isWeakPin(pin: String): Boolean {
    if (pin.all { it == pin[0] }) return true
    val digits = pin.map { it - '0' }
    val ascending = digits.zipWithNext().all { (a, b) -> b == a + 1 }
    val descending = digits.zipWithNext().all { (a, b) -> b == a - 1 }
    return ascending || descending || pin in setOf("123123", "121212", "112233", "654321", "696969")
}

/** Create, then confirm, a 6-digit passcode. */
@Composable
fun PinCreateScreen(onBack: () -> Unit, onCreated: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) }
    var first by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf(PinFeedback.None) }
    var error by remember { mutableStateOf<String?>(null) }
    var transitioning by remember { mutableStateOf(false) }

    val back: () -> Unit = {
        if (step == 1) {
            step = 0; first = ""; pin = ""; error = null
        } else {
            onBack()
        }
    }
    BackHandler(onBack = back)

    PinEntryLayout(
        title = if (step == 0) "Create a passcode" else "Confirm your passcode",
        titleKey = step,
        subtitle = error ?: if (step == 0) {
            "Six digits to unlock Dawny and approve every transaction."
        } else {
            "Enter the same six digits again."
        },
        subtitleIsError = error != null,
        filled = pin.length,
        feedback = feedback,
        onFeedbackFinished = {
            when (feedback) {
                PinFeedback.Success -> onCreated(first)
                PinFeedback.Error -> {
                    pin = ""
                    if (step == 1) { step = 0; first = "" }
                    feedback = PinFeedback.None
                }
                PinFeedback.None -> Unit
            }
        },
        onDigit = { d ->
            if (feedback != PinFeedback.None || transitioning || pin.length >= PIN_LENGTH) return@PinEntryLayout
            if (pin.isEmpty() && step == 0) error = null
            pin += d
            if (pin.length == PIN_LENGTH) {
                if (step == 0) {
                    if (isWeakPin(pin)) {
                        error = "That passcode is easy to guess. Try a less predictable one."
                        feedback = PinFeedback.Error
                    } else {
                        transitioning = true
                        scope.launch {
                            delay(220)
                            first = pin
                            pin = ""
                            step = 1
                            transitioning = false
                        }
                    }
                } else if (pin == first) {
                    error = null
                    feedback = PinFeedback.Success
                } else {
                    error = "Passcodes didn't match. Start again."
                    feedback = PinFeedback.Error
                }
            }
        },
        onBackspace = { if (feedback == PinFeedback.None && pin.isNotEmpty()) pin = pin.dropLast(1) },
        padEnabled = feedback == PinFeedback.None,
        onBack = back,
    )
}

/** Lock screen: passcode with optional biometric unlock and growing lock-outs. */
@Composable
fun UnlockScreen(container: AppContainer, onUnlocked: () -> Unit) {
    val service = container.walletService
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() as? FragmentActivity }

    var pin by remember { mutableStateOf("") }
    var biometricFilled by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf(PinFeedback.None) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val attempts by container.pinGuard.attempts.collectAsStateWithLifecycle(initialValue = PinAttempts(0, 0L))
    val biometricEnabled by container.settings.biometricEnabled.collectAsStateWithLifecycle(initialValue = false)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(attempts.lockedUntil) {
        while (System.currentTimeMillis() < attempts.lockedUntil) {
            now = System.currentTimeMillis()
            delay(250)
        }
        now = System.currentTimeMillis()
    }
    val lockedMs = container.pinGuard.remainingLockMs(attempts, now)
    val canUseBiometric = biometricEnabled && activity != null && BiometricAuth.isAvailable(context)

    fun startBiometric() {
        val host = activity ?: return
        if (lockedMs > 0 || busy || feedback != PinFeedback.None) return
        val cipher = service.biometricUnlockCipher()
        if (cipher == null) {
            message = "Your fingerprints changed. Use your passcode."
            scope.launch { service.disableBiometric() }
            return
        }
        BiometricAuth.prompt(
            activity = host,
            title = "Unlock Dawny",
            subtitle = null,
            cipher = cipher,
            onSuccess = { unlocked ->
                scope.launch {
                    busy = true
                    if (service.unlockWithBiometric(unlocked)) {
                        biometricFilled = true
                        message = null
                        feedback = PinFeedback.Success
                    } else {
                        message = "Biometric unlock failed. Use your passcode."
                    }
                    busy = false
                }
            },
            onFailure = { error -> if (error != null) message = error },
        )
    }

    LaunchedEffect(canUseBiometric) { if (canUseBiometric) startBiometric() }

    val subtitle = when {
        lockedMs > 0 -> "Too many attempts. Try again in ${formatCountdown(lockedMs)}."
        message != null -> message!!
        else -> "Enter your passcode to unlock your wallet."
    }

    PinEntryLayout(
        title = "Welcome back",
        subtitle = subtitle,
        subtitleIsError = lockedMs > 0 || message != null,
        filled = if (biometricFilled) PIN_LENGTH else pin.length,
        feedback = feedback,
        onFeedbackFinished = {
            if (feedback == PinFeedback.Success) {
                onUnlocked()
            } else {
                pin = ""
                feedback = PinFeedback.None
            }
        },
        onDigit = { d ->
            if (busy || feedback != PinFeedback.None || lockedMs > 0 || pin.length >= PIN_LENGTH) return@PinEntryLayout
            pin += d
            if (pin.length == PIN_LENGTH) {
                busy = true
                val code = pin
                scope.launch {
                    when (val result = service.unlockWithPin(code)) {
                        UnlockResult.Success -> {
                            message = null
                            feedback = PinFeedback.Success
                        }
                        is UnlockResult.WrongPin -> {
                            message = if (result.lockedForMs > 0) null
                            else if (result.freeAttemptsLeft <= 2) {
                                "Wrong passcode. ${result.freeAttemptsLeft} ${if (result.freeAttemptsLeft == 1) "try" else "tries"} left before a temporary lock."
                            } else "Wrong passcode. Try again."
                            feedback = PinFeedback.Error
                        }
                        is UnlockResult.LockedOut -> {
                            pin = ""
                        }
                    }
                    busy = false
                }
            }
        },
        onBackspace = { if (!busy && feedback == PinFeedback.None && pin.isNotEmpty()) pin = pin.dropLast(1) },
        padEnabled = lockedMs == 0L && feedback == PinFeedback.None,
        leftAction = if (canUseBiometric) {
            {
                PadKey(enabled = lockedMs == 0L, onClick = { startBiometric() }, label = "Unlock with fingerprint") {
                    Icon(
                        Icons.Rounded.Fingerprint,
                        contentDescription = null,
                        tint = Dawny.colors.textPrimary,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
        } else null,
    )
}

package app.dawny.wallet.ui.screens.lock

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.ui.components.PIN_LENGTH
import app.dawny.wallet.ui.components.PadKey
import app.dawny.wallet.ui.components.PinFeedback
import app.dawny.wallet.ui.security.BiometricAuth
import app.dawny.wallet.ui.theme.Dawny
import app.dawny.wallet.ui.theme.findActivity
import kotlinx.coroutines.launch

/**
 * Asks for the passcode (or fingerprint) again before a sensitive action:
 * sending funds or showing a recovery phrase. Wrong guesses count towards the
 * same lock-out as the lock screen.
 */
@Composable
fun ConfirmPinScreen(
    container: AppContainer,
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    onConfirmed: () -> Unit,
) {
    val service = container.walletService
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() as? FragmentActivity }
    val biometricEnabled by container.settings.biometricEnabled.collectAsStateWithLifecycle(initialValue = false)
    val canUseBiometric = biometricEnabled && activity != null && BiometricAuth.isAvailable(context)

    var pin by remember { mutableStateOf("") }
    var filledByBiometric by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf(PinFeedback.None) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun startBiometric() {
        val host = activity ?: return
        if (busy || feedback != PinFeedback.None) return
        val cipher = service.biometricUnlockCipher() ?: return
        BiometricAuth.prompt(
            activity = host,
            title = title,
            subtitle = null,
            cipher = cipher,
            onSuccess = { unlocked ->
                scope.launch {
                    busy = true
                    if (service.confirmWithBiometric(unlocked)) {
                        filledByBiometric = true
                        feedback = PinFeedback.Success
                    } else {
                        message = "Fingerprint check failed. Use your passcode."
                    }
                    busy = false
                }
            },
            onFailure = { error -> if (error != null) message = error },
        )
    }

    LaunchedEffect(canUseBiometric) { if (canUseBiometric) startBiometric() }

    PinEntryLayout(
        title = title,
        subtitle = message ?: subtitle,
        subtitleIsError = message != null,
        filled = if (filledByBiometric) PIN_LENGTH else pin.length,
        feedback = feedback,
        onFeedbackFinished = {
            if (feedback == PinFeedback.Success) {
                onConfirmed()
            } else {
                pin = ""
                feedback = PinFeedback.None
            }
        },
        onDigit = { d ->
            if (busy || feedback != PinFeedback.None || pin.length >= PIN_LENGTH) return@PinEntryLayout
            pin += d
            if (pin.length == PIN_LENGTH) {
                busy = true
                val code = pin
                scope.launch {
                    if (service.verifyPin(code)) {
                        container.pinGuard.recordSuccess()
                        message = null
                        feedback = PinFeedback.Success
                    } else {
                        val attempts = container.pinGuard.recordFailure()
                        if (container.pinGuard.remainingLockMs(attempts) > 0) {
                            container.session.lock()
                        } else {
                            message = "Wrong passcode. ${container.pinGuard.freeAttemptsLeft(attempts)} tries left."
                            feedback = PinFeedback.Error
                        }
                    }
                    busy = false
                }
            }
        },
        onBackspace = { if (!busy && feedback == PinFeedback.None && pin.isNotEmpty()) pin = pin.dropLast(1) },
        padEnabled = feedback == PinFeedback.None && !busy,
        onBack = onBack,
        leftAction = if (canUseBiometric) {
            {
                PadKey(enabled = true, onClick = { startBiometric() }, label = "Use fingerprint") {
                    Icon(Icons.Rounded.Fingerprint, null, tint = Dawny.colors.textPrimary, modifier = Modifier.size(30.dp))
                }
            }
        } else null,
    )
}

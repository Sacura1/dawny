package app.dawny.wallet.ui.screens.onboarding

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import app.dawny.wallet.core.WalletService
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyScreen
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.staggerIn
import app.dawny.wallet.ui.security.BiometricAuth
import app.dawny.wallet.ui.theme.DawnBrand
import app.dawny.wallet.ui.theme.Dawny
import app.dawny.wallet.ui.theme.findActivity
import kotlinx.coroutines.launch

@Composable
fun BiometricOptInScreen(service: WalletService, onDone: () -> Unit) {
    val c = Dawny.colors
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    fun enable() {
        val activity = context.findActivity() as? FragmentActivity ?: return onDone()
        busy = true
        val cipher = runCatching { service.biometricEnrollCipher() }.getOrElse {
            busy = false
            toast.show("Biometrics aren't available right now", ToastKind.Error)
            return
        }
        BiometricAuth.prompt(
            activity = activity,
            title = "Turn on fingerprint unlock",
            subtitle = "Confirm it's you",
            cipher = cipher,
            negativeText = "Cancel",
            onSuccess = { unlocked ->
                scope.launch {
                    val ok = service.enableBiometric(unlocked)
                    busy = false
                    if (ok) {
                        toast.show("Fingerprint unlock is on")
                        onDone()
                    } else {
                        toast.show("Couldn't turn on fingerprint unlock", ToastKind.Error)
                    }
                }
            },
            onFailure = { message ->
                busy = false
                if (message != null) toast.show(message, ToastKind.Error)
            },
        )
    }

    DawnyScreen(
        bottomBar = {
            DawnyButton("Use fingerprint", onClick = { enable() }, loading = busy)
            VSpace(10.dp)
            DawnyButton("Not now", onClick = onDone, kind = ButtonKind.Ghost, enabled = !busy)
        },
    ) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            PulsingFingerprint(Modifier.staggerIn(0))
            VSpace(36.dp)
            Text(
                "Unlock with your fingerprint",
                style = Dawny.type.headline,
                color = c.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.staggerIn(1),
            )
            VSpace(12.dp)
            Text(
                "Faster than typing your passcode. Your fingerprint stays in your phone's secure hardware; Dawny never sees it.",
                style = Dawny.type.body,
                color = c.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.staggerIn(2),
            )
            Spacer(Modifier.weight(1.3f))
        }
    }
}

@Composable
private fun PulsingFingerprint(modifier: Modifier = Modifier) {
    val c = Dawny.colors
    val transition = rememberInfiniteTransition(label = "fingerprint")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "pulse",
    )
    Box(modifier.size(168.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(168.dp)) {
            val base = size.minDimension / 2f * 0.56f
            for (ring in 0..1) {
                val t = (pulse + ring * 0.5f) % 1f
                drawCircle(
                    brush = Brush.sweepGradient(DawnBrand.sunrise + DawnBrand.Amber),
                    radius = base + (size.minDimension / 2f - base) * t,
                    alpha = (1f - t) * 0.5f,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }
        Box(
            Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(c.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Fingerprint, null, tint = c.textPrimary, modifier = Modifier.size(48.dp))
        }
    }
}

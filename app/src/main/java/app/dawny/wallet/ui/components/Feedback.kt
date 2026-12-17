package app.dawny.wallet.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dawny.wallet.ui.theme.Dawny
import kotlinx.coroutines.delay

enum class ToastKind { Success, Info, Error }

data class ToastMessage(val id: Long, val text: String, val kind: ToastKind)

@Stable
class ToastController {
    var current by mutableStateOf<ToastMessage?>(null)
        private set
    private var counter = 0L

    fun show(text: String, kind: ToastKind = ToastKind.Success) {
        current = ToastMessage(++counter, text, kind)
    }

    internal fun dismiss(id: Long) {
        if (current?.id == id) current = null
    }
}

val LocalToast = staticCompositionLocalOf { ToastController() }

/** Floating pill that drops in under the status bar. */
@Composable
fun BoxScope.ToastHost(controller: ToastController) {
    val message = controller.current
    LaunchedEffect(message?.id) {
        val id = message?.id ?: return@LaunchedEffect
        delay(2200)
        controller.dismiss(id)
    }
    AnimatedVisibility(
        visible = message != null,
        enter = slideInVertically(spring(dampingRatio = 0.75f, stiffness = 500f)) { -it } + fadeIn(tween(160)),
        exit = slideOutVertically(tween(220)) { -it } + fadeOut(tween(180)),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(top = 8.dp),
    ) {
        val last = message ?: return@AnimatedVisibility
        val c = Dawny.colors
        val (icon, tint) = when (last.kind) {
            ToastKind.Success -> Icons.Rounded.CheckCircle to c.success
            ToastKind.Info -> Icons.Rounded.Info to c.textPrimary
            ToastKind.Error -> Icons.Rounded.ErrorOutline to c.error
        }
        Row(
            modifier = Modifier
                .shadow(16.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(CircleShape)
                .background(c.surfaceRaised)
                .border(1.dp, c.borderStrong, CircleShape)
                .padding(start = 14.dp, end = 18.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
            HSpace(10.dp)
            Text(last.text, style = Dawny.type.label, color = c.textPrimary)
        }
    }
}

/** Shimmering placeholder for content that has not loaded yet. */
@Composable
fun Skeleton(width: Dp, height: Dp, modifier: Modifier = Modifier, radius: Dp = 8.dp) {
    val c = Dawny.colors
    val transition = rememberInfiniteTransition(label = "skeleton")
    val x by transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmer",
    )
    Box(
        modifier
            .size(width, height)
            .clip(RoundedCornerShape(radius))
            .background(c.surfaceRaised)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color.Transparent, c.surfacePressed, Color.Transparent),
                    start = androidx.compose.ui.geometry.Offset(x * 300f, 0f),
                    end = androidx.compose.ui.geometry.Offset(x * 300f + 300f, 0f),
                ),
            ),
    )
}

/** Inline notice with an icon, used for warnings and status lines. */
@Composable
fun Notice(
    text: String,
    modifier: Modifier = Modifier,
    kind: ToastKind = ToastKind.Info,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val c = Dawny.colors
    val (bg, fg) = when (kind) {
        ToastKind.Success -> c.successSoft to c.success
        ToastKind.Error -> c.errorSoft to c.error
        ToastKind.Info -> c.warningSoft to c.warning
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon ?: Icons.Rounded.Info, null, tint = fg, modifier = Modifier.size(18.dp))
        HSpace(10.dp)
        Text(text, style = Dawny.type.bodySmall, color = fg)
    }
}

/** Fade-and-scale entrance for hero elements. */
val heroEnter = fadeIn(tween(420)) + scaleIn(tween(520), initialScale = 0.92f)

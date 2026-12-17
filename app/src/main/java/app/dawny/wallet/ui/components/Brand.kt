package app.dawny.wallet.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dawny.wallet.ui.theme.DawnBrand
import app.dawny.wallet.ui.theme.Dawny

/**
 * The Dawny mark: a sun breaking the horizon, with three reflections beneath it.
 * Drawn in code so it stays sharp at any size and can go monochrome.
 */
@Composable
fun DawnyMark(size: Dp = 48.dp, modifier: Modifier = Modifier, tint: Color? = null) {
    Canvas(modifier.size(size)) {
        val s = this.size.width / 48f
        val cx = 24f * s
        val horizon = 24f * s
        val r = 15f * s

        val sun: Brush = tint?.let { SolidColor(it) } ?: Brush.verticalGradient(
            colors = DawnBrand.sunrise,
            startY = horizon - r,
            endY = horizon,
        )
        drawArc(
            brush = sun,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(cx - r, horizon - r),
            size = Size(r * 2, r * 2),
        )

        val bar = 2.6f * s
        val reflections = listOf(Triple(3.4f, 30f, 1f), Triple(8.2f, 21f, 0.72f), Triple(13f, 11f, 0.45f))
        reflections.forEach { (offset, width, alpha) ->
            val w = width * s
            val brush: Brush = tint?.let { SolidColor(it.copy(alpha = it.alpha * alpha)) }
                ?: Brush.horizontalGradient(
                    listOf(DawnBrand.Ember.copy(alpha = alpha), DawnBrand.Flame.copy(alpha = alpha)),
                    startX = cx - w / 2,
                    endX = cx + w / 2,
                )
            drawRoundRect(
                brush = brush,
                topLeft = Offset(cx - w / 2, horizon + offset * s),
                size = Size(w, bar),
                cornerRadius = CornerRadius(bar / 2, bar / 2),
            )
        }
    }
}

/**
 * A slow sunrise of light rising from below the screen edge. Pure black above it, so
 * it reads as light on OLED rather than a grey wash.
 */
@Composable
fun DawnBackdrop(modifier: Modifier = Modifier, intensity: Float = 1f) {
    val dark = Dawny.colors.isDark
    val transition = rememberInfiniteTransition(label = "dawn")
    val rise by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "rise",
    )
    val strength = intensity * if (dark) 1f else 0.55f

    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val center = Offset(w / 2f, h * (1.08f - 0.05f * rise))

        fun glow(color: Color, alpha: Float, radius: Float, dy: Float = 0f) {
            val c = center + Offset(0f, dy)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = alpha * strength), Color.Transparent),
                    center = c,
                    radius = radius,
                ),
                radius = radius,
                center = c,
            )
        }

        glow(DawnBrand.Flame, 0.38f, w * 1.25f)
        glow(DawnBrand.Ember, 0.34f + 0.06f * rise, w * 0.85f, dy = h * 0.03f)
        glow(DawnBrand.Amber, 0.30f + 0.08f * rise, w * 0.48f, dy = h * 0.06f)
    }
}

package app.dawny.wallet.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class BotMood { Idle, Thinking, Sleeping }

private val HeadTop = Color(0xFFFFB067)
private val HeadBottom = Color(0xFFFF6A2B)
private val Visor = Color(0xFF17110D)
private val EyeColor = Color(0xFFFFE4BD)
private val Bulb = Color(0xFFFFC56B)

/**
 * Dawny's agent: a little robot head drawn on a canvas. It floats, blinks at random,
 * now and then winks or glances aside, and scans left and right while [mood] is Thinking.
 * Set [animated] to false for a still version (older messages in a long chat).
 */
@Composable
fun DawnyBot(
    size: Dp,
    modifier: Modifier = Modifier,
    mood: BotMood = BotMood.Idle,
    animated: Boolean = true,
    floating: Boolean = false,
) {
    val leftLid = remember { Animatable(1f) }
    val rightLid = remember { Animatable(1f) }
    val look = remember { Animatable(0f) }

    // Blinks, winks and glances, at human-ish random intervals.
    LaunchedEffect(animated, mood) {
        if (!animated) return@LaunchedEffect
        if (mood == BotMood.Sleeping) {
            leftLid.animateTo(0.08f, tween(400))
            rightLid.animateTo(0.08f, tween(400))
            return@LaunchedEffect
        }
        leftLid.snapTo(1f)
        rightLid.snapTo(1f)
        var blinks = 0
        while (true) {
            delay(if (mood == BotMood.Thinking) Random.nextLong(1400, 2600) else Random.nextLong(1800, 4200))
            blinks++
            val wink = mood == BotMood.Idle && blinks % 5 == 0
            if (wink) {
                rightLid.animateTo(0.06f, tween(110))
                delay(420)
                rightLid.animateTo(1f, tween(160))
            } else {
                launch { leftLid.animateTo(0.06f, tween(70)); leftLid.animateTo(1f, tween(110)) }
                rightLid.animateTo(0.06f, tween(70))
                rightLid.animateTo(1f, tween(110))
                if (Random.nextInt(4) == 0) {
                    delay(140)
                    launch { leftLid.animateTo(0.06f, tween(60)); leftLid.animateTo(1f, tween(100)) }
                    rightLid.animateTo(0.06f, tween(60))
                    rightLid.animateTo(1f, tween(100))
                }
            }
            if (mood == BotMood.Idle && Random.nextInt(3) == 0) {
                look.animateTo(if (Random.nextBoolean()) 1f else -1f, tween(260, easing = FastOutSlowInEasing))
                delay(Random.nextLong(500, 1100))
                look.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
            }
        }
    }

    val transition = rememberInfiniteTransition(label = "bot")
    val bob by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bob",
    )
    val scan by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "scan",
    )
    val glow by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(if (mood == BotMood.Thinking) 380 else 1400, easing = LinearEasing),
            RepeatMode.Reverse,
        ),
        label = "glow",
    )

    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val lift = if (animated && floating) bob * s * 0.035f else 0f
        val tilt = if (animated && floating) bob * 2.5f else 0f
        val eyeShift = when {
            !animated -> 0f
            mood == BotMood.Thinking -> scan
            else -> look.value
        }
        if (floating) drawShadow(s, if (animated) bob else 0f)
        translate(top = lift) {
            rotate(tilt, pivot = Offset(s / 2, s * 0.6f)) {
                drawBot(
                    s = s,
                    leftLid = if (animated) leftLid.value else 1f,
                    rightLid = if (animated) rightLid.value else 1f,
                    eyeShift = eyeShift,
                    glow = if (animated) glow else 0.8f,
                    smile = mood != BotMood.Thinking,
                )
            }
        }
    }
}

private fun DrawScope.drawShadow(s: Float, bob: Float) {
    // The shadow shrinks as the head floats up.
    val w = s * (0.5f - bob * 0.04f)
    drawOval(
        color = Color.Black.copy(alpha = 0.28f - bob * 0.06f),
        topLeft = Offset((s - w) / 2, s * 0.93f),
        size = Size(w, s * 0.05f),
    )
}

private fun DrawScope.drawBot(s: Float, leftLid: Float, rightLid: Float, eyeShift: Float, glow: Float, smile: Boolean) {
    val headW = s * 0.74f
    val headH = s * 0.56f
    val headLeft = (s - headW) / 2
    val headTop = s * 0.28f

    // Antenna with a glowing bulb.
    val antennaX = s / 2
    drawLine(
        color = HeadBottom,
        start = Offset(antennaX, headTop),
        end = Offset(antennaX, s * 0.13f),
        strokeWidth = s * 0.035f,
        cap = StrokeCap.Round,
    )
    drawCircle(Bulb.copy(alpha = 0.22f * glow), radius = s * 0.085f, center = Offset(antennaX, s * 0.1f))
    drawCircle(Bulb, radius = s * 0.045f, center = Offset(antennaX, s * 0.1f))

    // Ears.
    val earW = s * 0.07f
    val earH = s * 0.2f
    val earTop = headTop + (headH - earH) / 2
    val earRadius = CornerRadius(earW / 2)
    drawRoundRect(HeadBottom, Offset(headLeft - earW * 0.7f, earTop), Size(earW, earH), earRadius)
    drawRoundRect(HeadBottom, Offset(headLeft + headW - earW * 0.3f, earTop), Size(earW, earH), earRadius)

    // Head.
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(HeadTop, HeadBottom), startY = headTop, endY = headTop + headH),
        topLeft = Offset(headLeft, headTop),
        size = Size(headW, headH),
        cornerRadius = CornerRadius(s * 0.2f),
    )
    // A soft highlight across the top of the head.
    drawRoundRect(
        color = Color.White.copy(alpha = 0.18f),
        topLeft = Offset(headLeft + headW * 0.14f, headTop + headH * 0.06f),
        size = Size(headW * 0.5f, headH * 0.1f),
        cornerRadius = CornerRadius(headH * 0.05f),
    )

    // Visor: the dark screen the face lives on.
    val visorW = headW * 0.8f
    val visorH = headH * 0.62f
    val visorLeft = headLeft + (headW - visorW) / 2
    val visorTop = headTop + headH * 0.22f
    drawRoundRect(Visor, Offset(visorLeft, visorTop), Size(visorW, visorH), CornerRadius(visorH * 0.42f))

    // Eyes: rounded pills that squash shut to blink.
    val eyeW = visorW * 0.17f
    val eyeH = visorH * 0.46f
    val eyeY = visorTop + visorH * 0.42f
    val gap = visorW * 0.2f
    val shift = eyeShift * visorW * 0.08f
    listOf(
        Triple(s / 2 - gap + shift, leftLid, true),
        Triple(s / 2 + gap + shift, rightLid, false),
    ).forEach { (cx, lid, _) ->
        val h = (eyeH * lid).coerceAtLeast(eyeH * 0.12f)
        // Glow behind the eye.
        drawRoundRect(
            color = EyeColor.copy(alpha = 0.16f),
            topLeft = Offset(cx - eyeW, eyeY - h / 2 - eyeW * 0.4f),
            size = Size(eyeW * 2, h + eyeW * 0.8f),
            cornerRadius = CornerRadius(eyeW),
        )
        drawRoundRect(
            color = EyeColor,
            topLeft = Offset(cx - eyeW / 2, eyeY - h / 2),
            size = Size(eyeW, h),
            cornerRadius = CornerRadius(eyeW / 2),
        )
    }

    // A small smile under the eyes.
    if (smile) {
        val mouthW = visorW * 0.2f
        drawArc(
            color = EyeColor.copy(alpha = 0.85f),
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(s / 2 - mouthW / 2 + shift * 0.5f, visorTop + visorH * 0.6f),
            size = Size(mouthW, visorH * 0.22f),
            style = Stroke(width = s * 0.022f, cap = StrokeCap.Round),
        )
    }
}

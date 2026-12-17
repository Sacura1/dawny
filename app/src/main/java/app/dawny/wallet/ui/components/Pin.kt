package app.dawny.wallet.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.dawny.wallet.ui.theme.Dawny
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val PIN_LENGTH = 6

enum class PinFeedback { None, Success, Error }

/**
 * Six passcode dots.
 *  - Each digit pops a dot in with a springy fill.
 *  - [PinFeedback.Success]: a wave runs left to right; every dot's fill and ring turn
 *    green with a bounce and a fading halo, then [onFeedbackFinished] fires.
 *  - [PinFeedback.Error]: dots turn red and the row shakes, then [onFeedbackFinished].
 */
@Composable
fun PinDots(
    filled: Int,
    feedback: PinFeedback,
    onFeedbackFinished: () -> Unit,
    modifier: Modifier = Modifier,
    length: Int = PIN_LENGTH,
) {
    val view = LocalView.current
    val shake = remember { Animatable(0f) }
    val wave = remember { List(length) { Animatable(0f) } }
    val finished by rememberUpdatedState(onFeedbackFinished)

    LaunchedEffect(feedback) {
        when (feedback) {
            PinFeedback.Success -> {
                view.hapticConfirm()
                coroutineScope {
                    wave.forEachIndexed { i, dot ->
                        launch {
                            delay(i * 70L)
                            dot.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
                        }
                    }
                }
                delay(220)
                finished()
            }
            PinFeedback.Error -> {
                view.hapticReject()
                shake.animateTo(
                    targetValue = 0f,
                    animationSpec = keyframes {
                        durationMillis = 520
                        -20f at 50
                        18f at 110
                        -14f at 180
                        10f at 260
                        -6f at 340
                        3f at 420
                    },
                )
                delay(160)
                finished()
            }
            PinFeedback.None -> wave.forEach { it.snapTo(0f) }
        }
    }

    Row(
        modifier = modifier
            .offset { IntOffset(shake.value.dp.roundToPx(), 0) }
            .semantics { contentDescription = "$filled of $length digits entered" },
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(length) { i ->
            PinDot(filled = i < filled, wave = wave[i].value, error = feedback == PinFeedback.Error)
        }
    }
}

@Composable
private fun PinDot(filled: Boolean, wave: Float, error: Boolean) {
    val c = Dawny.colors
    val fill by animateFloatAsState(
        targetValue = if (filled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 700f),
        label = "dotFill",
    )
    val base by animateColorAsState(if (error) c.error else c.textPrimary, tween(140), label = "dotColor")
    val ring by animateColorAsState(
        when {
            error -> c.error
            filled -> c.textPrimary
            else -> c.textTertiary
        },
        tween(140),
        label = "ringColor",
    )
    val success = c.success
    val greenT = (wave * 1.8f).coerceIn(0f, 1f)
    val bounce = 1f + 0.42f * sin(PI * wave).toFloat()

    Canvas(Modifier.size(15.dp)) {
        val r = size.minDimension / 2f * bounce
        val stroke = 1.6.dp.toPx()

        if (wave > 0f && wave < 1f) {
            drawCircle(
                color = success.copy(alpha = 0.20f * sin(PI * wave).toFloat()),
                radius = r * 2.3f,
            )
            drawCircle(
                color = success.copy(alpha = 0.55f * (1f - wave)),
                radius = size.minDimension / 2f * (1f + 1.7f * wave),
                style = Stroke(width = stroke),
            )
        }

        drawCircle(
            color = lerp(ring, success, greenT),
            radius = r - stroke / 2f,
            style = Stroke(width = stroke),
        )
        val fillFraction = maxOf(fill, greenT)
        if (fillFraction > 0f) {
            drawCircle(color = lerp(base, success, greenT), radius = r * fillFraction)
        }
    }
}

/** Number pad: 1-9, an optional action bottom-left (biometrics), 0 and backspace. */
@Composable
fun NumberPad(
    onDigit: (Int) -> Unit,
    onBackspace: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leftAction: (@Composable () -> Unit)? = null,
) {
    val rows = listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9))
    Column(
        modifier = modifier.fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0.35f },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach { digit -> DigitKey(digit, enabled) { onDigit(digit) } }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Box(Modifier.size(KEY_SIZE), contentAlignment = Alignment.Center) { leftAction?.invoke() }
            DigitKey(0, enabled) { onDigit(0) }
            PadKey(enabled = enabled, onClick = onBackspace, label = "Delete") {
                Icon(
                    Icons.AutoMirrored.Outlined.Backspace,
                    contentDescription = null,
                    tint = Dawny.colors.textPrimary,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

private val KEY_SIZE = 76.dp

@Composable
private fun DigitKey(digit: Int, enabled: Boolean, onClick: () -> Unit) {
    PadKey(enabled = enabled, onClick = onClick, label = digit.toString()) {
        Text(digit.toString(), style = Dawny.type.keypad, color = Dawny.colors.textPrimary)
    }
}

@Composable
fun PadKey(
    enabled: Boolean,
    onClick: () -> Unit,
    label: String,
    content: @Composable () -> Unit,
) {
    val c = Dawny.colors
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val bg by animateColorAsState(
        if (pressed) c.surfacePressed else Color.Transparent,
        tween(if (pressed) 40 else 220),
        label = "keyBg",
    )
    Box(
        modifier = Modifier
            .size(KEY_SIZE)
            .pressScale(interaction, 0.92f)
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = label,
            ) {
                view.hapticTick()
                onClick()
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Formats a lock-out countdown as m:ss. */
fun formatCountdown(ms: Long): String {
    val total = ((ms + 999) / 1000).toInt()
    return "%d:%02d".format(total / 60, total % 60)
}

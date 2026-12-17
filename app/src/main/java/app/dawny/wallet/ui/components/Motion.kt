package app.dawny.wallet.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Staggered entrance: fades and lifts an element in, [index] steps after the first. */
@Composable
fun Modifier.staggerIn(index: Int, baseDelayMs: Long = 0L, stepMs: Long = 70L): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(baseDelayMs + index * stepMs)
        progress.animateTo(1f, tween(640, easing = EaseOutCubic))
    }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 22.dp.toPx()
    }
}

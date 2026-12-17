package app.dawny.wallet.ui.screens.onboarding

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.dawny.wallet.ui.components.CheckRow
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DawnyScreen
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Notice
import app.dawny.wallet.ui.components.ScreenHeader
import app.dawny.wallet.ui.components.SecureContent
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.hapticReject
import app.dawny.wallet.ui.components.hapticTick
import app.dawny.wallet.ui.components.staggerIn
import app.dawny.wallet.ui.theme.DawnBrand
import app.dawny.wallet.ui.theme.Dawny

/** Three acknowledgements before the phrase is shown. */
@Composable
fun BackupIntroScreen(onBack: () -> Unit, onContinue: () -> Unit) {
    val c = Dawny.colors
    val statements = listOf(
        "If I lose my recovery phrase, my funds are gone for good.",
        "Dawny can't recover it for me. It never leaves this phone.",
        "Anyone who sees my phrase can take everything in this wallet.",
    )
    val checked = remember { mutableStateListOf(false, false, false) }

    DawnyScreen(
        onBack = onBack,
        bottomBar = {
            DawnyButton("Show my recovery phrase", onClick = onContinue, enabled = checked.all { it })
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            Box(
                Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(c.surface)
                    .border(1.dp, Brush.linearGradient(DawnBrand.sunrise), RoundedCornerShape(20.dp))
                    .staggerIn(0),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Shield, null, tint = c.textPrimary, modifier = Modifier.size(28.dp))
            }
            VSpace(24.dp)
            ScreenHeader(
                title = "Back up your wallet",
                subtitle = "Your recovery phrase is the master key to this wallet. Confirm you understand before we show it.",
                modifier = Modifier.staggerIn(1),
            )
            VSpace(28.dp)
            statements.forEachIndexed { i, text ->
                CheckRow(
                    text = text,
                    checked = checked[i],
                    onToggle = { checked[i] = !checked[i] },
                    modifier = Modifier.staggerIn(2 + i),
                )
                VSpace(10.dp)
            }
        }
    }
}

/** Shows the phrase under a blur until the user taps to reveal it. */
@Composable
fun SeedRevealScreen(words: List<String>, onBack: () -> Unit, onContinue: () -> Unit) {
    SecureContent()
    val c = Dawny.colors
    val view = LocalView.current
    var revealed by remember { mutableStateOf(false) }
    val blurRadius by animateDpAsState(if (revealed) 0.dp else 14.dp, tween(420), label = "seedBlur")
    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    DawnyScreen(
        onBack = onBack,
        bottomBar = {
            DawnyButton("I've written it down", onClick = onContinue, enabled = revealed)
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            ScreenHeader(
                title = "Your recovery phrase",
                subtitle = "Write these ${words.size} words down in order and keep them somewhere safe and offline.",
            )
            VSpace(24.dp)
            Box {
                DawnyCard(
                    padding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
                    modifier = if (canBlur) Modifier.blur(blurRadius) else Modifier,
                ) {
                    val half = (words.size + 1) / 2
                    Row(Modifier.fillMaxWidth()) {
                        listOf(0 until half, half until words.size).forEach { range ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                range.forEach { i -> SeedWord(i + 1, words[i]) }
                            }
                        }
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = !revealed,
                    exit = fadeOut(tween(300)) + scaleOut(tween(300), targetScale = 1.04f),
                    modifier = Modifier.matchParentSize(),
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (canBlur) c.background.copy(alpha = 0.35f) else c.surface)
                            .border(1.dp, c.border, RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                            ) {
                                view.hapticTick()
                                revealed = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(c.surfaceRaised),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.Visibility, null, tint = c.textPrimary, modifier = Modifier.size(22.dp))
                            }
                            VSpace(12.dp)
                            Text("Tap to reveal", style = Dawny.type.bodyStrong, color = c.textPrimary)
                            VSpace(4.dp)
                            Text("Make sure no one is watching", style = Dawny.type.caption, color = c.textSecondary)
                        }
                    }
                }
            }
            VSpace(16.dp)
            Notice(
                text = "Never share this phrase. Dawny will never ask you for it.",
                icon = Icons.Rounded.WarningAmber,
                kind = ToastKind.Info,
            )
        }
    }
}

@Composable
private fun SeedWord(number: Int, word: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            number.toString().padStart(2, '0'),
            style = Dawny.type.monoSmall,
            color = Dawny.colors.textTertiary,
            modifier = Modifier.width(26.dp),
        )
        HSpace(6.dp)
        Text(word, style = Dawny.type.mono, color = Dawny.colors.textPrimary)
    }
}

private data class Challenge(val position: Int, val options: List<String>)

/** Asks for three random words to prove the phrase was written down. */
@Composable
fun SeedVerifyScreen(
    words: List<String>,
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onVerified: () -> Unit,
) {
    SecureContent()
    val challenges = remember(words) {
        val positions = words.indices.shuffled().take(3).sorted()
        positions.map { pos ->
            val decoys = words.filterIndexed { i, w -> i != pos && w != words[pos] }.distinct().shuffled().take(2)
            Challenge(pos, (decoys + words[pos]).shuffled())
        }
    }
    val answers = remember { mutableStateMapOf<Int, String>() }
    val solved = challenges.all { answers[it.position] == words[it.position] }

    DawnyScreen(
        onBack = onBack,
        bottomBar = {
            if (error != null) {
                Notice(error, kind = ToastKind.Error)
                VSpace(12.dp)
            }
            DawnyButton("Confirm", onClick = onVerified, enabled = solved, loading = busy)
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            ScreenHeader(
                title = "Confirm your phrase",
                subtitle = "Tap the right word for each position.",
            )
            VSpace(28.dp)
            challenges.forEachIndexed { index, challenge ->
                Text(
                    "Word #${challenge.position + 1}",
                    style = Dawny.type.label,
                    color = Dawny.colors.textSecondary,
                    modifier = Modifier.staggerIn(index),
                )
                VSpace(10.dp)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.staggerIn(index),
                ) {
                    challenge.options.forEach { option ->
                        WordOption(
                            word = option,
                            correct = option == words[challenge.position],
                            selected = answers[challenge.position] == option,
                            locked = answers[challenge.position] == words[challenge.position],
                            onPick = { answers[challenge.position] = option },
                            onWrong = { answers.remove(challenge.position) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                VSpace(26.dp)
            }
        }
    }
}

@Composable
private fun WordOption(
    word: String,
    correct: Boolean,
    selected: Boolean,
    locked: Boolean,
    onPick: () -> Unit,
    onWrong: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Dawny.colors
    val view = LocalView.current
    val shake = remember { Animatable(0f) }
    val showRight = selected && correct
    val showWrong = selected && !correct
    val border by animateColorAsState(
        when {
            showRight -> c.success
            showWrong -> c.error
            else -> c.border
        },
        tween(160),
        label = "optionBorder",
    )
    val text by animateColorAsState(
        when {
            showRight -> c.success
            showWrong -> c.error
            locked -> c.textTertiary
            else -> c.textPrimary
        },
        tween(160),
        label = "optionText",
    )

    LaunchedEffect(showWrong) {
        if (showWrong) {
            view.hapticReject()
            shake.animateTo(0f, keyframes {
                durationMillis = 420
                -10f at 50
                9f at 110
                -6f at 180
                4f at 260
            })
            onWrong()
        }
    }

    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .offset { IntOffset(shake.value.dp.roundToPx(), 0) }
            .clip(shape)
            .background(if (showRight) c.successSoft else c.surface)
            .border(1.dp, border, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = !locked,
                role = Role.Button,
            ) {
                view.hapticTick()
                onPick()
            }
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showRight) {
            Icon(Icons.Rounded.Check, null, tint = c.success, modifier = Modifier.size(16.dp))
            HSpace(6.dp)
        }
        Text(word, style = Dawny.type.mono.copy(fontSize = Dawny.type.monoSmall.fontSize), color = text, maxLines = 1)
    }
}

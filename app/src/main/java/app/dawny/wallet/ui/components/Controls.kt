package app.dawny.wallet.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.dawny.wallet.ui.theme.Dawny

/** iOS-style segmented control with a sliding indicator. */
@Composable
fun SegmentedControl(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    icons: List<ImageVector>? = null,
) {
    val c = Dawny.colors
    val view = LocalView.current
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(c.surfaceRaised)
            .padding(4.dp),
    ) {
        val segment = maxWidth / options.size
        val offset by animateDpAsState(
            targetValue = segment * selected,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 520f),
            label = "segmentOffset",
        )
        Box(
            Modifier
                .offset(x = offset)
                .width(segment)
                .fillMaxHeight()
                .shadow(if (c.isDark) 0.dp else 2.dp, RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp))
                .background(c.segmentIndicator),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { index, label ->
                val color by animateColorAsState(
                    if (index == selected) c.textPrimary else c.textSecondary,
                    tween(180),
                    label = "segmentText",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                        ) {
                            if (index != selected) {
                                view.hapticTick()
                                onSelect(index)
                            }
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    icons?.getOrNull(index)?.let {
                        Icon(it, null, tint = color, modifier = Modifier.size(17.dp))
                        HSpace(6.dp)
                    }
                    Text(label, style = Dawny.type.label, color = color)
                }
            }
        }
    }
}

/** Compact switch matching the Dawny palette. */
@Composable
fun DawnySwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val c = Dawny.colors
    val view = LocalView.current
    val track by animateColorAsState(if (checked) c.success else c.surfacePressed, tween(200), label = "track")
    val thumbX by animateDpAsState(
        if (checked) 22.dp else 2.dp,
        spring(dampingRatio = 0.7f, stiffness = 600f),
        label = "thumb",
    )
    Box(
        modifier = Modifier
            .size(width = 50.dp, height = 30.dp)
            .clip(CircleShape)
            .background(track)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Switch,
            ) {
                view.hapticTick()
                onCheckedChange(!checked)
            },
    ) {
        Box(
            Modifier
                .offset(x = thumbX, y = 2.dp)
                .size(26.dp)
                .shadow(2.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** A tappable acknowledgement row with an animated check. */
@Composable
fun CheckRow(text: String, checked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val c = Dawny.colors
    val view = LocalView.current
    val shape = RoundedCornerShape(16.dp)
    val border by animateColorAsState(if (checked) c.textPrimary.copy(alpha = 0.5f) else c.border, label = "rowBorder")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(1.dp, border, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Checkbox,
            ) {
                view.hapticTick()
                onToggle()
            }
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckCircle(checked)
        HSpace(14.dp)
        Text(text, style = Dawny.type.bodySmall, color = c.textPrimary, modifier = Modifier.weight(1f))
    }
}

@Composable
fun CheckCircle(checked: Boolean, size: androidx.compose.ui.unit.Dp = 22.dp) {
    val c = Dawny.colors
    val progress by animateFloatAsState(
        if (checked) 1f else 0f,
        spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "check",
    )
    val fill by animateColorAsState(if (checked) c.textPrimary else Color.Transparent, tween(160), label = "checkFill")
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(fill)
            .border(1.5.dp, if (checked) c.textPrimary else c.textTertiary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val tick = c.background
        Canvas(Modifier.size(size * 0.5f)) {
            if (progress <= 0f) return@Canvas
            val w = this.size.width
            val h = this.size.height
            val p1 = Offset(0.05f * w, 0.52f * h)
            val p2 = Offset(0.38f * w, 0.84f * h)
            val p3 = Offset(0.95f * w, 0.18f * h)
            val first = (progress / 0.4f).coerceIn(0f, 1f)
            val second = ((progress - 0.4f) / 0.6f).coerceIn(0f, 1f)
            val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(tick, p1, p1 + (p2 - p1) * first, stroke.width, StrokeCap.Round)
            if (second > 0f) drawLine(tick, p2, p2 + (p3 - p2) * second, stroke.width, StrokeCap.Round)
        }
    }
}

/** Grouped settings list section with a small caps heading. */
@Composable
fun SettingsSection(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth()) {
        Text(
            title.uppercase(),
            style = Dawny.type.overline,
            color = Dawny.colors.textTertiary,
            modifier = Modifier.padding(start = 4.dp, bottom = 10.dp),
        )
        val shape = RoundedCornerShape(20.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Dawny.colors.surface)
                .border(1.dp, Dawny.colors.border, shape),
        ) { content() }
    }
}

@Composable
fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    val c = Dawny.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                ) else Modifier,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = c.textPrimary, modifier = Modifier.size(19.dp))
        }
        HSpace(14.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = Dawny.type.bodyStrong, color = c.textPrimary)
            if (subtitle != null) {
                Text(subtitle, style = Dawny.type.caption, color = c.textSecondary)
            }
        }
        trailing()
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Dawny.colors.border),
    )
}

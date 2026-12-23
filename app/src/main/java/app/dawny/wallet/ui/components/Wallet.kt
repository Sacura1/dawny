package app.dawny.wallet.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dawny.wallet.AppContainer
import app.dawny.wallet.data.ChartPoint
import app.dawny.wallet.data.Token
import app.dawny.wallet.ui.theme.Dawny
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.delay

/** The app's dependencies, for composables deep in the tree (token logos, etc.). */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("No AppContainer provided") }

/** How long to wait before asking again for a logo that didn't arrive. */
private const val LOGO_RETRY_MS = 20_000L

/** Token logo: bundled art for the native coin and the main stablecoins, a cached download for BEP-20 tokens, a monogram otherwise. */
@Composable
fun TokenLogo(token: Token, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    if (token.isNative) {
        TokenIcon("BNB", size = size, modifier = modifier)
        return
    }
    val logos = LocalAppContainer.current.logos
    logos.bundled(token)?.let { art ->
        Image(painterResource(art), contentDescription = token.symbol, modifier = modifier.size(size).clip(CircleShape))
        return
    }
    val bitmap by produceState<Bitmap?>(initialValue = logos.cached(token), token.key) {
        while (value == null) {
            value = logos.logo(token)
            if (value == null) delay(LOGO_RETRY_MS)
        }
    }
    Crossfade(bitmap, animationSpec = tween(220), label = "logo", modifier = modifier.size(size)) { image ->
        if (image != null) {
            Image(
                image.asImageBitmap(),
                contentDescription = token.symbol,
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape),
            )
        } else {
            TokenMonogram(token.symbol, size)
        }
    }
}

@Composable
private fun TokenMonogram(symbol: String, size: Dp) {
    val c = Dawny.colors
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(c.surfaceRaised)
            .border(1.dp, c.border, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            symbol.take(if (size < 32.dp) 1 else 3).uppercase(),
            style = if (size < 32.dp) Dawny.type.caption else Dawny.type.label,
            color = c.textSecondary,
        )
    }
}

/** Single-line input in Dawny's style: hairline box, label, trailing slot and error line. */
@Composable
fun DawnyTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    error: String? = null,
    mono: Boolean = false,
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
    textStyle: TextStyle? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Dawny.colors
    var focused by remember { mutableStateOf(false) }
    val border by animateColorAsState(
        when {
            error != null -> c.error
            focused -> c.textSecondary
            else -> c.border
        },
        tween(160),
        label = "fieldBorder",
    )
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.fillMaxWidth()) {
        if (label != null) {
            Text(label, style = Dawny.type.label, color = c.textSecondary, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(c.surface)
                .border(1.dp, border, shape)
                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val style = textStyle ?: if (mono) Dawny.type.mono else Dawny.type.body
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = style.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.brand),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = keyboardType,
                    imeAction = imeAction,
                ),
                keyboardActions = KeyboardActions(onAny = { onImeAction() }),
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp)
                    .onFocusChanged { focused = it.isFocused },
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) Text(placeholder, style = style, color = c.textTertiary)
                        inner()
                    }
                },
            )
            if (trailing != null) trailing()
        }
        if (error != null) {
            Text(error, style = Dawny.type.caption, color = c.error, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
        }
    }
}

/** Bottom sheet with Dawny's surface, scrim and drag handle. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DawnySheet(
    onDismiss: () -> Unit,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Dawny.colors
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = c.surface,
        scrimColor = c.scrim,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(c.borderStrong),
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clearFocusOnTap()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            if (title != null) {
                Text(
                    title,
                    style = Dawny.type.title,
                    color = c.textPrimary,
                    modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 12.dp),
                )
            }
            content()
        }
    }
}

/** A line chart of prices with a soft gradient fill. */
@Composable
fun PriceChart(points: List<ChartPoint>, rising: Boolean, modifier: Modifier = Modifier) {
    val c = Dawny.colors
    val line = if (rising) c.success else c.error
    Canvas(modifier) {
        if (points.size < 2) return@Canvas
        val min = points.minOf { it.price }
        val max = points.maxOf { it.price }
        val span = (max - min).takeIf { it > 0 } ?: 1.0
        val stepX = size.width / (points.size - 1)
        val pad = size.height * 0.08f
        fun y(price: Double) = (pad + (1 - (price - min) / span) * (size.height - pad * 2)).toFloat()

        val path = Path()
        points.forEachIndexed { i, p ->
            val x = i * stepX
            if (i == 0) path.moveTo(x, y(p.price)) else path.lineTo(x, y(p.price))
        }
        val fill = Path().apply {
            addPath(path)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(line.copy(alpha = 0.22f), Color.Transparent)))
        drawPath(path, line, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val last = points.last()
        val end = Offset(size.width, y(last.price))
        drawCircle(line.copy(alpha = 0.25f), radius = 7.dp.toPx(), center = end)
        drawCircle(line, radius = 3.5.dp.toPx(), center = end)
    }
}

/** QR code drawn as rounded modules, dark on white so any scanner reads it. */
@Composable
fun QrCode(content: String, modifier: Modifier = Modifier) {
    val matrix = remember(content) {
        QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            0,
            0,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
        )
    }
    Canvas(modifier.aspectRatio(1f)) {
        val n = matrix.width
        val cell = size.width / n
        val dark = Color(0xFF0A0A0C)
        fun finder(x: Int, y: Int) = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)
        for (y in 0 until n) for (x in 0 until n) {
            if (matrix[x, y] && !finder(x, y)) {
                drawCircle(dark, radius = cell * 0.46f, center = Offset((x + 0.5f) * cell, (y + 0.5f) * cell))
            }
        }
        listOf(0 to 0, n - 7 to 0, 0 to n - 7).forEach { (fx, fy) ->
            val tl = Offset(fx * cell, fy * cell)
            drawRoundRect(dark, tl, androidx.compose.ui.geometry.Size(cell * 7, cell * 7), androidx.compose.ui.geometry.CornerRadius(cell * 2, cell * 2))
            drawRoundRect(Color.White, tl + Offset(cell, cell), androidx.compose.ui.geometry.Size(cell * 5, cell * 5), androidx.compose.ui.geometry.CornerRadius(cell * 1.4f, cell * 1.4f))
            drawRoundRect(dark, tl + Offset(cell * 2, cell * 2), androidx.compose.ui.geometry.Size(cell * 3, cell * 3), androidx.compose.ui.geometry.CornerRadius(cell, cell))
        }
    }
}

/** Label-value row used on review and detail screens. */
@Composable
fun DetailRow(label: String, value: String, modifier: Modifier = Modifier, mono: Boolean = false, valueColor: Color? = null, trailing: (@Composable () -> Unit)? = null) {
    val c = Dawny.colors
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Dawny.type.bodySmall, color = c.textSecondary, modifier = Modifier.weight(1f))
        Text(
            value,
            style = if (mono) Dawny.type.monoSmall else Dawny.type.label,
            color = valueColor ?: c.textPrimary,
        )
        if (trailing != null) {
            HSpace(8.dp)
            trailing()
        }
    }
}

/** Small round icon action used inside rows (copy, open, etc.). */
@Composable
fun MiniIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    val c = Dawny.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .pressScale(interaction, 0.88f)
            .size(32.dp)
            .clip(CircleShape)
            .background(c.surfaceRaised)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(icon, description, tint = c.textPrimary, modifier = Modifier.size(16.dp))
    }
}

/** Header used at the top of each tab. */
@Composable
fun TabHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(
        modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(start = ScreenPadding, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = Dawny.type.headline, color = Dawny.colors.textPrimary, modifier = Modifier.weight(1f))
        trailing()
    }
}

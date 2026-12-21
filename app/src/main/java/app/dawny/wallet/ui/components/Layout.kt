package app.dawny.wallet.ui.components

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.composed
import androidx.compose.foundation.gestures.detectTapGestures
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dawny.wallet.ui.theme.Dawny
import app.dawny.wallet.ui.theme.findActivity

val ScreenPadding = 24.dp

/**
 * Standard screen: true-black background, safe-area insets, optional top bar, a body
 * and a bottom action area that rises with the keyboard.
 */
@Composable
fun DawnyScreen(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    title: String? = null,
    topBarActions: @Composable () -> Unit = {},
    bottomBar: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Dawny.colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        if (onBack != null || title != null) {
            DawnyTopBar(onBack = onBack, title = title, actions = topBarActions)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = ScreenPadding),
            content = content,
        )
        if (bottomBar != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = ScreenPadding, end = ScreenPadding, top = 12.dp, bottom = 16.dp),
                content = bottomBar,
            )
        }
    }
}

@Composable
fun DawnyTopBar(
    onBack: (() -> Unit)?,
    title: String?,
    actions: @Composable () -> Unit = {},
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 12.dp),
    ) {
        if (onBack != null) {
            IconCircleButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }
        if (title != null) {
            Text(
                text = title,
                style = Dawny.type.titleSmall,
                color = Dawny.colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Row(Modifier.align(Alignment.CenterEnd)) { actions() }
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(title, style = Dawny.type.headline, color = Dawny.colors.textPrimary)
        if (subtitle != null) {
            Spacer(Modifier.height(10.dp))
            Text(subtitle, style = Dawny.type.body, color = Dawny.colors.textSecondary)
        }
    }
}

/** A hairline-bordered card. Depth on black comes from the border, not a grey fill. */
@Composable
fun DawnyCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(20.dp),
    radius: Dp = 20.dp,
    decoration: (DrawScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Dawny.colors.surface)
            .then(if (decoration != null) Modifier.drawBehind(decoration) else Modifier)
            .border(1.dp, Dawny.colors.border, shape)
            .padding(padding),
        content = content,
    )
}

@Composable
fun VSpace(height: Dp) = Spacer(Modifier.height(height))

@Composable
fun HSpace(width: Dp) = Spacer(Modifier.size(width = width, height = 0.dp))

/**
 * Blocks screenshots, screen recording and the recent-apps thumbnail while this
 * composable is on screen. Used on every screen that shows a secret.
 */
@Composable
fun SecureContent() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/**
 * Tapping anywhere that isn't a text field or a control clears focus, which closes the
 * keyboard. Taps that a child handles (fields, buttons) and scroll drags are left alone.
 */
fun Modifier.clearFocusOnTap(): Modifier = composed {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    pointerInput(Unit) {
        detectTapGestures(onTap = {
            focus.clearFocus()
            keyboard?.hide()
        })
    }
}

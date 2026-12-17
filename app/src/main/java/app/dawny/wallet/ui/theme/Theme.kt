package app.dawny.wallet.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

val LocalDawnyColors = staticCompositionLocalOf { DarkColors }
val LocalDawnyType = staticCompositionLocalOf { DawnyTypography() }

/** Accessors for the Dawny design tokens: `Dawny.colors.textPrimary`, `Dawny.type.title`. */
object Dawny {
    val colors: DawnyColors
        @Composable @ReadOnlyComposable get() = LocalDawnyColors.current
    val type: DawnyTypography
        @Composable @ReadOnlyComposable get() = LocalDawnyType.current
}

private val typography = DawnyTypography()

@Composable
fun DawnyTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val colors = if (darkTheme) DarkColors else LightColors

    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            background = colors.background, onBackground = colors.textPrimary,
            surface = colors.background, onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceRaised, onSurfaceVariant = colors.textSecondary,
            surfaceContainer = colors.surface, surfaceContainerHigh = colors.surfaceRaised,
            surfaceContainerLow = colors.surface, surfaceContainerLowest = colors.background,
            surfaceContainerHighest = colors.surfacePressed,
            outline = colors.borderStrong, outlineVariant = colors.border,
            error = colors.error, scrim = colors.scrim,
        )
    } else {
        lightColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            background = colors.background, onBackground = colors.textPrimary,
            surface = colors.background, onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceRaised, onSurfaceVariant = colors.textSecondary,
            surfaceContainer = colors.surface, surfaceContainerHigh = colors.surfaceRaised,
            surfaceContainerLow = colors.surface, surfaceContainerLowest = colors.background,
            surfaceContainerHighest = colors.surfacePressed,
            outline = colors.borderStrong, outlineVariant = colors.border,
            error = colors.error, scrim = colors.scrim,
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            view.context.findActivity()?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalDawnyColors provides colors,
        LocalDawnyType provides typography,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = Typography(
                bodyLarge = typography.body,
                bodyMedium = typography.bodySmall,
                labelLarge = typography.label,
                titleMedium = typography.titleSmall,
            ),
            content = content,
        )
    }
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

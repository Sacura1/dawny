package app.dawny.wallet.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** The sunrise palette behind the Dawny mark. Used sparingly, as light, never as fill for text. */
object DawnBrand {
    val Amber = Color(0xFFFFC46B)
    val Ember = Color(0xFFFF8A3D)
    val Flame = Color(0xFFFF4D1F)
    val Bnb = Color(0xFFF0B90B)

    val sunrise = listOf(Amber, Ember, Flame)

    fun sunriseVertical(startY: Float = 0f, endY: Float = Float.POSITIVE_INFINITY) =
        Brush.verticalGradient(sunrise, startY = startY, endY = endY)

    fun sunriseHorizontal() = Brush.horizontalGradient(listOf(Flame, Ember, Amber))
}

@Immutable
data class DawnyColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfacePressed: Color,
    val segmentIndicator: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val brand: Color,
    val brandSoft: Color,
    val onAccent: Color,
    val success: Color,
    val error: Color,
    val warning: Color,
    val successSoft: Color,
    val errorSoft: Color,
    val warningSoft: Color,
    val scrim: Color,
)

/** True black for OLED: no grey backgrounds anywhere. Depth comes from hairlines, not tints. */
val DarkColors = DawnyColors(
    isDark = true,
    background = Color(0xFF000000),
    surface = Color(0xFF0A0A0B),
    surfaceRaised = Color(0xFF121214),
    surfacePressed = Color(0xFF1A1A1D),
    segmentIndicator = Color(0xFF222226),
    border = Color(0xFF1C1C20),
    borderStrong = Color(0xFF2A2A30),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFF9A9AA3),
    textTertiary = Color(0xFF5C5C64),
    accent = Color(0xFFF5F5F7),
    brand = Color(0xFFFF8A3D),
    brandSoft = Color(0x26FF8A3D),
    onAccent = Color(0xFF000000),
    success = Color(0xFF30D158),
    error = Color(0xFFFF453A),
    warning = Color(0xFFFFB340),
    successSoft = Color(0x2430D158),
    errorSoft = Color(0x24FF453A),
    warningSoft = Color(0x24FFB340),
    scrim = Color(0xCC000000),
)

val LightColors = DawnyColors(
    isDark = false,
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFF6F6F8),
    surfaceRaised = Color(0xFFEFEFF2),
    surfacePressed = Color(0xFFE6E6EA),
    segmentIndicator = Color(0xFFFFFFFF),
    border = Color(0xFFE8E8EC),
    borderStrong = Color(0xFFD6D6DC),
    textPrimary = Color(0xFF0A0A0C),
    textSecondary = Color(0xFF6B6B74),
    textTertiary = Color(0xFFA3A3AB),
    accent = Color(0xFF0A0A0C),
    brand = Color(0xFFE8590C),
    brandSoft = Color(0x1FE8590C),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF1FAF4E),
    error = Color(0xFFE5372B),
    warning = Color(0xFFD98A00),
    successSoft = Color(0x1F1FAF4E),
    errorSoft = Color(0x1FE5372B),
    warningSoft = Color(0x1FD98A00),
    scrim = Color(0x66000000),
)

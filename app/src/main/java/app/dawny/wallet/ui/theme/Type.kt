@file:OptIn(ExperimentalTextApi::class)

package app.dawny.wallet.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.dawny.wallet.R

private fun inter(weight: Int, opticalSize: Float) = Font(
    resId = R.font.inter_variable,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight),
        FontVariation.Setting("opsz", opticalSize),
    ),
)

private fun mono(weight: Int) = Font(
    resId = R.font.jetbrains_mono_variable,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

/** Inter at text optical size, for body copy and UI. */
val InterText = FontFamily(inter(300, 14f), inter(400, 14f), inter(500, 14f), inter(600, 14f), inter(700, 14f))

/** Inter at display optical size: tighter, crisper letterforms for large numbers and titles. */
val InterDisplay = FontFamily(inter(300, 32f), inter(400, 32f), inter(500, 32f), inter(600, 32f), inter(700, 32f))

val Mono = FontFamily(mono(400), mono(500), mono(600))

@Immutable
data class DawnyTypography(
    val display: TextStyle = TextStyle(
        fontFamily = InterDisplay, fontWeight = FontWeight.SemiBold,
        fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-1.4).sp,
        fontFeatureSettings = "tnum, cv11",
    ),
    val headline: TextStyle = TextStyle(
        fontFamily = InterDisplay, fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.7).sp,
    ),
    val title: TextStyle = TextStyle(
        fontFamily = InterDisplay, fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.35).sp,
    ),
    val titleSmall: TextStyle = TextStyle(
        fontFamily = InterText, fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp,
    ),
    val body: TextStyle = TextStyle(
        fontFamily = InterText, fontWeight = FontWeight.Normal,
        fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = (-0.15).sp,
    ),
    val bodyStrong: TextStyle = TextStyle(
        fontFamily = InterText, fontWeight = FontWeight.Medium,
        fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = (-0.15).sp,
    ),
    val bodySmall: TextStyle = TextStyle(
        fontFamily = InterText, fontWeight = FontWeight.Normal,
        fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = (-0.05).sp,
    ),
    val label: TextStyle = TextStyle(
        fontFamily = InterText, fontWeight = FontWeight.Medium,
        fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.sp,
    ),
    val caption: TextStyle = TextStyle(
        fontFamily = InterText, fontWeight = FontWeight.Medium,
        fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.1.sp,
    ),
    val overline: TextStyle = TextStyle(
        fontFamily = InterText, fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 1.1.sp,
    ),
    val button: TextStyle = TextStyle(
        fontFamily = InterText, fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp, lineHeight = 20.sp, letterSpacing = (-0.15).sp,
    ),
    val keypad: TextStyle = TextStyle(
        fontFamily = InterDisplay, fontWeight = FontWeight.Light,
        fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
    ),
    val mono: TextStyle = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Medium,
        fontSize = 15.sp, lineHeight = 22.sp, letterSpacing = 0.sp,
    ),
    val monoSmall: TextStyle = TextStyle(
        fontFamily = Mono, fontWeight = FontWeight.Normal,
        fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp,
    ),
)

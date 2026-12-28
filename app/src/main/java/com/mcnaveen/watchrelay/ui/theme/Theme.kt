package com.mcnaveen.watchrelay.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.mcnaveen.watchrelay.R

// Controls are ink on paper. Colour means state only: `secondary` = live link, `error` = failure.
private val LightColors = lightColorScheme(
    primary = Color(0xFF191B18),
    onPrimary = Color(0xFFF4F5F2),
    secondary = Color(0xFF1B7F46),
    onSecondary = Color(0xFFF4F5F2),
    background = Color(0xFFF4F5F2),
    onBackground = Color(0xFF191B18),
    surface = Color(0xFFF4F5F2),
    onSurface = Color(0xFF191B18),
    surfaceVariant = Color(0xFFE7E9E3),
    onSurfaceVariant = Color(0xFF5E625A),
    surfaceContainerHigh = Color(0xFFFBFCFA),
    surfaceContainerHighest = Color(0xFFE7E9E3),
    outline = Color(0xFF80847B),
    outlineVariant = Color(0xFFD9DCD5),
    error = Color(0xFFB3361F),
    onError = Color(0xFFF4F5F2),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFECEDE8),
    onPrimary = Color(0xFF121311),
    secondary = Color(0xFF5CCB86),
    onSecondary = Color(0xFF121311),
    background = Color(0xFF121311),
    onBackground = Color(0xFFECEDE8),
    surface = Color(0xFF121311),
    onSurface = Color(0xFFECEDE8),
    surfaceVariant = Color(0xFF20221F),
    onSurfaceVariant = Color(0xFF9EA198),
    surfaceContainerHigh = Color(0xFF20221F),
    surfaceContainerHighest = Color(0xFF20221F),
    outline = Color(0xFF747870),
    outlineVariant = Color(0xFF2C2F2A),
    error = Color(0xFFFF8A73),
    onError = Color(0xFF121311),
)

@OptIn(ExperimentalTextApi::class)
private fun grotesk(weight: FontWeight) = Font(
    resId = R.font.schibsted_grotesk,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

private val Grotesk = FontFamily(
    grotesk(FontWeight.Normal),
    grotesk(FontWeight.Medium),
    grotesk(FontWeight.SemiBold),
)

// Two sizes only. Hierarchy comes from weight and grey, not from more sizes.
private val Display = TextStyle(
    fontFamily = Grotesk,
    fontSize = 28.sp,
    lineHeight = 34.sp,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-0.5).sp,
)
private val Body = TextStyle(fontFamily = Grotesk, fontSize = 16.sp, lineHeight = 23.sp)
private val BodyStrong = Body.copy(fontWeight = FontWeight.SemiBold)

private val AppTypography = Typography(
    displayLarge = Display,
    displayMedium = Display,
    displaySmall = Display,
    headlineLarge = Display,
    headlineMedium = Display,
    headlineSmall = BodyStrong,
    titleLarge = BodyStrong,
    titleMedium = BodyStrong,
    titleSmall = BodyStrong,
    bodyLarge = Body,
    bodyMedium = Body,
    bodySmall = Body,
    labelLarge = BodyStrong,
    labelMedium = Body,
    labelSmall = Body,
)

@Composable
fun WatchRelayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}

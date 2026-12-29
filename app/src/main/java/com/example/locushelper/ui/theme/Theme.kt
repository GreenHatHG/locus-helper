package com.example.locushelper.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Colors beyond the Material scheme: canvas, semantic warning/success, selected states. */
@Immutable
data class LocusExtendedColors(
    val canvas: Color,
    val card: Color,
    val cardSelected: Color,
    val border: Color,
    val borderSelected: Color,
    val divider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val primarySoft: Color,
    val warningBg: Color,
    val warningFg: Color,
    val warningBorder: Color,
    val successBg: Color,
    val successFg: Color,
    val dangerFg: Color,
)

private val LightExtendedColors = LocusExtendedColors(
    canvas = canvasLight,
    card = cardLight,
    cardSelected = cardSelectedLight,
    border = borderLight,
    borderSelected = borderSelectedLight,
    divider = dividerLight,
    textPrimary = textPrimaryLight,
    textSecondary = textSecondaryLight,
    textTertiary = textTertiaryLight,
    primarySoft = primarySoftLight,
    warningBg = warningBgLight,
    warningFg = warningFgLight,
    warningBorder = warningBorderLight,
    successBg = successBgLight,
    successFg = successFgLight,
    dangerFg = dangerFgLight,
)

private val DarkExtendedColors = LocusExtendedColors(
    canvas = canvasDark,
    card = cardDark,
    cardSelected = cardSelectedDark,
    border = borderDark,
    borderSelected = borderSelectedDark,
    divider = dividerDark,
    textPrimary = textPrimaryDark,
    textSecondary = textSecondaryDark,
    textTertiary = textTertiaryDark,
    primarySoft = primarySoftDark,
    warningBg = warningBgDark,
    warningFg = warningFgDark,
    warningBorder = warningBorderDark,
    successBg = successBgDark,
    successFg = successFgDark,
    dangerFg = dangerFgDark,
)

val LocalLocusColors = staticCompositionLocalOf { LightExtendedColors }

object LocusTheme {
    val colors: LocusExtendedColors
        @Composable get() = LocalLocusColors.current
}

private val LightColors = lightColorScheme(
    primary = primaryLight,
    onPrimary = onPrimaryLight,
    primaryContainer = primaryContainerLight,
    onPrimaryContainer = onPrimaryContainerLight,
    secondary = secondaryLight,
    onSecondary = onSecondaryLight,
    secondaryContainer = secondaryContainerLight,
    onSecondaryContainer = onSecondaryContainerLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    background = backgroundLight,
    onBackground = onBackgroundLight,
    surface = surfaceLight,
    onSurface = onSurfaceLight,
    surfaceVariant = surfaceVariantLight,
    onSurfaceVariant = onSurfaceVariantLight,
    outline = outlineLight,
    outlineVariant = outlineVariantLight,
)

private val DarkColors = darkColorScheme(
    primary = primaryDark,
    onPrimary = onPrimaryDark,
    primaryContainer = primaryContainerDark,
    onPrimaryContainer = onPrimaryContainerDark,
    secondary = secondaryDark,
    onSecondary = onSecondaryDark,
    secondaryContainer = secondaryContainerDark,
    onSecondaryContainer = onSecondaryContainerDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    background = backgroundDark,
    onBackground = onBackgroundDark,
    surface = surfaceDark,
    onSurface = onSurfaceDark,
    surfaceVariant = surfaceVariantDark,
    onSurfaceVariant = onSurfaceVariantDark,
    outline = outlineDark,
    outlineVariant = outlineVariantDark,
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/**
 * Fixed brand palette (alpine teal), no wallpaper-derived dynamic color — the design
 * relies on the extended palette matching the Material scheme in both light and dark.
 */
@Composable
fun LocusHelperTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val extended = if (darkTheme) DarkExtendedColors else LightExtendedColors
    val colorScheme = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(LocalLocusColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

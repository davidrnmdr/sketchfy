package com.sketchfy.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.sketchfy.domain.model.BuiltInThemes
import com.sketchfy.domain.model.SketchfyThemeDefinition

/**
 * Exact 26-color Catppuccin Mocha palette used across Sketchfy's dark-mode-only UI.
 */
object CatppuccinMocha {
    val Rosewater = Color(0xFFF5E0DC)
    val Flamingo = Color(0xFFF2CDCD)
    val Pink = Color(0xFFF5C2E7)
    val Mauve = Color(0xFFCBA6F7)
    val Red = Color(0xFFF38BA8)
    val Maroon = Color(0xFFEBA0AC)
    val Peach = Color(0xFFFAB387)
    val Yellow = Color(0xFFF9E2AF)
    val Green = Color(0xFFA6E3A1)
    val Teal = Color(0xFF94E2D5)
    val Sky = Color(0xFF89DCEB)
    val Sapphire = Color(0xFF74C7EC)
    val Blue = Color(0xFF89B4FA)
    val Lavender = Color(0xFFB4BEFE)

    val Text = Color(0xFFCDD6F4)
    val Subtext1 = Color(0xFFBAC2DE)
    val Subtext0 = Color(0xFFA6ADC8)
    val Overlay2 = Color(0xFF9399B2)
    val Overlay1 = Color(0xFF7F849C)
    val Overlay0 = Color(0xFF6C7086)
    val Surface2 = Color(0xFF585B70)
    val Surface1 = Color(0xFF45475A)
    val Surface0 = Color(0xFF313244)
    val Base = Color(0xFF1E1E2E)
    val Mantle = Color(0xFF181825)
    val Crust = Color(0xFF11111B)
}

val SketchfyDarkColorScheme: ColorScheme = darkColorScheme(
    primary = CatppuccinMocha.Mauve,
    onPrimary = CatppuccinMocha.Crust,
    primaryContainer = CatppuccinMocha.Surface1,
    onPrimaryContainer = CatppuccinMocha.Lavender,
    secondary = CatppuccinMocha.Lavender,
    onSecondary = CatppuccinMocha.Crust,
    secondaryContainer = CatppuccinMocha.Surface0,
    onSecondaryContainer = CatppuccinMocha.Text,
    tertiary = CatppuccinMocha.Blue,
    onTertiary = CatppuccinMocha.Crust,
    tertiaryContainer = CatppuccinMocha.Surface0,
    onTertiaryContainer = CatppuccinMocha.Sky,
    background = CatppuccinMocha.Base,
    onBackground = CatppuccinMocha.Text,
    surface = CatppuccinMocha.Base,
    onSurface = CatppuccinMocha.Text,
    surfaceVariant = CatppuccinMocha.Mantle,
    onSurfaceVariant = CatppuccinMocha.Subtext0,
    surfaceContainerLowest = CatppuccinMocha.Crust,
    surfaceContainerLow = CatppuccinMocha.Mantle,
    surfaceContainer = CatppuccinMocha.Surface0,
    surfaceContainerHigh = CatppuccinMocha.Surface1,
    surfaceContainerHighest = CatppuccinMocha.Surface2,
    outline = CatppuccinMocha.Surface2,
    outlineVariant = CatppuccinMocha.Surface1,
    error = CatppuccinMocha.Red,
    onError = CatppuccinMocha.Crust,
    errorContainer = CatppuccinMocha.Surface1,
    onErrorContainer = CatppuccinMocha.Red,
    scrim = CatppuccinMocha.Crust,
)

val LocalSketchfyColors: ProvidableCompositionLocal<SketchfyColors> =
    staticCompositionLocalOf { BuiltInThemes.CatppuccinMocha.toComposeColors() }

object SketchfyTheme {
    val colors: SketchfyColors
        @Composable
        @ReadOnlyComposable
        get() = LocalSketchfyColors.current
}

@Composable
fun SketchfyTheme(
    theme: SketchfyThemeDefinition = BuiltInThemes.CatppuccinMocha,
    content: @Composable () -> Unit,
) {
    val colors = remember(theme.palette, theme.isDark) { theme.toComposeColors() }
    val colorScheme = remember(colors) { colors.toMaterialColorScheme() }
    CompositionLocalProvider(LocalSketchfyColors provides colors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}

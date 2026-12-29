package com.sketchfy.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.sketchfy.domain.model.BuiltInThemes
import com.sketchfy.domain.model.SketchfyThemeDefinition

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

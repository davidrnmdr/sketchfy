package com.sketchify.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.SketchifyThemeDefinition

val LocalSketchifyColors: ProvidableCompositionLocal<SketchifyColors> =
    staticCompositionLocalOf { BuiltInThemes.CatppuccinMocha.toComposeColors() }

object SketchifyTheme {
    val colors: SketchifyColors
        @Composable
        @ReadOnlyComposable
        get() = LocalSketchifyColors.current
}

@Composable
fun SketchifyTheme(
    theme: SketchifyThemeDefinition = BuiltInThemes.CatppuccinMocha,
    content: @Composable () -> Unit,
) {
    val colors = remember(theme.palette, theme.isDark) { theme.toComposeColors() }
    val colorScheme = remember(colors) { colors.toMaterialColorScheme() }
    CompositionLocalProvider(LocalSketchifyColors provides colors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}

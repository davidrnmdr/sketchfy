package com.sketchify.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.sketchify.domain.model.InkColorRole
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.ThemePalette

@Immutable
data class SketchifyColors(
    val backdrop: Color,
    val panel: Color,
    val background: Color,
    val surface0: Color,
    val surface1: Color,
    val surface2: Color,
    val overlay0: Color,
    val overlay1: Color,
    val overlay2: Color,
    val text: Color,
    val subtext1: Color,
    val subtext0: Color,
    val primary: Color,
    val secondary: Color,
    val blue: Color,
    val sky: Color,
    val teal: Color,
    val success: Color,
    val warning: Color,
    val warm: Color,
    val pink: Color,
    val danger: Color,
    val isDark: Boolean,
) {
    fun colorFor(role: InkColorRole): Color = when (role) {
        InkColorRole.TEXT -> text
        InkColorRole.SKY -> sky
        InkColorRole.PRIMARY -> primary
        InkColorRole.WARM -> warm
        InkColorRole.SUCCESS -> success
        InkColorRole.DANGER -> danger
        InkColorRole.WARNING -> warning
        InkColorRole.PINK -> pink
        InkColorRole.TEAL -> teal
    }

    fun toMaterialColorScheme(): ColorScheme = if (isDark) {
        darkColorScheme(
            primary = primary,
            onPrimary = backdrop,
            primaryContainer = surface1,
            onPrimaryContainer = secondary,
            secondary = secondary,
            onSecondary = backdrop,
            secondaryContainer = surface0,
            onSecondaryContainer = text,
            tertiary = blue,
            onTertiary = backdrop,
            tertiaryContainer = surface0,
            onTertiaryContainer = sky,
            background = background,
            onBackground = text,
            surface = background,
            onSurface = text,
            surfaceVariant = panel,
            onSurfaceVariant = subtext0,
            surfaceContainerLowest = backdrop,
            surfaceContainerLow = panel,
            surfaceContainer = surface0,
            surfaceContainerHigh = surface1,
            surfaceContainerHighest = surface2,
            outline = surface2,
            outlineVariant = surface1,
            error = danger,
            onError = backdrop,
            errorContainer = surface1,
            onErrorContainer = danger,
            scrim = backdrop,
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = background,
            primaryContainer = surface1,
            onPrimaryContainer = primary,
            secondary = secondary,
            onSecondary = background,
            secondaryContainer = surface0,
            onSecondaryContainer = text,
            tertiary = blue,
            onTertiary = background,
            tertiaryContainer = surface0,
            onTertiaryContainer = blue,
            background = background,
            onBackground = text,
            surface = background,
            onSurface = text,
            surfaceVariant = panel,
            onSurfaceVariant = subtext0,
            surfaceContainerLowest = background,
            surfaceContainerLow = panel,
            surfaceContainer = surface0,
            surfaceContainerHigh = surface1,
            surfaceContainerHighest = surface2,
            outline = surface2,
            outlineVariant = surface1,
            error = danger,
            onError = background,
            errorContainer = surface1,
            onErrorContainer = danger,
            scrim = text,
        )
    }
}

fun ThemePalette.toComposeColors(isDark: Boolean): SketchifyColors = SketchifyColors(
    backdrop = Color(backdrop),
    panel = Color(panel),
    background = Color(background),
    surface0 = Color(surface0),
    surface1 = Color(surface1),
    surface2 = Color(surface2),
    overlay0 = Color(overlay0),
    overlay1 = Color(overlay1),
    overlay2 = Color(overlay2),
    text = Color(text),
    subtext1 = Color(subtext1),
    subtext0 = Color(subtext0),
    primary = Color(primary),
    secondary = Color(secondary),
    blue = Color(blue),
    sky = Color(sky),
    teal = Color(teal),
    success = Color(success),
    warning = Color(warning),
    warm = Color(warm),
    pink = Color(pink),
    danger = Color(danger),
    isDark = isDark,
)

fun SketchifyThemeDefinition.toComposeColors(): SketchifyColors =
    palette.toComposeColors(isDark)

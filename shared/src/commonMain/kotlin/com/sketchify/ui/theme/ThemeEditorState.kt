package com.sketchify.ui.theme

import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.ThemeColorSlot
import com.sketchify.domain.model.ThemeId
import com.sketchify.domain.model.ThemeJsonCodec
import com.sketchify.domain.model.ThemePalette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_THEME_NAME_LENGTH = 60
private val OPAQUE_ALPHA_MASK = 0xFF000000L.toInt()

data class HsvColor(
    val hue: Float,
    val saturation: Float,
    val value: Float,
)

fun argbToHsv(argb: Int): HsvColor {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f

    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC

    val rawHue = when {
        delta == 0f -> 0f
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    val hue = if (!rawHue.isFinite()) {
        0f
    } else {
        (((rawHue % 360f) + 360f) % 360f).coerceIn(0f, 360f)
    }
    val saturation = if (maxC == 0f) 0f else (delta / maxC).coerceIn(0f, 1f)
    val value = maxC.coerceIn(0f, 1f)

    return HsvColor(hue = hue, saturation = saturation, value = value)
}

fun hsvToArgb(hsv: HsvColor): Int {
    val h = if (hsv.hue.isFinite()) ((hsv.hue % 360f) + 360f) % 360f else 0f
    val s = if (hsv.saturation.isFinite()) hsv.saturation.coerceIn(0f, 1f) else 0f
    val v = if (hsv.value.isFinite()) hsv.value.coerceIn(0f, 1f) else 0f

    val chroma = v * s
    val sector = h / 60f
    val secondary = chroma * (1f - abs((sector % 2f) - 1f))
    val match = v - chroma

    val (rPrime, gPrime, bPrime) = when {
        sector < 1f -> Triple(chroma, secondary, 0f)
        sector < 2f -> Triple(secondary, chroma, 0f)
        sector < 3f -> Triple(0f, chroma, secondary)
        sector < 4f -> Triple(0f, secondary, chroma)
        sector < 5f -> Triple(secondary, 0f, chroma)
        else -> Triple(chroma, 0f, secondary)
    }

    val r = ((rPrime + match) * 255f).roundToInt().coerceIn(0, 255)
    val g = ((gPrime + match) * 255f).roundToInt().coerceIn(0, 255)
    val b = ((bPrime + match) * 255f).roundToInt().coerceIn(0, 255)

    return OPAQUE_ALPHA_MASK or (r shl 16) or (g shl 8) or b
}

data class ThemeEditorDraft(
    val editingId: ThemeId?,
    val name: String,
    val isDark: Boolean,
    val palette: ThemePalette,
    val hexInputs: Map<ThemeColorSlot, String>,
    val expandedSlot: ThemeColorSlot? = null,
) {
    fun withName(newName: String): ThemeEditorDraft = copy(name = newName)

    fun withIsDark(dark: Boolean): ThemeEditorDraft = copy(isDark = dark)

    fun withHexInput(slot: ThemeColorSlot, raw: String): ThemeEditorDraft {
        val parsed = ThemeJsonCodec.parseHexArgb(raw)
        return copy(
            palette = if (parsed != null) slot.withColor(palette, parsed) else palette,
            hexInputs = hexInputs + (slot to raw),
        )
    }

    fun withHsv(slot: ThemeColorSlot, hsv: HsvColor): ThemeEditorDraft {
        val argb = hsvToArgb(hsv)
        return copy(
            palette = slot.withColor(palette, argb),
            hexInputs = hexInputs + (slot to ThemeJsonCodec.formatHexRgb(argb)),
        )
    }

    fun toggleExpanded(slot: ThemeColorSlot): ThemeEditorDraft = copy(
        expandedSlot = if (expandedSlot == slot) null else slot,
    )

    fun invalidSlots(): Set<ThemeColorSlot> =
        ThemeColorSlot.entries.filterTo(linkedSetOf()) { slot ->
            ThemeJsonCodec.parseHexArgb(hexInputs[slot].orEmpty()) == null
        }

    fun canSave(): Boolean =
        name.trim().length in 1..MAX_THEME_NAME_LENGTH && invalidSlots().isEmpty()

    fun toDefinition(
        newId: () -> ThemeId = ThemeId::new,
        nowEpochMs: Long = 0L,
    ): Result<SketchifyThemeDefinition> {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Theme name cannot be blank"))
        }
        if (trimmedName.length > MAX_THEME_NAME_LENGTH) {
            return Result.failure(
                IllegalArgumentException("Theme name exceeds $MAX_THEME_NAME_LENGTH characters"),
            )
        }
        val invalid = invalidSlots()
        if (invalid.isNotEmpty()) {
            val labels = invalid.joinToString(", ") { it.label }
            return Result.failure(IllegalArgumentException("Invalid hex color for: $labels"))
        }
        return Result.success(
            SketchifyThemeDefinition(
                id = editingId ?: newId(),
                name = trimmedName,
                isDark = isDark,
                palette = palette,
                isBuiltIn = false,
                updatedAtEpochMs = nowEpochMs,
                deletedAtEpochMs = null,
            ),
        )
    }

    companion object {
        fun fromTemplate(
            source: SketchifyThemeDefinition,
            newName: String,
        ): ThemeEditorDraft = ThemeEditorDraft(
            editingId = null,
            name = newName,
            isDark = source.isDark,
            palette = source.palette,
            hexInputs = hexMapFor(source.palette),
        )

        fun fromExisting(theme: SketchifyThemeDefinition): ThemeEditorDraft {
            require(!theme.isBuiltIn && !BuiltInThemes.isBuiltInId(theme.id)) {
                "Built-in Themes cannot be edited directly"
            }
            return ThemeEditorDraft(
                editingId = theme.id,
                name = theme.name,
                isDark = theme.isDark,
                palette = theme.palette,
                hexInputs = hexMapFor(theme.palette),
            )
        }

        private fun hexMapFor(palette: ThemePalette): Map<ThemeColorSlot, String> =
            ThemeColorSlot.entries.associateWith { slot ->
                ThemeJsonCodec.formatHexRgb(slot.read(palette))
            }
    }
}

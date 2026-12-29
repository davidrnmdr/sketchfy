package com.sketchify.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.jvm.JvmInline
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable
@JvmInline
value class ThemeId(val value: String) {
    companion object {
        val CATPPUCCIN_MOCHA = ThemeId("catppuccin-mocha")
        val DEFAULT_DARK = ThemeId("default-dark")
        val DEFAULT_LIGHT = ThemeId("default-light")

        @OptIn(ExperimentalUuidApi::class)
        fun new(): ThemeId = ThemeId(Uuid.random().toString())
    }
}

@Serializable
enum class InkColorRole {
    TEXT,
    SKY,
    PRIMARY,
    WARM,
    SUCCESS,
    DANGER,
    WARNING,
    PINK,
    TEAL,
}

enum class ThemeSlotGroup {
    SURFACES,
    TEXT,
    ACCENTS,
}

@Serializable
data class ThemePalette(
    val backdrop: Int,
    val panel: Int,
    val background: Int,
    val surface0: Int,
    val surface1: Int,
    val surface2: Int,
    val overlay0: Int,
    val overlay1: Int,
    val overlay2: Int,
    val text: Int,
    val subtext1: Int,
    val subtext0: Int,
    val primary: Int,
    val secondary: Int,
    val blue: Int,
    val sky: Int,
    val teal: Int,
    val success: Int,
    val warning: Int,
    val warm: Int,
    val pink: Int,
    val danger: Int,
) {
    fun argbFor(role: InkColorRole): Int = when (role) {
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
}

enum class ThemeColorSlot(
    val key: String,
    val label: String,
    val group: ThemeSlotGroup,
    val hint: String,
) {
    BACKDROP("backdrop", "Backdrop", ThemeSlotGroup.SURFACES, "Outer frame, scrims, and deep contrast ink on accents"),
    PANEL("panel", "Panel", ThemeSlotGroup.SURFACES, "Sidebars, toolbars, modal panels, and paper frame"),
    BACKGROUND("background", "Background", ThemeSlotGroup.SURFACES, "Main Note canvas and editor page background"),
    SURFACE_0("surface0", "Surface 0", ThemeSlotGroup.SURFACES, "Cards, Code Blocks, inputs, and subtle containers"),
    SURFACE_1("surface1", "Surface 1", ThemeSlotGroup.SURFACES, "Raised controls, selected rows, and hairline dividers"),
    SURFACE_2("surface2", "Surface 2", ThemeSlotGroup.SURFACES, "Borders, outlines, and prominent control frames"),
    OVERLAY_0("overlay0", "Overlay 0", ThemeSlotGroup.SURFACES, "Muted placeholders, faint guides, and disabled icons"),
    OVERLAY_1("overlay1", "Overlay 1", ThemeSlotGroup.SURFACES, "Secondary icons, subtle metadata, and grid accents"),
    OVERLAY_2("overlay2", "Overlay 2", ThemeSlotGroup.SURFACES, "Tertiary labels, code punctuation, and Graph links"),

    TEXT("text", "Text", ThemeSlotGroup.TEXT, "Primary body text and default Ink Stroke color"),
    SUBTEXT_1("subtext1", "Subtext 1", ThemeSlotGroup.TEXT, "Secondary body text, metadata, and labels"),
    SUBTEXT_0("subtext0", "Subtext 0", ThemeSlotGroup.TEXT, "Captions, hints, and muted sidebar text"),

    PRIMARY("primary", "Primary", ThemeSlotGroup.ACCENTS, "Primary buttons, active indicators, and focus rings"),
    SECONDARY("secondary", "Secondary", ThemeSlotGroup.ACCENTS, "Secondary accents, links, and active containers"),
    BLUE("blue", "Blue", ThemeSlotGroup.ACCENTS, "Tertiary accent, Code Block keywords, and info states"),
    SKY("sky", "Sky", ThemeSlotGroup.ACCENTS, "Highlights, cool Ink Strokes, and Graph accents"),
    TEAL("teal", "Teal", ThemeSlotGroup.ACCENTS, "Inline math accents, teal Ink Strokes, and Graph nodes"),
    SUCCESS("success", "Success", ThemeSlotGroup.ACCENTS, "Confirmation states, saved badges, and green Ink Strokes"),
    WARNING("warning", "Warning", ThemeSlotGroup.ACCENTS, "Warnings, highlighter accents, and yellow Ink Strokes"),
    WARM("warm", "Warm", ThemeSlotGroup.ACCENTS, "Warm highlights, numbers in Code Blocks, and Ink Strokes"),
    PINK("pink", "Pink", ThemeSlotGroup.ACCENTS, "Pink accents, tags, and Ink Strokes"),
    DANGER("danger", "Danger", ThemeSlotGroup.ACCENTS, "Errors, destructive actions, and red Ink Strokes"),
    ;

    fun read(palette: ThemePalette): Int = when (this) {
        BACKDROP -> palette.backdrop
        PANEL -> palette.panel
        BACKGROUND -> palette.background
        SURFACE_0 -> palette.surface0
        SURFACE_1 -> palette.surface1
        SURFACE_2 -> palette.surface2
        OVERLAY_0 -> palette.overlay0
        OVERLAY_1 -> palette.overlay1
        OVERLAY_2 -> palette.overlay2
        TEXT -> palette.text
        SUBTEXT_1 -> palette.subtext1
        SUBTEXT_0 -> palette.subtext0
        PRIMARY -> palette.primary
        SECONDARY -> palette.secondary
        BLUE -> palette.blue
        SKY -> palette.sky
        TEAL -> palette.teal
        SUCCESS -> palette.success
        WARNING -> palette.warning
        WARM -> palette.warm
        PINK -> palette.pink
        DANGER -> palette.danger
    }

    fun withColor(palette: ThemePalette, argb: Int): ThemePalette = when (this) {
        BACKDROP -> palette.copy(backdrop = argb)
        PANEL -> palette.copy(panel = argb)
        BACKGROUND -> palette.copy(background = argb)
        SURFACE_0 -> palette.copy(surface0 = argb)
        SURFACE_1 -> palette.copy(surface1 = argb)
        SURFACE_2 -> palette.copy(surface2 = argb)
        OVERLAY_0 -> palette.copy(overlay0 = argb)
        OVERLAY_1 -> palette.copy(overlay1 = argb)
        OVERLAY_2 -> palette.copy(overlay2 = argb)
        TEXT -> palette.copy(text = argb)
        SUBTEXT_1 -> palette.copy(subtext1 = argb)
        SUBTEXT_0 -> palette.copy(subtext0 = argb)
        PRIMARY -> palette.copy(primary = argb)
        SECONDARY -> palette.copy(secondary = argb)
        BLUE -> palette.copy(blue = argb)
        SKY -> palette.copy(sky = argb)
        TEAL -> palette.copy(teal = argb)
        SUCCESS -> palette.copy(success = argb)
        WARNING -> palette.copy(warning = argb)
        WARM -> palette.copy(warm = argb)
        PINK -> palette.copy(pink = argb)
        DANGER -> palette.copy(danger = argb)
    }
}

@Serializable
data class SketchifyThemeDefinition(
    val id: ThemeId,
    val name: String,
    val isDark: Boolean,
    val palette: ThemePalette,
    val isBuiltIn: Boolean = false,
    val updatedAtEpochMs: Long = 0L,
    val deletedAtEpochMs: Long? = null,
)

object BuiltInThemes {
    val CatppuccinMocha = SketchifyThemeDefinition(
        id = ThemeId.CATPPUCCIN_MOCHA,
        name = "Catppuccin Mocha",
        isDark = true,
        isBuiltIn = true,
        palette = ThemePalette(
            backdrop = 0xFF11111BL.toInt(),
            panel = 0xFF181825L.toInt(),
            background = 0xFF1E1E2EL.toInt(),
            surface0 = 0xFF313244L.toInt(),
            surface1 = 0xFF45475AL.toInt(),
            surface2 = 0xFF585B70L.toInt(),
            overlay0 = 0xFF6C7086L.toInt(),
            overlay1 = 0xFF7F849CL.toInt(),
            overlay2 = 0xFF9399B2L.toInt(),
            text = 0xFFCDD6F4L.toInt(),
            subtext1 = 0xFFBAC2DEL.toInt(),
            subtext0 = 0xFFA6ADC8L.toInt(),
            primary = 0xFFCBA6F7L.toInt(),
            secondary = 0xFFB4BEFEL.toInt(),
            blue = 0xFF89B4FAL.toInt(),
            sky = 0xFF89DCEBL.toInt(),
            teal = 0xFF94E2D5L.toInt(),
            success = 0xFFA6E3A1L.toInt(),
            warning = 0xFFF9E2AFL.toInt(),
            warm = 0xFFFAB387L.toInt(),
            pink = 0xFFF5C2E7L.toInt(),
            danger = 0xFFF38BA8L.toInt(),
        ),
    )

    val DefaultDark = SketchifyThemeDefinition(
        id = ThemeId.DEFAULT_DARK,
        name = "Default Dark",
        isDark = true,
        isBuiltIn = true,
        palette = ThemePalette(
            backdrop = 0xFF0E0F12L.toInt(),
            panel = 0xFF14161AL.toInt(),
            background = 0xFF1A1C22L.toInt(),
            surface0 = 0xFF242730L.toInt(),
            surface1 = 0xFF2F3340L.toInt(),
            surface2 = 0xFF3D4252L.toInt(),
            overlay0 = 0xFF5A6072L.toInt(),
            overlay1 = 0xFF767D92L.toInt(),
            overlay2 = 0xFF9299ADL.toInt(),
            text = 0xFFE6E9F0L.toInt(),
            subtext1 = 0xFFC7CDD9L.toInt(),
            subtext0 = 0xFF9FA7B8L.toInt(),
            primary = 0xFF5B9BFFL.toInt(),
            secondary = 0xFF8AB4FFL.toInt(),
            blue = 0xFF4F94F9L.toInt(),
            sky = 0xFF56C2E6L.toInt(),
            teal = 0xFF3EC4B0L.toInt(),
            success = 0xFF57C983L.toInt(),
            warning = 0xFFE6B84CL.toInt(),
            warm = 0xFFE8935AL.toInt(),
            pink = 0xFFE27BB6L.toInt(),
            danger = 0xFFEE6B7BL.toInt(),
        ),
    )

    val DefaultLight = SketchifyThemeDefinition(
        id = ThemeId.DEFAULT_LIGHT,
        name = "Default Light",
        isDark = false,
        isBuiltIn = true,
        palette = ThemePalette(
            backdrop = 0xFFE5E8EEL.toInt(),
            panel = 0xFFF6F7FAL.toInt(),
            background = 0xFFFFFFFFL.toInt(),
            surface0 = 0xFFEBEEF4L.toInt(),
            surface1 = 0xFFDCE1EBL.toInt(),
            surface2 = 0xFFC5CCD9L.toInt(),
            overlay0 = 0xFF8A93A5L.toInt(),
            overlay1 = 0xFF6B7487L.toInt(),
            overlay2 = 0xFF555E70L.toInt(),
            text = 0xFF1B1F2AL.toInt(),
            subtext1 = 0xFF384052L.toInt(),
            subtext0 = 0xFF5A6376L.toInt(),
            primary = 0xFF2563EBL.toInt(),
            secondary = 0xFF4F46E5L.toInt(),
            blue = 0xFF1D4ED8L.toInt(),
            sky = 0xFF0284C7L.toInt(),
            teal = 0xFF0D9488L.toInt(),
            success = 0xFF15803DL.toInt(),
            warning = 0xFFB45309L.toInt(),
            warm = 0xFFC2410CL.toInt(),
            pink = 0xFFBE185DL.toInt(),
            danger = 0xFFDC2626L.toInt(),
        ),
    )

    val all: List<SketchifyThemeDefinition> = listOf(CatppuccinMocha, DefaultDark, DefaultLight)

    fun byId(id: ThemeId): SketchifyThemeDefinition? = all.firstOrNull { it.id == id }

    fun isBuiltInId(id: ThemeId): Boolean = all.any { it.id == id }
}

object ThemeJsonCodec {
    private const val TRANSFER_VERSION = 1
    private const val MAX_JSON_BYTES = 64 * 1024
    private const val MAX_NAME_LENGTH = 60
    private val OPAQUE_ALPHA_MASK = 0xFF000000L.toInt()
    private val prettyJson = Json { prettyPrint = true }

    fun formatHexRgb(argb: Int): String =
        "#" + (argb and 0x00FFFFFF).toString(16).padStart(6, '0')

    fun parseHexArgb(raw: String): Int? {
        val hex = raw.trim().removePrefix("#")
        if (hex.length != 6 || hex.any { !it.isHexDigit() }) return null
        return OPAQUE_ALPHA_MASK or hex.toInt(16)
    }

    fun encodeForTransfer(theme: SketchifyThemeDefinition): String {
        val payload = buildJsonObject {
            put("version", TRANSFER_VERSION)
            put("name", theme.name)
            put("isDark", theme.isDark)
            putJsonObject("colors") {
                for (slot in ThemeColorSlot.entries) {
                    put(slot.key, formatHexRgb(slot.read(theme.palette)))
                }
            }
        }
        return prettyJson.encodeToString(JsonObject.serializer(), payload)
    }

    fun decodeFromTransfer(
        rawJson: String,
        newId: () -> ThemeId = ThemeId::new,
        nowEpochMs: Long = 0L,
    ): Result<SketchifyThemeDefinition> {
        if (rawJson.encodeToByteArray().size > MAX_JSON_BYTES) {
            return Result.failure(IllegalArgumentException("Theme JSON exceeds maximum size of 64 KiB"))
        }
        val root = try {
            SketchifyJson.parseToJsonElement(rawJson) as? JsonObject
                ?: return Result.failure(IllegalArgumentException("Theme JSON root must be an object"))
        } catch (e: SerializationException) {
            return Result.failure(IllegalArgumentException("Malformed Theme JSON: ${e.message}", e))
        } catch (e: IllegalArgumentException) {
            return Result.failure(IllegalArgumentException("Malformed Theme JSON: ${e.message}", e))
        }

        if (root.containsKey("version")) {
            val version = root["version"] as? JsonPrimitive
            if (version == null || version.isString || version.intOrNull != TRANSFER_VERSION) {
                return Result.failure(IllegalArgumentException("Unsupported Theme JSON version"))
            }
        }

        val namePrimitive = root["name"] as? JsonPrimitive
        if (namePrimitive == null || !namePrimitive.isString) {
            return Result.failure(IllegalArgumentException("Missing or invalid 'name' field"))
        }
        val name = namePrimitive.content.trim()
        if (name.isEmpty()) {
            return Result.failure(IllegalArgumentException("Theme 'name' cannot be blank"))
        }
        if (name.length > MAX_NAME_LENGTH) {
            return Result.failure(IllegalArgumentException("Theme 'name' exceeds $MAX_NAME_LENGTH characters"))
        }

        val isDarkPrimitive = root["isDark"] as? JsonPrimitive
        val isDark = if (isDarkPrimitive != null && !isDarkPrimitive.isString) {
            isDarkPrimitive.booleanOrNull
        } else {
            null
        } ?: return Result.failure(IllegalArgumentException("Missing or invalid boolean 'isDark' field"))

        val colors = root["colors"] as? JsonObject
            ?: return Result.failure(IllegalArgumentException("Missing or invalid 'colors' object"))

        var palette = BuiltInThemes.DefaultDark.palette
        for (slot in ThemeColorSlot.entries) {
            val colorPrimitive = colors[slot.key] as? JsonPrimitive
            if (colorPrimitive == null || !colorPrimitive.isString) {
                return Result.failure(IllegalArgumentException("Missing color slot '${slot.key}'"))
            }
            val parsed = parseHexArgb(colorPrimitive.content)
                ?: return Result.failure(
                    IllegalArgumentException("Invalid hex color for slot '${slot.key}': '${colorPrimitive.content}'"),
                )
            palette = slot.withColor(palette, parsed)
        }

        // Never trust incoming IDs or built-in flags from transfer JSON.
        return Result.success(
            SketchifyThemeDefinition(
                id = newId(),
                name = name,
                isDark = isDark,
                palette = palette,
                isBuiltIn = false,
                updatedAtEpochMs = nowEpochMs,
                deletedAtEpochMs = null,
            ),
        )
    }

    private fun Char.isHexDigit(): Boolean =
        this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}

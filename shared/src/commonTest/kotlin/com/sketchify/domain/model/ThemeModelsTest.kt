package com.sketchify.domain.model

import androidx.compose.ui.graphics.Color
import com.sketchify.ui.theme.toComposeColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemeModelsTest {

    @Test
    fun catppuccinMochaMatchesExistingPaletteVerbatim() {
        val theme = BuiltInThemes.CatppuccinMocha
        assertEquals(ThemeId.CATPPUCCIN_MOCHA, theme.id)
        assertTrue(theme.isDark)
        assertTrue(theme.isBuiltIn)

        val p = theme.palette
        assertEquals(0xFF11111BL.toInt(), p.backdrop)
        assertEquals(0xFF181825L.toInt(), p.panel)
        assertEquals(0xFF1E1E2EL.toInt(), p.background)
        assertEquals(0xFF313244L.toInt(), p.surface0)
        assertEquals(0xFF45475AL.toInt(), p.surface1)
        assertEquals(0xFF585B70L.toInt(), p.surface2)
        assertEquals(0xFF6C7086L.toInt(), p.overlay0)
        assertEquals(0xFF7F849CL.toInt(), p.overlay1)
        assertEquals(0xFF9399B2L.toInt(), p.overlay2)
        assertEquals(0xFFCDD6F4L.toInt(), p.text)
        assertEquals(0xFFBAC2DEL.toInt(), p.subtext1)
        assertEquals(0xFFA6ADC8L.toInt(), p.subtext0)
        assertEquals(0xFFCBA6F7L.toInt(), p.primary)
        assertEquals(0xFFB4BEFEL.toInt(), p.secondary)
        assertEquals(0xFF89B4FAL.toInt(), p.blue)
        assertEquals(0xFF89DCEBL.toInt(), p.sky)
        assertEquals(0xFF94E2D5L.toInt(), p.teal)
        assertEquals(0xFFA6E3A1L.toInt(), p.success)
        assertEquals(0xFFF9E2AFL.toInt(), p.warning)
        assertEquals(0xFFFAB387L.toInt(), p.warm)
        assertEquals(0xFFF5C2E7L.toInt(), p.pink)
        assertEquals(0xFFF38BA8L.toInt(), p.danger)
    }

    @Test
    fun builtInDefaultDarkAndLightAreDistinctOpaqueAndMapToMaterialScheme() {
        val dark = BuiltInThemes.DefaultDark
        val light = BuiltInThemes.DefaultLight

        assertEquals(ThemeId.DEFAULT_DARK, dark.id)
        assertTrue(dark.isDark)
        assertTrue(dark.isBuiltIn)

        assertEquals(ThemeId.DEFAULT_LIGHT, light.id)
        assertFalse(light.isDark)
        assertTrue(light.isBuiltIn)

        assertNotEquals(dark.palette, light.palette)
        assertEquals(
            listOf(BuiltInThemes.CatppuccinMocha, dark, light),
            BuiltInThemes.all,
        )
        assertEquals(dark, BuiltInThemes.byId(ThemeId.DEFAULT_DARK))
        assertNull(BuiltInThemes.byId(ThemeId("missing")))
        assertTrue(BuiltInThemes.isBuiltInId(ThemeId.CATPPUCCIN_MOCHA))
        assertTrue(BuiltInThemes.isBuiltInId(ThemeId.DEFAULT_DARK))
        assertTrue(BuiltInThemes.isBuiltInId(ThemeId.DEFAULT_LIGHT))
        assertFalse(BuiltInThemes.isBuiltInId(ThemeId("custom-1")))

        for (theme in BuiltInThemes.all) {
            for (slot in ThemeColorSlot.entries) {
                val argb = slot.read(theme.palette)
                assertNotEquals(0, argb, "${theme.id.value}.${slot.key} must be non-zero")
                assertEquals(0xFF, (argb ushr 24) and 0xFF, "${theme.id.value}.${slot.key} must be opaque")
            }

            val colors = theme.toComposeColors()
            val scheme = colors.toMaterialColorScheme()
            assertEquals(Color(theme.palette.background), scheme.background)
            assertEquals(Color(theme.palette.text), scheme.onBackground)
            assertEquals(Color(theme.palette.primary), scheme.primary)
            assertEquals(theme.isDark, colors.isDark)
        }
    }

    @Test
    fun themeColorSlotCoversExact22UniqueSlotsAndRoundTripsWrites() {
        val slots = ThemeColorSlot.entries
        assertEquals(22, slots.size)
        assertEquals(9, slots.count { it.group == ThemeSlotGroup.SURFACES })
        assertEquals(3, slots.count { it.group == ThemeSlotGroup.TEXT })
        assertEquals(10, slots.count { it.group == ThemeSlotGroup.ACCENTS })
        assertEquals(22, slots.map { it.key }.toSet().size)

        val base = BuiltInThemes.CatppuccinMocha.palette
        val replacement = 0xFF123456L.toInt()
        for (slot in slots) {
            val updated = slot.withColor(base, replacement)
            assertEquals(replacement, slot.read(updated), "slot ${slot.key} should read back updated color")
            for (other in slots) {
                if (other != slot) {
                    assertEquals(other.read(base), other.read(updated), "slot ${other.key} should remain unchanged")
                }
            }
        }
    }

    @Test
    fun argbForAndColorForResolveAllNineInkColorRoles() {
        val p = BuiltInThemes.DefaultLight.palette
        val c = BuiltInThemes.DefaultLight.toComposeColors()
        val expected = mapOf(
            InkColorRole.TEXT to p.text,
            InkColorRole.SKY to p.sky,
            InkColorRole.PRIMARY to p.primary,
            InkColorRole.WARM to p.warm,
            InkColorRole.SUCCESS to p.success,
            InkColorRole.DANGER to p.danger,
            InkColorRole.WARNING to p.warning,
            InkColorRole.PINK to p.pink,
            InkColorRole.TEAL to p.teal,
        )
        assertEquals(9, InkColorRole.entries.size)
        for ((role, argb) in expected) {
            assertEquals(argb, p.argbFor(role))
            assertEquals(Color(argb), c.colorFor(role))
        }
    }

    @Test
    fun jsonCodecRoundTripsTransferFormatAndMintsCustomIdentity() {
        val source = BuiltInThemes.DefaultLight
        val encoded = ThemeJsonCodec.encodeForTransfer(source)
        val decoded = ThemeJsonCodec.decodeFromTransfer(
            rawJson = encoded,
            newId = { ThemeId("custom-1") },
            nowEpochMs = 42L,
        )

        assertTrue(decoded.isSuccess)
        val theme = decoded.getOrThrow()
        assertEquals(ThemeId("custom-1"), theme.id)
        assertFalse(theme.isBuiltIn)
        assertEquals(42L, theme.updatedAtEpochMs)
        assertNull(theme.deletedAtEpochMs)
        assertEquals(source.name, theme.name)
        assertEquals(source.isDark, theme.isDark)
        assertEquals(source.palette, theme.palette)
    }

    @Test
    fun jsonCodecFormatsAndParsesHexColors() {
        assertEquals("#1e1e2e", ThemeJsonCodec.formatHexRgb(0xFF1E1E2EL.toInt()))
        assertEquals("#000a0f", ThemeJsonCodec.formatHexRgb(0x12000A0F))

        assertEquals(0xFF1E1E2EL.toInt(), ThemeJsonCodec.parseHexArgb("#1e1e2e"))
        assertEquals(0xFF1E1E2EL.toInt(), ThemeJsonCodec.parseHexArgb("1E1E2E"))
        assertEquals(0xFFA6E3A1L.toInt(), ThemeJsonCodec.parseHexArgb(" #a6e3a1 "))

        assertNull(ThemeJsonCodec.parseHexArgb(""))
        assertNull(ThemeJsonCodec.parseHexArgb("#123"))
        assertNull(ThemeJsonCodec.parseHexArgb("#1234567"))
        assertNull(ThemeJsonCodec.parseHexArgb("#GGGGGG"))
        assertNull(ThemeJsonCodec.parseHexArgb("##123456"))
    }

    @Test
    fun jsonCodecRejectsInvalidPayloadsAndIgnoresBuiltInIds() {
        val validJson = ThemeJsonCodec.encodeForTransfer(BuiltInThemes.CatppuccinMocha)
        val validObj = Json.parseToJsonElement(validJson).jsonObject

        assertTrue(ThemeJsonCodec.decodeFromTransfer("{not-json").isFailure)

        val blankName = replaceField(validObj, "name", JsonPrimitive("   "))
        assertTrue(ThemeJsonCodec.decodeFromTransfer(blankName.toString()).isFailure)

        val overlongName = replaceField(validObj, "name", JsonPrimitive("a".repeat(61)))
        assertTrue(ThemeJsonCodec.decodeFromTransfer(overlongName.toString()).isFailure)

        val badVersion = replaceField(validObj, "version", JsonPrimitive(2))
        assertTrue(ThemeJsonCodec.decodeFromTransfer(badVersion.toString()).isFailure)

        val badPolarity = replaceField(validObj, "isDark", JsonPrimitive("true"))
        assertTrue(ThemeJsonCodec.decodeFromTransfer(badPolarity.toString()).isFailure)

        val colorsObj = validObj.getValue("colors").jsonObject
        for (slot in ThemeColorSlot.entries) {
            val missingSlot = replaceField(
                validObj,
                "colors",
                JsonObject(colorsObj.filterKeys { it != slot.key }),
            )
            val missingResult = ThemeJsonCodec.decodeFromTransfer(missingSlot.toString())
            assertTrue(missingResult.isFailure, "missing '${slot.key}' should fail")
            assertTrue(
                missingResult.exceptionOrNull()?.message.orEmpty().contains(slot.key),
                "missing '${slot.key}' error should name the slot",
            )

            val badHexSlot = replaceField(
                validObj,
                "colors",
                JsonObject(colorsObj + (slot.key to JsonPrimitive("#ZZZZZZ"))),
            )
            val badHexResult = ThemeJsonCodec.decodeFromTransfer(badHexSlot.toString())
            assertTrue(badHexResult.isFailure, "invalid hex on '${slot.key}' should fail")
            assertTrue(
                badHexResult.exceptionOrNull()?.message.orEmpty().contains(slot.key),
                "invalid hex on '${slot.key}' error should name the slot",
            )
        }

        val oversized = validJson + " ".repeat(65 * 1024)
        assertTrue(ThemeJsonCodec.decodeFromTransfer(oversized).isFailure)

        val spoofedBuiltIn = buildJsonObject {
            for ((k, v) in validObj) put(k, v)
            put("id", ThemeId.CATPPUCCIN_MOCHA.value)
            put("isBuiltIn", true)
        }
        val imported = ThemeJsonCodec.decodeFromTransfer(
            rawJson = spoofedBuiltIn.toString(),
            newId = { ThemeId("minted-custom") },
            nowEpochMs = 99L,
        ).getOrThrow()
        assertNotEquals(ThemeId.CATPPUCCIN_MOCHA, imported.id)
        assertEquals(ThemeId("minted-custom"), imported.id)
        assertFalse(imported.isBuiltIn)
        assertEquals(99L, imported.updatedAtEpochMs)
    }

    @Test
    fun themeIdNewGeneratesDistinctCustomIds() {
        val first = ThemeId.new()
        val second = ThemeId.new()
        assertNotEquals(first, second)
        assertFalse(BuiltInThemes.isBuiltInId(first))
        assertFalse(BuiltInThemes.isBuiltInId(second))
    }

    private fun replaceField(obj: JsonObject, key: String, value: kotlinx.serialization.json.JsonElement): JsonObject =
        JsonObject(obj + (key to value))
}

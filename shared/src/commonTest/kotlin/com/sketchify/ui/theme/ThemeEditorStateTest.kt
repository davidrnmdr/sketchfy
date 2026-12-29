package com.sketchify.ui.theme

import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.ThemeColorSlot
import com.sketchify.domain.model.ThemeId
import com.sketchify.domain.model.ThemeJsonCodec
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemeEditorStateTest {
    @Test
    fun hsvRoundTripMatchesWithinOnePerChannelAndHandlesAchromaticBoundaries() {
        val samples = listOf(
            0xFFFF0000L.toInt(), // Red
            0xFF00FF00L.toInt(), // Green
            0xFF0000FFL.toInt(), // Blue
            0xFFCBA6F7L.toInt(), // Catppuccin Mauve
            0xFF2563EBL.toInt(), // Default Light Blue
            0xFF000000L.toInt(), // Black
            0xFF808080L.toInt(), // Mid gray
            0xFFFFFFFFL.toInt(), // White
        )

        for (argb in samples) {
            val hsv = argbToHsv(argb)
            assertFalse(hsv.hue.isNaN(), "hue must not be NaN for ${ThemeJsonCodec.formatHexRgb(argb)}")
            assertFalse(hsv.saturation.isNaN(), "saturation must not be NaN for ${ThemeJsonCodec.formatHexRgb(argb)}")
            assertFalse(hsv.value.isNaN(), "value must not be NaN for ${ThemeJsonCodec.formatHexRgb(argb)}")
            assertTrue(hsv.hue in 0f..360f, "hue out of range: ${hsv.hue}")
            assertTrue(hsv.saturation in 0f..1f, "saturation out of range: ${hsv.saturation}")
            assertTrue(hsv.value in 0f..1f, "value out of range: ${hsv.value}")

            val roundTrip = hsvToArgb(hsv)
            assertEquals(0xFF, (roundTrip ushr 24) and 0xFF, "alpha must remain opaque")
            assertChannelClose(argb, roundTrip, 16, "R")
            assertChannelClose(argb, roundTrip, 8, "G")
            assertChannelClose(argb, roundTrip, 0, "B")
        }
    }

    @Test
    fun hsvToArgbClampsOutOfRangeAndNonFiniteInputsSafely() {
        val edgeInputs = listOf(
            HsvColor(hue = -45f, saturation = -0.5f, value = -0.2f),
            HsvColor(hue = 725f, saturation = 1.8f, value = 2.5f),
            HsvColor(hue = 360f, saturation = 1f, value = 1f),
            HsvColor(hue = Float.NaN, saturation = Float.NaN, value = Float.NaN),
            HsvColor(hue = Float.POSITIVE_INFINITY, saturation = Float.NEGATIVE_INFINITY, value = Float.POSITIVE_INFINITY),
        )

        for (input in edgeInputs) {
            val argb = hsvToArgb(input)
            assertEquals(0xFF, (argb ushr 24) and 0xFF)
        }

        // Hue 360 wraps to red (0), full saturation and value.
        assertEquals(0xFFFF0000L.toInt(), hsvToArgb(HsvColor(360f, 1f, 1f)))
    }

    @Test
    fun partialAndInvalidHexInputsPreservePaletteUntilValidHexEntered() {
        val initial = ThemeEditorDraft.fromTemplate(BuiltInThemes.CatppuccinMocha, "Draft Theme")
        val originalPrimary = initial.palette.primary

        for (bad in listOf("#1a", "", "#", "#ZZZZZZ")) {
            val updated = initial.withHexInput(ThemeColorSlot.PRIMARY, bad)
            assertEquals(originalPrimary, updated.palette.primary, "palette must stay unchanged for '$bad'")
            assertEquals(setOf(ThemeColorSlot.PRIMARY), updated.invalidSlots())
            assertFalse(updated.canSave(), "canSave must be false for '$bad'")
            assertTrue(updated.toDefinition().isFailure)
        }

        val partial = initial.withHexInput(ThemeColorSlot.PRIMARY, "#1a")
        val recovered = partial.withHexInput(ThemeColorSlot.PRIMARY, "#2563eb")
        assertTrue(recovered.invalidSlots().isEmpty())
        assertEquals(0xFF2563EBL.toInt(), recovered.palette.primary)
        assertTrue(recovered.canSave())

        val viaHsv = partial.withHsv(ThemeColorSlot.PRIMARY, HsvColor(hue = 0f, saturation = 1f, value = 1f))
        assertTrue(viaHsv.invalidSlots().isEmpty())
        assertEquals(0xFFFF0000L.toInt(), viaHsv.palette.primary)
        assertEquals("#ff0000", viaHsv.hexInputs[ThemeColorSlot.PRIMARY]?.lowercase())
        assertTrue(viaHsv.canSave())
    }

    @Test
    fun fromTemplateFromExistingAndValidationRules() {
        val fromTemplate = ThemeEditorDraft.fromTemplate(BuiltInThemes.CatppuccinMocha, "My Theme")
        assertNull(fromTemplate.editingId)
        assertTrue(fromTemplate.canSave())

        val created = fromTemplate.toDefinition(
            newId = { ThemeId("custom-99") },
            nowEpochMs = 100L,
        ).getOrThrow()
        assertEquals(ThemeId("custom-99"), created.id)
        assertEquals("My Theme", created.name)
        assertEquals(true, created.isDark)
        assertEquals(false, created.isBuiltIn)
        assertEquals(100L, created.updatedAtEpochMs)
        assertEquals(BuiltInThemes.CatppuccinMocha.palette, created.palette)

        val editing = ThemeEditorDraft.fromExisting(created)
            .withName("My Renamed Theme")
            .withIsDark(false)
        assertEquals(ThemeId("custom-99"), editing.editingId)
        val saved = editing.toDefinition(
            newId = { ThemeId("should-not-be-used") },
            nowEpochMs = 250L,
        ).getOrThrow()
        assertEquals(ThemeId("custom-99"), saved.id)
        assertEquals("My Renamed Theme", saved.name)
        assertEquals(false, saved.isDark)
        assertEquals(false, saved.isBuiltIn)
        assertEquals(250L, saved.updatedAtEpochMs)

        assertFailsWith<IllegalArgumentException> {
            ThemeEditorDraft.fromExisting(BuiltInThemes.CatppuccinMocha)
        }

        val blankName = fromTemplate.withName("   ")
        assertFalse(blankName.canSave())
        assertTrue(blankName.toDefinition().isFailure)

        val tooLongName = fromTemplate.withName("a".repeat(61))
        assertFalse(tooLongName.canSave())
        assertTrue(tooLongName.toDefinition().isFailure)

        val exactMaxName = fromTemplate.withName("a".repeat(60))
        assertTrue(exactMaxName.canSave())
        assertTrue(exactMaxName.toDefinition().isSuccess)

        val expanded = fromTemplate.toggleExpanded(ThemeColorSlot.BACKGROUND)
        assertEquals(ThemeColorSlot.BACKGROUND, expanded.expandedSlot)
        val collapsed = expanded.toggleExpanded(ThemeColorSlot.BACKGROUND)
        assertNull(collapsed.expandedSlot)
    }

    private fun assertChannelClose(expected: Int, actual: Int, shift: Int, channel: String) {
        val e = (expected ushr shift) and 0xFF
        val a = (actual ushr shift) and 0xFF
        assertTrue(
            abs(e - a) <= 1,
            "$channel channel mismatch: expected $e, actual $a (${ThemeJsonCodec.formatHexRgb(expected)} vs ${ThemeJsonCodec.formatHexRgb(actual)})",
        )
    }
}

package com.sketchify.ink.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.InkColorRole
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import com.sketchify.ink.geometry.RectF
import com.sketchify.ui.theme.toComposeColors
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InkRenderOrderTest {

    @Test
    fun `orderStrokesForDarkPaper places highlighters before pens preserving relative order`() {
        val pen1 = stroke("pen-1", StrokeTool.PEN, y = 100f)
        val highlighter1 = stroke("hl-1", StrokeTool.HIGHLIGHTER, y = 100f)
        val pen2 = stroke("pen-2", StrokeTool.PEN, y = 200f)
        val highlighter2 = stroke("hl-2", StrokeTool.HIGHLIGHTER, y = 200f)

        val ordered = orderStrokesForDarkPaper(listOf(pen1, highlighter1, pen2, highlighter2))

        assertEquals(
            listOf(highlighter1.id, highlighter2.id, pen1.id, pen2.id),
            ordered.map { it.id },
        )
    }

    @Test
    fun `orderStrokesForDarkPaper handles empty and single-tool lists`() {
        assertEquals(emptyList(), orderStrokesForDarkPaper(emptyList()))

        val pens = listOf(stroke("p1", StrokeTool.PEN, 10f), stroke("p2", StrokeTool.PEN, 20f))
        assertEquals(pens, orderStrokesForDarkPaper(pens))

        val highlighters = listOf(
            stroke("h1", StrokeTool.HIGHLIGHTER, 10f),
            stroke("h2", StrokeTool.HIGHLIGHTER, 20f),
        )
        assertEquals(highlighters, orderStrokesForDarkPaper(highlighters))
    }

    @Test
    fun `affectedBandIndices returns exact band range for single and multi-band bounds`() {
        assertEquals(0..1, affectedBandIndices(RectF(0f, 500f, 100f, 600f), 512f))
        assertEquals(0..0, affectedBandIndices(RectF(10f, 10f, 50f, 100f), 512f))
        assertEquals(1..1, affectedBandIndices(RectF(0f, 512f, 100f, 1000f), 512f))
        assertEquals(0..2, affectedBandIndices(RectF(0f, 100f, 100f, 1200f), 512f))
    }

    @Test
    fun `affectedBandIndices clamps negative bounds to non-negative band indices`() {
        assertEquals(0..0, affectedBandIndices(RectF(0f, -20f, 100f, 50f), 512f))
        assertEquals(0..0, affectedBandIndices(RectF(0f, -200f, 100f, -10f), 512f))
        assertEquals(0..1, affectedBandIndices(RectF(0f, -50f, 100f, 520f), 512f))
    }

    @Test
    fun `computeDirtyBands selectively invalidates only bands touched by added removed or moved strokes`() {
        val band0Stroke = stroke("s0", StrokeTool.PEN, y = 100f)
        val band1Stroke = stroke("s1", StrokeTool.PEN, y = 700f)
        val band2Stroke = stroke("s2", StrokeTool.PEN, y = 1200f)

        val initial = mapOf(
            band0Stroke.id to band0Stroke,
            band1Stroke.id to band1Stroke,
        )

        // Add stroke in band 2 -> only band 2 is dirty
        val afterAdd = computeDirtyBands(initial, listOf(band0Stroke, band1Stroke, band2Stroke), 512f)
        assertEquals(setOf(2), afterAdd)

        // Remove stroke in band 0 -> only band 0 is dirty
        val afterRemove = computeDirtyBands(initial, listOf(band1Stroke), 512f)
        assertEquals(setOf(0), afterRemove)

        // Move stroke from band 0 to band 2 -> bands 0 and 2 are dirty, band 1 untouched
        val movedBand0ToBand2 = band0Stroke.copy(
            points = listOf(StrokePoint(50f, 1200f, 0.5f, 0)),
        )
        val afterMove = computeDirtyBands(initial, listOf(movedBand0ToBand2, band1Stroke), 512f)
        assertEquals(setOf(0, 2), afterMove)

        // No change -> empty dirty set
        val noChange = computeDirtyBands(initial, listOf(band0Stroke, band1Stroke), 512f)
        assertEquals(emptySet(), noChange)
    }

    @Test
    fun `InkBandCache sync invalidates all bands on background width or scale change`() {
        val cache = InkBandCache(bandHeight = 512f)
        val s0 = stroke("s0", StrokeTool.PEN, y = 100f)
        val s1 = stroke("s1", StrokeTool.PEN, y = 700f)
        val s2 = stroke("s2", StrokeTool.PEN, y = 1200f)

        val baseCanvas = InkCanvasData(
            canvasId = CanvasId("c1"),
            logicalWidth = 1000f,
            logicalHeight = 1500f,
            background = PaperBackground.GRID,
            strokes = listOf(s0, s1),
            updatedAtEpochMs = 1L,
        )

        // Initial sync marks all bands dirty (0..2)
        assertEquals(setOf(0, 1, 2), cache.sync(baseCanvas, renderScale = 1f))

        // Adding s2 in band 2 invalidates only band 2
        val withS2 = baseCanvas.copy(strokes = listOf(s0, s1, s2))
        assertEquals(setOf(2), cache.sync(withS2, renderScale = 1f))

        // Changing background invalidates all bands
        val changedBg = withS2.copy(background = PaperBackground.RULED)
        assertEquals(setOf(0, 1, 2), cache.sync(changedBg, renderScale = 1f))

        // Changing logicalWidth invalidates all bands
        val changedWidth = changedBg.copy(logicalWidth = 1200f)
        assertEquals(setOf(0, 1, 2), cache.sync(changedWidth, renderScale = 1f))

        // Changing scale significantly invalidates all bands
        assertEquals(setOf(0, 1, 2), cache.sync(changedWidth, renderScale = 2f))
    }

    @Test
    fun `InkBandCache sync fast path returns emptySet on unchanged canvas reference`() {
        val cache = InkBandCache(bandHeight = 512f)
        val strokes = listOf(
            stroke("s0", StrokeTool.PEN, y = 100f),
            stroke("s1", StrokeTool.PEN, y = 700f),
        )
        val canvas = InkCanvasData(
            canvasId = CanvasId("c1"),
            logicalWidth = 1000f,
            logicalHeight = 1000f,
            background = PaperBackground.GRID,
            strokes = strokes,
            updatedAtEpochMs = 1L,
        )

        assertEquals(setOf(0, 1), cache.sync(canvas, renderScale = 1f))

        // Repeated syncs with identical canvas / strokes reference take O(1) fast path
        assertEquals(emptySet(), cache.sync(canvas, renderScale = 1f))
        assertEquals(emptySet(), cache.sync(canvas.copy(updatedAtEpochMs = 2L), renderScale = 1f))

        // Shrinking height with same strokes reference stays clean for unaffected bands
        assertEquals(emptySet(), cache.sync(canvas.copy(logicalHeight = 500f), renderScale = 1f))
    }

    @Test
    fun `effectiveBandScale caps offscreen bitmap width to safe maximum at 4x zoom`() {
        val effectiveScale = effectiveBandScale(
            logicalWidth = 1000f,
            bandHeight = 512f,
            requestedScale = 4.0f,
        )
        val pixelWidth = (1000f * effectiveScale).roundToInt()
        val pixelHeight = (512f * effectiveScale).roundToInt()

        assertTrue(pixelWidth <= MAX_BAND_BITMAP_PX, "Expected width <= $MAX_BAND_BITMAP_PX, got $pixelWidth")
        assertTrue(pixelHeight <= MAX_BAND_BITMAP_PX, "Expected height <= $MAX_BAND_BITMAP_PX, got $pixelHeight")
        assertTrue(effectiveScale > 0f)
    }

    @Test
    fun `InkBandCache evicts farthest bands beyond maxCachedBands retention cap`() {
        val cache = InkBandCache(bandHeight = 512f, maxCachedBands = 3)
        val stubBitmap = FakeImageBitmap()

        for (band in 0..5) {
            cache.putCachedBand(bandIndex = band, bitmap = stubBitmap, logicalHeight = 512f)
            assertTrue(
                cache.cachedBandCount() <= 3,
                "Cache size ${cache.cachedBandCount()} exceeded cap 3 after inserting band $band",
            )
        }

        assertEquals(3, cache.cachedBandCount())
        assertTrue(cache.hasCachedBand(5))
        assertTrue(cache.hasCachedBand(4))
        assertTrue(cache.hasCachedBand(3))
        assertFalse(cache.hasCachedBand(0))
        assertFalse(cache.hasCachedBand(1))
        assertFalse(cache.hasCachedBand(2))

        // Jumping back to band 0 evicts the farthest cached band (5)
        cache.putCachedBand(bandIndex = 0, bitmap = stubBitmap, logicalHeight = 512f)
        assertEquals(3, cache.cachedBandCount())
        assertTrue(cache.hasCachedBand(0))
        assertTrue(cache.hasCachedBand(3))
        assertTrue(cache.hasCachedBand(4))
        assertFalse(cache.hasCachedBand(5))
    }

    @Test
    fun `resolveStrokeColor maps semantic role to active theme and falls back to raw argb for legacy strokes`() {
        val mochaColors = BuiltInThemes.CatppuccinMocha.toComposeColors()
        val lightColors = BuiltInThemes.DefaultLight.toComposeColors()
        val roleBound = stroke("role-1", StrokeTool.PEN, y = 100f).copy(
            colorArgb = 0xFF000000.toInt(),
            colorRole = InkColorRole.TEXT,
        )
        val legacy = stroke("legacy-1", StrokeTool.PEN, y = 100f).copy(
            colorArgb = 0xFF112233.toInt(),
            colorRole = null,
        )

        assertEquals(Color(0xFFCDD6F4), resolveStrokeColor(roleBound, mochaColors))
        assertEquals(Color(0xFF1B1F2A), resolveStrokeColor(roleBound, lightColors))
        assertEquals(Color(0xFF112233), resolveStrokeColor(legacy, mochaColors))
        assertEquals(Color(0xFF112233), resolveStrokeColor(legacy, lightColors))
    }

    @Test
    fun `InkBandCache sync invalidates all bands when theme colors change`() {
        val cache = InkBandCache(bandHeight = 512f)
        val mochaColors = BuiltInThemes.CatppuccinMocha.toComposeColors()
        val lightColors = BuiltInThemes.DefaultLight.toComposeColors()
        val canvas = InkCanvasData(
            canvasId = CanvasId("c-theme"),
            logicalWidth = 1000f,
            logicalHeight = 1500f,
            background = PaperBackground.GRID,
            strokes = listOf(stroke("s0", StrokeTool.PEN, y = 100f)),
            updatedAtEpochMs = 1L,
        )

        assertEquals(setOf(0, 1, 2), cache.sync(canvas, renderScale = 1f, colors = mochaColors))
        assertEquals(emptySet(), cache.sync(canvas, renderScale = 1f, colors = mochaColors))
        assertEquals(setOf(0, 1, 2), cache.sync(canvas, renderScale = 1f, colors = lightColors))
        assertEquals(emptySet(), cache.sync(canvas, renderScale = 1f, colors = lightColors))
    }

    private class FakeImageBitmap : ImageBitmap {
        override val width: Int = 1
        override val height: Int = 1
        override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val hasAlpha: Boolean = true
        override fun readPixels(
            buffer: IntArray,
            startX: Int,
            startY: Int,
            width: Int,
            height: Int,
            bufferOffset: Int,
            stride: Int,
        ) = Unit
        override fun prepareToDraw() = Unit
    }

    private fun stroke(id: String, tool: StrokeTool, y: Float): Stroke = Stroke(
        id = StrokeId(id),
        tool = tool,
        colorArgb = 0xFFCDD6F4.toInt(),
        baseWidth = 4f,
        points = listOf(
            StrokePoint(x = 50f, y = y, pressure = 0.5f, timeOffsetMs = 0),
            StrokePoint(x = 120f, y = y, pressure = 0.6f, timeOffsetMs = 10),
        ),
    )
}

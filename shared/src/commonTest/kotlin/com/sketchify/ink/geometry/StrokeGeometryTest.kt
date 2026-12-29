package com.sketchify.ink.geometry

import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StrokeGeometryTest {

    // --- radiusForPressure ---

    @Test
    fun radiusForPressureIsNonZeroAtZeroPressureAndStrictlyIncreases() {
        val r0 = StrokeGeometry.radiusForPressure(4f, 0f)
        val rMid = StrokeGeometry.radiusForPressure(4f, 0.5f)
        val r1 = StrokeGeometry.radiusForPressure(4f, 1f)

        assertTrue(r0 > 0f, "Expected positive radius at pressure 0, got $r0")
        assertTrue(r0 < rMid, "Expected radius to increase from 0 to 0.5 ($r0 vs $rMid)")
        assertTrue(rMid < r1, "Expected radius to increase from 0.5 to 1.0 ($rMid vs $r1)")
        assertEquals(4f * 0.22f, r0, 1e-5f)
        assertEquals(4f * 0.56f, rMid, 1e-5f)
        assertEquals(4f * 0.90f, r1, 1e-5f)
    }

    @Test
    fun radiusForPressureClampsOutOfRangePressureAndGuardsNonPositiveBaseWidth() {
        assertEquals(
            StrokeGeometry.radiusForPressure(4f, 0f),
            StrokeGeometry.radiusForPressure(4f, -0.5f),
            1e-5f,
        )
        assertEquals(
            StrokeGeometry.radiusForPressure(4f, 1f),
            StrokeGeometry.radiusForPressure(4f, 2.5f),
            1e-5f,
        )
        assertEquals(0f, StrokeGeometry.radiusForPressure(0f, 0.5f))
        assertEquals(0f, StrokeGeometry.radiusForPressure(-3f, 1f))
    }

    // --- smoothPoints ---

    @Test
    fun smoothPointsReturnsExactCoordinatesUnchangedWhenAmountIsZeroOrNegative() {
        val pts = listOf(
            StrokePoint(0f, 0f, 0.2f, 0),
            StrokePoint(10f, 15f, 0.5f, 10),
            StrokePoint(20f, -5f, 0.8f, 20),
            StrokePoint(30f, 12f, 0.6f, 30),
        )

        assertEquals(pts, StrokeGeometry.smoothPoints(pts, 0f))
        assertEquals(pts, StrokeGeometry.smoothPoints(pts, -0.25f))
    }

    @Test
    fun smoothPointsPreservesEndpointsTimestampsPressuresAndReducesInteriorJitter() {
        val pts = listOf(
            StrokePoint(0f, 0f, 0.2f, 0),
            StrokePoint(10f, 20f, 0.5f, 10),
            StrokePoint(20f, -20f, 0.7f, 20),
            StrokePoint(30f, 20f, 0.9f, 30),
            StrokePoint(40f, 0f, 0.4f, 40),
        )

        val smoothed = StrokeGeometry.smoothPoints(pts, 0.5f)

        assertEquals(pts.size, smoothed.size)
        assertEquals(pts.first(), smoothed.first())
        assertEquals(pts.last(), smoothed.last())
        assertEquals(pts.map { it.pressure }, smoothed.map { it.pressure })
        assertEquals(pts.map { it.timeOffsetMs }, smoothed.map { it.timeOffsetMs })

        // Interior vertical spike magnitude should be reduced compared to raw zigzag
        assertTrue(abs(smoothed[1].y) < abs(pts[1].y))
        assertTrue(abs(smoothed[2].y) < abs(pts[2].y))
    }

    @Test
    fun smoothPointsReturnsUnchangedForTwoOrFewerPoints() {
        val single = listOf(StrokePoint(5f, 6f, 0.5f, 0))
        val pair = listOf(
            StrokePoint(0f, 0f, 0.5f, 0),
            StrokePoint(10f, 10f, 0.5f, 10),
        )

        assertEquals(emptyList(), StrokeGeometry.smoothPoints(emptyList(), 0.5f))
        assertEquals(single, StrokeGeometry.smoothPoints(single, 0.8f))
        assertEquals(pair, StrokeGeometry.smoothPoints(pair, 0.8f))
    }

    // --- boundingBox & RectF ---

    @Test
    fun boundingBoxHandlesEmptySinglePointDotAndMultiPointStroke() {
        val emptyStroke = stroke(emptyList(), baseWidth = 4f)
        assertEquals(RectF(0f, 0f, 0f, 0f), StrokeGeometry.boundingBox(emptyStroke))

        // Review Focus #1: Single-point dot has non-zero bounding box
        val dot = stroke(
            listOf(StrokePoint(100f, 100f, pressure = 0.5f, timeOffsetMs = 0)),
            baseWidth = 4f,
        )
        val maxR = StrokeGeometry.radiusForPressure(4f, 1f)
        val dotBox = StrokeGeometry.boundingBox(dot)
        assertTrue(dotBox.right > dotBox.left, "Dot bbox must have non-zero width")
        assertTrue(dotBox.bottom > dotBox.top, "Dot bbox must have non-zero height")
        assertEquals(RectF(100f - maxR, 100f - maxR, 100f + maxR, 100f + maxR), dotBox)

        val multi = stroke(
            listOf(
                StrokePoint(10f, 20f, 0.3f, 0),
                StrokePoint(50f, 5f, 0.9f, 10),
                StrokePoint(30f, 40f, 0.6f, 20),
            ),
            baseWidth = 4f,
        )
        assertEquals(
            RectF(10f - maxR, 5f - maxR, 50f + maxR, 40f + maxR),
            StrokeGeometry.boundingBox(multi),
        )
    }

    @Test
    fun rectFIntersectsAndContainsWorkWithMargins() {
        val a = RectF(0f, 0f, 10f, 10f)
        val b = RectF(10f, 10f, 20f, 20f)
        val c = RectF(11f, 0f, 20f, 10f)

        assertTrue(a.intersects(b))
        assertFalse(a.intersects(c))
        assertTrue(a.contains(5f, 5f))
        assertFalse(a.contains(12f, 5f))
        assertTrue(a.contains(12f, 5f, margin = 2f))
    }

    // --- hitTestStroke ---

    @Test
    fun hitTestStrokeSinglePointDotMatchesCircleRadius() {
        // Review Focus #1: 1-point stroke at (100, 100), baseWidth=4f, pressure=0.5f
        val dot = stroke(
            listOf(StrokePoint(100f, 100f, pressure = 0.5f, timeOffsetMs = 0)),
            baseWidth = 4f,
        )

        assertTrue(StrokeGeometry.hitTestStroke(dot, 101f, 100f, eraserRadius = 3f))
        assertFalse(StrokeGeometry.hitTestStroke(dot, 110f, 100f, eraserRadius = 3f))
    }

    @Test
    fun hitTestStrokeMultiPointSegmentChecksEuclideanDistance() {
        val line = stroke(
            listOf(
                StrokePoint(0f, 0f, 0.5f, 0),
                StrokePoint(100f, 0f, 0.5f, 50),
            ),
            baseWidth = 4f,
        )

        // Midpoint of long segment is hit even though far from endpoints
        assertTrue(StrokeGeometry.hitTestStroke(line, 50f, 3f, eraserRadius = 2f))
        // Far away in Y is not hit
        assertFalse(StrokeGeometry.hitTestStroke(line, 50f, 20f, eraserRadius = 2f))
        // Past segment end beyond radius is not hit
        assertFalse(StrokeGeometry.hitTestStroke(line, 115f, 0f, eraserRadius = 2f))
    }

    // --- splitStrokeByEraser ---

    @Test
    fun splitStrokeByEraserHandlesSinglePointDot() {
        val dot = stroke(
            listOf(StrokePoint(100f, 100f, 0.5f, 0)),
            baseWidth = 4f,
        )

        assertEquals(emptyList(), StrokeGeometry.splitStrokeByEraser(dot, 101f, 100f, 3f))
        assertEquals(listOf(dot), StrokeGeometry.splitStrokeByEraser(dot, 200f, 200f, 3f))
    }

    @Test
    fun splitStrokeByEraserSplitsInteriorSpanAndPreservesAttributes() {
        val original = Stroke(
            id = StrokeId("orig"),
            tool = StrokeTool.HIGHLIGHTER,
            colorArgb = 0x55FFFF00,
            baseWidth = 4f,
            points = listOf(
                StrokePoint(0f, 0f, 0.5f, 0),
                StrokePoint(10f, 0f, 0.5f, 10),
                StrokePoint(20f, 0f, 0.5f, 20),
                StrokePoint(30f, 0f, 0.5f, 30),
                StrokePoint(40f, 0f, 0.5f, 40),
            ),
        )

        var counter = 0
        val parts = StrokeGeometry.splitStrokeByEraser(
            stroke = original,
            eraserX = 20f,
            eraserY = 0f,
            eraserRadius = 3f,
            newStrokeId = { StrokeId("split-${++counter}") },
        )

        assertEquals(2, parts.size)
        assertEquals(StrokeId("split-1"), parts[0].id)
        assertEquals(StrokeId("split-2"), parts[1].id)
        assertEquals(listOf(0f, 10f), parts[0].points.map { it.x })
        assertEquals(listOf(30f, 40f), parts[1].points.map { it.x })
        parts.forEach { part ->
            assertEquals(original.tool, part.tool)
            assertEquals(original.colorArgb, part.colorArgb)
            assertEquals(original.baseWidth, part.baseWidth)
        }
    }

    @Test
    fun splitStrokeByEraserHandlesEndpointGrazeFullEraseAndMiss() {
        val original = stroke(
            listOf(
                StrokePoint(0f, 0f, 0.5f, 0),
                StrokePoint(20f, 0f, 0.5f, 10),
                StrokePoint(40f, 0f, 0.5f, 20),
            ),
            baseWidth = 4f,
        )

        // Miss returns original stroke unchanged
        assertEquals(listOf(original), StrokeGeometry.splitStrokeByEraser(original, 20f, 50f, 3f))

        // Endpoint graze trims only first point
        val grazed = StrokeGeometry.splitStrokeByEraser(original, 0f, 0f, 3f)
        assertEquals(1, grazed.size)
        assertEquals(listOf(20f, 40f), grazed[0].points.map { it.x })

        // Huge eraser erases entire stroke
        assertEquals(emptyList(), StrokeGeometry.splitStrokeByEraser(original, 20f, 0f, 100f))
    }

    @Test
    fun splitStrokeByEraserSplitsLongSegmentWhenEraserCrossesBetweenEndpoints() {
        val longSegment = stroke(
            listOf(
                StrokePoint(0f, 0f, 0.5f, 0),
                StrokePoint(100f, 0f, 0.5f, 50),
            ),
            baseWidth = 4f,
        )

        val parts = StrokeGeometry.splitStrokeByEraser(longSegment, 50f, 0f, 5f)

        assertEquals(2, parts.size)
        assertEquals(listOf(0f), parts[0].points.map { it.x })
        assertEquals(listOf(100f), parts[1].points.map { it.x })
    }

    // --- isPointInPolygon ---

    @Test
    fun isPointInPolygonHandlesConvexSquareDegenerateHorizontalEdgesAndBowtie() {
        val square = listOf(0f to 0f, 10f to 0f, 10f to 10f, 0f to 10f)
        assertTrue(StrokeGeometry.isPointInPolygon(5f, 5f, square))
        assertFalse(StrokeGeometry.isPointInPolygon(15f, 5f, square))
        assertFalse(StrokeGeometry.isPointInPolygon(-1f, 0f, square))

        // Degenerate polygons (< 3 vertices)
        assertFalse(StrokeGeometry.isPointInPolygon(0f, 0f, emptyList()))
        assertFalse(StrokeGeometry.isPointInPolygon(0f, 0f, listOf(0f to 0f)))
        assertFalse(StrokeGeometry.isPointInPolygon(5f, 0f, listOf(0f to 0f, 10f to 0f)))

        // Self-intersecting bowtie: left & right lobes are inside, top/bottom notches are outside
        val bowtie = listOf(0f to 0f, 10f to 10f, 10f to 0f, 0f to 10f)
        assertTrue(StrokeGeometry.isPointInPolygon(2f, 5f, bowtie))
        assertTrue(StrokeGeometry.isPointInPolygon(8f, 5f, bowtie))
        assertFalse(StrokeGeometry.isPointInPolygon(5f, 2f, bowtie))
        assertFalse(StrokeGeometry.isPointInPolygon(5f, 8f, bowtie))
    }

    private fun stroke(
        points: List<StrokePoint>,
        baseWidth: Float = 4f,
        tool: StrokeTool = StrokeTool.PEN,
        colorArgb: Int = 0xFF000000.toInt(),
    ) = Stroke(
        id = StrokeId("test-stroke"),
        tool = tool,
        colorArgb = colorArgb,
        baseWidth = baseWidth,
        points = points,
    )
}

package com.sketchify.ink.tools

import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class EraserOperationsTest {

    // --- findHitStrokes (Stroke Eraser) ---

    @Test
    fun findHitStrokesDetectsSinglePointDotStroke() {
        // Review Focus #1: 1-point dot stroke must be hit-tested accurately
        val dot = stroke(
            id = "dot-1",
            points = listOf(StrokePoint(100f, 100f, pressure = 0.5f, timeOffsetMs = 0)),
            baseWidth = 4f,
        )

        assertEquals(listOf(dot.id), findHitStrokes(listOf(dot), x = 101f, y = 100f, radius = 3f))
        assertEquals(emptyList(), findHitStrokes(listOf(dot), x = 120f, y = 100f, radius = 3f))
    }

    @Test
    fun findHitStrokesReturnsOnlyHitStrokeIdsAndIgnoresEmptyStrokes() {
        val dotHit = stroke(
            id = "dot-hit",
            points = listOf(StrokePoint(50f, 50f, 0.5f, 0)),
        )
        val lineHit = stroke(
            id = "line-hit",
            points = listOf(
                StrokePoint(0f, 50f, 0.5f, 0),
                StrokePoint(100f, 50f, 0.5f, 20),
            ),
        )
        val farMiss = stroke(
            id = "far-miss",
            points = listOf(
                StrokePoint(0f, 200f, 0.5f, 0),
                StrokePoint(100f, 200f, 0.5f, 20),
            ),
        )
        val empty = stroke(id = "empty", points = emptyList())

        val hits = findHitStrokes(
            strokes = listOf(dotHit, farMiss, empty, lineHit),
            x = 50f,
            y = 50f,
            radius = 4f,
        )

        assertEquals(listOf(dotHit.id, lineHit.id), hits)
        assertEquals(emptyList(), findHitStrokes(emptyList(), x = 0f, y = 0f, radius = 10f))
    }

    // --- eraseArea (Precision / Area Split Eraser) ---

    @Test
    fun eraseAreaTwoSeparateInteriorCutsOnTenPointStrokeProducesThreeValidSubStrokes() {
        // Review Focus #2: 10-point horizontal stroke erased at two separate interior spots -> 3 valid sub-strokes
        val original = Stroke(
            id = StrokeId("horiz-10"),
            tool = StrokeTool.HIGHLIGHTER,
            colorArgb = 0x55FFCC00,
            baseWidth = 4f,
            points = (0 until 10).map { i ->
                StrokePoint(x = i * 10f, y = 0f, pressure = 0.5f, timeOffsetMs = i * 10)
            },
        )
        val unhitNeighbor = stroke(
            id = "neighbor",
            points = listOf(
                StrokePoint(0f, 100f, 0.5f, 0),
                StrokePoint(90f, 100f, 0.5f, 20),
            ),
        )

        var idCounter = 0
        val nextId = { StrokeId("sub-${++idCounter}") }

        // First interior cut around x = 20 (removes point at x = 20)
        val diff1 = eraseArea(
            strokes = listOf(original, unhitNeighbor),
            x = 20f,
            y = 0f,
            radius = 3f,
            newStrokeId = nextId,
        )

        assertFalse(diff1.isEmpty)
        assertEquals(listOf(original), diff1.removed)
        assertEquals(2, diff1.added.size)
        assertTrue(unhitNeighbor !in diff1.removed && unhitNeighbor !in diff1.added)

        val afterCut1 = listOf(unhitNeighbor) + diff1.added

        // Second interior cut around x = 60 (removes point at x = 60 in the right sub-stroke)
        val diff2 = eraseArea(
            strokes = afterCut1,
            x = 60f,
            y = 0f,
            radius = 3f,
            newStrokeId = nextId,
        )

        assertFalse(diff2.isEmpty)
        assertEquals(listOf(diff1.added[1]), diff2.removed)
        assertEquals(2, diff2.added.size)
        assertTrue(unhitNeighbor !in diff2.removed && unhitNeighbor !in diff2.added)
        assertTrue(diff1.added[0] !in diff2.removed && diff1.added[0] !in diff2.added)

        val finalSubStrokes = listOf(diff1.added[0]) + diff2.added
        assertEquals(3, finalSubStrokes.size)
        finalSubStrokes.forEach { sub ->
            assertTrue(sub.points.isNotEmpty(), "Expected points.size >= 1 for ${sub.id}")
            assertEquals(original.tool, sub.tool)
            assertEquals(original.colorArgb, sub.colorArgb)
            assertEquals(original.baseWidth, sub.baseWidth)
        }
        assertEquals(listOf(0f, 10f), finalSubStrokes[0].points.map { it.x })
        assertEquals(listOf(30f, 40f, 50f), finalSubStrokes[1].points.map { it.x })
        assertEquals(listOf(70f, 80f, 90f), finalSubStrokes[2].points.map { it.x })
        assertEquals(3, finalSubStrokes.map { it.id }.toSet().size)
    }

    @Test
    fun eraseAreaFullEraseProducesEmptyAddedList() {
        // Review Focus #2: erasing entire stroke produces added = emptyList()
        val line = stroke(
            id = "full-line",
            points = (0 until 10).map { i -> StrokePoint(i * 5f, 0f, 0.5f, i * 10) },
        )
        val dot = stroke(
            id = "full-dot",
            points = listOf(StrokePoint(20f, 0f, 0.5f, 0)),
        )
        val unhit = stroke(
            id = "far-away",
            points = listOf(StrokePoint(500f, 500f, 0.5f, 0)),
        )

        val diff = eraseArea(listOf(line, dot, unhit), x = 22f, y = 0f, radius = 100f)

        assertFalse(diff.isEmpty)
        assertEquals(listOf(line, dot), diff.removed)
        assertEquals(emptyList(), diff.added)
    }

    @Test
    fun eraseAreaEndpointGrazeTrimsCleanlyWithoutEmptySubStrokes() {
        // Review Focus #2: grazing start or end trims cleanly with no empty sub-strokes
        val original = stroke(
            id = "graze-line",
            points = (0 until 5).map { i -> StrokePoint(i * 10f, 0f, 0.5f, i * 10) },
        )

        val startGraze = eraseArea(listOf(original), x = 0f, y = 0f, radius = 3f)
        assertEquals(listOf(original), startGraze.removed)
        assertEquals(1, startGraze.added.size)
        assertTrue(startGraze.added.all { it.points.isNotEmpty() })
        assertEquals(listOf(10f, 20f, 30f, 40f), startGraze.added.single().points.map { it.x })
        assertNotEquals(original.id, startGraze.added.single().id)

        val endGraze = eraseArea(listOf(original), x = 40f, y = 0f, radius = 3f)
        assertEquals(listOf(original), endGraze.removed)
        assertEquals(1, endGraze.added.size)
        assertTrue(endGraze.added.all { it.points.isNotEmpty() })
        assertEquals(listOf(0f, 10f, 20f, 30f), endGraze.added.single().points.map { it.x })
    }

    @Test
    fun eraseAreaMissReturnsEmptyDiffAndExcludesUnhitStrokes() {
        val line = stroke(
            id = "unhit-line",
            points = listOf(
                StrokePoint(0f, 0f, 0.5f, 0),
                StrokePoint(50f, 0f, 0.5f, 10),
            ),
        )
        val empty = stroke(id = "empty-stroke", points = emptyList())

        val diff = eraseArea(listOf(line, empty), x = 0f, y = 100f, radius = 5f)

        assertTrue(diff.isEmpty)
        assertEquals(emptyList(), diff.removed)
        assertEquals(emptyList(), diff.added)
    }

    private fun stroke(
        id: String,
        points: List<StrokePoint>,
        baseWidth: Float = 4f,
        tool: StrokeTool = StrokeTool.PEN,
        colorArgb: Int = 0xFF000000.toInt(),
    ) = Stroke(
        id = StrokeId(id),
        tool = tool,
        colorArgb = colorArgb,
        baseWidth = baseWidth,
        points = points,
    )
}

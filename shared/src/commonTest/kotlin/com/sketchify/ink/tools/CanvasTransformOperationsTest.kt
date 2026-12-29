package com.sketchify.ink.tools

import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import com.sketchify.ink.geometry.StrokeGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CanvasTransformOperationsTest {

    // --- selectStrokesInLasso ---

    @Test
    fun selectStrokesInLassoReturnsEmptyForDegeneratePolygonsAndEmptyBowtie() {
        // Review Focus #4: 0/1/2-point polygons and self-intersecting bowtie enclosing zero strokes
        val strokes = listOf(
            stroke(
                id = "s1",
                points = listOf(
                    StrokePoint(50f, 50f, 0.5f, 0),
                    StrokePoint(60f, 50f, 0.5f, 10),
                ),
            ),
            stroke(
                id = "s2",
                points = listOf(
                    StrokePoint(5f, 2f, 0.5f, 0), // top notch of bowtie (outside)
                    StrokePoint(5f, 8f, 0.5f, 10), // bottom notch of bowtie (outside)
                ),
            ),
        )

        assertEquals(emptySet(), selectStrokesInLasso(strokes, emptyList()))
        assertEquals(emptySet(), selectStrokesInLasso(strokes, listOf(50f to 50f)))
        assertEquals(emptySet(), selectStrokesInLasso(strokes, listOf(0f to 0f, 100f to 100f)))

        val bowtie = listOf(0f to 0f, 10f to 10f, 10f to 0f, 0f to 10f)
        assertEquals(emptySet(), selectStrokesInLasso(strokes, bowtie))
    }

    @Test
    fun selectStrokesInLassoRequiresStrictMajorityOfPointsInsidePolygon() {
        val square = listOf(0f to 0f, 100f to 0f, 100f to 100f, 0f to 100f)

        val fullyInside = stroke(
            id = "full",
            points = listOf(
                StrokePoint(10f, 10f, 0.5f, 0),
                StrokePoint(50f, 50f, 0.5f, 10),
                StrokePoint(90f, 90f, 0.5f, 20),
            ),
        )
        val twoOfThreeInside = stroke(
            id = "majority",
            points = listOf(
                StrokePoint(20f, 20f, 0.5f, 0),
                StrokePoint(80f, 80f, 0.5f, 10),
                StrokePoint(150f, 50f, 0.5f, 20),
            ),
        )
        val exactlyHalfInside = stroke(
            id = "half",
            points = listOf(
                StrokePoint(50f, 50f, 0.5f, 0),
                StrokePoint(150f, 50f, 0.5f, 10),
            ),
        )
        val oneOfThreeInside = stroke(
            id = "minority",
            points = listOf(
                StrokePoint(50f, 50f, 0.5f, 0),
                StrokePoint(150f, 50f, 0.5f, 10),
                StrokePoint(200f, 50f, 0.5f, 20),
            ),
        )
        val dotInside = stroke(
            id = "dot-in",
            points = listOf(StrokePoint(25f, 25f, 0.5f, 0)),
        )
        val emptyStroke = stroke(id = "empty", points = emptyList())

        val selected = selectStrokesInLasso(
            strokes = listOf(
                fullyInside,
                twoOfThreeInside,
                exactlyHalfInside,
                oneOfThreeInside,
                dotInside,
                emptyStroke,
            ),
            polygon = square,
        )

        assertEquals(
            setOf(StrokeId("full"), StrokeId("majority"), StrokeId("dot-in")),
            selected,
        )
    }

    // --- translateStrokes ---

    @Test
    fun translateStrokesMovesOnlySelectedStrokesAndPreservesMetadata() {
        val selectedStroke = Stroke(
            id = StrokeId("sel"),
            tool = StrokeTool.HIGHLIGHTER,
            colorArgb = 0x55FFFF00,
            baseWidth = 12f,
            points = listOf(
                StrokePoint(10f, 20f, 0.4f, 0),
                StrokePoint(30f, 40f, 0.8f, 15),
            ),
        )
        val untouchedStroke = stroke(
            id = "other",
            points = listOf(StrokePoint(100f, 200f, 0.5f, 0)),
        )
        val strokes = listOf(selectedStroke, untouchedStroke)

        val shifted = translateStrokes(strokes, setOf(StrokeId("sel")), dx = 15f, dy = -5f)

        assertEquals(2, shifted.size)
        assertEquals(
            selectedStroke.copy(
                points = listOf(
                    StrokePoint(25f, 15f, 0.4f, 0),
                    StrokePoint(45f, 35f, 0.8f, 15),
                ),
            ),
            shifted[0],
        )
        assertEquals(untouchedStroke, shifted[1])
    }

    @Test
    fun translateStrokesReturnsOriginalUnchangedWhenNoOp() {
        val strokes = listOf(
            stroke(id = "s1", points = listOf(StrokePoint(10f, 20f, 0.5f, 0))),
        )

        assertEquals(strokes, translateStrokes(strokes, emptySet(), dx = 10f, dy = 10f))
        assertEquals(strokes, translateStrokes(strokes, setOf(StrokeId("s1")), dx = 0f, dy = 0f))
    }

    // --- computeClampedVerticalShift ---

    @Test
    fun computeClampedVerticalShiftClampsUpwardDragAgainstUpperStrokeAndMinCanvasHeight() {
        // Review Focus #3: Stroke A ends at y = 200f; divider at y = 260f; Stroke B starts at y = 300f.
        val strokeA = stroke(
            id = "A",
            points = listOf(
                StrokePoint(50f, 100f, 0.5f, 0),
                StrokePoint(150f, 200f, 0.5f, 10),
            ),
            baseWidth = 4f,
        )
        val strokeB = stroke(
            id = "B",
            points = listOf(
                StrokePoint(50f, 300f, 0.5f, 0),
                StrokePoint(150f, 350f, 0.5f, 10),
            ),
            baseWidth = 4f,
        )
        val canvas = canvasData(
            logicalHeight = 450f,
            strokes = listOf(strokeA, strokeB),
        )

        val result = computeClampedVerticalShift(
            canvas = canvas,
            dividerY = 260f,
            requestedDeltaY = -150f,
        )

        val boxA = StrokeGeometry.boundingBox(strokeA)
        val boxB = StrokeGeometry.boundingBox(strokeB)
        val expectedAppliedDelta = (boxA.bottom + VERTICAL_SPACE_MARGIN) - boxB.top

        assertEquals(setOf(StrokeId("B")), result.affectedIds)
        assertEquals(expectedAppliedDelta, result.appliedDeltaY, 1e-4f)
        assertTrue(
            boxB.top + result.appliedDeltaY >= boxA.bottom + VERTICAL_SPACE_MARGIN - 1e-4f,
            "Stroke B top must stay >= Stroke A bottom + margin",
        )
        assertTrue(
            300f + result.appliedDeltaY >= 200f + VERTICAL_SPACE_MARGIN,
            "Stroke B minimum y must stay >= 200f + VERTICAL_SPACE_MARGIN",
        )
        assertEquals(MIN_CANVAS_HEIGHT, result.newLogicalHeight, 1e-4f)
        assertTrue(result.newLogicalHeight >= MIN_CANVAS_HEIGHT)
    }

    @Test
    fun computeClampedVerticalShiftReturnsZeroDeltaWhenAffectedStrokeAlreadyWithinMargin() {
        val strokeA = stroke(
            id = "A",
            points = listOf(StrokePoint(50f, 200f, 0.5f, 0)),
            baseWidth = 4f,
        )
        // Stroke B top is closer than VERTICAL_SPACE_MARGIN to Stroke A bottom
        val strokeB = stroke(
            id = "B",
            points = listOf(StrokePoint(50f, 210f, 0.5f, 0)),
            baseWidth = 4f,
        )
        val canvas = canvasData(logicalHeight = 700f, strokes = listOf(strokeA, strokeB))

        val result = computeClampedVerticalShift(
            canvas = canvas,
            dividerY = 205f,
            requestedDeltaY = -80f,
        )

        assertEquals(setOf(StrokeId("B")), result.affectedIds)
        assertEquals(0f, result.appliedDeltaY, 1e-4f)
        assertEquals(700f, result.newLogicalHeight, 1e-4f)
    }

    @Test
    fun computeClampedVerticalShiftExpandsHeightOnDownwardInsertion() {
        val strokeA = stroke(
            id = "A",
            points = listOf(StrokePoint(50f, 100f, 0.5f, 0)),
            baseWidth = 4f,
        )
        val strokeB = stroke(
            id = "B",
            points = listOf(StrokePoint(50f, 650f, 0.5f, 0)),
            baseWidth = 4f,
        )
        val canvas = canvasData(logicalHeight = 700f, strokes = listOf(strokeA, strokeB))

        val result = computeClampedVerticalShift(
            canvas = canvas,
            dividerY = 300f,
            requestedDeltaY = 120f,
        )

        val boxB = StrokeGeometry.boundingBox(strokeB)
        val expectedHeight = maxOf(
            MIN_CANVAS_HEIGHT,
            700f + 120f,
            boxB.bottom + 120f + VERTICAL_SPACE_MARGIN,
        )

        assertEquals(setOf(StrokeId("B")), result.affectedIds)
        assertEquals(120f, result.appliedDeltaY, 1e-4f)
        assertEquals(expectedHeight, result.newLogicalHeight, 1e-4f)
    }

    @Test
    fun computeClampedVerticalShiftGuardsNonFiniteRequestedDeltaY() {
        val strokeB = stroke(
            id = "B",
            points = listOf(StrokePoint(50f, 300f, 0.5f, 0)),
            baseWidth = 4f,
        )
        val canvas = canvasData(logicalHeight = 700f, strokes = listOf(strokeB))

        for (badDelta in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val result = computeClampedVerticalShift(
                canvas = canvas,
                dividerY = 200f,
                requestedDeltaY = badDelta,
            )
            assertEquals(0f, result.appliedDeltaY)
            assertEquals(700f, result.newLogicalHeight)
        }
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

    private fun canvasData(
        logicalHeight: Float = 700f,
        strokes: List<Stroke> = emptyList(),
    ) = InkCanvasData(
        canvasId = CanvasId("test-canvas"),
        logicalWidth = 1000f,
        logicalHeight = logicalHeight,
        background = PaperBackground.GRID,
        strokes = strokes,
        updatedAtEpochMs = 0L,
    )
}

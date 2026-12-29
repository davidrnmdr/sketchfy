package com.sketchify.ink

import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.InkColorRole
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.SketchifyJson
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample
import com.sketchify.ink.command.AddStroke
import com.sketchify.ink.command.InkHistoryStack
import com.sketchify.ink.tools.ActiveToolKind
import com.sketchify.ink.tools.BarrelAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InkEngineTest {

    private val identityCoords: (Float, Float) -> Pair<Float, Float> = { x, y -> x to y }

    @Test
    fun defaultStateUsesCalibratedCatppuccinPresets() {
        val engine = InkEngine(initial = emptyCanvas(), onCommit = {})
        val state = engine.state.value

        assertEquals(ActiveToolKind.PEN, state.activeTool)
        assertEquals(0xFFCDD6F4.toInt(), state.penColorArgb)
        assertEquals(2.4f, state.penBaseWidth)
        assertEquals(0.0f, state.smoothing)
        assertEquals(0xFFF9E2AF.toInt(), state.highlighterColorArgb)
        assertEquals(BarrelAction.STROKE_ERASER, state.barrelAction)
        assertFalse(state.canUndo)
        assertFalse(state.canRedo)
    }

    @Test
    fun drawingStrokePushesAddStrokeAndUndoRedoRoundTripsAndPreservesSinglePointTap() {
        val commits = mutableListOf<InkCanvasData>()
        var idSeq = 0
        val engine = InkEngine(
            initial = emptyCanvas(),
            onCommit = { commits.add(it) },
            newStrokeId = { StrokeId("s-${++idSeq}") },
        )

        // Draw a multi-point stroke
        engine.onStylusSamples(
            listOf(
                sample(10f, 20f, StylusAction.DOWN, timeUs = 1_000L),
                sample(40f, 35f, StylusAction.MOVE, timeUs = 11_000L),
                sample(80f, 50f, StylusAction.UP, timeUs = 21_000L),
            ),
            identityCoords,
        )

        assertEquals(1, engine.state.value.canvas.strokes.size)
        val drawn = engine.state.value.canvas.strokes.single()
        assertEquals(StrokeId("s-1"), drawn.id)
        assertEquals(StrokeTool.PEN, drawn.tool)
        assertEquals(3, drawn.points.size)
        assertEquals(10f, drawn.points[0].x)
        assertEquals(40f, drawn.points[1].x) // 0% smoothing = raw identity
        assertEquals(80f, drawn.points[2].x)
        assertNull(engine.state.value.activeStroke)
        assertTrue(engine.state.value.canUndo)
        assertFalse(engine.state.value.canRedo)
        assertEquals(1, commits.size)

        // Undo removes it
        engine.undo()
        assertTrue(engine.state.value.canvas.strokes.isEmpty())
        assertFalse(engine.state.value.canUndo)
        assertTrue(engine.state.value.canRedo)
        assertEquals(2, commits.size)

        // Redo restores it
        engine.redo()
        assertEquals(listOf(drawn), engine.state.value.canvas.strokes)
        assertTrue(engine.state.value.canUndo)
        assertFalse(engine.state.value.canRedo)
        assertEquals(3, commits.size)

        // Single-point tap is preserved as a 1-point dot
        engine.onStylusSamples(
            listOf(
                sample(200f, 200f, StylusAction.DOWN, timeUs = 50_000L),
                sample(200f, 200f, StylusAction.UP, timeUs = 60_000L),
            ),
            identityCoords,
        )
        assertEquals(2, engine.state.value.canvas.strokes.size)
        assertEquals(1, engine.state.value.canvas.strokes.last().points.size)
    }

    @Test
    fun highlighterToolDrawsWithHighlighterPreset() {
        val engine = InkEngine(initial = emptyCanvas(), onCommit = {})
        engine.setTool(ActiveToolKind.HIGHLIGHTER)

        engine.onStylusSamples(
            listOf(
                sample(20f, 40f, StylusAction.DOWN, timeUs = 0L),
                sample(120f, 40f, StylusAction.UP, timeUs = 10_000L),
            ),
            identityCoords,
        )

        val stroke = engine.state.value.canvas.strokes.single()
        assertEquals(StrokeTool.HIGHLIGHTER, stroke.tool)
        assertEquals(0xFFF9E2AF.toInt(), stroke.colorArgb)
        assertEquals(18f, stroke.baseWidth)
    }

    @Test
    fun areaEraserSplitsMiddleOfStrokeAndUndoRestoresExactOriginalStroke() {
        // Review Focus #2: Precision-erasing middle produces 2 sub-strokes; undo restores exact single original stroke
        val original = Stroke(
            id = StrokeId("orig-1"),
            tool = StrokeTool.PEN,
            colorArgb = 0xFFCDD6F4.toInt(),
            baseWidth = 2.4f,
            points = (0 until 10).map { i ->
                StrokePoint(x = 100f + i * 20f, y = 100f, pressure = 0.5f, timeOffsetMs = i * 10)
            },
        )
        val commits = mutableListOf<InkCanvasData>()
        var subSeq = 0
        val engine = InkEngine(
            initial = emptyCanvas(strokes = listOf(original)),
            onCommit = { commits.add(it) },
            newStrokeId = { StrokeId("sub-${++subSeq}") },
        )
        engine.setTool(ActiveToolKind.AREA_ERASER)
        engine.setEraserRadius(12f)

        // Erase across the middle around x = 180f, y = 100f
        engine.onStylusSamples(
            listOf(
                sample(180f, 80f, StylusAction.DOWN, timeUs = 0L),
                sample(180f, 100f, StylusAction.MOVE, timeUs = 10_000L),
                sample(180f, 120f, StylusAction.UP, timeUs = 20_000L),
            ),
            identityCoords,
        )

        val afterSplit = engine.state.value.canvas.strokes
        assertEquals(2, afterSplit.size, "Expected 2 sub-strokes after middle split")
        assertTrue(afterSplit.all { it.points.isNotEmpty() })
        assertTrue(engine.state.value.canUndo)
        assertEquals(1, commits.size)

        // Undo restores the EXACT single original stroke
        engine.undo()
        assertEquals(listOf(original), engine.state.value.canvas.strokes)
        assertFalse(engine.state.value.canUndo)
        assertTrue(engine.state.value.canRedo)

        // Redo re-applies the split
        engine.redo()
        assertEquals(afterSplit, engine.state.value.canvas.strokes)
    }

    @Test
    fun areaEraserMultiStepDragCommitsSingleAtomicCommandAndMissPushesNoCommand() {
        val original = Stroke(
            id = StrokeId("orig-multi"),
            tool = StrokeTool.PEN,
            colorArgb = 0xFFCDD6F4.toInt(),
            baseWidth = 2.4f,
            points = (0 until 10).map { i ->
                StrokePoint(x = 100f + i * 20f, y = 100f, pressure = 0.5f, timeOffsetMs = i * 10)
            },
        )
        var subSeq = 0
        val engine = InkEngine(
            initial = emptyCanvas(strokes = listOf(original)),
            onCommit = {},
            newStrokeId = { StrokeId("m-${++subSeq}") },
        )
        engine.setTool(ActiveToolKind.AREA_ERASER)
        engine.setEraserRadius(10f)

        // Miss completely -> no undo command
        engine.onStylusSamples(
            listOf(
                sample(10f, 500f, StylusAction.DOWN, timeUs = 0L),
                sample(20f, 500f, StylusAction.UP, timeUs = 10_000L),
            ),
            identityCoords,
        )
        assertFalse(engine.state.value.canUndo)

        // Single drag cutting two separate interior spots (x = 140 and x = 220) -> 3 sub-strokes, 1 atomic command
        engine.onStylusSamples(
            listOf(
                sample(140f, 100f, StylusAction.DOWN, timeUs = 20_000L),
                sample(220f, 100f, StylusAction.MOVE, timeUs = 30_000L),
                sample(220f, 120f, StylusAction.UP, timeUs = 40_000L),
            ),
            identityCoords,
        )
        assertEquals(3, engine.state.value.canvas.strokes.size)

        // Single undo restores the exact single original stroke
        engine.undo()
        assertEquals(listOf(original), engine.state.value.canvas.strokes)
        assertFalse(engine.state.value.canUndo)
    }

    @Test
    fun eraserTipTemporarilyErasesWithoutSwitchingSelectedPenTool() {
        val existing = horizontalStroke("tip-target", y = 120f)
        val engine = InkEngine(
            initial = emptyCanvas(strokes = listOf(existing)),
            onCommit = {},
        )

        engine.onStylusSamples(
            listOf(
                sample(100f, 120f, StylusAction.DOWN, isEraserTip = true, timeUs = 0L),
                sample(105f, 120f, StylusAction.UP, isEraserTip = true, timeUs = 10_000L),
            ),
            identityCoords,
        )

        assertTrue(engine.state.value.canvas.strokes.isEmpty())
        assertEquals(ActiveToolKind.PEN, engine.state.value.activeTool)
    }

    @Test
    fun verticalSpaceZeroDeltaDragPushesNoCommand() {
        val lower = horizontalStroke("lower", y = 300f)
        val engine = InkEngine(
            initial = emptyCanvas(logicalHeight = 700f, strokes = listOf(lower)),
            onCommit = {},
        )
        engine.setTool(ActiveToolKind.VERTICAL_SPACE)

        engine.onStylusSamples(
            listOf(
                sample(100f, 200f, StylusAction.DOWN, timeUs = 0L),
                sample(100f, 200f, StylusAction.UP, timeUs = 10_000L),
            ),
            identityCoords,
        )

        assertFalse(engine.state.value.canUndo)
        assertNull(engine.state.value.verticalDividerY)
    }

    @Test
    fun emptyLassoDragDoesNotPushNoOpCommandOntoHistoryStack() {
        // Review Focus #4: Empty lasso drag pushes NO undo command
        val stroke = horizontalStroke("s1", y = 300f)
        val commits = mutableListOf<InkCanvasData>()
        val engine = InkEngine(
            initial = emptyCanvas(strokes = listOf(stroke)),
            onCommit = { commits.add(it) },
        )
        engine.setTool(ActiveToolKind.LASSO)

        // Draw lasso far away from stroke
        engine.onStylusSamples(
            listOf(
                sample(10f, 10f, StylusAction.DOWN, timeUs = 0L),
                sample(50f, 10f, StylusAction.MOVE, timeUs = 10_000L),
                sample(50f, 50f, StylusAction.MOVE, timeUs = 20_000L),
                sample(10f, 50f, StylusAction.UP, timeUs = 30_000L),
            ),
            identityCoords,
        )

        assertTrue(engine.state.value.selectedStrokeIds.isEmpty())
        assertTrue(engine.state.value.lassoPolygon.isEmpty())
        assertFalse(engine.state.value.canUndo)
        assertTrue(commits.isEmpty())
    }

    @Test
    fun lassoSelectDragMoveAndDeleteSelectedStrokesWithUndo() {
        val target = horizontalStroke("target", y = 100f)
        val untouched = horizontalStroke("untouched", y = 400f)
        val engine = InkEngine(
            initial = emptyCanvas(strokes = listOf(target, untouched)),
            onCommit = {},
        )
        engine.setTool(ActiveToolKind.LASSO)

        // 1. Select `target` (x in 50..150, y = 100)
        engine.onStylusSamples(
            listOf(
                sample(30f, 70f, StylusAction.DOWN, timeUs = 0L),
                sample(170f, 70f, StylusAction.MOVE, timeUs = 10_000L),
                sample(170f, 130f, StylusAction.MOVE, timeUs = 20_000L),
                sample(30f, 130f, StylusAction.UP, timeUs = 30_000L),
            ),
            identityCoords,
        )
        assertEquals(setOf(StrokeId("target")), engine.state.value.selectedStrokeIds)
        assertFalse(engine.state.value.canUndo, "Selection itself must not push an undo command")

        // 2. Drag inside selected bounding box by (+25f, +40f)
        engine.onStylusSamples(
            listOf(
                sample(100f, 100f, StylusAction.DOWN, timeUs = 40_000L),
                sample(125f, 140f, StylusAction.UP, timeUs = 50_000L),
            ),
            identityCoords,
        )
        val movedTarget = engine.state.value.canvas.strokes.first { it.id == StrokeId("target") }
        assertEquals(75f, movedTarget.points.first().x, 1e-3f)
        assertEquals(140f, movedTarget.points.first().y, 1e-3f)
        assertEquals(untouched, engine.state.value.canvas.strokes.first { it.id == StrokeId("untouched") })
        assertTrue(engine.state.value.canUndo)

        // Undo move
        engine.undo()
        assertEquals(target, engine.state.value.canvas.strokes.first { it.id == StrokeId("target") })

        // 3. Delete selected strokes
        engine.deleteSelectedStrokes()
        assertEquals(listOf(untouched), engine.state.value.canvas.strokes)
        assertTrue(engine.state.value.selectedStrokeIds.isEmpty())

        // Undo delete restores target
        engine.undo()
        assertEquals(2, engine.state.value.canvas.strokes.size)
        assertNotNull(engine.state.value.canvas.strokes.find { it.id == StrokeId("target") })
    }

    @Test
    fun verticalSpaceDragShiftsLowerStrokesAndUndoRestoresHeightAndPositions() {
        val upper = horizontalStroke("upper", y = 100f)
        val lower = horizontalStroke("lower", y = 300f)
        val engine = InkEngine(
            initial = emptyCanvas(logicalHeight = 700f, strokes = listOf(upper, lower)),
            onCommit = {},
        )
        engine.setTool(ActiveToolKind.VERTICAL_SPACE)

        engine.onStylusSamples(
            listOf(
                sample(100f, 200f, StylusAction.DOWN, timeUs = 0L),
                sample(100f, 260f, StylusAction.MOVE, timeUs = 10_000L),
                sample(100f, 300f, StylusAction.UP, timeUs = 20_000L),
            ),
            identityCoords,
        )

        assertNull(engine.state.value.verticalDividerY)
        assertEquals(800f, engine.state.value.canvas.logicalHeight, 1e-3f)
        val shiftedLower = engine.state.value.canvas.strokes.first { it.id == StrokeId("lower") }
        assertEquals(400f, shiftedLower.points.first().y, 1e-3f)
        assertEquals(upper, engine.state.value.canvas.strokes.first { it.id == StrokeId("upper") })

        engine.undo()
        assertEquals(700f, engine.state.value.canvas.logicalHeight, 1e-3f)
        assertEquals(lower, engine.state.value.canvas.strokes.first { it.id == StrokeId("lower") })
    }

    @Test
    fun barrelButtonTemporarilyErasesWithoutSwitchingSelectedPenTool() {
        val existing = horizontalStroke("existing", y = 100f)
        val engine = InkEngine(
            initial = emptyCanvas(strokes = listOf(existing)),
            onCommit = {},
        )
        assertEquals(ActiveToolKind.PEN, engine.state.value.activeTool)
        assertEquals(BarrelAction.STROKE_ERASER, engine.state.value.barrelAction)

        // Hold barrel button and drag over `existing`
        engine.onStylusSamples(
            listOf(
                sample(100f, 100f, StylusAction.DOWN, isBarrelPressed = true, timeUs = 0L),
                sample(105f, 100f, StylusAction.UP, isBarrelPressed = true, timeUs = 10_000L),
            ),
            identityCoords,
        )

        assertTrue(engine.state.value.canvas.strokes.isEmpty(), "Barrel button should erase hit stroke")
        assertEquals(ActiveToolKind.PEN, engine.state.value.activeTool, "Selected PEN tool must not change")
        assertTrue(engine.state.value.canUndo)

        // Releasing barrel button resumes PEN drawing
        engine.onStylusSamples(
            listOf(
                sample(200f, 200f, StylusAction.DOWN, isBarrelPressed = false, timeUs = 20_000L),
                sample(240f, 200f, StylusAction.UP, isBarrelPressed = false, timeUs = 30_000L),
            ),
            identityCoords,
        )
        assertEquals(1, engine.state.value.canvas.strokes.size)
        assertEquals(StrokeTool.PEN, engine.state.value.canvas.strokes.single().tool)
    }

    @Test
    fun barrelButtonWithPanActionInvokesOnPanDeltaInsteadOfDrawing() {
        val panDeltas = mutableListOf<Pair<Float, Float>>()
        val engine = InkEngine(
            initial = emptyCanvas(),
            onCommit = {},
            onPanDelta = { dx, dy -> panDeltas.add(dx to dy) },
        )
        engine.setBarrelAction(BarrelAction.PAN)

        engine.onStylusSamples(
            listOf(
                sample(100f, 100f, StylusAction.DOWN, isBarrelPressed = true, timeUs = 0L),
                sample(115f, 125f, StylusAction.MOVE, isBarrelPressed = true, timeUs = 10_000L),
                sample(115f, 125f, StylusAction.UP, isBarrelPressed = true, timeUs = 20_000L),
            ),
            identityCoords,
        )

        assertTrue(engine.state.value.canvas.strokes.isEmpty())
        assertEquals(listOf(15f to 25f), panDeltas)
    }

    @Test
    fun drawingWithin120OfLogicalHeightExtendsHeightBy350() {
        val engine = InkEngine(
            initial = emptyCanvas(logicalHeight = 700f),
            onCommit = {},
        )

        // Draw near bottom: y = 600f >= 700f - 120f (580f)
        engine.onStylusSamples(
            listOf(
                sample(100f, 550f, StylusAction.DOWN, timeUs = 0L),
                sample(120f, 600f, StylusAction.UP, timeUs = 10_000L),
            ),
            identityCoords,
        )

        assertEquals(1, engine.state.value.canvas.strokes.size)
        assertEquals(1050f, engine.state.value.canvas.logicalHeight, 1e-3f)

        // Undo reverts both the stroke and the auto-growth height
        engine.undo()
        assertTrue(engine.state.value.canvas.strokes.isEmpty())
        assertEquals(700f, engine.state.value.canvas.logicalHeight, 1e-3f)
    }

    @Test
    fun setBackgroundAndAddVerticalSpaceCommitAndSupportUndo() {
        val commits = mutableListOf<InkCanvasData>()
        val engine = InkEngine(
            initial = emptyCanvas(logicalHeight = 700f, background = PaperBackground.GRID),
            onCommit = { commits.add(it) },
        )

        engine.setBackground(PaperBackground.DOT)
        assertEquals(PaperBackground.DOT, engine.state.value.canvas.background)
        assertEquals(1, commits.size)

        engine.addVerticalSpace(350f)
        assertEquals(1050f, engine.state.value.canvas.logicalHeight, 1e-3f)
        assertEquals(2, commits.size)

        engine.undo()
        assertEquals(700f, engine.state.value.canvas.logicalHeight, 1e-3f)
        assertEquals(3, commits.size)

        engine.undo()
        assertEquals(PaperBackground.GRID, engine.state.value.canvas.background)
        assertEquals(4, commits.size)
    }

    @Test
    fun historyStackEvictsOldestBeyondMaxEntriesAndClearsRedoOnPush() {
        val stack = InkHistoryStack(maxEntries = 2)
        val c1 = AddStroke(horizontalStroke("1", 10f))
        val c2 = AddStroke(horizontalStroke("2", 20f))
        val c3 = AddStroke(horizontalStroke("3", 30f))

        stack.push(c1)
        stack.push(c2)
        stack.push(c3) // evicts c1

        assertEquals(c3, stack.undo())
        assertTrue(stack.canRedo)

        // New push clears redo stack
        val c4 = AddStroke(horizontalStroke("4", 40f))
        stack.push(c4)
        assertFalse(stack.canRedo)

        assertEquals(c4, stack.undo())
        assertEquals(c2, stack.undo())
        assertNull(stack.undo())
    }

    @Test
    fun cancelDuringStrokeAndAreaEraserDragsRevertsLivePreviewWithoutCommit() {
        val original = Stroke(
            id = StrokeId("orig-cancel"),
            tool = StrokeTool.PEN,
            colorArgb = 0xFFCDD6F4.toInt(),
            baseWidth = 2.4f,
            points = (0 until 10).map { i ->
                StrokePoint(x = 100f + i * 20f, y = 100f, pressure = 0.5f, timeOffsetMs = i * 10)
            },
        )
        val commits = mutableListOf<InkCanvasData>()
        val engine = InkEngine(
            initial = emptyCanvas(strokes = listOf(original)),
            onCommit = { commits.add(it) },
        )

        // Stroke eraser CANCEL reverts live erase
        engine.setTool(ActiveToolKind.STROKE_ERASER)
        engine.onStylusSamples(
            listOf(
                sample(180f, 100f, StylusAction.DOWN, timeUs = 0L),
            ),
            identityCoords,
        )
        assertTrue(engine.state.value.canvas.strokes.isEmpty(), "Live preview should hide erased stroke")
        engine.onStylusSamples(
            listOf(
                sample(180f, 100f, StylusAction.CANCEL, timeUs = 10_000L),
            ),
            identityCoords,
        )
        assertEquals(listOf(original), engine.state.value.canvas.strokes)
        assertFalse(engine.state.value.canUndo)
        assertTrue(commits.isEmpty())

        // Area eraser CANCEL reverts live split
        engine.setTool(ActiveToolKind.AREA_ERASER)
        engine.onStylusSamples(
            listOf(
                sample(180f, 100f, StylusAction.DOWN, timeUs = 20_000L),
            ),
            identityCoords,
        )
        assertEquals(2, engine.state.value.canvas.strokes.size, "Live preview should show split sub-strokes")
        engine.onStylusSamples(
            listOf(
                sample(180f, 100f, StylusAction.CANCEL, timeUs = 30_000L),
            ),
            identityCoords,
        )
        assertEquals(listOf(original), engine.state.value.canvas.strokes)
        assertFalse(engine.state.value.canUndo)
        assertTrue(commits.isEmpty())
    }

    @Test
    fun undoAndSetToolMidGestureCancelInFlightPreviewAndBarrelOverrideCleanly() {
        val commits = mutableListOf<InkCanvasData>()
        val engine = InkEngine(
            initial = emptyCanvas(logicalHeight = 700f),
            onCommit = { commits.add(it) },
        )

        // Draw one committed stroke at y = 300
        engine.onStylusSamples(
            listOf(
                sample(50f, 300f, StylusAction.DOWN, timeUs = 0L),
                sample(150f, 300f, StylusAction.UP, timeUs = 10_000L),
            ),
            identityCoords,
        )
        val committedStroke = engine.state.value.canvas.strokes.single()
        assertEquals(1, commits.size)

        // Start a barrel-button stroke-eraser override mid-gesture (hides stroke in live preview)
        engine.onStylusSamples(
            listOf(
                sample(100f, 300f, StylusAction.DOWN, isBarrelPressed = true, timeUs = 20_000L),
            ),
            identityCoords,
        )
        assertTrue(engine.state.value.canvas.strokes.isEmpty(), "Live barrel erase should preview removal")

        // Calling setTool mid-override cancels the override and restores the stroke
        engine.setTool(ActiveToolKind.VERTICAL_SPACE)
        assertEquals(listOf(committedStroke), engine.state.value.canvas.strokes)
        assertEquals(1, commits.size)

        // Start a VerticalSpace live-preview drag (without UP)
        engine.onStylusSamples(
            listOf(
                sample(100f, 200f, StylusAction.DOWN, timeUs = 30_000L),
                sample(100f, 320f, StylusAction.MOVE, timeUs = 40_000L),
            ),
            identityCoords,
        )
        assertEquals(820f, engine.state.value.canvas.logicalHeight, 1e-3f)
        assertNotNull(engine.state.value.verticalDividerY)

        // Calling undo() mid-drag cancels the vertical space preview first, then cleanly undoes the drawn stroke
        engine.undo()
        assertNull(engine.state.value.verticalDividerY)
        assertEquals(700f, engine.state.value.canvas.logicalHeight, 1e-3f)
        assertTrue(engine.state.value.canvas.strokes.isEmpty())
        assertFalse(engine.state.value.canUndo)
        assertTrue(engine.state.value.canRedo)
        assertEquals(2, commits.size)
    }

    @Test
    fun droppedUpFollowedByNewDownWithOverrideRevertsLivePreviewWithoutCorruptingUndo() {
        val original = horizontalStroke("existing", y = 100f)
        val commits = mutableListOf<InkCanvasData>()
        val engine = InkEngine(
            initial = emptyCanvas(logicalHeight = 700f, strokes = listOf(original)),
            onCommit = { commits.add(it) },
        )

        // Start a barrel-button stroke-eraser gesture that hides `existing` in live preview, then DROP the UP event
        engine.onStylusSamples(
            listOf(
                sample(100f, 100f, StylusAction.DOWN, isBarrelPressed = true, timeUs = 0L),
            ),
            identityCoords,
        )
        assertTrue(engine.state.value.canvas.strokes.isEmpty(), "Uncommitted barrel erase should hide stroke in preview")
        assertTrue(commits.isEmpty())

        // Next DOWN arrives as a normal PEN stroke without an intervening UP/CANCEL
        engine.onStylusSamples(
            listOf(
                sample(200f, 250f, StylusAction.DOWN, isBarrelPressed = false, timeUs = 10_000L),
                sample(260f, 250f, StylusAction.MOVE, isBarrelPressed = false, timeUs = 20_000L),
                sample(320f, 250f, StylusAction.UP, isBarrelPressed = false, timeUs = 30_000L),
            ),
            identityCoords,
        )

        // The uncommitted erase must have been reverted before the new stroke committed
        assertEquals(2, engine.state.value.canvas.strokes.size)
        assertEquals(original, engine.state.value.canvas.strokes[0])
        assertEquals(1, commits.size)
        assertTrue(engine.state.value.canUndo)

        // Single undo removes only the pen stroke and leaves `original` intact
        engine.undo()
        assertEquals(listOf(original), engine.state.value.canvas.strokes)
        assertFalse(engine.state.value.canUndo)
    }

    @Test
    fun verticalSpaceDraggedUpwardAtMinHeightBelowAllStrokesPushesNoUndoAndSkipsCommit() {
        val upper = horizontalStroke("upper", y = 100f)
        val commits = mutableListOf<InkCanvasData>()
        val engine = InkEngine(
            initial = emptyCanvas(logicalHeight = 400f, strokes = listOf(upper)),
            onCommit = { commits.add(it) },
        )
        engine.setTool(ActiveToolKind.VERTICAL_SPACE)

        engine.onStylusSamples(
            listOf(
                sample(100f, 350f, StylusAction.DOWN, timeUs = 0L),
                sample(100f, 250f, StylusAction.MOVE, timeUs = 10_000L),
            ),
            identityCoords,
        )
        // Divider stays clamped at anchor because no strokes are below it and height is already at MIN_CANVAS_HEIGHT
        assertEquals(350f, engine.state.value.verticalDividerY)
        assertEquals(400f, engine.state.value.canvas.logicalHeight, 1e-3f)

        engine.onStylusSamples(
            listOf(
                sample(100f, 250f, StylusAction.UP, timeUs = 20_000L),
            ),
            identityCoords,
        )

        assertNull(engine.state.value.verticalDividerY)
        assertEquals(400f, engine.state.value.canvas.logicalHeight, 1e-3f)
        assertFalse(engine.state.value.canUndo)
        assertTrue(commits.isEmpty())
    }

    @Test
    fun defaultPenAndHighlighterStampSemanticColorRolesAndRoleSettersOverride() {
        val engine = InkEngine(initial = emptyCanvas(), onCommit = {})
        assertEquals(InkColorRole.TEXT, engine.state.value.penColorRole)
        assertEquals(InkColorRole.WARNING, engine.state.value.highlighterColorRole)

        // Default pen stroke stamps TEXT role
        engine.onStylusSamples(
            listOf(
                sample(10f, 10f, StylusAction.DOWN, timeUs = 0L),
                sample(50f, 10f, StylusAction.UP, timeUs = 10_000L),
            ),
            identityCoords,
        )
        assertEquals(InkColorRole.TEXT, engine.state.value.canvas.strokes.last().colorRole)

        // Explicit DANGER role stamps DANGER role and fallback ARGB
        engine.setPenColorRole(InkColorRole.DANGER, 0xFFDC2626.toInt())
        engine.onStylusSamples(
            listOf(
                sample(10f, 30f, StylusAction.DOWN, timeUs = 20_000L),
                sample(50f, 30f, StylusAction.UP, timeUs = 30_000L),
            ),
            identityCoords,
        )
        val dangerStroke = engine.state.value.canvas.strokes.last()
        assertEquals(InkColorRole.DANGER, dangerStroke.colorRole)
        assertEquals(0xFFDC2626.toInt(), dangerStroke.colorArgb)

        // Raw ARGB setter clears colorRole to null
        engine.setPenColor(0xFF112233.toInt())
        assertNull(engine.state.value.penColorRole)
        engine.onStylusSamples(
            listOf(
                sample(10f, 50f, StylusAction.DOWN, timeUs = 40_000L),
                sample(50f, 50f, StylusAction.UP, timeUs = 50_000L),
            ),
            identityCoords,
        )
        val rawStroke = engine.state.value.canvas.strokes.last()
        assertNull(rawStroke.colorRole)
        assertEquals(0xFF112233.toInt(), rawStroke.colorArgb)

        // Default highlighter stamps WARNING role
        engine.setTool(ActiveToolKind.HIGHLIGHTER)
        engine.onStylusSamples(
            listOf(
                sample(10f, 70f, StylusAction.DOWN, timeUs = 60_000L),
                sample(50f, 70f, StylusAction.UP, timeUs = 70_000L),
            ),
            identityCoords,
        )
        assertEquals(InkColorRole.WARNING, engine.state.value.canvas.strokes.last().colorRole)

        // Explicit highlighter role & raw ARGB clear
        engine.setHighlighterColorRole(InkColorRole.TEAL, 0xFF0D9488.toInt())
        engine.onStylusSamples(
            listOf(
                sample(10f, 90f, StylusAction.DOWN, timeUs = 80_000L),
                sample(50f, 90f, StylusAction.UP, timeUs = 90_000L),
            ),
            identityCoords,
        )
        val tealStroke = engine.state.value.canvas.strokes.last()
        assertEquals(InkColorRole.TEAL, tealStroke.colorRole)
        assertEquals(0xFF0D9488.toInt(), tealStroke.colorArgb)

        engine.setHighlighterColor(0xFF445566.toInt())
        assertNull(engine.state.value.highlighterColorRole)
    }

    @Test
    fun legacyStrokeJsonWithoutColorRoleDeserializesWithNullRoleAndPreservesArgb() {
        val rawJson = """
            {
              "id": "legacy-1",
              "tool": "PEN",
              "colorArgb": -15654349,
              "baseWidth": 2.5,
              "points": [{"x": 1.0, "y": 2.0, "pressure": 0.5, "timeOffsetMs": 0}]
            }
        """.trimIndent()
        val decoded = SketchifyJson.decodeFromString(Stroke.serializer(), rawJson)
        assertNull(decoded.colorRole)
        assertEquals(-15654349, decoded.colorArgb)
        assertEquals(StrokeId("legacy-1"), decoded.id)
    }

    @Test
    fun areaEraserPreservesColorRoleOnSplitSubStrokes() {
        val original = Stroke(
            id = StrokeId("role-orig"),
            tool = StrokeTool.PEN,
            colorArgb = 0xFFCDD6F4.toInt(),
            baseWidth = 2.4f,
            points = (0 until 10).map { i ->
                StrokePoint(x = 100f + i * 20f, y = 100f, pressure = 0.5f, timeOffsetMs = i * 10)
            },
            colorRole = InkColorRole.PRIMARY,
        )
        var subSeq = 0
        val engine = InkEngine(
            initial = emptyCanvas(strokes = listOf(original)),
            onCommit = {},
            newStrokeId = { StrokeId("role-sub-${++subSeq}") },
        )
        engine.setTool(ActiveToolKind.AREA_ERASER)
        engine.setEraserRadius(12f)
        engine.onStylusSamples(
            listOf(
                sample(180f, 80f, StylusAction.DOWN, timeUs = 0L),
                sample(180f, 100f, StylusAction.MOVE, timeUs = 5_000L),
                sample(180f, 120f, StylusAction.UP, timeUs = 10_000L),
            ),
            identityCoords,
        )
        val split = engine.state.value.canvas.strokes
        assertEquals(2, split.size)
        assertTrue(split.all { it.colorRole == InkColorRole.PRIMARY })
    }

    private fun emptyCanvas(
        logicalHeight: Float = 700f,
        background: PaperBackground = PaperBackground.GRID,
        strokes: List<Stroke> = emptyList(),
    ) = InkCanvasData(
        canvasId = CanvasId("canvas-test"),
        logicalWidth = 1000f,
        logicalHeight = logicalHeight,
        background = background,
        strokes = strokes,
        updatedAtEpochMs = 1_000L,
    )

    private fun horizontalStroke(id: String, y: Float): Stroke = Stroke(
        id = StrokeId(id),
        tool = StrokeTool.PEN,
        colorArgb = 0xFFCDD6F4.toInt(),
        baseWidth = 2.4f,
        points = listOf(
            StrokePoint(50f, y, 0.5f, 0),
            StrokePoint(100f, y, 0.5f, 10),
            StrokePoint(150f, y, 0.5f, 20),
        ),
    )

    private fun sample(
        x: Float,
        y: Float,
        action: StylusAction,
        pressure: Float = 0.5f,
        isBarrelPressed: Boolean = false,
        isEraserTip: Boolean = false,
        timeUs: Long = 0L,
    ) = StylusSample(
        xPx = x,
        yPx = y,
        pressure = pressure,
        isBarrelPressed = isBarrelPressed,
        isEraserTip = isEraserTip,
        action = action,
        timestampUs = timeUs,
    )
}

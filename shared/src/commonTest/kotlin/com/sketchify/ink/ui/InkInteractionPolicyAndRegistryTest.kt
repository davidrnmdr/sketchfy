package com.sketchify.ink.ui

import com.sketchify.data.InkCanvasStore
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.InkColorRole
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import com.sketchify.ink.tools.MIN_CANVAS_HEIGHT
import com.sketchify.ui.editor.BlockEditorReducer
import com.sketchify.ui.editor.BlockEditorState
import com.sketchify.ui.editor.EditorAction
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InkInteractionPolicyAndRegistryTest {

    @Test
    fun `InkInteractionPolicy exposes exact desktop editable capabilities when readOnly is false`() {
        val policy = InkInteractionPolicy(readOnly = false)
        assertTrue(policy.showDrawingToolbar)
        assertTrue(policy.acceptsStylusDrawing)
        assertEquals(InlineTapAction.NONE, policy.inlineTapAction)
        assertFalse(policy.allowFocusPinchZoom)
    }

    @Test
    fun `InkInteractionPolicy exposes exact Android viewer capabilities when readOnly is true`() {
        val policy = InkInteractionPolicy(readOnly = true)
        assertFalse(policy.showDrawingToolbar)
        assertFalse(policy.acceptsStylusDrawing)
        assertEquals(InlineTapAction.OPEN_FOCUS_VIEWER, policy.inlineTapAction)
        assertTrue(policy.allowFocusPinchZoom)
    }

    @Test
    fun `InkToolbarPresets uses semantic roles resolving to exact Catppuccin Mocha colors and calibrated pen widths`() {
        val mochaPalette = BuiltInThemes.CatppuccinMocha.palette
        assertEquals(
            listOf(
                InkColorRole.TEXT,
                InkColorRole.SKY,
                InkColorRole.PRIMARY,
                InkColorRole.WARM,
                InkColorRole.SUCCESS,
                InkColorRole.DANGER,
                InkColorRole.WARNING,
            ),
            InkToolbarPresets.PenColors.map { it.role },
        )
        assertEquals(
            listOf(
                0xFFCDD6F4.toInt(),
                0xFF89DCEB.toInt(),
                0xFFCBA6F7.toInt(),
                0xFFFAB387.toInt(),
                0xFFA6E3A1.toInt(),
                0xFFF38BA8.toInt(),
                0xFFF9E2AF.toInt(),
            ),
            InkToolbarPresets.PenColors.map { mochaPalette.argbFor(it.role) },
        )
        assertEquals(
            listOf(
                InkColorRole.WARNING,
                InkColorRole.PINK,
                InkColorRole.TEAL,
                InkColorRole.WARM,
            ),
            InkToolbarPresets.HighlighterColors.map { it.role },
        )
        assertEquals(
            listOf(
                0xFFF9E2AF.toInt(),
                0xFFF5C2E7.toInt(),
                0xFF94E2D5.toInt(),
                0xFFFAB387.toInt(),
            ),
            InkToolbarPresets.HighlighterColors.map { mochaPalette.argbFor(it.role) },
        )
        assertEquals(listOf(1.6f, 2.4f, 4.2f), InkToolbarPresets.PenWidths.map { it.baseWidth })
    }

    @Test
    fun `InkSurfaceRegistry routes inline hits accurately and excludes toolbar and outside areas`() {
        val registry = InkSurfaceRegistry()
        val c1 = CanvasId("canvas-1")
        val c2 = CanvasId("canvas-2")

        // Inline canvas 1 draw area (toolbar above y=120 is NOT registered)
        registry.registerSurface(
            canvasId = c1,
            viewport = SurfaceViewport(leftPx = 100f, topPx = 120f, rightPx = 900f, bottomPx = 620f, scale = 0.8f),
            layer = SurfaceLayer.INLINE,
        )
        registry.registerSurface(
            canvasId = c2,
            viewport = SurfaceViewport(leftPx = 100f, topPx = 700f, rightPx = 900f, bottomPx = 1100f, scale = 0.8f),
            layer = SurfaceLayer.INLINE,
        )

        // Above draw area (toolbar) -> NOT consumed
        assertFalse(registry.shouldConsumePointer(250f, 80f))
        assertNull(registry.hitTestSurface(250f, 80f))

        // Inside canvas 1 -> consumed and resolves to c1 INLINE
        assertTrue(registry.shouldConsumePointer(250f, 200f))
        val hit1 = registry.hitTestSurface(250f, 200f)
        assertNotNull(hit1)
        assertEquals(c1, hit1.canvasId)
        assertEquals(SurfaceLayer.INLINE, hit1.layer)

        // Gap between canvases -> NOT consumed
        assertFalse(registry.shouldConsumePointer(250f, 660f))

        // Inside canvas 2 -> consumed and resolves to c2 INLINE
        assertTrue(registry.shouldConsumePointer(500f, 850f))
        assertEquals(c2, registry.hitTestSurface(500f, 850f)?.canvasId)

        // Unregister c1 -> c1 area no longer consumed, c2 unaffected
        registry.unregisterSurface(c1, SurfaceLayer.INLINE)
        assertFalse(registry.shouldConsumePointer(250f, 200f))
        assertTrue(registry.shouldConsumePointer(500f, 850f))
    }

    @Test
    fun `Focus overlay takes strict precedence over inline surfaces and preserves inline registration on close`() {
        val registry = InkSurfaceRegistry()
        val c1 = CanvasId("canvas-1")
        val c2 = CanvasId("canvas-2")

        val inlineViewport1 = SurfaceViewport(100f, 100f, 900f, 600f, scale = 0.8f)
        val inlineViewport2 = SurfaceViewport(100f, 650f, 900f, 1050f, scale = 0.8f)
        val focusViewport1 = SurfaceViewport(0f, 64f, 1280f, 820f, scale = 1.2f, panX = 40f, panY = 20f)

        registry.registerSurface(c1, inlineViewport1, SurfaceLayer.INLINE)
        registry.registerSurface(c2, inlineViewport2, SurfaceLayer.INLINE)

        // Opening focus mode for c1 before focus surface lays out must block inline leak-through
        registry.setFocusedCanvas(c1)
        assertFalse(registry.shouldConsumePointer(200f, 200f))
        assertFalse(registry.shouldConsumePointer(200f, 800f))

        // Once focus draw surface registers, focus toolbar (y < 64) is NOT consumed, draw surface IS
        registry.registerSurface(c1, focusViewport1, SurfaceLayer.FOCUS)
        assertFalse(registry.shouldConsumePointer(300f, 30f))
        assertTrue(registry.shouldConsumePointer(300f, 200f))
        val focusHit = registry.hitTestSurface(300f, 200f)
        assertNotNull(focusHit)
        assertEquals(c1, focusHit.canvasId)
        assertEquals(SurfaceLayer.FOCUS, focusHit.layer)
        assertEquals(1.2f, focusHit.viewport.scale)

        // Point inside inline c2 but outside focus draw area (y = 850) must NOT leak to inline c2
        assertFalse(registry.shouldConsumePointer(300f, 850f))

        // Closing focus overlay unregisters FOCUS layer without wiping inline c1
        registry.unregisterSurface(c1, SurfaceLayer.FOCUS)
        registry.setFocusedCanvas(null)
        val inlineHitAfterClose = registry.hitTestSurface(200f, 200f)
        assertNotNull(inlineHitAfterClose)
        assertEquals(c1, inlineHitAfterClose.canvasId)
        assertEquals(SurfaceLayer.INLINE, inlineHitAfterClose.layer)
        assertEquals(0.8f, inlineHitAfterClose.viewport.scale)
    }

    @Test
    fun `modal blocking suppresses both inline and Focus pointer consumption`() {
        val registry = InkSurfaceRegistry()
        val c1 = CanvasId("canvas-1")

        registry.registerSurface(c1, SurfaceViewport(0f, 0f, 1000f, 800f, scale = 1f), SurfaceLayer.INLINE)
        registry.registerSurface(c1, SurfaceViewport(0f, 64f, 1280f, 820f, scale = 1f), SurfaceLayer.FOCUS)
        registry.setFocusedCanvas(c1)

        assertTrue(registry.shouldConsumePointer(400f, 400f))

        registry.setBlockedByModal(true)
        assertFalse(registry.shouldConsumePointer(400f, 400f))
        assertNull(registry.hitTestSurface(400f, 400f))

        registry.setFocusedCanvas(null)
        assertFalse(registry.shouldConsumePointer(400f, 400f))

        registry.setBlockedByModal(false)
        assertTrue(registry.shouldConsumePointer(400f, 400f))
    }

    @Test
    fun `SurfaceGestureLatch latches on DOWN and prevents strokes from jumping canvases mid-drag`() {
        val registry = InkSurfaceRegistry()
        val c1 = CanvasId("canvas-1")
        val c2 = CanvasId("canvas-2")

        registry.registerSurface(c1, SurfaceViewport(0f, 0f, 500f, 300f, scale = 1f), SurfaceLayer.INLINE)
        registry.registerSurface(c2, SurfaceViewport(0f, 350f, 500f, 650f, scale = 1f), SurfaceLayer.INLINE)

        val latch1 = SurfaceGestureLatch(c1, SurfaceLayer.INLINE)
        val latch2 = SurfaceGestureLatch(c2, SurfaceLayer.INLINE)

        val downInC1 = sample(100f, 100f, StylusAction.DOWN, 1_000L)
        val moveStillInC1 = sample(150f, 200f, StylusAction.MOVE, 2_000L)
        val moveDraggedIntoC2 = sample(150f, 420f, StylusAction.MOVE, 3_000L)
        val upInC2 = sample(150f, 500f, StylusAction.UP, 4_000L)

        // Batch 1: DOWN + MOVE in c1
        val batch1 = listOf(downInC1, moveStillInC1)
        assertEquals(batch1, latch1.filterForSurface(batch1, registry, null))
        assertTrue(latch2.filterForSurface(batch1, registry, null).isEmpty())
        assertTrue(latch1.isLatched)
        assertFalse(latch2.isLatched)

        // Batch 2: stylus drags across into c2's bounds and releases there
        val batch2 = listOf(moveDraggedIntoC2, upInC2)
        assertEquals(batch2, latch1.filterForSurface(batch2, registry, null))
        assertTrue(latch2.filterForSurface(batch2, registry, null).isEmpty())
        assertFalse(latch1.isLatched)
        assertFalse(latch2.isLatched)

        // Next stroke starts in c2 -> now c2 latches and c1 ignores it
        val quickTapInC2 = listOf(
            sample(200f, 400f, StylusAction.DOWN, 5_000L),
            sample(205f, 405f, StylusAction.UP, 6_000L),
        )
        assertTrue(latch1.filterForSurface(quickTapInC2, registry, null).isEmpty())
        assertEquals(quickTapInC2, latch2.filterForSurface(quickTapInC2, registry, null))
        assertFalse(latch2.isLatched)
    }

    @Test
    fun `SurfaceGestureLatch emits synthetic CANCEL before DOWN when already latched`() {
        val registry = InkSurfaceRegistry()
        val c1 = CanvasId("canvas-1")
        registry.registerSurface(c1, SurfaceViewport(0f, 0f, 500f, 300f, scale = 1f), SurfaceLayer.INLINE)

        val latch = SurfaceGestureLatch(c1, SurfaceLayer.INLINE)

        // Initial DOWN latches c1 (UP is dropped)
        val firstDown = sample(100f, 100f, StylusAction.DOWN, 1_000L)
        assertEquals(listOf(firstDown), latch.filterForSurface(listOf(firstDown), registry, null))
        assertTrue(latch.isLatched)

        // Second DOWN on the SAME surface emits synthetic CANCEL followed by the new DOWN
        val secondDown = sample(140f, 120f, StylusAction.DOWN, 2_000L)
        val reLatched = latch.filterForSurface(listOf(secondDown), registry, null)
        assertEquals(
            listOf(secondDown.copy(action = StylusAction.CANCEL), secondDown),
            reLatched,
        )
        assertTrue(latch.isLatched)

        // Third DOWN outside the surface emits synthetic CANCEL and unlatches
        val outsideDown = sample(800f, 800f, StylusAction.DOWN, 3_000L)
        val cancelled = latch.filterForSurface(listOf(outsideDown), registry, null)
        assertEquals(listOf(outsideDown.copy(action = StylusAction.CANCEL)), cancelled)
        assertFalse(latch.isLatched)
    }

    @Test
    fun `CoalescedCanvasSaver coalesces rapid saves flushes synchronously and reports errors`() {
        val saved = mutableListOf<InkCanvasData>()
        var failWith: Exception? = null
        val store = object : InkCanvasStore {
            override fun load(canvasId: CanvasId): InkCanvasData? = null
            override fun save(canvas: InkCanvasData, markDirty: Boolean) {
                failWith?.let { throw it }
                saved.add(canvas)
            }
            override fun delete(canvasId: CanvasId) = Unit
        }
        val errors = mutableListOf<String>()
        val dispatcher = QueuedTestDispatcher()
        val saver = CoalescedCanvasSaver(
            store = store,
            onSaveError = { errors.add(it) },
            dispatcher = dispatcher,
        )
        try {
            fun snapshot(ts: Long) = InkCanvasData(
                canvasId = CanvasId("c-save"),
                logicalWidth = 1000f,
                logicalHeight = 700f,
                background = PaperBackground.GRID,
                strokes = emptyList(),
                updatedAtEpochMs = ts,
            )

            // Enqueue 3 rapid commits before worker runs -> coalesced to only the latest snapshot
            saver.enqueue(snapshot(1L))
            saver.enqueue(snapshot(2L))
            saver.enqueue(snapshot(3L))
            assertTrue(saved.isEmpty())

            dispatcher.runAll()
            assertEquals(listOf(3L), saved.map { it.updatedAtEpochMs })

            // flushPending writes latest snapshot synchronously without waiting for dispatcher
            saver.enqueue(snapshot(4L))
            saver.enqueue(snapshot(5L))
            saver.flushPending()
            assertEquals(listOf(3L, 5L), saved.map { it.updatedAtEpochMs })

            // Subsequent worker drain must not duplicate already-flushed snapshot
            dispatcher.runAll()
            assertEquals(listOf(3L, 5L), saved.map { it.updatedAtEpochMs })

            // Exceptions from store.save are caught and forwarded to onSaveError without throwing
            failWith = IllegalStateException("disk full")
            saver.enqueue(snapshot(6L))
            saver.flushPending()
            assertEquals(listOf("disk full"), errors)
        } finally {
            saver.close()
        }
    }

    @Test
    fun `SurfaceViewport converts window coordinates to logical canvas coords with zoom pan and scroll offset`() {
        // Focus mode with zoom = 2.0x and pan = (80, -40) inside a canvas starting at window (0, 64)
        val focusViewport = SurfaceViewport(
            leftPx = 0f,
            topPx = 64f,
            rightPx = 1280f,
            bottomPx = 820f,
            scale = 2.0f,
            panX = 80f,
            panY = -40f,
        )
        val (fx, fy) = focusViewport.toCanvasCoords(clientXPx = 280f, clientYPx = 224f)
        // (280 - 0 - 80) / 2 = 100, (224 - 64 - (-40)) / 2 = 100
        assertApprox(100f, fx)
        assertApprox(100f, fy)

        // Inline canvas partially scrolled above the top of the window:
        // visible bounds topPx = 0, unclipped logical originYPx = -300, fit scale = 0.75
        val scrolledInlineViewport = SurfaceViewport(
            leftPx = 120f,
            topPx = 0f,
            rightPx = 870f,
            bottomPx = 450f,
            scale = 0.75f,
            originXPx = 120f,
            originYPx = -300f,
        )
        val (ix, iy) = scrolledInlineViewport.toCanvasCoords(clientXPx = 270f, clientYPx = 150f)
        // (270 - 120) / 0.75 = 200, (150 - (-300)) / 0.75 = 600
        assertApprox(200f, ix)
        assertApprox(600f, iy)
    }

    @Test
    fun `zoomAroundFocalPoint keeps logical point under cursor stationary and clamps to 0_5x to 4_0x`() {
        val initial = FocusCameraState(scale = 1.0f, panX = 100f, panY = 50f)
        val focalX = 400f
        val focalY = 250f
        val logicalBeforeX = (focalX - initial.panX) / initial.scale
        val logicalBeforeY = (focalY - initial.panY) / initial.scale

        val zoomedIn = zoomAroundFocalPoint(initial, zoomMultiplier = 2.0f, focalXInCanvasPx = focalX, focalYInCanvasPx = focalY)
        assertApprox(2.0f, zoomedIn.scale)
        assertApprox(logicalBeforeX, (focalX - zoomedIn.panX) / zoomedIn.scale)
        assertApprox(logicalBeforeY, (focalY - zoomedIn.panY) / zoomedIn.scale)

        val clampedMax = zoomAroundFocalPoint(zoomedIn, zoomMultiplier = 10.0f, focalXInCanvasPx = focalX, focalYInCanvasPx = focalY)
        assertApprox(MAX_FOCUS_ZOOM, clampedMax.scale)

        val clampedMin = zoomAroundFocalPoint(zoomedIn, zoomMultiplier = 0.01f, focalXInCanvasPx = focalX, focalYInCanvasPx = focalY)
        assertApprox(MIN_FOCUS_ZOOM, clampedMin.scale)
    }

    @Test
    fun `BlockEditorReducer UpdateInkBlock persists logicalHeight and background and clamps invalid height`() {
        val inkBlockId = BlockId("blk-ink")
        val textBlockId = BlockId("blk-text")
        val note = Note(
            id = NoteId("note-1"),
            parentNoteId = null,
            title = "Math Proof",
            sortOrder = 0.0,
            blocks = listOf(
                TextBlock(textBlockId, TextStyle.PARAGRAPH, 100L, "Theorem:"),
                InkCanvasBlock(
                    id = inkBlockId,
                    updatedAtEpochMs = 100L,
                    canvasId = CanvasId("canvas-proof"),
                    logicalWidth = 1000f,
                    logicalHeight = 700f,
                    background = PaperBackground.GRID,
                ),
            ),
            createdAtEpochMs = 100L,
            updatedAtEpochMs = 100L,
        )
        val state = BlockEditorState(note = note, focusedBlockId = textBlockId)

        // Update height and paper background
        val updated = BlockEditorReducer.reduce(
            state = state,
            action = EditorAction.UpdateInkBlock(
                blockId = inkBlockId,
                logicalHeight = 1050f,
                background = PaperBackground.DOT,
            ),
            allNotes = listOf(note),
            nowMs = 500L,
        )
        val updatedInk = updated.note.blocks[1] as InkCanvasBlock
        assertEquals(1050f, updatedInk.logicalHeight)
        assertEquals(PaperBackground.DOT, updatedInk.background)
        assertEquals(500L, updatedInk.updatedAtEpochMs)
        assertEquals(500L, updated.note.updatedAtEpochMs)
        assertEquals(textBlockId, updated.focusedBlockId)

        // No-op update with identical metadata does not bump timestamps
        val unchanged = BlockEditorReducer.reduce(
            state = updated,
            action = EditorAction.UpdateInkBlock(
                blockId = inkBlockId,
                logicalHeight = 1050f,
                background = PaperBackground.DOT,
            ),
            allNotes = listOf(updated.note),
            nowMs = 900L,
        )
        assertEquals(updated, unchanged)

        // Height below MIN_CANVAS_HEIGHT clamps safely
        val clamped = BlockEditorReducer.reduce(
            state = updated,
            action = EditorAction.UpdateInkBlock(
                blockId = inkBlockId,
                logicalHeight = 50f,
                background = PaperBackground.RULED,
            ),
            allNotes = listOf(updated.note),
            nowMs = 1000L,
        )
        val clampedInk = clamped.note.blocks[1] as InkCanvasBlock
        assertEquals(MIN_CANVAS_HEIGHT, clampedInk.logicalHeight)
        assertEquals(PaperBackground.RULED, clampedInk.background)

        // Non-ink block ID is ignored safely
        val ignored = BlockEditorReducer.reduce(
            state = clamped,
            action = EditorAction.UpdateInkBlock(
                blockId = textBlockId,
                logicalHeight = 900f,
                background = PaperBackground.BLANK,
            ),
            allNotes = listOf(clamped.note),
            nowMs = 1100L,
        )
        assertEquals(clamped, ignored)
    }

    private fun sample(x: Float, y: Float, action: StylusAction, tsUs: Long): StylusSample = StylusSample(
        xPx = x,
        yPx = y,
        pressure = 0.5f,
        isBarrelPressed = false,
        isEraserTip = false,
        action = action,
        timestampUs = tsUs,
    )

    private fun assertApprox(expected: Float, actual: Float, tolerance: Float = 0.01f) {
        assertTrue(
            abs(expected - actual) <= tolerance,
            "Expected $expected ± $tolerance but got $actual",
        )
    }

    private class QueuedTestDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runAll() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }
}

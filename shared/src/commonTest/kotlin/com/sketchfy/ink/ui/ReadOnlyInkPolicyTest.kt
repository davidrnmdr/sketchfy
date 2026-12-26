package com.sketchfy.ink.ui

import com.sketchfy.domain.model.CanvasId
import com.sketchfy.domain.model.InkCanvasData
import com.sketchfy.domain.model.PaperBackground
import com.sketchfy.domain.model.Stroke
import com.sketchfy.domain.model.StrokeId
import com.sketchfy.domain.model.StrokePoint
import com.sketchfy.domain.model.StrokeTool
import com.sketchfy.data.InkCanvasStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ReadOnlyInkPolicyTest {

    @Test
    fun `readOnly policy disables drawing toolbar and stylus drawing while enabling focus viewer and pinch zoom`() {
        val policy = InkInteractionPolicy(readOnly = true)

        assertFalse(policy.showDrawingToolbar)
        assertFalse(policy.acceptsStylusDrawing)
        assertEquals(InlineTapAction.OPEN_FOCUS_VIEWER, policy.inlineTapAction)
        assertTrue(policy.allowFocusPinchZoom)
    }

    @Test
    fun `readOnly canvas store view delegates reads and never mutates underlying store`() {
        val canvasId = CanvasId("canvas-ro-1")
        val initialCanvas = InkCanvasData(
            canvasId = canvasId,
            logicalWidth = 1000f,
            logicalHeight = 700f,
            background = PaperBackground.GRID,
            strokes = listOf(
                Stroke(
                    id = StrokeId("stroke-1"),
                    tool = StrokeTool.PEN,
                    colorArgb = 0xFFCDD6F4.toInt(),
                    baseWidth = 2.4f,
                    points = listOf(
                        StrokePoint(10f, 10f, 0.5f, 0),
                        StrokePoint(40f, 30f, 0.6f, 16),
                    ),
                ),
            ),
            updatedAtEpochMs = 1_000L,
        )

        var saveCount = 0
        var deleteCount = 0
        val backingStore = object : InkCanvasStore {
            override fun load(canvasId: CanvasId): InkCanvasData? =
                if (canvasId == initialCanvas.canvasId) initialCanvas else null

            override fun save(canvas: InkCanvasData, markDirty: Boolean) {
                saveCount += 1
            }

            override fun delete(canvasId: CanvasId) {
                deleteCount += 1
            }
        }

        val readOnlyView = ReadOnlyInkCanvasStore(backingStore)

        val loaded = readOnlyView.load(canvasId)
        assertNotNull(loaded)
        assertEquals(initialCanvas, loaded)

        readOnlyView.save(initialCanvas.copy(updatedAtEpochMs = 2_000L), markDirty = true)
        readOnlyView.delete(canvasId)

        assertEquals(0, saveCount)
        assertEquals(0, deleteCount)
    }
}

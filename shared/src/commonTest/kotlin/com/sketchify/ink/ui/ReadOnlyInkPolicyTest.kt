package com.sketchify.ink.ui

import com.sketchify.data.InkCanvasStore
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import com.sketchify.ui.editor.BlockEditorReducer
import com.sketchify.ui.editor.BlockEditorState
import com.sketchify.ui.editor.EditorAction
import com.sketchify.ui.editor.SlashCommand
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

    @Test
    fun `BlockEditorReducer disables ink slash command and ink block insertion when allowInsertInkCanvas is false`() {
        assertTrue(SlashCommand.INK in BlockEditorReducer.matchingSlashCommands("", allowInsertInkCanvas = true))
        assertFalse(SlashCommand.INK in BlockEditorReducer.matchingSlashCommands("", allowInsertInkCanvas = false))
        assertTrue(BlockEditorReducer.matchingSlashCommands("ink", allowInsertInkCanvas = false).isEmpty())

        val textBlockId = BlockId("blk-1")
        val note = Note(
            id = NoteId("note-ro"),
            parentNoteId = null,
            title = "Android Note",
            sortOrder = 0.0,
            blocks = listOf(TextBlock(textBlockId, TextStyle.PARAGRAPH, 100L, "")),
            createdAtEpochMs = 100L,
            updatedAtEpochMs = 100L,
        )
        val initial = BlockEditorState(note = note, focusedBlockId = textBlockId)

        val typedSlashInk = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(textBlockId, "/ink", cursorOffset = 4),
            allNotes = listOf(note),
            nowMs = 200L,
            allowInsertInkCanvas = false,
        )
        val confirmed = BlockEditorReducer.reduce(
            state = typedSlashInk,
            action = EditorAction.PopupConfirm,
            allNotes = listOf(note),
            nowMs = 300L,
            allowInsertInkCanvas = false,
        )
        assertTrue(confirmed.note.blocks.none { it is InkCanvasBlock })

        val attemptedInsert = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.InsertBlockAfter(
                afterBlockId = textBlockId,
                block = InkCanvasBlock(BlockId("blk-ink"), 400L, CanvasId("c-blocked")),
            ),
            allNotes = listOf(note),
            nowMs = 400L,
            allowInsertInkCanvas = false,
        )
        assertEquals(initial, attemptedInsert)
    }
}

package com.sketchify.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import com.sketchify.data.ResolvedLink
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import com.sketchify.ui.editor.BlockEditorReducer
import com.sketchify.ui.editor.BlockEditorState
import com.sketchify.ui.editor.NoteEditorScreen
import com.sketchify.ui.theme.SketchifyTheme
import java.awt.Component
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NoteEditorSpacebarFocusTest {
    @OptIn(InternalComposeUiApi::class)
    @Test
    fun pressingSpacebarInFocusedTextBlockKeepsFocusAndInsertsSpace() {
        val blockId = BlockId("block-1")
        val initialNote = Note(
            id = NoteId("note-1"),
            parentNoteId = null,
            title = "Test",
            sortOrder = 0.0,
            blocks = listOf(
                TextBlock(
                    id = blockId,
                    style = TextStyle.PARAGRAPH,
                    updatedAtEpochMs = 1L,
                    text = "hello",
                ),
            ),
            createdAtEpochMs = 1L,
            updatedAtEpochMs = 1L,
        )
        var editorState by mutableStateOf(
            BlockEditorState(
                note = initialNote,
                focusedBlockId = blockId,
            ),
        )

        val scene = ImageComposeScene(width = 800, height = 600) {
            SketchifyTheme {
                NoteEditorScreen(
                    state = editorState,
                    backlinks = emptyList(),
                    resolveLink = { _, _ -> ResolvedLink(title = "Missing", isResolved = false) },
                    onAction = { action ->
                        editorState = BlockEditorReducer.reduce(
                            state = editorState,
                            action = action,
                            allNotes = listOf(editorState.note),
                            nowMs = 2L,
                        )
                    },
                    onNavigateLink = { _, _ -> },
                    onPasteImage = {},
                    inkCanvasSlot = {},
                )
            }
        }

        try {
            // Settle initial composition and LaunchedEffect(blockId) focus request.
            scene.render(0L)
            scene.render(16_000_000L)
            assertEquals(blockId, editorState.focusedBlockId)

            // Simulate the exact Windows AWT key sequence for Spacebar followed by 'w':
            // KEY_PRESSED -> KEY_TYPED -> KEY_RELEASED.
            val dummySource = object : Component() {}
            fun sendAwtKey(key: Key, awtKeyCode: Int, typedChar: Char) {
                scene.sendKeyEvent(
                    KeyEvent(
                        key = key,
                        type = KeyEventType.KeyDown,
                        nativeEvent = AwtKeyEvent(dummySource, AwtKeyEvent.KEY_PRESSED, 0L, 0, awtKeyCode, typedChar),
                    ),
                )
                scene.sendKeyEvent(
                    KeyEvent(
                        key = Key.Unknown,
                        type = KeyEventType.Unknown,
                        codePoint = typedChar.code,
                        nativeEvent = AwtKeyEvent(
                            dummySource,
                            AwtKeyEvent.KEY_TYPED,
                            0L,
                            0,
                            AwtKeyEvent.VK_UNDEFINED,
                            typedChar,
                        ),
                    ),
                )
                scene.sendKeyEvent(
                    KeyEvent(
                        key = key,
                        type = KeyEventType.KeyUp,
                        nativeEvent = AwtKeyEvent(dummySource, AwtKeyEvent.KEY_RELEASED, 0L, 0, awtKeyCode, typedChar),
                    ),
                )
            }

            sendAwtKey(Key.Spacebar, AwtKeyEvent.VK_SPACE, ' ')
            scene.render(32_000_000L)
            sendAwtKey(Key.W, AwtKeyEvent.VK_W, 'w')
            scene.render(48_000_000L)
            scene.render(64_000_000L)

            assertEquals(
                blockId,
                editorState.focusedBlockId,
                "Pressing Spacebar while typing in a text block must not unfocus the block",
            )
            val updatedText = (editorState.note.blocks.single() as TextBlock).text
            assertEquals("hello w", updatedText)

            // Clicking empty background space below the editor content should still unfocus the block.
            val emptyBackground = Offset(400f, 560f)
            scene.sendPointerEvent(PointerEventType.Press, position = emptyBackground)
            scene.render(80_000_000L)
            scene.sendPointerEvent(PointerEventType.Release, position = emptyBackground)
            scene.render(96_000_000L)

            assertNull(
                editorState.focusedBlockId,
                "Clicking empty editor background should still unfocus the active text block",
            )
        } finally {
            scene.close()
        }
    }
}

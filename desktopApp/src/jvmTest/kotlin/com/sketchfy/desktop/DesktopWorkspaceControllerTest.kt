package com.sketchfy.desktop

import com.sketchfy.data.DesktopDriverFactory
import com.sketchfy.data.JvmImageAssetStore
import com.sketchfy.data.NoteRepository
import com.sketchfy.db.SketchfyDatabase
import com.sketchfy.domain.model.BlockId
import com.sketchfy.domain.model.HeadingBlock
import com.sketchfy.domain.model.ImageBlock
import com.sketchfy.domain.model.TextBlock
import com.sketchfy.domain.model.TextStyle
import com.sketchfy.ui.editor.EditorAction
import com.sketchfy.ui.editor.ImageImportService
import java.awt.Color
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopWorkspaceControllerTest {
    private fun withTempVault(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("sketchfy-desktop-test-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun openController(
        vaultDir: Path,
        clock: () -> Long = System::currentTimeMillis,
    ): Pair<DesktopWorkspaceController, () -> Unit> {
        val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchfy.db"))
        val db = SketchfyDatabase(driver)
        val repository = NoteRepository(db = db, clock = clock)
        val imageStore = JvmImageAssetStore(vaultDir)
        val imageImportService = ImageImportService(store = imageStore, clock = clock)
        val controller = DesktopWorkspaceController(
            repository = repository,
            imageAssetStore = imageStore,
            imageImportService = imageImportService,
            clock = clock,
        )
        return controller to { driver.close() }
    }

    @Test
    fun `first launch auto-creates welcome note and persists across reload`() = withTempVault { vaultDir ->
        var now = 1_000L
        val (controller1, close1) = openController(vaultDir) { now++ }
        val welcomeId = try {
            val state = controller1.state.value
            assertEquals(1, state.activeNotes.size)
            assertEquals("Welcome to Sketchfy", state.activeNotes.first().title)
            assertNotNull(state.editorState)
            assertEquals("Welcome to Sketchfy", state.editorState.note.title)
            state.activeNotes.first().id
        } finally {
            close1()
        }

        val (controller2, close2) = openController(vaultDir) { now++ }
        try {
            val state = controller2.state.value
            assertEquals(1, state.activeNotes.size)
            assertEquals(welcomeId, state.activeNotes.first().id)
            assertEquals("Welcome to Sketchfy", state.activeNotes.first().title)
        } finally {
            close2()
        }
    }

    @Test
    fun `creating nesting reparenting trashing and restoring notes persists across reload`() = withTempVault { vaultDir ->
        var now = 10_000L
        val (controller1, close1) = openController(vaultDir) { now += 10; now }
        val rootNoteId = try {
            val welcomeId = controller1.state.value.activeNotes.first().id

            // Create a new root note and rename it
            controller1.createNote(parentId = null)
            val rootA = controller1.state.value.editorState!!.note.id
            controller1.dispatchEditorAction(EditorAction.UpdateTitle("Physics"))

            // Create a nested child under Physics
            controller1.createNote(parentId = rootA)
            val childB = controller1.state.value.editorState!!.note.id
            controller1.dispatchEditorAction(EditorAction.UpdateTitle("Thermodynamics"))
            assertEquals(rootA, controller1.state.value.editorState!!.note.parentNoteId)

            // Reparent childB under Welcome note
            controller1.reparentNote(childB, welcomeId)
            val reparented = controller1.state.value.activeNotes.first { it.id == childB }
            assertEquals(welcomeId, reparented.parentNoteId)

            // Trash Physics and confirm it moves to trashedNotes
            controller1.trashNote(rootA)
            assertTrue(controller1.state.value.activeNotes.none { it.id == rootA })
            assertTrue(controller1.state.value.trashedNotes.any { it.id == rootA })

            // Restore Physics and confirm it returns to activeNotes
            controller1.restoreNote(rootA)
            assertTrue(controller1.state.value.activeNotes.any { it.id == rootA })
            assertTrue(controller1.state.value.trashedNotes.none { it.id == rootA })

            // Trash childB so we verify both active and trashed state survive reload
            controller1.trashNote(childB)
            rootA to childB
        } finally {
            close1()
        }

        val (restoredRootId, trashedChildId) = rootNoteId

        // Reload with a fresh controller and SQLite driver
        val (controller2, close2) = openController(vaultDir) { now += 10; now }
        try {
            val state = controller2.state.value
            val physics = state.activeNotes.firstOrNull { it.id == restoredRootId }
            assertNotNull(physics)
            assertEquals("Physics", physics.title)
            assertNull(physics.parentNoteId)

            val trashed = state.trashedNotes.firstOrNull { it.id == trashedChildId }
            assertNotNull(trashed)
            assertEquals("Thermodynamics", trashed.title)
        } finally {
            close2()
        }
    }

    @Test
    fun `synchronous multi-action dispatch never drops intermediate updates`() = withTempVault { vaultDir ->
        var now = 20_000L
        val (controller, close) = openController(vaultDir) { now += 5; now }
        try {
            val activeNote = controller.state.value.editorState!!.note
            val lastBlockId = activeNote.blocks.last().id
            val insertedBlockId = BlockId.new()
            val newBlock = TextBlock(
                id = insertedBlockId,
                style = TextStyle.PARAGRAPH,
                updatedAtEpochMs = now,
                text = "",
            )

            // Dispatch two actions synchronously back-to-back (exact pattern used by NoteEditorScreen)
            controller.dispatchEditorAction(
                EditorAction.InsertBlockAfter(afterBlockId = lastBlockId, block = newBlock),
            )
            controller.dispatchEditorAction(
                EditorAction.UpdateBlockText(blockId = insertedBlockId, text = "[[", cursorOffset = 2),
            )

            val editor = controller.state.value.editorState!!
            val persistedBlock = editor.note.blocks.firstOrNull { it.id == insertedBlockId } as? TextBlock
            assertNotNull(persistedBlock)
            assertEquals("[[", persistedBlock.text)
            assertNotNull(editor.popup)
            assertEquals(insertedBlockId, editor.popup?.blockId)
        } finally {
            close()
        }
    }

    @Test
    fun `encodeImageToPngPayload produces valid PNG bytes accepted by ImageImportService`() = withTempVault { vaultDir ->
        var now = 30_000L
        val (controller, close) = openController(vaultDir) { now += 5; now }
        try {
            val image = BufferedImage(32, 24, BufferedImage.TYPE_INT_ARGB).apply {
                val g = createGraphics()
                try {
                    g.color = Color(0xCB, 0xA6, 0xF7)
                    g.fillRect(0, 0, width, height)
                } finally {
                    g.dispose()
                }
            }

            val payload = DesktopClipboard.encodeImageToPngPayload(image)
            assertEquals("image/png", payload.mimeType)
            assertEquals(32, payload.widthPx)
            assertEquals(24, payload.heightPx)
            assertTrue(payload.bytes.size > 8)

            val result = controller.importImagePayload(payload)
            assertTrue(result.isSuccess)
            val importedBlock = result.getOrThrow()
            assertEquals(32, importedBlock.widthPx)
            assertEquals(24, importedBlock.heightPx)

            val editorBlocks = controller.state.value.editorState!!.note.blocks
            val insertedImageBlock = editorBlocks.filterIsInstance<ImageBlock>().lastOrNull()
            assertNotNull(insertedImageBlock)
            assertEquals(importedBlock.imageId, insertedImageBlock.imageId)

            val storedBytes = controller.imageAssetStore.loadBytes(importedBlock.imageId, "png")
            assertNotNull(storedBytes)
            assertTrue(storedBytes.contentEquals(payload.bytes))
        } finally {
            close()
        }
    }

    @Test
    fun `quick search queries NoteRepository and navigates directly to chosen note and section`() = withTempVault { vaultDir ->
        var now = 40_000L
        val (controller, close) = openController(vaultDir) { now += 10; now }
        try {
            // Create a target note with a unique heading section
            controller.createNote(parentId = null)
            val targetNoteId = controller.state.value.editorState!!.note.id
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Quantum Mechanics"))
            val firstBlockId = controller.state.value.editorState!!.note.blocks.first().id
            val headingId = BlockId.new()
            controller.dispatchEditorAction(
                EditorAction.InsertBlockAfter(
                    afterBlockId = firstBlockId,
                    block = HeadingBlock(
                        id = headingId,
                        level = 2,
                        updatedAtEpochMs = now,
                        text = "Schrodinger Equation",
                    ),
                ),
            )
            controller.dispatchEditorAction(
                EditorAction.InsertBlockAfter(
                    afterBlockId = headingId,
                    block = TextBlock(
                        id = BlockId.new(),
                        style = TextStyle.PARAGRAPH,
                        updatedAtEpochMs = now,
                        text = "Hamiltonian operator governs wavefunction evolution.",
                    ),
                ),
            )

            // Navigate away to Welcome note
            val welcomeId = controller.state.value.activeNotes.first { it.title == "Welcome to Sketchfy" }.id
            controller.selectNote(welcomeId)
            assertEquals(welcomeId, controller.state.value.editorState!!.note.id)

            // Open Quick Search and query for the section body
            controller.toggleQuickSearch()
            assertTrue(controller.state.value.isQuickSearchOpen)
            controller.updateSearchQuery("Hamiltonian")

            val hits = controller.state.value.searchHits
            assertTrue(hits.isNotEmpty())
            val sectionHit = hits.firstOrNull { it.noteId == targetNoteId && it.sectionId == headingId }
            assertNotNull(sectionHit)

            // Select the hit and verify direct navigation + section highlight
            controller.selectSearchHit(sectionHit)
            val afterNav = controller.state.value
            assertEquals(false, afterNav.isQuickSearchOpen)
            assertEquals(targetNoteId, afterNav.editorState?.note?.id)
            assertEquals(headingId, afterNav.editorState?.highlightSectionId)
            assertEquals(headingId, afterNav.editorState?.focusedBlockId)
        } finally {
            close()
        }
    }
}

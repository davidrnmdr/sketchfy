package com.sketchify.desktop

import com.sketchify.data.DesktopDriverFactory
import com.sketchify.data.JvmImageAssetStore
import com.sketchify.data.JvmInkCanvasStore
import com.sketchify.data.NoteRepository
import com.sketchify.db.SketchifyDatabase
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.HeadingBlock
import com.sketchify.domain.model.ImageBlock
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.SketchifyJson
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import com.sketchify.domain.model.ThemeId
import com.sketchify.domain.model.ThemeJsonCodec
import com.sketchify.graph.RawNoteEdge
import com.sketchify.sync.DriveChangesPage
import com.sketchify.sync.DriveFileMetadata
import com.sketchify.sync.DriveSyncEngine
import com.sketchify.sync.DriveTransport
import com.sketchify.sync.DriveTransportException
import com.sketchify.sync.GoogleOAuthConfig
import com.sketchify.sync.OAuthTokens
import com.sketchify.sync.SyncResult
import com.sketchify.sync.TokenStore
import com.sketchify.ui.editor.EditorAction
import com.sketchify.ui.editor.ImageImportService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import java.awt.Color
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopWorkspaceControllerTest {
    private fun withTempVault(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("sketchify-desktop-test-")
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
        val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
        val db = SketchifyDatabase(driver)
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
            assertEquals("Welcome to Sketchify", state.activeNotes.first().title)
            assertNotNull(state.editorState)
            assertEquals("Welcome to Sketchify", state.editorState.note.title)
            state.activeNotes.first().id
        } finally {
            close1()
        }

        val (controller2, close2) = openController(vaultDir) { now++ }
        try {
            val state = controller2.state.value
            assertEquals(1, state.activeNotes.size)
            assertEquals(welcomeId, state.activeNotes.first().id)
            assertEquals("Welcome to Sketchify", state.activeNotes.first().title)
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
            val welcomeId = controller.state.value.activeNotes.first { it.title == "Welcome to Sketchify" }.id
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

            // Select the hit and verify direct navigation + section highlight (rendered, not raw edit)
            controller.selectSearchHit(sectionHit)
            val afterNav = controller.state.value
            assertEquals(false, afterNav.isQuickSearchOpen)
            assertEquals(targetNoteId, afterNav.editorState?.note?.id)
            assertEquals(headingId, afterNav.editorState?.highlightSectionId)
            assertNull(afterNav.editorState?.focusedBlockId)
        } finally {
            close()
        }
    }

    @Test
    fun `selecting missing or trashed note link surfaces linked note not found banner`() = withTempVault { vaultDir ->
        var now = 50_000L
        val (controller, close) = openController(vaultDir) { now += 10; now }
        try {
            val welcomeId = controller.state.value.editorState!!.note.id

            // Create and trash a target note
            controller.createNote(parentId = null)
            val trashedNoteId = controller.state.value.editorState!!.note.id
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Ephemeral"))
            controller.selectNote(welcomeId)
            controller.trashNote(trashedNoteId)

            // Clicking a link to the trashed note keeps current note and shows banner
            controller.selectNote(trashedNoteId)
            assertEquals(welcomeId, controller.state.value.editorState?.note?.id)
            assertEquals("Linked note not found", controller.state.value.editorState?.bannerMessage)

            // Dismiss banner and click a completely missing note ID
            controller.dispatchEditorAction(EditorAction.DismissBanner)
            assertNull(controller.state.value.editorState?.bannerMessage)

            controller.selectNote(NoteId("non-existent-note-id"))
            assertEquals(welcomeId, controller.state.value.editorState?.note?.id)
            assertEquals("Linked note not found", controller.state.value.editorState?.bannerMessage)
        } finally {
            close()
        }
    }

    @Test
    fun `in-memory resolveLinkLabel reflects renames section edits and trash without stale hits`() = withTempVault { vaultDir ->
        var now = 60_000L
        val (controller, close) = openController(vaultDir) { now += 10; now }
        try {
            controller.createNote(parentId = null)
            val targetNoteId = controller.state.value.editorState!!.note.id
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Physics"))
            val firstBlockId = controller.state.value.editorState!!.note.blocks.first().id
            val sectionId = BlockId.new()
            controller.dispatchEditorAction(
                EditorAction.InsertBlockAfter(
                    afterBlockId = firstBlockId,
                    block = HeadingBlock(id = sectionId, level = 1, updatedAtEpochMs = now, text = "Mechanics"),
                ),
            )

            // Initial resolution
            val initialNoteLink = controller.resolveLinkLabel(targetNoteId, null)
            assertTrue(initialNoteLink.isResolved)
            assertEquals("Physics", initialNoteLink.title)

            val initialSectionLink = controller.resolveLinkLabel(targetNoteId, sectionId)
            assertTrue(initialSectionLink.isResolved)
            assertEquals("Physics › Mechanics", initialSectionLink.title)

            // Rename note title and section heading
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Classical Physics"))
            controller.dispatchEditorAction(EditorAction.UpdateBlockText(sectionId, "Dynamics"))

            val renamedSectionLink = controller.resolveLinkLabel(targetNoteId, sectionId)
            assertTrue(renamedSectionLink.isResolved)
            assertEquals("Classical Physics › Dynamics", renamedSectionLink.title)

            // Missing section on existing note
            val missingSection = controller.resolveLinkLabel(targetNoteId, BlockId("deleted-sec"))
            assertFalse(missingSection.isResolved)
            assertEquals("Classical Physics", missingSection.title)

            // Trash note -> resolves as Missing Note
            controller.trashNote(targetNoteId)
            val trashedLink = controller.resolveLinkLabel(targetNoteId, sectionId)
            assertFalse(trashedLink.isResolved)
            assertEquals("Missing Note", trashedLink.title)

            // Restore note -> resolves again immediately
            controller.restoreNote(targetNoteId)
            val restoredLink = controller.resolveLinkLabel(targetNoteId, sectionId)
            assertTrue(restoredLink.isResolved)
            assertEquals("Classical Physics › Dynamics", restoredLink.title)
        } finally {
            close()
        }
    }

    @Test
    fun `trashNote and restoreNote refresh backlinks accurately`() = withTempVault { vaultDir ->
        var now = 70_000L
        val (controller, close) = openController(vaultDir) { now += 10; now }
        try {
            // Create target note B
            controller.createNote(parentId = null)
            val targetId = controller.state.value.editorState!!.note.id
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Target Note"))

            // Create source note A that links to target note B
            controller.createNote(parentId = null)
            val sourceId = controller.state.value.editorState!!.note.id
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Source Note"))
            val sourceBlockId = controller.state.value.editorState!!.note.blocks.first().id
            controller.dispatchEditorAction(
                EditorAction.UpdateBlockText(sourceBlockId, "Links to [[note:${targetId.value}]]"),
            )

            // Navigate to target note B and verify backlink from source A
            controller.selectNote(targetId)
            assertEquals(1, controller.state.value.backlinks.size)
            assertEquals(sourceId, controller.state.value.backlinks.first().sourceNoteId)

            // Trash source note A while viewing target note B -> backlink disappears
            controller.trashNote(sourceId)
            assertEquals(targetId, controller.state.value.editorState?.note?.id)
            assertTrue(controller.state.value.backlinks.isEmpty())

            // Restore source note A while viewing target note B -> backlink reappears
            controller.restoreNote(sourceId)
            assertEquals(targetId, controller.state.value.editorState?.note?.id)
            assertEquals(1, controller.state.value.backlinks.size)
            assertEquals(sourceId, controller.state.value.backlinks.first().sourceNoteId)
        } finally {
            close()
        }
    }

    @Test
    fun `readImageFileResult reports Invalid for unsupported or empty files and Selected for valid PNG`() = withTempVault { vaultDir ->
        val txtFile = vaultDir.resolve("notes.txt")
        Files.writeString(txtFile, "not an image")
        val unsupported = DesktopClipboard.readImageFileResult(txtFile)
        assertIs<ImagePickResult.Invalid>(unsupported)
        assertTrue(unsupported.reason.contains("Unsupported", ignoreCase = true))

        val emptyPng = vaultDir.resolve("empty.png")
        Files.write(emptyPng, ByteArray(0))
        val emptyResult = DesktopClipboard.readImageFileResult(emptyPng)
        assertIs<ImagePickResult.Invalid>(emptyResult)

        val validPng = vaultDir.resolve("valid.png")
        val image = BufferedImage(16, 12, BufferedImage.TYPE_INT_ARGB)
        val encoded = DesktopClipboard.encodeImageToPngPayload(image)
        Files.write(validPng, encoded.bytes)
        val validResult = DesktopClipboard.readImageFileResult(validPng)
        val selected = assertIs<ImagePickResult.Selected>(validResult)
        assertEquals("image/png", selected.payload.mimeType)
        assertEquals(16, selected.payload.widthPx)
        assertEquals(12, selected.payload.heightPx)
    }

    @Test
    fun `UpdateInkBlock persists logicalHeight and background changes across SQLite reload`() = withTempVault { vaultDir ->
        var now = 80_000L
        val (controller1, close1) = openController(vaultDir) { now += 10; now }
        val (noteId, inkBlockId, canvasId) = try {
            val activeNote = controller1.state.value.editorState!!.note
            val lastBlockId = activeNote.blocks.last().id
            val blockId = BlockId.new()
            val cid = CanvasId.new()
            controller1.dispatchEditorAction(
                EditorAction.InsertBlockAfter(
                    afterBlockId = lastBlockId,
                    block = InkCanvasBlock(
                        id = blockId,
                        updatedAtEpochMs = now,
                        canvasId = cid,
                        logicalWidth = 1000f,
                        logicalHeight = 700f,
                        background = PaperBackground.GRID,
                    ),
                ),
            )
            controller1.dispatchEditorAction(
                EditorAction.UpdateInkBlock(
                    blockId = blockId,
                    logicalHeight = 1400f,
                    background = PaperBackground.RULED,
                ),
            )
            Triple(activeNote.id, blockId, cid)
        } finally {
            close1()
        }

        val (controller2, close2) = openController(vaultDir) { now += 10; now }
        try {
            val reloadedNote = controller2.state.value.activeNotes.first { it.id == noteId }
            val reloadedInk = reloadedNote.blocks.firstOrNull { it.id == inkBlockId } as? InkCanvasBlock
            assertNotNull(reloadedInk)
            assertEquals(canvasId, reloadedInk.canvasId)
            assertEquals(1400f, reloadedInk.logicalHeight)
            assertEquals(PaperBackground.RULED, reloadedInk.background)
        } finally {
            close2()
        }
    }

    @Test
    fun `openGraph loads active link edges preserving multi-section duplicates and switches view`() = withTempVault { vaultDir ->
        var now = 90_000L
        val (controller, close) = openController(vaultDir) { now += 10; now }
        try {
            // Create target note with two heading sections
            controller.createNote(parentId = null)
            val targetId = controller.state.value.editorState!!.note.id
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Linear Algebra"))
            val targetFirstBlockId = controller.state.value.editorState!!.note.blocks.first().id
            val sec1Id = BlockId.new()
            val sec2Id = BlockId.new()
            controller.dispatchEditorAction(
                EditorAction.InsertBlockAfter(
                    afterBlockId = targetFirstBlockId,
                    block = HeadingBlock(id = sec1Id, level = 2, updatedAtEpochMs = now, text = "Vectors"),
                ),
            )
            controller.dispatchEditorAction(
                EditorAction.InsertBlockAfter(
                    afterBlockId = sec1Id,
                    block = HeadingBlock(id = sec2Id, level = 2, updatedAtEpochMs = now, text = "Eigenvalues"),
                ),
            )

            // Create source note linking to both sections of target note (multi-section duplicate pair)
            controller.createNote(parentId = null)
            val sourceId = controller.state.value.editorState!!.note.id
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Physics Notes"))
            val sourceBlockId = controller.state.value.editorState!!.note.blocks.first().id
            controller.dispatchEditorAction(
                EditorAction.UpdateBlockText(
                    blockId = sourceBlockId,
                    text = "See [[note:${targetId.value}#${sec1Id.value}]] and [[note:${targetId.value}#${sec2Id.value}]]",
                ),
            )

            // Create and trash a note linking to target so we also confirm trashed edges are excluded
            controller.createNote(parentId = null)
            val trashedId = controller.state.value.editorState!!.note.id
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Trashed Linker"))
            val trashedBlockId = controller.state.value.editorState!!.note.blocks.first().id
            controller.dispatchEditorAction(
                EditorAction.UpdateBlockText(
                    blockId = trashedBlockId,
                    text = "Old link [[note:${targetId.value}]]",
                ),
            )
            controller.trashNote(trashedId)

            controller.openHelp()
            controller.openGraph()

            val graphState = controller.state.value
            assertEquals(WorkspaceView.GRAPH, graphState.activeView)
            assertFalse(graphState.isHelpOpen)
            assertFalse(graphState.isQuickSearchOpen)

            val pairEdges = graphState.activeLinkEdges.filter {
                it == RawNoteEdge(sourceId = sourceId, targetId = targetId)
            }
            assertEquals(2, pairEdges.size)
            assertTrue(graphState.activeLinkEdges.none { it.sourceId == trashedId })

            // closeGraph returns to EDITOR
            controller.closeGraph()
            assertEquals(WorkspaceView.EDITOR, controller.state.value.activeView)

            // Re-open Graph and selectNote returns to EDITOR focused on that note
            controller.openGraph()
            assertEquals(WorkspaceView.GRAPH, controller.state.value.activeView)

            controller.selectNote(targetId)
            val afterSelect = controller.state.value
            assertEquals(WorkspaceView.EDITOR, afterSelect.activeView)
            assertEquals(targetId, afterSelect.editorState?.note?.id)
        } finally {
            close()
        }
    }

    @Test
    fun `AuthRequired clears expired tokens stops background retries and directs user to Sign in`() = withTempVault { vaultDir ->
        runBlocking {
            var now = 100_000L
            val clock = { now += 10; now }
            val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
            val db = SketchifyDatabase(driver)
            val repo = NoteRepository(db = db, clock = clock)
            val imageStore = JvmImageAssetStore(vaultDir)
            val inkStore = JvmInkCanvasStore(vaultDir)

            var storedTokens: OAuthTokens? = OAuthTokens("expired-acc", "expired-ref", 1L)
            val tokenStore = object : TokenStore {
                override fun load(): OAuthTokens? = storedTokens
                override fun save(tokens: OAuthTokens) {
                    storedTokens = tokens
                }
                override fun clear() {
                    storedTokens = null
                }
            }
            val transportCalls = AtomicInteger(0)
            val failingTransport = object : DriveTransport {
                override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String {
                    transportCalls.incrementAndGet()
                    throw DriveTransportException.Unauthorized()
                }
                override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> = emptyList()
                override suspend fun uploadFile(
                    accessToken: String,
                    parentId: String,
                    name: String,
                    mimeType: String,
                    bytes: ByteArray,
                    existingFileId: String?,
                ): DriveFileMetadata = error("unused")
                override suspend fun downloadFile(accessToken: String, fileId: String): ByteArray? = null
                override suspend fun deleteFile(accessToken: String, fileId: String) = Unit
                override suspend fun getStartPageToken(accessToken: String): String = "1"
                override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage =
                    DriveChangesPage(emptyList(), newStartPageToken = pageToken)
                override suspend fun refreshAccessToken(refreshToken: String): OAuthTokens {
                    transportCalls.incrementAndGet()
                    throw DriveTransportException.Unauthorized("invalid_grant")
                }
            }

            val controller = DesktopWorkspaceController(
                repository = repo,
                imageAssetStore = imageStore,
                imageImportService = ImageImportService(store = imageStore, clock = clock),
                clock = clock,
                syncDependencies = DesktopSyncDependencies(
                    inkCanvasStore = inkStore,
                    tokenStore = tokenStore,
                    loadOAuthConfig = { GoogleOAuthConfig("desktop-cid", "desktop-sec") },
                    saveOAuthConfig = {},
                    transportFactory = { failingTransport },
                    signInWithBrowser = { error("unused") },
                    debounceMs = 40L,
                ),
            )

            try {
                val bgResult = controller.syncNowAndAwait(isBackground = true)
                assertEquals(SyncResult.AuthRequired, bgResult)
                assertNull(tokenStore.load(), "Invalid tokens must be cleared on AuthRequired")
                val authState = controller.state.value.syncState
                assertEquals(SyncStatusKind.AUTH_REQUIRED, authState.status)
                assertFalse(authState.isSignedIn)
                assertTrue(shouldShowSignInAction(authState), "Settings modal must offer Sign in with Google")

                val callsAfterExpiry = transportCalls.get()

                // Local edits must NOT keep retrying background sync while AUTH_REQUIRED
                controller.dispatchEditorAction(EditorAction.UpdateTitle("Offline Edit"))
                delay(150L)
                assertEquals(callsAfterExpiry, transportCalls.get(), "Background retries must stop after AuthRequired")

                // Manual Sync click opens Settings instead of hitting failing token endpoint again
                val manualResult = controller.syncNowAndAwait(isBackground = false)
                assertEquals(SyncResult.AuthRequired, manualResult)
                assertTrue(controller.state.value.isSettingsOpen, "Manual sync after expiry must open Settings")
                assertEquals(SyncStatusKind.AUTH_REQUIRED, controller.state.value.syncState.status)
                assertEquals(callsAfterExpiry, transportCalls.get())
            } finally {
                controller.close()
                driver.close()
            }
        }
    }

    @Test
    fun `signOut during in-flight sync prevents token resurrection and stale SYNCED overwrite`() = withTempVault { vaultDir ->
        runBlocking {
            var now = 200_000L
            val clock = { now += 10; now }
            val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
            val db = SketchifyDatabase(driver)
            val repo = NoteRepository(db = db, clock = clock)
            val imageStore = JvmImageAssetStore(vaultDir)
            val inkStore = JvmInkCanvasStore(vaultDir)

            val storedTokens = AtomicReference<OAuthTokens?>(OAuthTokens("acc-initial", "ref-initial", 999_999L))
            val tokenStore = object : TokenStore {
                override fun load(): OAuthTokens? = storedTokens.get()
                override fun save(tokens: OAuthTokens) {
                    storedTokens.set(tokens)
                }
                override fun clear() {
                    storedTokens.set(null)
                }
            }

            val enteredRefresh = CompletableDeferred<Unit>()
            val releaseRefresh = CompletableDeferred<Unit>()
            val firstUnauthorizedDone = AtomicInteger(0)

            val racingTransport = object : DriveTransport {
                override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String {
                    if (firstUnauthorizedDone.getAndIncrement() == 0) {
                        throw DriveTransportException.Unauthorized()
                    }
                    return "folder-$name"
                }
                override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> = emptyList()
                override suspend fun uploadFile(
                    accessToken: String,
                    parentId: String,
                    name: String,
                    mimeType: String,
                    bytes: ByteArray,
                    existingFileId: String?,
                ): DriveFileMetadata = DriveFileMetadata("f-$name", name, parentId, mimeType)
                override suspend fun downloadFile(accessToken: String, fileId: String): ByteArray? = null
                override suspend fun deleteFile(accessToken: String, fileId: String) = Unit
                override suspend fun getStartPageToken(accessToken: String): String = "1"
                override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage =
                    DriveChangesPage(emptyList(), newStartPageToken = pageToken)
                override suspend fun refreshAccessToken(refreshToken: String): OAuthTokens {
                    enteredRefresh.complete(Unit)
                    // Simulate a non-cancellable or late-completing network response arriving right as signOut happens
                    try {
                        releaseRefresh.await()
                    } catch (_: Throwable) {
                        // Return refreshed tokens even if cancelled to stress the GenerationGuardedTokenStore barrier
                    }
                    return OAuthTokens("acc-resurrected", "ref-resurrected", 999_999_999L)
                }
            }

            val controller = DesktopWorkspaceController(
                repository = repo,
                imageAssetStore = imageStore,
                imageImportService = ImageImportService(store = imageStore, clock = clock),
                clock = clock,
                syncDependencies = DesktopSyncDependencies(
                    inkCanvasStore = inkStore,
                    tokenStore = tokenStore,
                    loadOAuthConfig = { GoogleOAuthConfig("desktop-cid", "desktop-sec") },
                    saveOAuthConfig = {},
                    transportFactory = { racingTransport },
                    signInWithBrowser = { error("unused") },
                    debounceMs = 50L,
                ),
            )

            try {
                val syncJob = controller.syncNow(isBackground = false)
                enteredRefresh.await()
                assertEquals(SyncStatusKind.SYNCING, controller.state.value.syncState.status)

                // User signs out while refreshAccessToken is in flight
                controller.signOut()
                releaseRefresh.complete(Unit)
                syncJob.join()

                assertNull(tokenStore.load(), "Stale in-flight sync must never resurrect cleared tokens")
                val finalSync = controller.state.value.syncState
                assertFalse(finalSync.isSignedIn, "Stale in-flight sync must never flip isSignedIn back to true")
                assertEquals(SyncStatusKind.SIGNED_OUT, finalSync.status)
            } finally {
                controller.close()
                driver.close()
            }
        }
    }

    @Test
    fun exportVaultToDirectoryExportsActiveNotesAndUpdatesExportState() = withTempVault { vaultDir ->
        runBlocking {
            val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
            val exportDir = Files.createTempDirectory("sketchify-ctrl-export")
            val repo = NoteRepository(db = SketchifyDatabase(driver), clock = { 5_000L })
            val inkStore = JvmInkCanvasStore(vaultDir)
            val imageStore = JvmImageAssetStore(vaultDir)
            val controller = DesktopWorkspaceController(
                repository = repo,
                imageAssetStore = imageStore,
                inkCanvasStore = inkStore,
                clock = { 5_000L },
            )
            try {
                val job = controller.exportVaultToDirectory(exportDir.toString())
                assertNotNull(job)
                job.join()

                val exportState = controller.state.value.exportState
                assertFalse(exportState.isExporting)
                assertFalse(exportState.isError)
                assertTrue(exportState.statusMessage?.contains("Exported 1 note") == true)
                assertTrue(Files.isRegularFile(exportDir.resolve("Welcome to Sketchify.md")))
            } finally {
                controller.close()
                driver.close()
                exportDir.toFile().deleteRecursively()
            }
        }
    }

    @Test
    fun `signInWithGoogle timeout resets isSigningIn and cancelSignIn unwedges pending browser sign-in`() = withTempVault { vaultDir ->
        runBlocking {
            val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
            val repo = NoteRepository(db = SketchifyDatabase(driver), clock = { 1_000L })
            val imageStore = JvmImageAssetStore(vaultDir)
            val inkStore = JvmInkCanvasStore(vaultDir)
            val storedTokens = AtomicReference<OAuthTokens?>(null)
            val tokenStore = object : TokenStore {
                override fun load(): OAuthTokens? = storedTokens.get()
                override fun save(tokens: OAuthTokens) = storedTokens.set(tokens)
                override fun clear() = storedTokens.set(null)
            }

            // Part 1: Timeout returns Result.failure and resets isSigningIn = false
            val timeoutController = DesktopWorkspaceController(
                repository = repo,
                imageAssetStore = imageStore,
                syncDependencies = DesktopSyncDependencies(
                    inkCanvasStore = inkStore,
                    tokenStore = tokenStore,
                    loadOAuthConfig = { GoogleOAuthConfig("desktop-cid", "desktop-sec") },
                    saveOAuthConfig = {},
                    transportFactory = { error("unused") },
                    signInWithBrowser = { Result.failure(IllegalStateException("Google sign-in timed out")) },
                ),
            )
            try {
                val job = assertNotNull(timeoutController.signInWithGoogle())
                job.join()
                val sync = timeoutController.state.value.syncState
                assertFalse(sync.isSigningIn)
                assertFalse(sync.isSignedIn)
                assertEquals(SyncStatusKind.ERROR, sync.status)
                assertEquals("Google sign-in timed out", sync.statusMessage)
            } finally {
                timeoutController.close()
            }

            // Part 2: cancelSignIn cancels an in-flight browser wait and resets isSigningIn = false
            val gate = CompletableDeferred<Result<OAuthTokens>>()
            val cancelController = DesktopWorkspaceController(
                repository = repo,
                imageAssetStore = imageStore,
                syncDependencies = DesktopSyncDependencies(
                    inkCanvasStore = inkStore,
                    tokenStore = tokenStore,
                    loadOAuthConfig = { GoogleOAuthConfig("desktop-cid", "desktop-sec") },
                    saveOAuthConfig = {},
                    transportFactory = { error("unused") },
                    signInWithBrowser = { gate.await() },
                ),
            )
            try {
                val job = assertNotNull(cancelController.signInWithGoogle())
                assertTrue(cancelController.state.value.syncState.isSigningIn)

                cancelController.cancelSignIn()
                job.join()

                val sync = cancelController.state.value.syncState
                assertFalse(sync.isSigningIn)
                assertEquals(SyncStatusKind.SIGNED_OUT, sync.status)
                assertEquals("Google sign-in cancelled.", sync.statusMessage)
            } finally {
                cancelController.close()
                driver.close()
            }
        }
    }

    @Test
    fun `background sync reload preserves newer active editor snapshot without clobbering live edits`() = withTempVault { vaultDir ->
        runBlocking {
            var now = 1_000L
            val clock = { now }
            val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
            val repo = NoteRepository(db = SketchifyDatabase(driver), clock = clock)
            val imageStore = JvmImageAssetStore(vaultDir)
            val inkStore = JvmInkCanvasStore(vaultDir)
            val remoteNote = Note(
                id = NoteId("n-remote"),
                parentNoteId = null,
                title = "Pulled Remote Note",
                sortOrder = 1.0,
                blocks = listOf(TextBlock(BlockId("b-remote"), TextStyle.PARAGRAPH, 1_500L, "Remote body")),
                createdAtEpochMs = 1_500L,
                updatedAtEpochMs = 1_500L,
            )
            val remoteJson = SketchifyJson.encodeToString(remoteNote).encodeToByteArray()

            val pullTransport = object : DriveTransport {
                override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String = "folder-$name"
                override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> =
                    if (parentId == "folder-notes") {
                        listOf(DriveFileMetadata("f-remote", "n-remote.json", "folder-notes", "application/json"))
                    } else {
                        emptyList()
                    }
                override suspend fun uploadFile(
                    accessToken: String,
                    parentId: String,
                    name: String,
                    mimeType: String,
                    bytes: ByteArray,
                    existingFileId: String?,
                ): DriveFileMetadata = DriveFileMetadata("f-$name", name, parentId, mimeType)
                override suspend fun downloadFile(accessToken: String, fileId: String): ByteArray? =
                    if (fileId == "f-remote") remoteJson else null
                override suspend fun deleteFile(accessToken: String, fileId: String) = Unit
                override suspend fun getStartPageToken(accessToken: String): String = "1"
                override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage =
                    DriveChangesPage(emptyList(), newStartPageToken = pageToken)
                override suspend fun refreshAccessToken(refreshToken: String): OAuthTokens = error("unused")
            }

            val tokenStore = object : TokenStore {
                override fun load(): OAuthTokens = OAuthTokens("acc", "ref", 999_999L)
                override fun save(tokens: OAuthTokens) = Unit
                override fun clear() = Unit
            }

            val controller = DesktopWorkspaceController(
                repository = repo,
                imageAssetStore = imageStore,
                clock = clock,
                syncDependencies = DesktopSyncDependencies(
                    inkCanvasStore = inkStore,
                    tokenStore = tokenStore,
                    loadOAuthConfig = { GoogleOAuthConfig("desktop-cid", "desktop-sec") },
                    saveOAuthConfig = {},
                    transportFactory = { pullTransport },
                    signInWithBrowser = { error("unused") },
                    debounceMs = 60_000L,
                ),
            )
            try {
                val initialNote = controller.state.value.editorState!!.note
                now = 2_000L
                controller.dispatchEditorAction(EditorAction.UpdateTitle("Live Typing Title"))
                assertEquals("Live Typing Title", controller.state.value.editorState!!.note.title)

                // Simulate a stale SQLite snapshot being read during background reload before live edits flush
                repo.saveNote(initialNote, markDirty = false)

                val syncResult = assertIs<SyncResult.Success>(controller.syncNowAndAwait(isBackground = true))
                assertEquals(1, syncResult.pulled)

                assertEquals("Live Typing Title", controller.state.value.editorState!!.note.title)
                assertEquals(
                    "Live Typing Title",
                    controller.state.value.activeNotes.first { it.id == initialNote.id }.title,
                )
                assertTrue(controller.state.value.activeNotes.any { it.id == remoteNote.id })
            } finally {
                controller.close()
                driver.close()
            }
        }
    }

    @Test
    fun `signOut cancels all concurrent queued syncNow jobs`() = withTempVault { vaultDir ->
        runBlocking {
            val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
            val repo = NoteRepository(db = SketchifyDatabase(driver), clock = { 1_000L })
            val imageStore = JvmImageAssetStore(vaultDir)
            val inkStore = JvmInkCanvasStore(vaultDir)
            val storedTokens = AtomicReference<OAuthTokens?>(OAuthTokens("acc", "ref", 999_999L))
            val tokenStore = object : TokenStore {
                override fun load(): OAuthTokens? = storedTokens.get()
                override fun save(tokens: OAuthTokens) = storedTokens.set(tokens)
                override fun clear() = storedTokens.set(null)
            }

            val enteredFirst = CompletableDeferred<Unit>()
            val neverFinish = CompletableDeferred<Unit>()
            val blockingTransport = object : DriveTransport {
                override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String {
                    enteredFirst.complete(Unit)
                    neverFinish.await()
                    return "folder-$name"
                }
                override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> = emptyList()
                override suspend fun uploadFile(
                    accessToken: String,
                    parentId: String,
                    name: String,
                    mimeType: String,
                    bytes: ByteArray,
                    existingFileId: String?,
                ): DriveFileMetadata = error("unused")
                override suspend fun downloadFile(accessToken: String, fileId: String): ByteArray? = null
                override suspend fun deleteFile(accessToken: String, fileId: String) = Unit
                override suspend fun getStartPageToken(accessToken: String): String = "1"
                override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage =
                    DriveChangesPage(emptyList(), newStartPageToken = pageToken)
                override suspend fun refreshAccessToken(refreshToken: String): OAuthTokens = error("unused")
            }

            val controller = DesktopWorkspaceController(
                repository = repo,
                imageAssetStore = imageStore,
                syncDependencies = DesktopSyncDependencies(
                    inkCanvasStore = inkStore,
                    tokenStore = tokenStore,
                    loadOAuthConfig = { GoogleOAuthConfig("desktop-cid", "desktop-sec") },
                    saveOAuthConfig = {},
                    transportFactory = { blockingTransport },
                    signInWithBrowser = { error("unused") },
                    debounceMs = 60_000L,
                ),
            )
            try {
                val job1 = controller.syncNow(isBackground = true)
                enteredFirst.await()
                val job2 = controller.syncNow(isBackground = true)

                controller.signOut()
                job1.join()
                job2.join()

                assertTrue(job1.isCancelled, "First in-flight syncNow job must be cancelled on signOut")
                assertTrue(job2.isCancelled, "Second queued syncNow job must be cancelled on signOut")
                assertNull(tokenStore.load())
                assertEquals(SyncStatusKind.SIGNED_OUT, controller.state.value.syncState.status)
            } finally {
                controller.close()
                driver.close()
            }
        }
    }

    @Test
    fun `saveOAuthConfig rejects blank clientId even when prior config was saved`() = withTempVault { vaultDir ->
        val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
        val repo = NoteRepository(db = SketchifyDatabase(driver), clock = { 1_000L })
        val imageStore = JvmImageAssetStore(vaultDir)
        val inkStore = JvmInkCanvasStore(vaultDir)
        var savedConfig: GoogleOAuthConfig? = GoogleOAuthConfig("existing-cid", "existing-sec")
        val tokenStore = object : TokenStore {
            override fun load(): OAuthTokens? = null
            override fun save(tokens: OAuthTokens) = Unit
            override fun clear() = Unit
        }
        val controller = DesktopWorkspaceController(
            repository = repo,
            imageAssetStore = imageStore,
            syncDependencies = DesktopSyncDependencies(
                inkCanvasStore = inkStore,
                tokenStore = tokenStore,
                loadOAuthConfig = { savedConfig },
                saveOAuthConfig = { savedConfig = it },
                transportFactory = { error("unused") },
                signInWithBrowser = { error("unused") },
            ),
        )
        try {
            assertFalse(controller.saveOAuthConfig("   ", ""))
            assertEquals(SyncStatusKind.ERROR, controller.state.value.syncState.status)
            assertEquals("Client ID cannot be empty", controller.state.value.syncState.statusMessage)
        } finally {
            controller.close()
            driver.close()
        }
    }

    @Test
    fun `entering or loading a note does not auto-focus its first block`() = withTempVault { vaultDir ->
        val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
        val repo = NoteRepository(db = SketchifyDatabase(driver), clock = { 1_000L })
        val noteA = Note(
            id = NoteId("n-a"),
            parentNoteId = null,
            title = "Note A",
            sortOrder = 0.0,
            blocks = listOf(TextBlock(BlockId("a1"), TextStyle.PARAGRAPH, 1_000L, "First")),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )
        val noteB = Note(
            id = NoteId("n-b"),
            parentNoteId = null,
            title = "Note B",
            sortOrder = 1.0,
            blocks = listOf(
                TextBlock(BlockId("b1"), TextStyle.PARAGRAPH, 1_000L, "Top"),
                com.sketchify.domain.model.InkCanvasBlock(BlockId("b2"), 1_000L, CanvasId("c-1")),
            ),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )
        repo.saveNote(noteA)
        repo.saveNote(noteB)

        val controller = DesktopWorkspaceController(
            repository = repo,
            imageAssetStore = JvmImageAssetStore(vaultDir),
        )
        try {
            // Initial workspace load should not auto-focus any block
            assertNull(controller.state.value.editorState?.focusedBlockId)

            // Entering Note B should not auto-focus its first block
            controller.selectNote(NoteId("n-b"))
            assertEquals(NoteId("n-b"), controller.state.value.editorState?.note?.id)
            assertNull(controller.state.value.editorState?.focusedBlockId)
        } finally {
            controller.close()
            driver.close()
        }
    }

    @Test
    fun `theme management loads persists duplicates deletes imports exports and tracks dirty sync`() = withTempVault { vaultDir ->
        var now = 10_000L
        val clock = { now += 10; now }
        val driver1 = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
        val repo1 = NoteRepository(db = SketchifyDatabase(driver1), clock = clock)
        val imageStore1 = JvmImageAssetStore(vaultDir)

        val preExisting = SketchifyThemeDefinition(
            id = ThemeId("custom-saved"),
            name = "Pre-existing",
            isDark = true,
            palette = BuiltInThemes.DefaultDark.palette,
            updatedAtEpochMs = 5_000L,
        )
        repo1.saveCustomTheme(preExisting, markDirty = false)
        repo1.setActiveThemeId(preExisting.id)

        val controller1 = DesktopWorkspaceController(
            repository = repo1,
            imageAssetStore = imageStore1,
            clock = clock,
        )
        try {
            val initial = controller1.state.value
            assertEquals(4, initial.availableThemes.size)
            assertEquals(preExisting.id, initial.activeTheme.id)

            // selectTheme updates activeTheme immediately and does NOT mark sync_dirty
            controller1.selectTheme(ThemeId.DEFAULT_LIGHT)
            assertEquals(BuiltInThemes.DefaultLight, controller1.state.value.activeTheme)
            assertTrue(repo1.listDirtyEntries().none { it.entityType == DriveSyncEngine.ENTITY_TYPE_THEME })

            // saveCustomTheme creates & selects new custom Theme and marks it dirty
            val created = SketchifyThemeDefinition(
                id = ThemeId("custom-ocean"),
                name = "Ocean Dusk",
                isDark = true,
                palette = BuiltInThemes.CatppuccinMocha.palette.copy(panel = 0xFF102030L.toInt()),
            )
            controller1.saveCustomTheme(created)
            assertEquals(created.id, controller1.state.value.activeTheme.id)
            assertTrue(controller1.state.value.availableThemes.any { it.id == created.id })
            assertTrue(
                repo1.listDirtyEntries().any {
                    it.entityType == DriveSyncEngine.ENTITY_TYPE_THEME && it.entityId == created.id.value
                },
            )

            // Updating the active custom Theme refreshes activeTheme in place
            val updatedActive = created.copy(name = "Ocean Night")
            controller1.saveCustomTheme(updatedActive)
            assertEquals("Ocean Night", controller1.state.value.activeTheme.name)

            // duplicateTheme creates a non-built-in copy and truncates long names cleanly to <= 60 chars
            val mochaCopy = assertNotNull(controller1.duplicateTheme(ThemeId.CATPPUCCIN_MOCHA))
            assertFalse(mochaCopy.isBuiltIn)
            assertEquals("Catppuccin Mocha Copy", mochaCopy.name)
            assertTrue(controller1.state.value.availableThemes.any { it.id == mochaCopy.id })

            val longNameTheme = SketchifyThemeDefinition(
                id = ThemeId("custom-long"),
                name = "A".repeat(60),
                isDark = false,
                palette = BuiltInThemes.DefaultLight.palette,
            )
            controller1.saveCustomTheme(longNameTheme)
            val longCopy = assertNotNull(controller1.duplicateTheme(longNameTheme.id))
            assertTrue(longCopy.name.length <= 60)
            assertTrue(longCopy.name.endsWith(" Copy"))

            // Deleting the active custom Theme falls back to Catppuccin Mocha
            controller1.selectTheme(created.id)
            assertEquals(created.id, controller1.state.value.activeTheme.id)
            controller1.deleteCustomTheme(created.id)
            assertEquals(BuiltInThemes.CatppuccinMocha, controller1.state.value.activeTheme)
            assertTrue(controller1.state.value.availableThemes.none { it.id == created.id })

            // exportThemeJson works for built-in and custom Themes and returns null for unknown IDs
            val exportedBuiltIn = assertNotNull(controller1.exportThemeJson(ThemeId.DEFAULT_LIGHT))
            assertTrue(exportedBuiltIn.contains("Default Light"))
            assertNull(controller1.exportThemeJson(ThemeId("does-not-exist")))

            // importThemeJson creates & selects valid custom Theme and fails cleanly on invalid JSON
            val importedResult = controller1.importThemeJson(exportedBuiltIn)
            assertTrue(importedResult.isSuccess)
            val imported = importedResult.getOrThrow()
            assertFalse(imported.isBuiltIn)
            assertEquals(imported.id, controller1.state.value.activeTheme.id)

            val invalidResult = controller1.importThemeJson("{ not valid json")
            assertTrue(invalidResult.isFailure)
        } finally {
            controller1.close()
            driver1.close()
        }

        // Restarting controller restores persisted activeTheme
        val driver2 = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
        val repo2 = NoteRepository(db = SketchifyDatabase(driver2), clock = clock)
        val controller2 = DesktopWorkspaceController(
            repository = repo2,
            imageAssetStore = JvmImageAssetStore(vaultDir),
            clock = clock,
        )
        try {
            assertEquals("Default Light", controller2.state.value.activeTheme.name)
            assertFalse(controller2.state.value.activeTheme.isBuiltIn)
            assertTrue(controller2.state.value.availableThemes.size >= 5)
        } finally {
            controller2.close()
            driver2.close()
        }
    }

    @Test
    fun `exportVaultToDirectory exports ink canvas SVG using active theme palette`() = withTempVault { vaultDir ->
        runBlocking {
            val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
            val exportDir = Files.createTempDirectory("sketchify-theme-export-")
            val repo = NoteRepository(db = SketchifyDatabase(driver), clock = { 5_000L })
            val inkStore = JvmInkCanvasStore(vaultDir)
            val imageStore = JvmImageAssetStore(vaultDir)
            val canvasId = CanvasId("theme-svg-canvas")
            inkStore.save(InkCanvasData(canvasId = canvasId, strokes = emptyList(), updatedAtEpochMs = 5_000L))

            val controller = DesktopWorkspaceController(
                repository = repo,
                imageAssetStore = imageStore,
                inkCanvasStore = inkStore,
                clock = { 5_000L },
            )
            try {
                val activeNote = controller.state.value.editorState!!.note
                controller.dispatchEditorAction(
                    EditorAction.InsertBlockAfter(
                        afterBlockId = activeNote.blocks.last().id,
                        block = InkCanvasBlock(
                            id = BlockId("ink-block-1"),
                            updatedAtEpochMs = 5_000L,
                            canvasId = canvasId,
                        ),
                    ),
                )
                controller.selectTheme(ThemeId.DEFAULT_LIGHT)

                val job = assertNotNull(controller.exportVaultToDirectory(exportDir.toString()))
                job.join()

                val svgFile = exportDir.resolve("ink").resolve("${canvasId.value}.svg")
                assertTrue(Files.isRegularFile(svgFile), "Expected exported SVG at $svgFile")
                val svg = Files.readString(svgFile)
                val expectedFill = ThemeJsonCodec.formatHexRgb(BuiltInThemes.DefaultLight.palette.panel)
                assertEquals("#f6f7fa", expectedFill)
                assertTrue(svg.contains("fill=\"#f6f7fa\""), "Expected light paper fill in SVG:\n$svg")
            } finally {
                controller.close()
                driver.close()
                exportDir.toFile().deleteRecursively()
            }
        }
    }
}

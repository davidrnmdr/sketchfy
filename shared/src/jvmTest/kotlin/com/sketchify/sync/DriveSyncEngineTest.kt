package com.sketchify.sync

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sketchify.data.JvmImageAssetStore
import com.sketchify.data.JvmInkCanvasStore
import com.sketchify.data.NoteRepository
import com.sketchify.db.SketchifyDatabase
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.ImageBlock
import com.sketchify.domain.model.ImageId
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.SketchifyJson
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import com.sketchify.domain.model.ThemeId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DriveSyncEngineTest {

    private lateinit var tempRoot: Path
    private val openDrivers = mutableListOf<JdbcSqliteDriver>()

    @BeforeTest
    fun setUp() {
        tempRoot = Files.createTempDirectory("sketchify-sync-test")
    }

    @AfterTest
    fun tearDown() {
        for (driver in openDrivers) {
            try {
                driver.close()
            } catch (_: Throwable) {
                // Ignore cleanup failure in test teardown
            }
        }
        openDrivers.clear()
        tempRoot.toFile().deleteRecursively()
    }

    @Test
    fun initialTwoDeviceBootstrapSyncTransfersNotesInkAndImagesAndCachesFolders() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47,
            0x0D, 0x0A, 0x1A, 0x0A,
            0x01, 0x02, 0x03,
        )
        val canvasId = CanvasId("c-1")
        val imageId = ImageId("img-1")
        val noteId = NoteId("n-1")

        val canvas = sampleCanvas(canvasId, listOf(sampleStroke("s-1")), updatedAt = 1_000L)
        deviceA.inkStore.save(canvas)
        deviceA.imageStore.save(imageId, "png", pngBytes)
        deviceA.repo.saveNote(
            Note(
                id = noteId,
                parentNoteId = null,
                title = "Physics",
                sortOrder = 0.0,
                blocks = listOf(
                    TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 1_000L, "Initial paragraph"),
                    InkCanvasBlock(BlockId("b-ink"), 1_000L, canvasId),
                    ImageBlock(BlockId("b-img"), 1_000L, imageId, "image/png", 100, 80, "Diagram"),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        val pushResult = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(3, pushResult.pushed)
        assertEquals(0, pushResult.pulled)
        assertEquals(0, pushResult.conflicts)
        assertTrue(deviceA.repo.listDirtyEntries().isEmpty())

        // Verify all 4 Drive folders were bootstrapped and cached
        assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_ROOT))
        assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_NOTES))
        assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_INK))
        assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_IMAGES))
        assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_CONFLICTS))

        // Fresh Device B bootstraps via listFiles + startPageToken
        val pullResult = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(0, pullResult.pushed)
        assertEquals(3, pullResult.pulled)
        assertEquals(0, pullResult.conflicts)

        assertEquals("Physics", deviceB.repo.getNote(noteId)?.title)
        assertEquals(canvas, deviceB.inkStore.load(canvasId))
        assertContentEquals(pngBytes, deviceB.imageStore.loadBytes(imageId, "png"))
        assertTrue(deviceB.repo.listDirtyEntries().isEmpty())

        // Subsequent sync is an idempotent no-op
        val noop = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(SyncResult.Success(pushed = 0, pulled = 0, conflicts = 0), noop)
    }

    @Test
    fun textEditOnDeviceAAndInkDrawingOnDeviceBMergeCleanlyWithZeroConflicts() = runBlocking {
        // Review Focus #2
        val drive = FakeDriveTransport()
        val deviceA = createDevice("android", drive)
        val deviceB = createDevice("windows", drive)

        val noteId = NoteId("n-1")
        val canvasId = CanvasId("c-1")
        val initialStroke = sampleStroke("s-0")
        val initialCanvas = sampleCanvas(canvasId, listOf(initialStroke), updatedAt = 1_000L)
        val initialNote = Note(
            id = noteId,
            parentNoteId = null,
            title = "Linear Algebra",
            sortOrder = 0.0,
            blocks = listOf(
                TextBlock(BlockId("b-text"), TextStyle.PARAGRAPH, 1_000L, "Original text"),
                InkCanvasBlock(BlockId("b-ink"), 1_000L, canvasId),
            ),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )

        deviceA.inkStore.save(initialCanvas)
        deviceA.repo.saveNote(initialNote)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        // Device A (Android) edits text on Note 1 and pushes
        deviceA.nowMs = 2_000L
        val editedNote = initialNote.copy(
            blocks = listOf(
                TextBlock(BlockId("b-text"), TextStyle.PARAGRAPH, 2_000L, "Edited on Android"),
                InkCanvasBlock(BlockId("b-ink"), 1_000L, canvasId),
            ),
            updatedAtEpochMs = 2_000L,
        )
        deviceA.repo.saveNote(editedNote)
        val pushA = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, pushA.pushed)
        assertEquals(0, pushA.conflicts)

        // Device B (Windows) draws a new stroke on Ink Canvas c-1 inside Note 1 and syncs
        deviceB.nowMs = 2_100L
        val newStroke = sampleStroke("s-windows-1", xOffset = 50f)
        val drawnCanvas = initialCanvas.copy(
            strokes = listOf(initialStroke, newStroke),
            updatedAtEpochMs = 2_100L,
        )
        deviceB.inkStore.save(drawnCanvas)
        val syncB = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, syncB.pulled)
        assertEquals(1, syncB.pushed)
        assertEquals(0, syncB.conflicts)

        // Device A syncs to pull Device B's ink strokes
        val syncA2 = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, syncA2.pulled)
        assertEquals(0, syncA2.pushed)
        assertEquals(0, syncA2.conflicts)

        // Both devices now have both the edited text and the new strokes
        val textA = assertIs<TextBlock>(deviceA.repo.getNote(noteId)!!.blocks[0]).text
        val textB = assertIs<TextBlock>(deviceB.repo.getNote(noteId)!!.blocks[0]).text
        assertEquals("Edited on Android", textA)
        assertEquals("Edited on Android", textB)

        val strokesA = deviceA.inkStore.load(canvasId)!!.strokes.map { it.id }
        val strokesB = deviceB.inkStore.load(canvasId)!!.strokes.map { it.id }
        assertEquals(listOf(StrokeId("s-0"), StrokeId("s-windows-1")), strokesA)
        assertEquals(listOf(StrokeId("s-0"), StrokeId("s-windows-1")), strokesB)
    }

    @Test
    fun concurrentSameBlockEditProducesConflictCopyAndPushesMergedNoteBack() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val noteId = NoteId("n-conflict")
        val baseNote = Note(
            id = noteId,
            parentNoteId = null,
            title = "Shared Note",
            sortOrder = 0.0,
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 1_000L, "Base"),
            ),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )
        deviceA.repo.saveNote(baseNote)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        // Both edit b-1 offline
        deviceA.nowMs = 2_000L
        deviceA.repo.saveNote(
            baseNote.copy(
                blocks = listOf(TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 2_000L, "Device A edit")),
                updatedAtEpochMs = 2_000L,
            ),
        )
        deviceB.nowMs = 2_500L
        deviceB.repo.saveNote(
            baseNote.copy(
                blocks = listOf(TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 2_500L, "Device B edit")),
                updatedAtEpochMs = 2_500L,
            ),
        )

        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        // Device B pulls A's note, merges with conflict copy, and pushes merged result back
        val syncB = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, syncB.conflicts)
        assertEquals(1, syncB.pushed)

        // Device A syncs and receives the merged note with conflict copy
        val syncA2 = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(0, syncA2.conflicts)
        assertEquals(1, syncA2.pulled)

        val finalA = deviceA.repo.getNote(noteId)!!
        val finalB = deviceB.repo.getNote(noteId)!!
        assertEquals(finalB, finalA)
        assertEquals(2, finalA.blocks.size)
        assertEquals("Device B edit", assertIs<TextBlock>(finalA.blocks[0]).text)
        assertEquals("[Conflict Copy] Device A edit", assertIs<TextBlock>(finalA.blocks[1]).text)
    }

    @Test
    fun conflictCopySurvivesSubsequentMultiDeviceEditsAndRoundTripSync() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val noteId = NoteId("n-conflict-survive")
        val baseNote = Note(
            id = noteId,
            parentNoteId = null,
            title = "Round-Trip Note",
            sortOrder = 0.0,
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 100L, "Base 1"),
                TextBlock(BlockId("b-2"), TextStyle.PARAGRAPH, 100L, "Base 2"),
            ),
            createdAtEpochMs = 100L,
            updatedAtEpochMs = 100L,
        )
        deviceA.nowMs = 100L
        deviceB.nowMs = 100L
        deviceA.repo.saveNote(baseNote)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        // Device B edits b-1 at t=200 and syncs first (Device B's lastSyncedAtMs becomes 200)
        deviceB.nowMs = 200L
        val bAfterWin = baseNote.copy(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 200L, "Device B winner"),
                TextBlock(BlockId("b-2"), TextStyle.PARAGRAPH, 100L, "Base 2"),
            ),
            updatedAtEpochMs = 200L,
        )
        deviceB.repo.saveNote(bAfterWin)
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        // Device B then edits a different block b-2 locally at t=250 (unsynced)
        deviceB.nowMs = 250L
        deviceB.repo.saveNote(
            bAfterWin.copy(
                blocks = listOf(
                    TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 200L, "Device B winner"),
                    TextBlock(BlockId("b-2"), TextStyle.PARAGRAPH, 250L, "Device B b-2 edit"),
                ),
                updatedAtEpochMs = 250L,
            ),
        )

        // Device A (offline edit to b-1 at t=150) syncs: merges b-1 and creates [Conflict Copy] stamped > 200
        deviceA.nowMs = 150L
        deviceA.repo.saveNote(
            baseNote.copy(
                blocks = listOf(
                    TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 150L, "Device A loser"),
                    TextBlock(BlockId("b-2"), TextStyle.PARAGRAPH, 100L, "Base 2"),
                ),
                updatedAtEpochMs = 150L,
            ),
        )
        val syncA1 = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, syncA1.conflicts)
        assertEquals(1, syncA1.pushed)

        // Device B syncs (pulling the merged note with [Conflict Copy] and merging with its local b-2 edit)
        val syncB2 = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(0, syncB2.conflicts)
        assertEquals(1, syncB2.pushed)

        // Device A syncs again to converge with Device B's b-2 edit
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        val finalA = assertNotNull(deviceA.repo.getNote(noteId))
        val finalB = assertNotNull(deviceB.repo.getNote(noteId))

        // Verify Drive also holds the [Conflict Copy] block
        val notesFolderId = drive.ensureFolder("valid-token", "notes", drive.ensureFolder("valid-token", "Sketchify", null))
        val remoteMeta = drive.listFiles("valid-token", notesFolderId).single { it.name == "${noteId.value}.json" }
        val remoteNote = SketchifyJson.decodeFromString<Note>(drive.downloadFile("valid-token", remoteMeta.fileId)!!.decodeToString())

        for ((label, note) in listOf("Device A" to finalA, "Device B" to finalB, "Drive" to remoteNote)) {
            val texts = note.blocks.filterIsInstance<TextBlock>().map { it.text }
            assertEquals(3, note.blocks.size, "$label must retain all 3 blocks: $texts")
            assertTrue(texts.contains("Device B winner"), "$label missing winner block: $texts")
            assertTrue(texts.contains("[Conflict Copy] Device A loser"), "$label missing conflict copy: $texts")
            assertTrue(texts.contains("Device B b-2 edit"), "$label missing b-2 edit: $texts")
        }
        assertEquals(finalA.blocks.associateBy { it.id }, finalB.blocks.associateBy { it.id })
        assertEquals(finalA.blocks.associateBy { it.id }, remoteNote.blocks.associateBy { it.id })
    }

    @Test
    fun unauthorized401RefreshesAccessTokenPersistsUpdatedTokensAndCompletesSync() = runBlocking {
        // Review Focus #3 (401 refresh)
        val drive = FakeDriveTransport()
        val tokenStore = InMemoryTokenStore(
            OAuthTokens(
                accessToken = "expired-access-token",
                refreshToken = "persisted-refresh-token",
                expiresAtEpochMs = 5_000L,
            ),
        )
        drive.rejectAccessTokenOnce = "expired-access-token"
        // Simulate Google omitting refresh_token in the refresh response
        drive.refreshedTokensToReturn = OAuthTokens(
            accessToken = "fresh-access-token",
            refreshToken = "",
            expiresAtEpochMs = 99_000L,
        )

        val device = createDevice("device-a", drive, tokenStore = tokenStore)
        device.repo.saveNote(
            Note(
                id = NoteId("n-auth"),
                parentNoteId = null,
                title = "Auth Test",
                sortOrder = 0.0,
                blocks = emptyList(),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        val result = assertIs<SyncResult.Success>(device.engine.syncNow())
        assertEquals(1, result.pushed)
        assertEquals(1, drive.refreshCalls)

        val persisted = assertNotNull(tokenStore.load())
        assertEquals("fresh-access-token", persisted.accessToken)
        assertEquals("persisted-refresh-token", persisted.refreshToken)
        assertEquals(99_000L, persisted.expiresAtEpochMs)
    }

    @Test
    fun missingOrUnrefreshableTokensReturnAuthRequired() = runBlocking {
        val drive = FakeDriveTransport()
        val emptyDevice = createDevice("no-tokens", drive, tokenStore = InMemoryTokenStore(null))
        assertEquals(SyncResult.AuthRequired, emptyDevice.engine.syncNow())

        drive.rejectAccessTokenOnce = "bad-token"
        drive.failRefreshWithUnauthorized = true
        val revokedDevice = createDevice(
            "revoked",
            drive,
            tokenStore = InMemoryTokenStore(OAuthTokens("bad-token", "revoked-refresh", 1_000L)),
        )
        assertEquals(SyncResult.AuthRequired, revokedDevice.engine.syncNow())
    }

    @Test
    fun midPullNetworkDropPreservesStartPageTokenAndLocalDirtyQueue() = runBlocking {
        // Review Focus #3 (mid-pull network drop)
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        // Initial baseline sync on both devices so Device B has a persisted startPageToken
        deviceA.repo.saveNote(sampleSimpleNote("n-base", "Base", 1_000L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        val tokenBeforeDrop = assertNotNull(deviceB.repo.getSyncState(DriveSyncEngine.KEY_START_PAGE_TOKEN))

        // Device A pushes 2 new notes
        deviceA.nowMs = 2_000L
        deviceA.repo.saveNote(sampleSimpleNote("n-remote-1", "Remote 1", 2_000L))
        deviceA.repo.saveNote(sampleSimpleNote("n-remote-2", "Remote 2", 2_100L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        // Device B creates a local dirty note queued to push
        deviceB.nowMs = 2_200L
        deviceB.repo.saveNote(sampleSimpleNote("n-local-dirty", "Local Unpushed", 2_200L))
        val dirtyBefore = deviceB.repo.listDirtyEntries()
        assertEquals(1, dirtyBefore.size)

        // Inject network drop on the 2nd download during pull
        drive.failDownloadOnCallNumber = 2
        val failed = assertIs<SyncResult.NetworkError>(deviceB.engine.syncNow())
        assertTrue(failed.message.isNotBlank())

        // startPageToken must NOT advance, and local dirty queue must remain intact
        assertEquals(tokenBeforeDrop, deviceB.repo.getSyncState(DriveSyncEngine.KEY_START_PAGE_TOKEN))
        assertEquals(dirtyBefore, deviceB.repo.listDirtyEntries())

        // Retry after network recovers: pulls both remote notes, advances token, pushes local note
        drive.failDownloadOnCallNumber = null
        val recovered = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, recovered.pushed)
        assertTrue(recovered.pulled >= 1)
        assertNotNull(deviceB.repo.getNote(NoteId("n-remote-1")))
        assertNotNull(deviceB.repo.getNote(NoteId("n-remote-2")))
        assertTrue(deviceB.repo.listDirtyEntries().isEmpty())
        assertTrue(deviceB.repo.getSyncState(DriveSyncEngine.KEY_START_PAGE_TOKEN) != tokenBeforeDrop)
    }

    @Test
    fun missingRemoteInkFile404DoesNotFailSyncOrCrashNoteLoading() = runBlocking {
        // Review Focus #4
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val noteId = NoteId("n-missing-ink")
        val missingCanvasId = CanvasId("c-missing")
        val note = Note(
            id = noteId,
            parentNoteId = null,
            title = "Note With Missing Ink",
            sortOrder = 0.0,
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 1_000L, "Still readable"),
                InkCanvasBlock(BlockId("b-ink"), 1_000L, missingCanvasId),
            ),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )

        // Push note via Device A and also place a dangling ink file entry on Drive whose download throws 404
        deviceA.repo.saveNote(note)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        val inkFolderId = drive.ensureFolder("valid-token", "ink", drive.ensureFolder("valid-token", "Sketchify", null))
        val danglingInk = drive.uploadFile(
            accessToken = "valid-token",
            parentId = inkFolderId,
            name = "${missingCanvasId.value}.json",
            mimeType = "application/json",
            bytes = SketchifyJson.encodeToString(sampleCanvas(missingCanvasId, emptyList(), 1_000L)).encodeToByteArray(),
        )
        drive.notFoundFileIds.add(danglingInk.fileId)

        val pullResult = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, pullResult.pulled)
        assertEquals(0, pullResult.conflicts)

        val loadedNote = assertNotNull(deviceB.repo.getNote(noteId))
        assertEquals("Note With Missing Ink", loadedNote.title)
        assertEquals(2, loadedNote.blocks.size)
        assertNull(deviceB.inkStore.load(missingCanvasId))
    }

    @Test
    fun purgedNoteDeletesRemoteFileAndRemovesNoteOnPeerDevice() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val noteId = NoteId("n-purge")
        deviceA.repo.saveNote(sampleSimpleNote(noteId.value, "Ephemeral", 1_000L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertNotNull(deviceB.repo.getNote(noteId))

        deviceA.nowMs = 2_000L
        deviceA.repo.purgeNote(noteId)
        val pushDelete = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, pushDelete.pushed)
        assertTrue(deviceA.repo.listDirtyEntries().isEmpty())

        val pullDelete = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, pullDelete.pulled)
        assertNull(deviceB.repo.getNote(noteId))
        assertTrue(deviceB.repo.listDirtyEntries().isEmpty())
    }

    @Test
    fun multiPageChangesListPullsAllPagesBeforeAdvancingStartPageToken() = runBlocking<Unit> {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        deviceA.repo.saveNote(sampleSimpleNote("n-0", "Seed", 1_000L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        // Push 3 notes from Device A, then force 1 change per page on changes.list
        deviceA.nowMs = 2_000L
        deviceA.repo.saveNote(sampleSimpleNote("n-1", "Page 1", 2_000L))
        deviceA.repo.saveNote(sampleSimpleNote("n-2", "Page 2", 2_100L))
        deviceA.repo.saveNote(sampleSimpleNote("n-3", "Page 3", 2_200L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        drive.maxChangesPerPage = 1
        val result = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(3, result.pulled)
        assertNotNull(deviceB.repo.getNote(NoteId("n-1")))
        assertNotNull(deviceB.repo.getNote(NoteId("n-2")))
        assertNotNull(deviceB.repo.getNote(NoteId("n-3")))
    }

    @Test
    fun staleCachedFileIdRecoversByUploadingFreshFile() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)

        val noteId = NoteId("n-stale")
        val canvasId = CanvasId("c-stale")
        deviceA.inkStore.save(sampleCanvas(canvasId, listOf(sampleStroke("s-1")), updatedAt = 1_000L))
        deviceA.repo.saveNote(sampleSimpleNote(noteId.value, "Original", 1_000L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        // Simulate user deleting both files directly in Google Drive without a change entry
        val staleNoteFileId = assertNotNull(deviceA.repo.getSyncState("drive.file.note.${noteId.value}"))
        val staleInkFileId = assertNotNull(deviceA.repo.getSyncState("drive.file.ink.${canvasId.value}"))
        drive.removeFileSilently(staleNoteFileId)
        drive.removeFileSilently(staleInkFileId)

        // Edit both locally and sync: uploadFile rejects stale existingFileId with NotFound, engine retries with null
        deviceA.nowMs = 2_000L
        deviceA.repo.saveNote(sampleSimpleNote(noteId.value, "Updated", 2_000L))
        deviceA.inkStore.save(sampleCanvas(canvasId, listOf(sampleStroke("s-1"), sampleStroke("s-2")), updatedAt = 2_000L))

        val recovered = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(2, recovered.pushed)
        assertTrue(deviceA.repo.listDirtyEntries().isEmpty())

        val newNoteFileId = assertNotNull(deviceA.repo.getSyncState("drive.file.note.${noteId.value}"))
        val newInkFileId = assertNotNull(deviceA.repo.getSyncState("drive.file.ink.${canvasId.value}"))
        assertTrue(newNoteFileId != staleNoteFileId)
        assertTrue(newInkFileId != staleInkFileId)
    }

    @Test
    fun deletedDriveFolderReturnsNetworkErrorAndRebootstrapsNextSync() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)

        deviceA.repo.saveNote(sampleSimpleNote("n-folder-1", "Before delete", 1_000L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        // Simulate user deleting Sketchify/notes folder directly in Google Drive
        val staleNotesFolderId = assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_NOTES))
        drive.deleteFolderSilently(staleNotesFolderId)

        deviceA.nowMs = 2_000L
        deviceA.repo.saveNote(sampleSimpleNote("n-folder-2", "After delete", 2_000L))

        // First sync catches NotFound cleanly, returns NetworkError, and clears cached folder IDs
        val error = assertIs<SyncResult.NetworkError>(deviceA.engine.syncNow())
        assertTrue(error.message.isNotBlank())
        assertNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_NOTES))
        assertEquals(1, deviceA.repo.listDirtyEntries().size)

        // Next sync re-bootstraps folders and pushes the queued note
        val recovered = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, recovered.pushed)
        assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_NOTES))
        assertTrue(deviceA.repo.listDirtyEntries().isEmpty())
    }

    @Test
    fun pullResolvingToRemoteClearsStaleDirtyEntriesAndSkipsSelfEchoRewrite() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val noteId = NoteId("n-echo")
        val base = sampleSimpleNote(noteId.value, "Base", 1_000L)
        deviceA.repo.saveNote(base)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        // Part 1: Self-echoed older revision while Device A has newer local edits must not inflate pulled
        deviceA.nowMs = 2_000L
        deviceA.repo.saveNote(
            base.copy(
                blocks = listOf(TextBlock(BlockId("b-n-echo"), TextStyle.PARAGRAPH, 2_000L, "Newer local edit")),
                updatedAtEpochMs = 2_000L,
            ),
        )
        val pushAfterSelfEcho = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(0, pushAfterSelfEcho.pulled)
        assertEquals(1, pushAfterSelfEcho.pushed)
        assertEquals(0, pushAfterSelfEcho.conflicts)

        // Part 2: Identical concurrent edit resolving to remote clears stale dirty entry (no redundant re-upload)
        deviceB.nowMs = 1_900L
        deviceB.repo.saveNote(
            base.copy(
                blocks = listOf(TextBlock(BlockId("b-n-echo"), TextStyle.PARAGRAPH, 1_900L, "Newer local edit")),
                updatedAtEpochMs = 1_900L,
            ),
        )
        assertEquals(1, deviceB.repo.listDirtyEntries().size)

        val resolveOnB = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, resolveOnB.pulled)
        assertEquals(0, resolveOnB.pushed)
        assertEquals(0, resolveOnB.conflicts)
        assertTrue(deviceB.repo.listDirtyEntries().isEmpty())
    }

    @Test
    fun remoteRemovalPreservesUnsyncedLocalEditsAndClearsAlreadyPurgedDirtyEntry() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val editedId = NoteId("n-edited-locally")
        val bothPurgedId = NoteId("n-both-purged")
        deviceA.repo.saveNote(sampleSimpleNote(editedId.value, "Keep Me", 1_000L))
        deviceA.repo.saveNote(sampleSimpleNote(bothPurgedId.value, "Both Delete", 1_000L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        // Device A purges both notes and syncs
        deviceA.nowMs = 2_000L
        deviceA.repo.purgeNote(editedId)
        deviceA.repo.purgeNote(bothPurgedId)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        // Device B edits editedId offline and also purges bothPurgedId locally
        deviceB.nowMs = 2_500L
        deviceB.repo.saveNote(sampleSimpleNote(editedId.value, "Unsynced Local Edit", 2_500L))
        deviceB.repo.purgeNote(bothPurgedId)

        // Sync on Device B preserves editedId (re-uploads as fresh file) and clears bothPurgedId without a no-op push
        val syncB = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(0, syncB.pulled)
        assertEquals(1, syncB.pushed)
        assertEquals("Unsynced Local Edit", deviceB.repo.getNote(editedId)?.title)
        assertNull(deviceB.repo.getNote(bothPurgedId))
        assertTrue(deviceB.repo.listDirtyEntries().isEmpty())

        // Device A syncs and receives the preserved note back
        val syncA = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, syncA.pulled)
        assertEquals("Unsynced Local Edit", deviceA.repo.getNote(editedId)?.title)
    }

    @Test
    fun malformedJsonAndForeignFilenamesAreSkippedWithoutWedgingSync() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        // Bootstrap folders and push one valid note
        deviceA.repo.saveNote(sampleSimpleNote("n-valid", "Valid Note", 1_000L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        val rootId = drive.ensureFolder("valid-token", "Sketchify", null)
        val notesFolderId = drive.ensureFolder("valid-token", "notes", rootId)
        val inkFolderId = drive.ensureFolder("valid-token", "ink", rootId)
        val imagesFolderId = drive.ensureFolder("valid-token", "images", rootId)

        // User drops malformed JSON, unsafe canvasId JSON, and foreign image filename into Drive folders
        drive.uploadFile("valid-token", notesFolderId, "broken.json", "application/json", "{not valid json".encodeToByteArray())
        drive.uploadFile("valid-token", inkFolderId, "bad-ink.json", "application/json", "[]".encodeToByteArray())
        drive.uploadFile(
            "valid-token",
            inkFolderId,
            "unsafe-canvas.json",
            "application/json",
            SketchifyJson.encodeToString(sampleCanvas(CanvasId("../escape"), emptyList(), 1_000L)).encodeToByteArray(),
        )
        drive.uploadFile("valid-token", imagesFolderId, "photo (1).png", "image/png", byteArrayOf(1, 2, 3, 4))

        // Device B pulls cleanly without throwing, saves valid note, and advances startPageToken
        val firstPull = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, firstPull.pulled)
        assertEquals("Valid Note", deviceB.repo.getNote(NoteId("n-valid"))?.title)
        val tokenAfterFirst = assertNotNull(deviceB.repo.getSyncState(DriveSyncEngine.KEY_START_PAGE_TOKEN))

        // Subsequent incremental sync with another valid note is not wedged
        deviceA.nowMs = 2_000L
        deviceA.repo.saveNote(sampleSimpleNote("n-after", "After Junk", 2_000L))
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        val secondPull = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, secondPull.pulled)
        assertEquals("After Junk", deviceB.repo.getNote(NoteId("n-after"))?.title)
        assertTrue(deviceB.repo.getSyncState(DriveSyncEngine.KEY_START_PAGE_TOKEN) != tokenAfterFirst)
    }

    @Test
    fun customThemeBootstrapSyncPreservesDeviceActiveTheme() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)
        deviceB.repo.setActiveThemeId(ThemeId.DEFAULT_LIGHT)

        val customTheme = SketchifyThemeDefinition(
            id = ThemeId("theme-gruvbox"),
            name = "Gruvbox Dark",
            isDark = true,
            palette = BuiltInThemes.CatppuccinMocha.palette.copy(
                background = 0xFF282828L.toInt(),
                primary = 0xFFFABD2FL.toInt(),
            ),
            updatedAtEpochMs = 1_000L,
        )
        deviceA.repo.saveCustomTheme(customTheme)

        val pushResult = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, pushResult.pushed)
        assertTrue(deviceA.repo.listDirtyEntries().isEmpty())

        val themesFolderId = assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_THEMES))
        val remoteFiles = drive.listFiles("valid-token", themesFolderId)
        assertEquals(listOf("theme-gruvbox.json"), remoteFiles.map { it.name })

        val pullResult = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, pullResult.pulled)
        assertEquals(0, pullResult.pushed)
        assertEquals(customTheme, deviceB.repo.getCustomTheme(customTheme.id))
        assertEquals(ThemeId.DEFAULT_LIGHT, deviceB.repo.getActiveThemeId())
        assertEquals(BuiltInThemes.DefaultLight, deviceB.repo.resolveActiveTheme())
        assertTrue(deviceB.repo.listDirtyEntries().isEmpty())
    }

    @Test
    fun customThemeIncrementalSyncUsesLwwAndPropagatesSoftDeleteFallback() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val themeId = ThemeId("theme-lww")
        val initial = SketchifyThemeDefinition(
            id = themeId,
            name = "Ocean",
            isDark = true,
            palette = BuiltInThemes.DefaultDark.palette,
            updatedAtEpochMs = 1_000L,
        )
        deviceA.repo.saveCustomTheme(initial)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        // Device A edits with newer timestamp; Device B pulls via changes.list
        deviceA.nowMs = 2_000L
        val updated = initial.copy(
            name = "Deep Ocean",
            palette = initial.palette.copy(primary = 0xFF00B4D8L.toInt()),
            updatedAtEpochMs = 2_000L,
        )
        deviceA.repo.saveCustomTheme(updated)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        val pullUpdate = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, pullUpdate.pulled)
        assertEquals(updated, deviceB.repo.getCustomTheme(themeId))

        // Older remote edit must NOT overwrite newer local theme on Device B
        val themesFolderId = assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_THEMES))
        val existingFileId = assertNotNull(deviceA.repo.getSyncState("drive.file.theme.${themeId.value}"))
        val staleRemote = initial.copy(name = "Stale Ocean", updatedAtEpochMs = 1_500L)
        drive.uploadFile(
            accessToken = "valid-token",
            parentId = themesFolderId,
            name = "${themeId.value}.json",
            mimeType = "application/json",
            bytes = SketchifyJson.encodeToString(SketchifyThemeDefinition.serializer(), staleRemote).encodeToByteArray(),
            existingFileId = existingFileId,
        )
        deviceB.engine.syncNow()
        assertEquals(updated, deviceB.repo.getCustomTheme(themeId))

        // Device B activates custom theme; Device A soft-deletes it and syncs
        deviceB.repo.setActiveThemeId(themeId)
        assertEquals(updated, deviceB.repo.resolveActiveTheme())

        deviceA.nowMs = 3_000L
        assertTrue(deviceA.repo.softDeleteCustomTheme(themeId).isSuccess)
        val pushDelete = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, pushDelete.pushed)

        val pullDelete = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, pullDelete.pulled)
        assertNotNull(deviceB.repo.getCustomTheme(themeId)?.deletedAtEpochMs)
        assertEquals(ThemeId.CATPPUCCIN_MOCHA, deviceB.repo.resolveActiveTheme().id)
    }

    @Test
    fun malformedAndSpoofedBuiltInThemesSkipSafelyAndStaleThemeFileIdRecovers() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val validTheme = SketchifyThemeDefinition(
            id = ThemeId("theme-valid"),
            name = "Valid Theme",
            isDark = true,
            palette = BuiltInThemes.DefaultDark.palette,
            updatedAtEpochMs = 1_000L,
        )
        deviceA.repo.saveCustomTheme(validTheme)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        val themesFolderId = assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_THEMES))
        drive.uploadFile("valid-token", themesFolderId, "bad.json", "application/json", "{corrupt".encodeToByteArray())
        drive.uploadFile(
            "valid-token",
            themesFolderId,
            "catppuccin-mocha.json",
            "application/json",
            SketchifyJson.encodeToString(
                SketchifyThemeDefinition.serializer(),
                BuiltInThemes.CatppuccinMocha.copy(name = "Spoofed", isBuiltIn = false, updatedAtEpochMs = 9_999L),
            ).encodeToByteArray(),
        )
        drive.uploadFile(
            "valid-token",
            themesFolderId,
            "blank-name.json",
            "application/json",
            SketchifyJson.encodeToString(
                SketchifyThemeDefinition.serializer(),
                validTheme.copy(id = ThemeId("theme-blank"), name = "   "),
            ).encodeToByteArray(),
        )

        val firstPull = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, firstPull.pulled)
        assertEquals(validTheme, deviceB.repo.getCustomTheme(validTheme.id))
        assertNull(deviceB.repo.getCustomTheme(ThemeId.CATPPUCCIN_MOCHA))
        assertNull(deviceB.repo.getCustomTheme(ThemeId("theme-blank")))
        val tokenAfterFirst = assertNotNull(deviceB.repo.getSyncState(DriveSyncEngine.KEY_START_PAGE_TOKEN))

        // Simulate stale cached file ID (404) on push from Device A
        val staleFileId = assertNotNull(deviceA.repo.getSyncState("drive.file.theme.${validTheme.id.value}"))
        drive.removeFileSilently(staleFileId)

        deviceA.nowMs = 2_000L
        val editedTheme = validTheme.copy(name = "Valid Theme v2", updatedAtEpochMs = 2_000L)
        deviceA.repo.saveCustomTheme(editedTheme)
        val recoveredPush = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, recoveredPush.pushed)
        val newFileId = assertNotNull(deviceA.repo.getSyncState("drive.file.theme.${validTheme.id.value}"))
        assertTrue(newFileId != staleFileId)

        val secondPull = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, secondPull.pulled)
        assertEquals(editedTheme, deviceB.repo.getCustomTheme(validTheme.id))
        assertTrue(deviceB.repo.getSyncState(DriveSyncEngine.KEY_START_PAGE_TOKEN) != tokenAfterFirst)
    }

    @Test
    fun deletedThemesFolderClearsCachedIdAndRecoversNextSync() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)

        deviceA.repo.saveCustomTheme(
            SketchifyThemeDefinition(
                id = ThemeId("theme-folder-1"),
                name = "Before Folder Delete",
                isDark = true,
                palette = BuiltInThemes.DefaultDark.palette,
                updatedAtEpochMs = 1_000L,
            ),
        )
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())

        val staleThemesFolderId = assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_THEMES))
        drive.deleteFolderSilently(staleThemesFolderId)

        deviceA.nowMs = 2_000L
        deviceA.repo.saveCustomTheme(
            SketchifyThemeDefinition(
                id = ThemeId("theme-folder-2"),
                name = "After Folder Delete",
                isDark = false,
                palette = BuiltInThemes.DefaultLight.palette,
                updatedAtEpochMs = 2_000L,
            ),
        )

        val error = assertIs<SyncResult.NetworkError>(deviceA.engine.syncNow())
        assertTrue(error.message.isNotBlank())
        assertNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_THEMES))

        val recovered = assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertEquals(1, recovered.pushed)
        assertNotNull(deviceA.repo.getSyncState(DriveSyncEngine.KEY_FOLDER_THEMES))
        assertTrue(deviceA.repo.listDirtyEntries().isEmpty())
    }

    @Test
    fun remoteThemeFileRemovalSoftDeletesCleanThemeAndPreservesUnsyncedLocalEdit() = runBlocking {
        val drive = FakeDriveTransport()
        val deviceA = createDevice("device-a", drive)
        val deviceB = createDevice("device-b", drive)

        val cleanId = ThemeId("theme-clean-remove")
        val dirtyId = ThemeId("theme-dirty-remove")
        val cleanTheme = SketchifyThemeDefinition(
            id = cleanId,
            name = "Clean Remove",
            isDark = true,
            palette = BuiltInThemes.DefaultDark.palette,
            updatedAtEpochMs = 1_000L,
        )
        val dirtyTheme = cleanTheme.copy(id = dirtyId, name = "Dirty Remove")

        deviceA.repo.saveCustomTheme(cleanTheme)
        deviceA.repo.saveCustomTheme(dirtyTheme)
        assertIs<SyncResult.Success>(deviceA.engine.syncNow())
        assertIs<SyncResult.Success>(deviceB.engine.syncNow())

        // Delete both files directly on Drive (simulating removal outside the app)
        val cleanFileId = assertNotNull(deviceA.repo.getSyncState("drive.file.theme.${cleanId.value}"))
        val dirtyFileId = assertNotNull(deviceA.repo.getSyncState("drive.file.theme.${dirtyId.value}"))
        drive.deleteFile("valid-token", cleanFileId)
        drive.deleteFile("valid-token", dirtyFileId)

        // Device B edits dirtyId locally (unsynced) and leaves cleanId untouched
        deviceB.nowMs = 2_000L
        deviceB.repo.saveCustomTheme(dirtyTheme.copy(name = "Edited Offline", updatedAtEpochMs = 2_000L))

        val syncB = assertIs<SyncResult.Success>(deviceB.engine.syncNow())
        assertEquals(1, syncB.pulled)
        assertEquals(1, syncB.pushed)
        assertNotNull(deviceB.repo.getCustomTheme(cleanId)?.deletedAtEpochMs)
        assertNull(deviceB.repo.getCustomTheme(dirtyId)?.deletedAtEpochMs)
        assertEquals("Edited Offline", deviceB.repo.getCustomTheme(dirtyId)?.name)
    }

    private data class TestDevice(
        val repo: NoteRepository,
        val inkStore: JvmInkCanvasStore,
        val imageStore: JvmImageAssetStore,
        val tokenStore: InMemoryTokenStore,
        val engine: DriveSyncEngine,
        var nowMs: Long = 1_000L,
    )

    private fun createDevice(
        name: String,
        drive: FakeDriveTransport,
        tokenStore: InMemoryTokenStore = InMemoryTokenStore(
            OAuthTokens(
                accessToken = "valid-token",
                refreshToken = "refresh-$name",
                expiresAtEpochMs = 1_000_000L,
            ),
        ),
    ): TestDevice {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        SketchifyDatabase.Schema.create(driver)
        openDrivers.add(driver)
        val db = SketchifyDatabase(driver)

        lateinit var device: TestDevice
        val repo = NoteRepository(db = db, clock = { device.nowMs })
        val vaultDir = tempRoot.resolve(name)
        val inkStore = JvmInkCanvasStore(
            vaultDir = vaultDir,
            onDirty = { canvasId -> repo.markEntityDirty(DriveSyncEngine.ENTITY_TYPE_INK, canvasId.value) },
        )
        val imageStore = JvmImageAssetStore(
            vaultDir = vaultDir,
            onDirty = { imageId, ext ->
                repo.markEntityDirty(DriveSyncEngine.ENTITY_TYPE_IMAGE, "${imageId.value}.$ext")
            },
        )
        val engine = DriveSyncEngine(
            repo = repo,
            inkStore = inkStore,
            imageStore = imageStore,
            transport = drive,
            tokens = tokenStore,
        )
        device = TestDevice(repo, inkStore, imageStore, tokenStore, engine)
        return device
    }

    private fun sampleSimpleNote(id: String, title: String, ts: Long): Note = Note(
        id = NoteId(id),
        parentNoteId = null,
        title = title,
        sortOrder = 0.0,
        blocks = listOf(TextBlock(BlockId("b-$id"), TextStyle.PARAGRAPH, ts, "Body of $title")),
        createdAtEpochMs = ts,
        updatedAtEpochMs = ts,
    )

    private fun sampleCanvas(canvasId: CanvasId, strokes: List<Stroke>, updatedAt: Long): InkCanvasData =
        InkCanvasData(
            canvasId = canvasId,
            logicalWidth = 1000f,
            logicalHeight = 700f,
            background = PaperBackground.GRID,
            strokes = strokes,
            updatedAtEpochMs = updatedAt,
        )

    private fun sampleStroke(id: String, xOffset: Float = 0f): Stroke = Stroke(
        id = StrokeId(id),
        tool = StrokeTool.PEN,
        colorArgb = 0xFF111111.toInt(),
        baseWidth = 3f,
        points = listOf(
            StrokePoint(10f + xOffset, 20f, 0.5f, 0),
            StrokePoint(30f + xOffset, 40f, 0.7f, 16),
        ),
    )

    private class InMemoryTokenStore(
        private var current: OAuthTokens?,
    ) : TokenStore {
        override fun load(): OAuthTokens? = current
        override fun save(tokens: OAuthTokens) {
            current = tokens
        }

        override fun clear() {
            current = null
        }
    }

    private class FakeDriveTransport : DriveTransport {
        private var nextId = 1
        private val folders = linkedMapOf<Pair<String?, String>, String>()
        private val files = linkedMapOf<String, StoredFile>()
        private val changeLog = mutableListOf<DriveChange>()
        private var downloadCallCounter = 0

        var rejectAccessTokenOnce: String? = null
        var refreshedTokensToReturn: OAuthTokens = OAuthTokens("refreshed-token", "new-refresh", 99_999L)
        var failRefreshWithUnauthorized: Boolean = false
        var refreshCalls: Int = 0
        var failDownloadOnCallNumber: Int? = null
            set(value) {
                field = value
                downloadCallCounter = 0
            }
        var maxChangesPerPage: Int? = null
        val notFoundFileIds = mutableSetOf<String>()
        private val activeFolderIds = mutableSetOf<String>()

        fun removeFileSilently(fileId: String) {
            files.remove(fileId)
        }

        fun deleteFolderSilently(folderId: String) {
            activeFolderIds.remove(folderId)
            folders.entries.removeIf { it.value == folderId }
        }

        private data class StoredFile(
            val metadata: DriveFileMetadata,
            val bytes: ByteArray,
        )

        private fun checkAuth(accessToken: String) {
            if (rejectAccessTokenOnce != null && accessToken == rejectAccessTokenOnce) {
                rejectAccessTokenOnce = null
                throw DriveTransportException.Unauthorized("Simulated 401")
            }
        }

        override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String {
            checkAuth(accessToken)
            val key = parentId to name
            return folders.getOrPut(key) {
                val id = "folder-${nextId++}"
                activeFolderIds.add(id)
                id
            }
        }

        override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> {
            checkAuth(accessToken)
            if (parentId !in activeFolderIds) {
                throw DriveTransportException.NotFound(parentId)
            }
            return files.values
                .map { it.metadata }
                .filter { it.parentId == parentId && !it.trashed }
        }

        override suspend fun uploadFile(
            accessToken: String,
            parentId: String,
            name: String,
            mimeType: String,
            bytes: ByteArray,
            existingFileId: String?,
        ): DriveFileMetadata {
            checkAuth(accessToken)
            if (parentId !in activeFolderIds) {
                throw DriveTransportException.NotFound(parentId)
            }
            if (existingFileId != null && existingFileId !in files) {
                throw DriveTransportException.NotFound(existingFileId)
            }
            val fileId = existingFileId
                ?: files.values.firstOrNull { it.metadata.parentId == parentId && it.metadata.name == name }
                    ?.metadata?.fileId
                ?: "file-${nextId++}"
            val metadata = DriveFileMetadata(
                fileId = fileId,
                name = name,
                parentId = parentId,
                mimeType = mimeType,
                modifiedTimeEpochMs = changeLog.size.toLong() + 1L,
                trashed = false,
            )
            files[fileId] = StoredFile(metadata, bytes.copyOf())
            changeLog.add(DriveChange(fileId = fileId, removed = false, file = metadata))
            return metadata
        }

        override suspend fun downloadFile(accessToken: String, fileId: String): ByteArray? {
            checkAuth(accessToken)
            downloadCallCounter++
            if (failDownloadOnCallNumber != null && downloadCallCounter == failDownloadOnCallNumber) {
                throw DriveTransportException.Network("Simulated mid-pull connection drop")
            }
            if (fileId in notFoundFileIds) {
                throw DriveTransportException.NotFound(fileId)
            }
            return files[fileId]?.bytes?.copyOf()
        }

        override suspend fun deleteFile(accessToken: String, fileId: String) {
            checkAuth(accessToken)
            val removed = files.remove(fileId) ?: throw DriveTransportException.NotFound(fileId)
            changeLog.add(DriveChange(fileId = fileId, removed = true, file = removed.metadata.copy(trashed = true)))
        }

        override suspend fun getStartPageToken(accessToken: String): String {
            checkAuth(accessToken)
            return changeLog.size.toString()
        }

        override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage {
            checkAuth(accessToken)
            val startIndex = pageToken.toIntOrNull() ?: 0
            if (startIndex >= changeLog.size) {
                return DriveChangesPage(
                    changes = emptyList(),
                    nextPageToken = null,
                    newStartPageToken = changeLog.size.toString(),
                )
            }
            val limit = maxChangesPerPage
            val endIndex = if (limit != null) minOf(startIndex + limit, changeLog.size) else changeLog.size
            val slice = changeLog.subList(startIndex, endIndex).toList()
            val hasMore = endIndex < changeLog.size
            return DriveChangesPage(
                changes = slice,
                nextPageToken = if (hasMore) endIndex.toString() else null,
                newStartPageToken = if (hasMore) null else changeLog.size.toString(),
            )
        }

        override suspend fun refreshAccessToken(refreshToken: String): OAuthTokens {
            refreshCalls++
            if (failRefreshWithUnauthorized) {
                throw DriveTransportException.Unauthorized("Refresh token revoked")
            }
            return refreshedTokensToReturn
        }
    }
}

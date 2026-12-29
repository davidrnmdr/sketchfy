package com.sketchify.desktop

import com.sketchify.data.DesktopDriverFactory
import com.sketchify.data.JvmImageAssetStore
import com.sketchify.data.JvmInkCanvasStore
import com.sketchify.data.NoteRepository
import com.sketchify.db.SketchifyDatabase
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.ImageId
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.SketchifyJson
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import com.sketchify.domain.model.ThemeId
import com.sketchify.sync.DriveChange
import com.sketchify.sync.DriveChangesPage
import com.sketchify.sync.DriveFileMetadata
import com.sketchify.sync.DriveSyncEngine
import com.sketchify.sync.DriveTransport
import com.sketchify.sync.GoogleOAuthConfig
import com.sketchify.sync.OAuthTokens
import com.sketchify.sync.SyncResult
import com.sketchify.sync.TokenStore
import com.sketchify.ui.editor.EditorAction
import com.sketchify.ui.editor.ImageImportService
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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

class DesktopWorkspaceSyncTest {

    private fun withTempVault(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("sketchify-sync-ctrl-test-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `sign in pushes local notes ink and images and reloads pulled remote note into UI state`() {
        withTempVault { vaultDir ->
            runBlocking {
                var now = 100_000L
                val clock = { now += 10; now }
                val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
                val db = SketchifyDatabase(driver)
                val repo = NoteRepository(db = db, clock = clock)
                val controllerRef = AtomicReference<DesktopWorkspaceController?>(null)

                val inkStore = JvmInkCanvasStore(
                    vaultDir = vaultDir,
                    onDirty = { cid ->
                        repo.markEntityDirty(DriveSyncEngine.ENTITY_TYPE_INK, cid.value)
                        controllerRef.get()?.notifyLocalMutation()
                    },
                )
                val imageStore = JvmImageAssetStore(
                    vaultDir = vaultDir,
                    onDirty = { iid, ext ->
                        repo.markEntityDirty(DriveSyncEngine.ENTITY_TYPE_IMAGE, "${iid.value}.$ext")
                        controllerRef.get()?.notifyLocalMutation()
                    },
                )

                val tokenStore = InMemoryTokenStore()
                var savedConfig: GoogleOAuthConfig? = null
                val fakeDrive = FakeInMemoryDriveTransport()

                // Seed a remote note already present on Drive
                val remoteNoteId = NoteId("remote-note-1")
                val remoteNote = Note(
                    id = remoteNoteId,
                    parentNoteId = null,
                    title = "Pulled From Android",
                    sortOrder = 5.0,
                    blocks = listOf(
                        TextBlock(
                            id = BlockId("b-remote"),
                            style = TextStyle.PARAGRAPH,
                            updatedAtEpochMs = 99_000L,
                            text = "Hello from phone",
                        ),
                    ),
                    createdAtEpochMs = 98_000L,
                    updatedAtEpochMs = 99_000L,
                )
                fakeDrive.seedRemoteFile(
                    folderName = "notes",
                    fileName = "${remoteNoteId.value}.json",
                    mimeType = "application/json",
                    bytes = SketchifyJson.encodeToString(Note.serializer(), remoteNote).encodeToByteArray(),
                )

                val controller = DesktopWorkspaceController(
                    repository = repo,
                    imageAssetStore = imageStore,
                    imageImportService = ImageImportService(imageStore, clock = clock),
                    clock = clock,
                    syncDependencies = DesktopSyncDependencies(
                        inkCanvasStore = inkStore,
                        tokenStore = tokenStore,
                        loadOAuthConfig = { savedConfig },
                        saveOAuthConfig = { savedConfig = it },
                        transportFactory = { fakeDrive },
                        signInWithBrowser = {
                            Result.success(
                                OAuthTokens(
                                    accessToken = "acc-1",
                                    refreshToken = "ref-1",
                                    expiresAtEpochMs = 999_999_999L,
                                ),
                            )
                        },
                        debounceMs = 50L,
                    ),
                )
                controllerRef.set(controller)

                try {
                    // Dirty ink and image assets before signing in
                    val canvasId = CanvasId("canvas-sync-1")
                    inkStore.save(
                        InkCanvasData(
                            canvasId = canvasId,
                            strokes = emptyList(),
                            updatedAtEpochMs = clock(),
                        ),
                    )
                    val imageId = ImageId("img-sync-1")
                    imageStore.save(imageId, "png", byteArrayOf(1, 2, 3, 4))

                    assertTrue(controller.saveOAuthConfig("desktop-cid", "desktop-secret"))
                    assertEquals("desktop-cid", savedConfig?.clientId)
                    assertEquals("desktop-secret", savedConfig?.clientSecret)

                    val signInJob = assertNotNull(controller.signInWithGoogle())
                    signInJob.join()

                    val state = controller.state.value
                    assertTrue(state.syncState.isSignedIn)
                    assertEquals(SyncStatusKind.SYNCED, state.syncState.status)
                    assertTrue(state.syncReloadGeneration >= 1)
                    assertTrue(state.activeNotes.any { it.id == remoteNoteId && it.title == "Pulled From Android" })

                    // Verify welcome note, ink canvas, and image asset were all pushed to Drive
                    assertTrue(fakeDrive.uploadedNames.contains("canvas-sync-1.json"))
                    assertTrue(fakeDrive.uploadedNames.contains("img-sync-1.png"))
                    assertTrue(fakeDrive.uploadedNames.any { it.endsWith(".json") && it != "canvas-sync-1.json" })

                    // Sign out clears tokens and status
                    controller.signOut()
                    assertNull(tokenStore.load())
                    assertFalse(controller.state.value.syncState.isSignedIn)
                    assertEquals(SyncStatusKind.SIGNED_OUT, controller.state.value.syncState.status)
                } finally {
                    controller.close()
                    driver.close()
                }
            }
        }
    }

    @Test
    fun `debounced sync coalesces edits and Mutex serializes concurrent syncNow calls`() {
        withTempVault { vaultDir ->
            runBlocking {
                var now = 200_000L
                val clock = { now += 10; now }
                val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
                val db = SketchifyDatabase(driver)
                val repo = NoteRepository(db = db, clock = clock)
                val inkStore = JvmInkCanvasStore(vaultDir)
                val imageStore = JvmImageAssetStore(vaultDir)

                val tokenStore = InMemoryTokenStore().apply {
                    save(OAuthTokens("acc", "ref", 999_999_999L))
                }
                val savedConfig = GoogleOAuthConfig("cid", "sec")
                val fakeDrive = FakeInMemoryDriveTransport(artificialDelayMs = 40L)

                val controller = DesktopWorkspaceController(
                    repository = repo,
                    imageAssetStore = imageStore,
                    imageImportService = ImageImportService(imageStore, clock = clock),
                    clock = clock,
                    syncDependencies = DesktopSyncDependencies(
                        inkCanvasStore = inkStore,
                        tokenStore = tokenStore,
                        loadOAuthConfig = { savedConfig },
                        saveOAuthConfig = {},
                        transportFactory = { fakeDrive },
                        signInWithBrowser = { error("not used") },
                        debounceMs = 60L,
                    ),
                )

                try {
                    // Concurrent syncNowAndAwait calls must never overlap inside DriveTransport
                    val results = listOf(
                        async { controller.syncNowAndAwait(isBackground = true) },
                        async { controller.syncNowAndAwait(isBackground = true) },
                    ).awaitAll()
                    assertTrue(results.all { it is SyncResult.Success })
                    assertEquals(1, fakeDrive.maxConcurrentCalls.get(), "Sync executions must be serialized by Mutex")

                    val callsBeforeEdits = fakeDrive.uploadCalls.get()

                    // Rapid edits should coalesce into a single debounced background push
                    controller.dispatchEditorAction(EditorAction.UpdateTitle("Draft 1"))
                    controller.dispatchEditorAction(EditorAction.UpdateTitle("Draft 2"))
                    controller.dispatchEditorAction(EditorAction.UpdateTitle("Final Title"))

                    delay(250L)
                    // Ensure any in-flight sync finishes
                    val finalResult = assertIs<SyncResult.Success>(controller.syncNowAndAwait(isBackground = true))
                    assertEquals(0, finalResult.pushed, "Debounced sync should have already pushed the coalesced edit")
                    assertEquals(callsBeforeEdits + 1, fakeDrive.uploadCalls.get())
                } finally {
                    controller.close()
                    driver.close()
                }
            }
        }
    }

    @Test
    fun `custom theme pushes to Drive and remote deletion falls back while new remote theme preserves activeTheme`() {
        withTempVault { vaultDir ->
            runBlocking {
                var now = 300_000L
                val clock = { now += 10; now }
                val driver = DesktopDriverFactory.createDriver(vaultDir.resolve("sketchify.db"))
                val db = SketchifyDatabase(driver)
                val repo = NoteRepository(db = db, clock = clock)
                val inkStore = JvmInkCanvasStore(vaultDir)
                val imageStore = JvmImageAssetStore(vaultDir)
                val tokenStore = InMemoryTokenStore().apply {
                    save(OAuthTokens("acc", "ref", 999_999_999L))
                }
                val savedConfig = GoogleOAuthConfig("cid", "sec")
                val fakeDrive = FakeInMemoryDriveTransport()

                val controller = DesktopWorkspaceController(
                    repository = repo,
                    imageAssetStore = imageStore,
                    imageImportService = ImageImportService(imageStore, clock = clock),
                    clock = clock,
                    syncDependencies = DesktopSyncDependencies(
                        inkCanvasStore = inkStore,
                        tokenStore = tokenStore,
                        loadOAuthConfig = { savedConfig },
                        saveOAuthConfig = {},
                        transportFactory = { fakeDrive },
                        signInWithBrowser = { error("not used") },
                        debounceMs = 40L,
                    ),
                )

                try {
                    val custom = SketchifyThemeDefinition(
                        id = ThemeId("desktop-custom-1"),
                        name = "Desktop Solarized",
                        isDark = true,
                        palette = BuiltInThemes.DefaultDark.palette,
                    )
                    controller.saveCustomTheme(custom)
                    assertEquals(custom.id, controller.state.value.activeTheme.id)

                    delay(180L)
                    assertTrue(
                        fakeDrive.hasFileInFolder("themes", "${custom.id.value}.json"),
                        "Debounced sync should push custom Theme before manual sync",
                    )
                    assertIs<SyncResult.Success>(controller.syncNowAndAwait(isBackground = true))

                    // Pull a brand-new remote custom Theme: availableThemes gains it, activeTheme stays untouched
                    val remoteTheme = SketchifyThemeDefinition(
                        id = ThemeId("remote-custom-2"),
                        name = "Remote Paper",
                        isDark = false,
                        palette = BuiltInThemes.DefaultLight.palette,
                        updatedAtEpochMs = clock(),
                    )
                    fakeDrive.seedRemoteFile(
                        folderName = "themes",
                        fileName = "${remoteTheme.id.value}.json",
                        mimeType = "application/json",
                        bytes = SketchifyJson.encodeToString(SketchifyThemeDefinition.serializer(), remoteTheme)
                            .encodeToByteArray(),
                    )

                    assertIs<SyncResult.Success>(controller.syncNowAndAwait(isBackground = true))
                    assertTrue(controller.state.value.availableThemes.any { it.id == remoteTheme.id })
                    assertEquals(custom.id, controller.state.value.activeTheme.id)

                    // Pull remote deletion of the currently active custom Theme: falls back to Catppuccin Mocha
                    assertTrue(fakeDrive.removeRemoteFile("themes", "${custom.id.value}.json"))
                    assertIs<SyncResult.Success>(controller.syncNowAndAwait(isBackground = true))
                    assertTrue(controller.state.value.availableThemes.none { it.id == custom.id })
                    assertEquals(BuiltInThemes.CatppuccinMocha, controller.state.value.activeTheme)
                } finally {
                    controller.close()
                    driver.close()
                }
            }
        }
    }
}

private class InMemoryTokenStore : TokenStore {
    private var tokens: OAuthTokens? = null
    override fun load(): OAuthTokens? = tokens
    override fun save(tokens: OAuthTokens) {
        this.tokens = tokens
    }
    override fun clear() {
        tokens = null
    }
}

private class FakeInMemoryDriveTransport(
    private val artificialDelayMs: Long = 0L,
) : DriveTransport {
    private val folders = linkedMapOf<Pair<String?, String>, String>()
    private val files = linkedMapOf<String, Pair<DriveFileMetadata, ByteArray>>()
    private val changeLog = mutableListOf<DriveChange>()
    private val activeCalls = AtomicInteger(0)
    val maxConcurrentCalls = AtomicInteger(0)
    val uploadCalls = AtomicInteger(0)
    val uploadedNames = mutableListOf<String>()
    private var nextId = 1

    fun seedRemoteFile(folderName: String, fileName: String, mimeType: String, bytes: ByteArray) {
        val rootId = folders.getOrPut(null to "Sketchify") { "folder-${nextId++}" }
        val folderId = folders.getOrPut(rootId to folderName) { "folder-${nextId++}" }
        val id = "file-${nextId++}"
        val meta = DriveFileMetadata(
            fileId = id,
            name = fileName,
            parentId = folderId,
            mimeType = mimeType,
        )
        files[id] = meta to bytes
        synchronized(changeLog) {
            changeLog.add(DriveChange(fileId = id, removed = false, file = meta))
        }
    }

    fun hasFileInFolder(folderName: String, fileName: String): Boolean {
        val rootId = folders[null to "Sketchify"] ?: return false
        val folderId = folders[rootId to folderName] ?: return false
        return files.values.any { (meta, _) -> meta.parentId == folderId && meta.name == fileName }
    }

    fun removeRemoteFile(folderName: String, fileName: String): Boolean {
        val rootId = folders[null to "Sketchify"] ?: return false
        val folderId = folders[rootId to folderName] ?: return false
        val match = files.entries.firstOrNull { (_, pair) ->
            pair.first.parentId == folderId && pair.first.name == fileName
        } ?: return false
        files.remove(match.key)
        synchronized(changeLog) {
            changeLog.add(DriveChange(fileId = match.key, removed = true, file = null))
        }
        return true
    }

    private suspend inline fun <T> tracked(block: () -> T): T {
        val current = activeCalls.incrementAndGet()
        maxConcurrentCalls.updateAndGet { prev -> maxOf(prev, current) }
        try {
            if (artificialDelayMs > 0L) delay(artificialDelayMs)
            return block()
        } finally {
            activeCalls.decrementAndGet()
        }
    }

    override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String = tracked {
        folders.getOrPut(parentId to name) { "folder-${nextId++}" }
    }

    override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> = tracked {
        files.values.map { it.first }.filter { it.parentId == parentId }
    }

    override suspend fun uploadFile(
        accessToken: String,
        parentId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
        existingFileId: String?,
    ): DriveFileMetadata = tracked {
        uploadCalls.incrementAndGet()
        uploadedNames.add(name)
        val id = existingFileId ?: "file-${nextId++}"
        val meta = DriveFileMetadata(
            fileId = id,
            name = name,
            parentId = parentId,
            mimeType = mimeType,
        )
        files[id] = meta to bytes.copyOf()
        meta
    }

    override suspend fun downloadFile(accessToken: String, fileId: String): ByteArray? = tracked {
        files[fileId]?.second?.copyOf()
    }

    override suspend fun deleteFile(accessToken: String, fileId: String) {
        tracked {
            files.remove(fileId)
        }
    }

    override suspend fun getStartPageToken(accessToken: String): String = tracked {
        synchronized(changeLog) { changeLog.size.toString() }
    }

    override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage = tracked {
        synchronized(changeLog) {
            val fromIndex = pageToken.toIntOrNull()?.coerceIn(0, changeLog.size) ?: changeLog.size
            DriveChangesPage(
                changes = changeLog.subList(fromIndex, changeLog.size).toList(),
                newStartPageToken = changeLog.size.toString(),
            )
        }
    }

    override suspend fun refreshAccessToken(refreshToken: String): OAuthTokens =
        OAuthTokens("acc-refreshed", refreshToken, 999_999_999L)
}

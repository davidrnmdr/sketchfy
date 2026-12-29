package com.sketchify.android

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sketchify.android.ui.MobileFormatAction
import com.sketchify.data.ImageAssetStore
import com.sketchify.data.InkCanvasStore
import com.sketchify.data.NoteRepository
import com.sketchify.db.SketchifyDatabase
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.CodeBlock
import com.sketchify.domain.model.HeadingBlock
import com.sketchify.domain.model.ImageId
import com.sketchify.domain.model.InkCanvasBlock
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
import com.sketchify.sync.DriveTransportException
import com.sketchify.sync.GoogleOAuthConfig
import com.sketchify.sync.OAuthTokens
import com.sketchify.sync.SyncResult
import com.sketchify.sync.TokenStore
import com.sketchify.ui.editor.EditorAction
import com.sketchify.ui.editor.EditorPopup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidWorkspaceControllerTest {

    private class InMemoryTokenStore(initial: OAuthTokens? = null) : TokenStore {
        private var current: OAuthTokens? = initial
        override fun load(): OAuthTokens? = current
        override fun save(tokens: OAuthTokens) {
            current = tokens
        }
        override fun clear() {
            current = null
        }
    }

    private class NoOpInkStore : InkCanvasStore {
        override fun load(canvasId: CanvasId): InkCanvasData? = null
        override fun save(canvas: InkCanvasData, markDirty: Boolean) = Unit
        override fun delete(canvasId: CanvasId) = Unit
    }

    private class InMemoryImageStore : ImageAssetStore {
        private val map = mutableMapOf<String, ByteArray>()
        override fun save(imageId: ImageId, ext: String, bytes: ByteArray): String {
            map["${imageId.value}.$ext"] = bytes
            return "images/${imageId.value}.$ext"
        }
        override fun loadBytes(imageId: ImageId, ext: String): ByteArray? = map["${imageId.value}.$ext"]
    }

    private fun newRepository(): NoteRepository {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        SketchifyDatabase.Schema.create(driver)
        return NoteRepository(db = SketchifyDatabase(driver), clock = { 1_000L })
    }

    private fun createController(
        repository: NoteRepository = newRepository(),
        tokenStore: TokenStore = InMemoryTokenStore(),
        initialClientId: String = "123-test.apps.googleusercontent.com",
        transport: DriveTransport = UnauthorizedTransport(),
        signInWithBrowser: suspend (String, (String) -> Unit) -> Result<OAuthTokens> = { _, _ ->
            Result.failure(IllegalStateException("Google sign-in timed out"))
        },
        cancelPendingSignIn: (String?) -> Unit = {},
        debounceMs: Long = 60_000L,
        clock: () -> Long = { 2_000L },
    ): AndroidWorkspaceController {
        var savedId = initialClientId
        return AndroidWorkspaceController(
            repository = repository,
            imageAssetStore = InMemoryImageStore(),
            syncDependencies = AndroidSyncDependencies(
                writableInkStore = NoOpInkStore(),
                tokenStore = tokenStore,
                loadOAuthConfig = {
                    savedId.takeIf { it.isNotBlank() }?.let { GoogleOAuthConfig(clientId = it, clientSecret = null) }
                },
                saveClientId = { savedId = it },
                transportFactory = { transport },
                signInWithBrowser = signInWithBrowser,
                cancelPendingSignIn = cancelPendingSignIn,
                debounceMs = debounceMs,
                ioDispatcher = Dispatchers.IO,
            ),
            clock = clock,
        )
    }

    @Test
    fun `signInWithGoogle timeout resets isSigningIn cleanly and surfaces error`() = runBlocking {
        val controller = createController(
            signInWithBrowser = { _, _ ->
                Result.failure(IllegalStateException("Google sign-in timed out"))
            },
        )
        try {
            val job = controller.signInWithGoogle("123-test.apps.googleusercontent.com") {}
            assertNotNull(job)
            job!!.join()

            val sync = controller.state.value.syncState
            assertFalse(sync.isSigningIn)
            assertFalse(sync.isSignedIn)
            assertEquals(AndroidSyncStatus.ERROR, sync.status)
            assertEquals("Google sign-in timed out", sync.statusMessage)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `cancelSignIn unwedges pending signInWithGoogle immediately`() = runBlocking {
        val gate = CompletableDeferred<Result<OAuthTokens>>()
        val controller = createController(
            signInWithBrowser = { _, _ -> gate.await() },
            cancelPendingSignIn = { reason ->
                gate.complete(Result.failure(IllegalStateException(reason ?: "cancelled")))
            },
        )
        try {
            val job = controller.signInWithGoogle("123-test.apps.googleusercontent.com") {}
            assertNotNull(job)
            assertTrue(controller.state.value.syncState.isSigningIn)

            controller.cancelSignIn("User dismissed browser")
            job!!.join()

            val sync = controller.state.value.syncState
            assertFalse(sync.isSigningIn)
            assertEquals(AndroidSyncStatus.SIGNED_OUT, sync.status)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `syncNow handles 401 by clearing tokens and entering AUTH_REQUIRED`() = runBlocking {
        val tokens = InMemoryTokenStore(OAuthTokens("expired", "bad-refresh", 0L))
        val controller = createController(
            tokenStore = tokens,
            transport = UnauthorizedTransport(),
        )
        try {
            val result = controller.syncNowAndAwait(isBackground = false)
            assertEquals(SyncResult.AuthRequired, result)
            assertNull(tokens.load())
            val sync = controller.state.value.syncState
            assertEquals(AndroidSyncStatus.AUTH_REQUIRED, sync.status)
            assertFalse(sync.isSignedIn)
            assertTrue(controller.state.value.isSettingsOpen)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `signOut racing with in-flight sync never restores tokens or overwrites SIGNED_OUT`() = runBlocking {
        val tokens = InMemoryTokenStore(OAuthTokens("expired", "rt-1", 0L))
        val inFlightStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<Unit>()

        val racingTransport = object : UnauthorizedTransport() {
            override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String {
                if (accessToken == "expired") {
                    throw DriveTransportException.Unauthorized()
                }
                return "folder-1"
            }

            override suspend fun refreshAccessToken(refreshToken: String): OAuthTokens {
                inFlightStarted.complete(Unit)
                releaseRefresh.await()
                return OAuthTokens("fresh-access", "fresh-refresh", 9_999_999L)
            }
        }

        val controller = createController(tokenStore = tokens, transport = racingTransport)
        try {
            val syncJob = controller.syncNow(isBackground = true)
            inFlightStarted.await()

            controller.signOut()
            releaseRefresh.complete(Unit)
            syncJob.join()
            delay(20L)

            assertNull("In-flight refresh must not re-save tokens after signOut", tokens.load())
            val sync = controller.state.value.syncState
            assertEquals(AndroidSyncStatus.SIGNED_OUT, sync.status)
            assertFalse(sync.isSignedIn)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `mobile formatting bar inserts H1 H2 math code link image and blocks Ink Canvas insertion`() {
        val controller = createController()
        try {
            var pickedImageAnchor: BlockId? = null
            controller.applyMobileFormatAction(MobileFormatAction.H1) {}
            assertTrue(controller.state.value.editorState!!.note.blocks.any { it is HeadingBlock && it.level == 1 })

            controller.applyMobileFormatAction(MobileFormatAction.H2) {}
            assertTrue(controller.state.value.editorState!!.note.blocks.any { it is HeadingBlock && it.level == 2 })

            controller.applyMobileFormatAction(MobileFormatAction.CODE) {}
            assertTrue(controller.state.value.editorState!!.note.blocks.any { it is CodeBlock })

            controller.applyMobileFormatAction(MobileFormatAction.MATH) {}
            assertTrue(controller.state.value.editorState!!.note.blocks.any {
                it is com.sketchify.domain.model.TextBlock && it.text.contains("$$  $$")
            })

            controller.applyMobileFormatAction(MobileFormatAction.LINK) {}
            assertTrue(controller.state.value.editorState!!.popup is EditorPopup.LinkPicker)

            controller.applyMobileFormatAction(MobileFormatAction.IMAGE) { anchor ->
                pickedImageAnchor = anchor
            }
            assertNotNull(pickedImageAnchor)

            // Verify InkCanvasBlock insertion is rejected on Android
            val beforeBlocks = controller.state.value.editorState!!.note.blocks
            controller.dispatchEditorAction(
                EditorAction.InsertBlockAfter(
                    afterBlockId = beforeBlocks.last().id,
                    block = InkCanvasBlock(BlockId("ink-blocked"), 3_000L, CanvasId("c-blocked")),
                ),
            )
            assertTrue(controller.state.value.editorState!!.note.blocks.none { it is InkCanvasBlock })
        } finally {
            controller.close()
        }
    }

    @Test
    fun `signInWithGoogle rejects blank clientId without falling back to previously saved clientId`() {
        var signInInvoked = false
        val controller = createController(
            initialClientId = "123-saved.apps.googleusercontent.com",
            signInWithBrowser = { _, _ ->
                signInInvoked = true
                Result.success(OAuthTokens("a", "r", 999L))
            },
        )
        try {
            val job = controller.signInWithGoogle("   ") {}
            assertNull(job)
            assertFalse(signInInvoked)
            assertEquals(AndroidSyncStatus.ERROR, controller.state.value.syncState.status)
            assertEquals("Android Client ID cannot be empty", controller.state.value.syncState.statusMessage)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `signOut cancels all concurrent queued syncNow jobs`() = runBlocking {
        val enteredFirst = CompletableDeferred<Unit>()
        val neverFinish = CompletableDeferred<Unit>()
        val blockingTransport = object : UnauthorizedTransport() {
            override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String {
                enteredFirst.complete(Unit)
                neverFinish.await()
                return "folder-$name"
            }
        }
        val tokens = InMemoryTokenStore(OAuthTokens("acc", "ref", 999_999L))
        val controller = createController(tokenStore = tokens, transport = blockingTransport)
        try {
            val job1 = controller.syncNow(isBackground = true)
            enteredFirst.await()
            val job2 = controller.syncNow(isBackground = true)

            controller.signOut()
            job1.join()
            job2.join()

            assertTrue(job1.isCancelled)
            assertTrue(job2.isCancelled)
            assertNull(tokens.load())
            assertEquals(AndroidSyncStatus.SIGNED_OUT, controller.state.value.syncState.status)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `background sync reload preserves newer active editor snapshot without clobbering live edits`() = runBlocking {
        var now = 1_000L
        val repo = newRepository()
        val remoteNote = Note(
            id = NoteId("n-remote"),
            parentNoteId = null,
            title = "Remote Mobile Note",
            sortOrder = 1.0,
            blocks = listOf(TextBlock(BlockId("b-remote"), TextStyle.PARAGRAPH, 1_500L, "Remote text")),
            createdAtEpochMs = 1_500L,
            updatedAtEpochMs = 1_500L,
        )
        val remoteJson = SketchifyJson.encodeToString(remoteNote).encodeToByteArray()

        val pullTransport = object : UnauthorizedTransport() {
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
            override suspend fun getStartPageToken(accessToken: String): String = "1"
            override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage =
                DriveChangesPage(emptyList(), newStartPageToken = pageToken)
        }

        val controller = createController(
            repository = repo,
            tokenStore = InMemoryTokenStore(OAuthTokens("acc", "ref", 999_999L)),
            transport = pullTransport,
            clock = { now },
        )
        try {
            val initialNote = controller.state.value.editorState!!.note
            now = 2_000L
            controller.dispatchEditorAction(EditorAction.UpdateTitle("Live Mobile Edit"))
            assertEquals("Live Mobile Edit", controller.state.value.editorState!!.note.title)

            // Simulate stale SQLite snapshot during reload
            repo.saveNote(initialNote, markDirty = false)

            val result = controller.syncNowAndAwait(isBackground = true)
            assertTrue(result is SyncResult.Success && result.pulled == 1)
            assertEquals("Live Mobile Edit", controller.state.value.editorState!!.note.title)
            assertEquals(
                "Live Mobile Edit",
                controller.state.value.activeNotes.first { it.id == initialNote.id }.title,
            )
            assertTrue(controller.state.value.activeNotes.any { it.id == remoteNote.id })
        } finally {
            controller.close()
        }
    }

    @Test
    fun `entering a note leaves first block unfocused so mobile formatting appends below ink canvas`() {
        val repo = newRepository()
        val inkNote = Note(
            id = NoteId("n-ink"),
            parentNoteId = null,
            title = "Calculus",
            sortOrder = 0.0,
            blocks = listOf(
                TextBlock(BlockId("b-top"), TextStyle.PARAGRAPH, 1_000L, "Intro"),
                InkCanvasBlock(BlockId("b-ink"), 1_000L, CanvasId("c-ink")),
            ),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )
        repo.saveNote(inkNote)

        val controller = createController(repository = repo)
        try {
            controller.selectNote(NoteId("n-ink"))
            assertNull(controller.state.value.editorState?.focusedBlockId)

            // Tapping Code on MobileFormattingBar right after entering the note must append BELOW the ink canvas
            controller.applyMobileFormatAction(MobileFormatAction.CODE, onRequestImagePicker = {})
            val blocks = controller.state.value.editorState!!.note.blocks
            assertEquals(3, blocks.size)
            assertEquals(BlockId("b-top"), blocks[0].id)
            assertEquals(BlockId("b-ink"), blocks[1].id)
            assertTrue(blocks[2] is CodeBlock)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `theme CRUD restores persisted theme tracks dirty sync and handles import export duplicate and delete`() = runBlocking {
        var now = 5_000L
        val repo = newRepository()
        val preSaved = SketchifyThemeDefinition(
            id = ThemeId("android-saved"),
            name = "Saved Mobile",
            isDark = true,
            palette = BuiltInThemes.DefaultDark.palette,
            updatedAtEpochMs = 4_000L,
        )
        repo.saveCustomTheme(preSaved, markDirty = false)
        repo.setActiveThemeId(preSaved.id)

        val uploadedFiles = mutableListOf<String>()
        val fakeTransport = object : UnauthorizedTransport() {
            override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String = "folder-$name"
            override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> = emptyList()
            override suspend fun uploadFile(
                accessToken: String,
                parentId: String,
                name: String,
                mimeType: String,
                bytes: ByteArray,
                existingFileId: String?,
            ): DriveFileMetadata {
                uploadedFiles.add("$parentId/$name")
                return DriveFileMetadata("f-$name", name, parentId, mimeType)
            }
            override suspend fun getStartPageToken(accessToken: String): String = "1"
            override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage =
                DriveChangesPage(emptyList(), newStartPageToken = pageToken)
        }

        val controller = createController(
            repository = repo,
            tokenStore = InMemoryTokenStore(OAuthTokens("acc", "ref", 999_999L)),
            transport = fakeTransport,
            debounceMs = 40L,
            clock = { now += 10; now },
        )
        try {
            assertEquals(4, controller.state.value.availableThemes.size)
            assertEquals(preSaved.id, controller.state.value.activeTheme.id)

            controller.selectTheme(ThemeId.DEFAULT_LIGHT)
            assertEquals(BuiltInThemes.DefaultLight, controller.state.value.activeTheme)
            assertTrue(repo.listDirtyEntries().none { it.entityType == DriveSyncEngine.ENTITY_TYPE_THEME })

            val created = SketchifyThemeDefinition(
                id = ThemeId("android-custom"),
                name = "Mobile Dusk",
                isDark = true,
                palette = BuiltInThemes.CatppuccinMocha.palette,
            )
            controller.saveCustomTheme(created)
            assertEquals(created.id, controller.state.value.activeTheme.id)
            delay(180L)
            assertTrue(uploadedFiles.contains("folder-themes/${created.id.value}.json"))

            val copy = controller.duplicateTheme(ThemeId.DEFAULT_DARK)
            assertNotNull(copy)
            assertFalse(copy!!.isBuiltIn)
            assertEquals("Default Dark Copy", copy.name)

            controller.deleteCustomTheme(created.id)
            assertEquals(BuiltInThemes.CatppuccinMocha, controller.state.value.activeTheme)

            val json = controller.exportThemeJson(ThemeId.DEFAULT_LIGHT)
            assertNotNull(json)
            val imported = controller.importThemeJson(json!!)
            assertTrue(imported.isSuccess)
            assertEquals(imported.getOrThrow().id, controller.state.value.activeTheme.id)
            assertTrue(controller.importThemeJson("invalid").isFailure)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `remote sync pull keeps activeTheme unchanged on new remote theme and falls back on remote deletion`() = runBlocking {
        var now = 10_000L
        val repo = newRepository()
        val files = linkedMapOf<String, Pair<DriveFileMetadata, ByteArray>>()
        val changeLog = mutableListOf<DriveChange>()
        var nextId = 1

        val fakeTransport = object : UnauthorizedTransport() {
            override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String = "folder-$name"
            override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> =
                files.values.map { it.first }.filter { it.parentId == parentId }
            override suspend fun uploadFile(
                accessToken: String,
                parentId: String,
                name: String,
                mimeType: String,
                bytes: ByteArray,
                existingFileId: String?,
            ): DriveFileMetadata {
                val id = existingFileId ?: "f-${nextId++}"
                val meta = DriveFileMetadata(id, name, parentId, mimeType)
                files[id] = meta to bytes.copyOf()
                return meta
            }
            override suspend fun downloadFile(accessToken: String, fileId: String): ByteArray? =
                files[fileId]?.second?.copyOf()
            override suspend fun deleteFile(accessToken: String, fileId: String) {
                files.remove(fileId)
            }
            override suspend fun getStartPageToken(accessToken: String): String =
                synchronized(changeLog) { changeLog.size.toString() }
            override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage =
                synchronized(changeLog) {
                    val fromIndex = pageToken.toIntOrNull()?.coerceIn(0, changeLog.size) ?: changeLog.size
                    DriveChangesPage(
                        changes = changeLog.subList(fromIndex, changeLog.size).toList(),
                        newStartPageToken = changeLog.size.toString(),
                    )
                }
        }

        val controller = createController(
            repository = repo,
            tokenStore = InMemoryTokenStore(OAuthTokens("acc", "ref", 999_999L)),
            transport = fakeTransport,
            debounceMs = 60_000L,
            clock = { now += 10; now },
        )
        try {
            val activeCustom = SketchifyThemeDefinition(
                id = ThemeId("mobile-active-custom"),
                name = "Mobile Custom",
                isDark = true,
                palette = BuiltInThemes.DefaultDark.palette,
            )
            controller.saveCustomTheme(activeCustom)
            assertEquals(activeCustom.id, controller.state.value.activeTheme.id)
            controller.syncNowAndAwait(isBackground = true)
            assertTrue(files.values.any { (meta, _) -> meta.name == "${activeCustom.id.value}.json" })

            // Remote adds another custom Theme -> availableThemes updates, activeTheme does NOT switch
            val otherRemote = SketchifyThemeDefinition(
                id = ThemeId("remote-other"),
                name = "Other Remote",
                isDark = false,
                palette = BuiltInThemes.DefaultLight.palette,
                updatedAtEpochMs = now + 100L,
            )
            val otherBytes = SketchifyJson.encodeToString(SketchifyThemeDefinition.serializer(), otherRemote).encodeToByteArray()
            val otherMeta = DriveFileMetadata("f-other", "${otherRemote.id.value}.json", "folder-themes", "application/json")
            files["f-other"] = otherMeta to otherBytes
            synchronized(changeLog) {
                changeLog.add(DriveChange(fileId = "f-other", removed = false, file = otherMeta))
            }
            controller.syncNowAndAwait(isBackground = true)
            assertTrue(controller.state.value.availableThemes.any { it.id == otherRemote.id })
            assertEquals(activeCustom.id, controller.state.value.activeTheme.id)

            // Remote deletes the active custom Theme -> activeTheme falls back to Catppuccin Mocha
            val activeFileKey = files.entries.first { (_, pair) -> pair.first.name == "${activeCustom.id.value}.json" }.key
            files.remove(activeFileKey)
            synchronized(changeLog) {
                changeLog.add(DriveChange(fileId = activeFileKey, removed = true, file = null))
            }
            controller.syncNowAndAwait(isBackground = true)
            assertTrue(controller.state.value.availableThemes.none { it.id == activeCustom.id })
            assertEquals(BuiltInThemes.CatppuccinMocha, controller.state.value.activeTheme)
        } finally {
            controller.close()
        }
    }

    private open class UnauthorizedTransport : DriveTransport {
        override suspend fun ensureFolder(accessToken: String, name: String, parentId: String?): String =
            throw DriveTransportException.Unauthorized()
        override suspend fun listFiles(accessToken: String, parentId: String): List<DriveFileMetadata> =
            throw DriveTransportException.Unauthorized()
        override suspend fun uploadFile(
            accessToken: String,
            parentId: String,
            name: String,
            mimeType: String,
            bytes: ByteArray,
            existingFileId: String?,
        ): DriveFileMetadata = throw DriveTransportException.Unauthorized()
        override suspend fun downloadFile(accessToken: String, fileId: String): ByteArray? =
            throw DriveTransportException.Unauthorized()
        override suspend fun deleteFile(accessToken: String, fileId: String): Unit =
            throw DriveTransportException.Unauthorized()
        override suspend fun getStartPageToken(accessToken: String): String =
            throw DriveTransportException.Unauthorized()
        override suspend fun listChanges(accessToken: String, pageToken: String): DriveChangesPage =
            throw DriveTransportException.Unauthorized()
        override suspend fun refreshAccessToken(refreshToken: String): OAuthTokens =
            throw DriveTransportException.Unauthorized()
    }
}

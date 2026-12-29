package com.sketchfy.desktop

import com.sketchfy.data.BacklinkRecord
import com.sketchfy.data.ImageAssetStore
import com.sketchfy.data.InkCanvasStore
import com.sketchfy.data.NoteRepository
import com.sketchfy.data.ResolvedLink
import com.sketchfy.data.SearchHit
import com.sketchfy.domain.model.BlockId
import com.sketchfy.domain.model.BuiltInThemes
import com.sketchfy.domain.model.CanvasId
import com.sketchfy.domain.model.HeadingBlock
import com.sketchfy.domain.model.ImageBlock
import com.sketchfy.domain.model.Note
import com.sketchfy.domain.model.NoteId
import com.sketchfy.domain.model.SketchfyThemeDefinition
import com.sketchfy.domain.model.TextBlock
import com.sketchfy.domain.model.TextStyle
import com.sketchfy.domain.model.ThemeId
import com.sketchfy.domain.model.ThemeJsonCodec
import com.sketchfy.export.ExportSummary
import com.sketchfy.export.VaultExporter
import com.sketchfy.graph.RawNoteEdge
import com.sketchfy.sync.DriveSyncEngine
import com.sketchfy.sync.DriveTransport
import com.sketchfy.sync.GoogleOAuthConfig
import com.sketchfy.sync.OAuthTokens
import com.sketchfy.sync.SyncResult
import com.sketchfy.sync.TokenStore
import com.sketchfy.ui.editor.BlockEditorReducer
import com.sketchfy.ui.editor.BlockEditorState
import com.sketchfy.ui.editor.EditorAction
import com.sketchfy.ui.editor.ImageImportService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

private const val DEFAULT_SYNC_DEBOUNCE_MS = 4_000L
private const val MAX_THEME_NAME_LENGTH = 60

enum class WorkspaceView {
    EDITOR,
    TRASH,
    GRAPH,
}

enum class SyncStatusKind {
    SIGNED_OUT,
    IDLE,
    SYNCING,
    SYNCED,
    AUTH_REQUIRED,
    ERROR,
}

data class DesktopSyncState(
    val status: SyncStatusKind = SyncStatusKind.SIGNED_OUT,
    val isConfigured: Boolean = false,
    val isSignedIn: Boolean = false,
    val isSigningIn: Boolean = false,
    val statusMessage: String = "Not connected",
    val lastSyncedAtEpochMs: Long? = null,
    val savedClientId: String = "",
    val hasSavedClientSecret: Boolean = false,
)

data class DesktopSyncDependencies(
    val inkCanvasStore: InkCanvasStore,
    val tokenStore: TokenStore,
    val loadOAuthConfig: () -> GoogleOAuthConfig?,
    val saveOAuthConfig: (GoogleOAuthConfig) -> Unit,
    val transportFactory: (GoogleOAuthConfig) -> DriveTransport,
    val signInWithBrowser: suspend (GoogleOAuthConfig) -> Result<OAuthTokens>,
    val debounceMs: Long = DEFAULT_SYNC_DEBOUNCE_MS,
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
)

data class DesktopExportState(
    val isExporting: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false,
)

data class DesktopWorkspaceState(
    val activeNotes: List<Note> = emptyList(),
    val trashedNotes: List<Note> = emptyList(),
    val activeLinkEdges: List<RawNoteEdge> = emptyList(),
    val expandedNoteIds: Set<NoteId> = emptySet(),
    val editorState: BlockEditorState? = null,
    val backlinks: List<BacklinkRecord> = emptyList(),
    val activeView: WorkspaceView = WorkspaceView.EDITOR,
    val isQuickSearchOpen: Boolean = false,
    val searchQuery: String = "",
    val searchHits: List<SearchHit> = emptyList(),
    val isHelpOpen: Boolean = false,
    val isSettingsOpen: Boolean = false,
    val syncState: DesktopSyncState = DesktopSyncState(),
    val exportState: DesktopExportState = DesktopExportState(),
    val syncReloadGeneration: Int = 0,
    val toastMessage: String? = null,
    val availableThemes: List<SketchfyThemeDefinition> = BuiltInThemes.all,
    val activeTheme: SketchfyThemeDefinition = BuiltInThemes.CatppuccinMocha,
)

class DesktopWorkspaceController(
    private val repository: NoteRepository,
    val imageAssetStore: ImageAssetStore,
    private val imageImportService: ImageImportService = ImageImportService(imageAssetStore),
    private val clock: () -> Long = System::currentTimeMillis,
    private val newNoteId: () -> NoteId = NoteId::new,
    private val newBlockId: () -> BlockId = BlockId::new,
    private val newCanvasId: () -> CanvasId = CanvasId::new,
    private val syncDependencies: DesktopSyncDependencies? = null,
    private val inkCanvasStore: InkCanvasStore? = syncDependencies?.inkCanvasStore,
) {
    private val _state = MutableStateFlow(DesktopWorkspaceState())
    val state: StateFlow<DesktopWorkspaceState> = _state.asStateFlow()

    private val syncScope = CoroutineScope(
        SupervisorJob() + (syncDependencies?.ioDispatcher ?: Dispatchers.IO),
    )
    private val syncMutex = Mutex()
    private val syncJobLock = Any()
    private val authLock = Any()
    private val authGeneration = AtomicLong(0L)
    private val signInGeneration = AtomicLong(0L)
    private val localEditVersion = AtomicLong(0L)
    @Volatile
    private var lastEditedNoteId: NoteId? = null
    private var debounceJob: Job? = null
    private val activeSyncJobs = mutableSetOf<Job>()
    private var activeSignInJob: Job? = null

    init {
        loadInitialWorkspace()
        refreshSyncAuthState()
    }

    fun dispatchEditorAction(action: EditorAction) {
        var noteToPersist: Note? = null
        var activeNoteIdForBacklinks: NoteId? = null

        _state.update { current ->
            noteToPersist = null
            activeNoteIdForBacklinks = null
            val currentEditor = current.editorState ?: return@update current
            val nextEditor = BlockEditorReducer.reduce(
                state = currentEditor,
                action = action,
                allNotes = current.activeNotes,
                nowMs = clock(),
                newBlockId = newBlockId,
                newCanvasId = newCanvasId,
            )

            val noteChanged = nextEditor.note.id == currentEditor.note.id &&
                nextEditor.note != currentEditor.note
            val navigatedNote = nextEditor.note.id != currentEditor.note.id

            if (noteChanged) {
                recordLocalNoteEdit(nextEditor.note.id)
                noteToPersist = nextEditor.note
                activeNoteIdForBacklinks = nextEditor.note.id
            } else if (navigatedNote) {
                activeNoteIdForBacklinks = nextEditor.note.id
            }

            val updatedActiveNotes = if (noteChanged) {
                current.activeNotes.map { existing ->
                    if (existing.id == nextEditor.note.id) nextEditor.note else existing
                }
            } else {
                current.activeNotes
            }

            val updatedExpanded = if (navigatedNote) {
                current.expandedNoteIds + collectAncestorIds(updatedActiveNotes, nextEditor.note.id)
            } else {
                current.expandedNoteIds
            }

            current.copy(
                activeNotes = updatedActiveNotes,
                expandedNoteIds = updatedExpanded,
                editorState = nextEditor,
            )
        }

        noteToPersist?.let {
            repository.saveNote(it)
            scheduleDebouncedSync()
        }
        activeNoteIdForBacklinks?.let { refreshBacklinks(it) }
    }

    fun selectNote(noteId: NoteId, sectionId: BlockId? = null) {
        val freshActiveNotes = repository.listActiveNotes()
        val targetNote = freshActiveNotes.firstOrNull { it.id == noteId }
        if (targetNote == null) {
            _state.update { current ->
                val currentEditor = current.editorState ?: return@update current
                val updatedEditor = BlockEditorReducer.reduce(
                    state = currentEditor,
                    action = EditorAction.NavigateToTarget(
                        targetNoteId = noteId,
                        targetSectionId = sectionId,
                    ),
                    allNotes = freshActiveNotes,
                    nowMs = clock(),
                    newBlockId = newBlockId,
                    newCanvasId = newCanvasId,
                )
                current.copy(
                    activeNotes = freshActiveNotes,
                    editorState = updatedEditor,
                )
            }
            return
        }
        val backlinks = repository.getBacklinks(noteId)
        val ancestors = collectAncestorIds(freshActiveNotes, noteId)

        _state.update { current ->
            val baseEditor = current.editorState ?: BlockEditorState(note = targetNote)
            val navigatedEditor = BlockEditorReducer.reduce(
                state = baseEditor,
                action = EditorAction.NavigateToTarget(
                    targetNoteId = noteId,
                    targetSectionId = sectionId,
                ),
                allNotes = freshActiveNotes,
                nowMs = clock(),
                newBlockId = newBlockId,
                newCanvasId = newCanvasId,
            )
            current.copy(
                activeNotes = freshActiveNotes,
                expandedNoteIds = current.expandedNoteIds + ancestors,
                editorState = navigatedEditor,
                backlinks = backlinks,
                activeView = WorkspaceView.EDITOR,
            )
        }
    }

    fun createNote(parentId: NoteId?) {
        val now = clock()
        val currentActive = repository.listActiveNotes()
        val nextSortOrder = nextSortOrderForParent(currentActive, parentId)
        val firstBlockId = newBlockId()
        val note = Note(
            id = newNoteId(),
            parentNoteId = parentId,
            title = "Untitled Note",
            sortOrder = nextSortOrder,
            blocks = listOf(
                TextBlock(
                    id = firstBlockId,
                    style = TextStyle.PARAGRAPH,
                    updatedAtEpochMs = now,
                    text = "",
                ),
            ),
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        recordLocalNoteEdit(note.id)
        repository.saveNote(note)
        scheduleDebouncedSync()

        val updatedActive = repository.listActiveNotes()
        val ancestors = collectAncestorIds(updatedActive, note.id)
        _state.update { current ->
            current.copy(
                activeNotes = updatedActive,
                expandedNoteIds = current.expandedNoteIds + ancestors + setOfNotNull(parentId),
                editorState = BlockEditorState(
                    note = note,
                    focusedBlockId = firstBlockId,
                ),
                backlinks = emptyList(),
                activeView = WorkspaceView.EDITOR,
            )
        }
    }

    fun toggleExpand(noteId: NoteId) {
        _state.update { current ->
            val next = if (noteId in current.expandedNoteIds) {
                current.expandedNoteIds - noteId
            } else {
                current.expandedNoteIds + noteId
            }
            current.copy(expandedNoteIds = next)
        }
    }

    fun reparentNote(noteId: NoteId, newParentId: NoteId?) {
        val currentActive = repository.listActiveNotes()
        val nextSortOrder = nextSortOrderForParent(currentActive, newParentId)
        val result = repository.reparentNote(noteId, newParentId, nextSortOrder)
        result.fold(
            onSuccess = {
                recordLocalNoteEdit(noteId)
                val updatedActive = repository.listActiveNotes()
                _state.update { current ->
                    val currentEditor = current.editorState
                    val refreshedEditor = currentEditor?.let { editor ->
                        updatedActive.firstOrNull { it.id == editor.note.id }
                            ?.let { refreshedNote -> editor.copy(note = refreshedNote) }
                            ?: editor
                    }
                    current.copy(
                        activeNotes = updatedActive,
                        expandedNoteIds = current.expandedNoteIds + setOfNotNull(newParentId),
                        editorState = refreshedEditor,
                    )
                }
                scheduleDebouncedSync()
            },
            onFailure = { error ->
                showToast(error.message ?: "Could not move note")
            },
        )
    }

    fun trashNote(noteId: NoteId) {
        recordLocalNoteEdit(noteId)
        repository.softDeleteSubtree(noteId)
        val activeNotes = repository.listActiveNotes()
        val trashedNotes = repository.listTrashedNotes()
        val activeLinkEdges = loadActiveLinkEdges()
        val availableThemes = repository.listAllAvailableThemes()
        val activeTheme = repository.resolveActiveTheme()

        var activeNoteId: NoteId? = null
        _state.update { current ->
            activeNoteId = null
            val currentEditor = current.editorState
            val stillActive = currentEditor?.let { editor ->
                activeNotes.firstOrNull { it.id == editor.note.id }
            }
            val nextNote = stillActive ?: activeNotes.firstOrNull()
            activeNoteId = nextNote?.id
            val nextEditor = when {
                stillActive != null -> currentEditor.copy(note = stillActive)
                nextNote != null -> BlockEditorState(
                    note = nextNote,
                    focusedBlockId = nextNote.blocks.firstOrNull()?.id,
                )
                else -> null
            }
            current.copy(
                activeNotes = activeNotes,
                trashedNotes = trashedNotes,
                activeLinkEdges = activeLinkEdges,
                editorState = nextEditor,
                backlinks = if (nextNote == null) emptyList() else current.backlinks,
            )
        }
        activeNoteId?.let { refreshBacklinks(it) }
        scheduleDebouncedSync()
    }

    fun restoreNote(noteId: NoteId) {
        recordLocalNoteEdit(noteId)
        repository.restoreSubtree(noteId)
        val activeNotes = repository.listActiveNotes()
        val trashedNotes = repository.listTrashedNotes()
        val activeLinkEdges = loadActiveLinkEdges()
        val availableThemes = repository.listAllAvailableThemes()
        val activeTheme = repository.resolveActiveTheme()

        var activeNoteId: NoteId? = null
        _state.update { current ->
            activeNoteId = null
            val nextEditor = current.editorState ?: activeNotes
                .firstOrNull { it.id == noteId }
                ?.let { restored ->
                    BlockEditorState(
                        note = restored,
                        focusedBlockId = restored.blocks.firstOrNull()?.id,
                    )
                }
            activeNoteId = nextEditor?.note?.id
            current.copy(
                activeNotes = activeNotes,
                trashedNotes = trashedNotes,
                activeLinkEdges = activeLinkEdges,
                editorState = nextEditor,
                backlinks = if (nextEditor == null) emptyList() else current.backlinks,
            )
        }
        activeNoteId?.let { refreshBacklinks(it) }
        scheduleDebouncedSync()
    }

    fun purgeNote(noteId: NoteId) {
        recordLocalNoteEdit(noteId)
        repository.purgeNote(noteId)
        val activeNotes = repository.listActiveNotes()
        val trashedNotes = repository.listTrashedNotes()
        val activeLinkEdges = loadActiveLinkEdges()
        val availableThemes = repository.listAllAvailableThemes()
        val activeTheme = repository.resolveActiveTheme()
        _state.update { current ->
            current.copy(
                activeNotes = activeNotes,
                trashedNotes = trashedNotes,
                activeLinkEdges = activeLinkEdges,
            )
        }
        scheduleDebouncedSync()
    }

    fun openTrash() {
        val trashedNotes = repository.listTrashedNotes()
        _state.update { current ->
            current.copy(
                trashedNotes = trashedNotes,
                activeView = WorkspaceView.TRASH,
                isQuickSearchOpen = false,
                isHelpOpen = false,
                isSettingsOpen = false,
            )
        }
    }

    fun closeTrash() {
        _state.update { it.copy(activeView = WorkspaceView.EDITOR) }
    }

    fun toggleQuickSearch() {
        _state.update { current ->
            val opening = !current.isQuickSearchOpen
            current.copy(
                isQuickSearchOpen = opening,
                isHelpOpen = if (opening) false else current.isHelpOpen,
                isSettingsOpen = if (opening) false else current.isSettingsOpen,
                searchQuery = if (opening) "" else current.searchQuery,
                searchHits = if (opening) emptyList() else current.searchHits,
            )
        }
    }

    fun closeQuickSearch() {
        _state.update { it.copy(isQuickSearchOpen = false, searchQuery = "", searchHits = emptyList()) }
    }

    fun updateSearchQuery(query: String) {
        val hits = if (query.isBlank()) emptyList() else repository.search(query)
        _state.update { current ->
            current.copy(
                searchQuery = query,
                searchHits = hits,
            )
        }
    }

    fun selectSearchHit(hit: SearchHit) {
        closeQuickSearch()
        selectNote(hit.noteId, hit.sectionId)
    }

    fun openHelp() {
        _state.update { it.copy(isHelpOpen = true, isQuickSearchOpen = false, isSettingsOpen = false) }
    }

    fun closeHelp() {
        _state.update { it.copy(isHelpOpen = false) }
    }

    fun openSettings() {
        refreshSyncAuthState()
        _state.update { it.copy(isSettingsOpen = true, isQuickSearchOpen = false, isHelpOpen = false) }
    }

    fun closeSettings() {
        _state.update { it.copy(isSettingsOpen = false) }
    }

    fun openGraph() {
        val activeNotes = repository.listActiveNotes()
        val activeLinkEdges = loadActiveLinkEdges()
        _state.update { current ->
            current.copy(
                activeNotes = activeNotes,
                activeLinkEdges = activeLinkEdges,
                activeView = WorkspaceView.GRAPH,
                isQuickSearchOpen = false,
                isHelpOpen = false,
                isSettingsOpen = false,
            )
        }
    }

    fun closeGraph() {
        _state.update { it.copy(activeView = WorkspaceView.EDITOR) }
    }

    fun selectTheme(id: ThemeId) {
        repository.setActiveThemeId(id)
        val activeTheme = repository.resolveActiveTheme()
        _state.update { it.copy(activeTheme = activeTheme) }
    }

    fun saveCustomTheme(theme: SketchfyThemeDefinition) {
        val existing = repository.getCustomTheme(theme.id)
        val isNew = existing == null || existing.deletedAtEpochMs != null
        val stamped = theme.copy(
            name = theme.name.trim(),
            isBuiltIn = false,
            updatedAtEpochMs = clock(),
            deletedAtEpochMs = null,
        )
        repository.saveCustomTheme(stamped)
        if (isNew || repository.getActiveThemeId() == stamped.id) {
            repository.setActiveThemeId(stamped.id)
        }
        refreshThemesState()
        scheduleDebouncedSync()
    }

    fun duplicateTheme(sourceId: ThemeId): SketchfyThemeDefinition? {
        val source = findTheme(sourceId) ?: return null
        val copy = source.copy(
            id = ThemeId.new(),
            name = duplicatedThemeName(source.name),
            isBuiltIn = false,
            updatedAtEpochMs = clock(),
            deletedAtEpochMs = null,
        )
        repository.saveCustomTheme(copy)
        refreshThemesState()
        scheduleDebouncedSync()
        return copy
    }

    fun deleteCustomTheme(id: ThemeId) {
        if (repository.softDeleteCustomTheme(id).isSuccess) {
            if (repository.getActiveThemeId() == id) {
                repository.setActiveThemeId(ThemeId.CATPPUCCIN_MOCHA)
            }
            refreshThemesState()
            scheduleDebouncedSync()
        }
    }

    fun importThemeJson(rawJson: String): Result<SketchfyThemeDefinition> =
        ThemeJsonCodec.decodeFromTransfer(rawJson, nowEpochMs = clock())
            .onSuccess { imported ->
                repository.saveCustomTheme(imported)
                repository.setActiveThemeId(imported.id)
                refreshThemesState()
                scheduleDebouncedSync()
            }

    fun exportThemeJson(id: ThemeId): String? =
        findTheme(id)?.let(ThemeJsonCodec::encodeForTransfer)

    fun loadEditableOAuthConfig(): GoogleOAuthConfig? =
        syncDependencies?.loadOAuthConfig?.invoke()

    fun saveOAuthConfig(clientId: String, clientSecret: String): Boolean {
        val deps = syncDependencies ?: run {
            showToast("Sync storage is not configured")
            return false
        }
        val trimmedId = clientId.trim()
        if (trimmedId.isEmpty()) {
            _state.update { current ->
                current.copy(
                    syncState = current.syncState.copy(
                        status = SyncStatusKind.ERROR,
                        statusMessage = "Client ID cannot be empty",
                    ),
                )
            }
            return false
        }
        val trimmedSecret = clientSecret.trim().takeIf { it.isNotEmpty() }
        return try {
            deps.saveOAuthConfig(GoogleOAuthConfig(clientId = trimmedId, clientSecret = trimmedSecret))
            val isSignedIn = deps.tokenStore.load() != null
            _state.update { current ->
                current.copy(
                    syncState = current.syncState.copy(
                        isConfigured = true,
                        isSignedIn = isSignedIn,
                        savedClientId = trimmedId,
                        hasSavedClientSecret = trimmedSecret != null,
                        status = if (isSignedIn) SyncStatusKind.IDLE else SyncStatusKind.SIGNED_OUT,
                        statusMessage = if (isSignedIn) {
                            "Credentials saved (encrypted)"
                        } else {
                            "Credentials saved. Click Sign in with Google."
                        },
                    ),
                )
            }
            true
        } catch (e: Throwable) {
            _state.update { current ->
                current.copy(
                    syncState = current.syncState.copy(
                        status = SyncStatusKind.ERROR,
                        statusMessage = "Failed to save credentials: ${e.message ?: e::class.simpleName}",
                    ),
                )
            }
            false
        }
    }

    fun signInWithGoogle(): Job? {
        val deps = syncDependencies ?: run {
            showToast("Sync is not available")
            return null
        }
        if (_state.value.syncState.isSigningIn) return null
        val config = deps.loadOAuthConfig()
        if (config == null || config.clientId.isBlank()) {
            _state.update { current ->
                current.copy(
                    syncState = current.syncState.copy(
                        status = SyncStatusKind.ERROR,
                        statusMessage = "Save your Google Desktop Client ID first",
                    ),
                )
            }
            return null
        }

        val authGen = authGeneration.get()
        val currentSignInGen = signInGeneration.get()
        _state.update { current ->
            current.copy(
                syncState = current.syncState.copy(
                    isSigningIn = true,
                    status = SyncStatusKind.SYNCING,
                    statusMessage = "Complete Google sign-in in your browser…",
                ),
            )
        }

        val job = syncScope.launch {
            try {
                val result = deps.signInWithBrowser(config)
                var shouldRunInitialSync = false
                var syncGenForInitial = authGen
                result.fold(
                    onSuccess = { tokens ->
                        synchronized(authLock) {
                            if (authGeneration.get() != authGen || signInGeneration.get() != currentSignInGen) {
                                return@synchronized
                            }
                            deps.tokenStore.save(tokens)
                            syncGenForInitial = authGeneration.get()
                            shouldRunInitialSync = true
                            _state.update { current ->
                                current.copy(
                                    syncState = current.syncState.copy(
                                        isSigningIn = false,
                                        isSignedIn = true,
                                        isConfigured = true,
                                        status = SyncStatusKind.IDLE,
                                        statusMessage = "Signed in. Starting sync…",
                                    ),
                                )
                            }
                        }
                        if (shouldRunInitialSync) {
                            syncMutex.withLock {
                                runSyncLocked(isBackground = false, expectedAuthGeneration = syncGenForInitial)
                            }
                        }
                    },
                    onFailure = { error ->
                        synchronized(authLock) {
                            if (authGeneration.get() != authGen || signInGeneration.get() != currentSignInGen) {
                                return@synchronized
                            }
                            val hasTokens = deps.tokenStore.load() != null
                            _state.update { current ->
                                current.copy(
                                    syncState = current.syncState.copy(
                                        isSigningIn = false,
                                        isSignedIn = hasTokens,
                                        status = SyncStatusKind.ERROR,
                                        statusMessage = error.message ?: "Google sign-in failed",
                                    ),
                                )
                            }
                        }
                    },
                )
            } finally {
                synchronized(authLock) {
                    if (authGeneration.get() == authGen &&
                        signInGeneration.get() == currentSignInGen &&
                        _state.value.syncState.isSigningIn
                    ) {
                        val hasTokens = deps.tokenStore.load() != null
                        _state.update { current ->
                            current.copy(
                                syncState = current.syncState.copy(
                                    isSigningIn = false,
                                    isSignedIn = hasTokens,
                                    status = if (hasTokens) SyncStatusKind.IDLE else SyncStatusKind.SIGNED_OUT,
                                    statusMessage = "Google sign-in cancelled.",
                                ),
                            )
                        }
                    }
                }
            }
        }
        synchronized(syncJobLock) {
            activeSignInJob = job
        }
        return job
    }

    fun cancelSignIn(reason: String = "Google sign-in cancelled.") {
        synchronized(authLock) {
            signInGeneration.incrementAndGet()
            val hasTokens = syncDependencies?.tokenStore?.load() != null
            _state.update { current ->
                if (!current.syncState.isSigningIn) return@update current
                current.copy(
                    syncState = current.syncState.copy(
                        isSigningIn = false,
                        isSignedIn = hasTokens,
                        status = if (hasTokens) SyncStatusKind.IDLE else SyncStatusKind.SIGNED_OUT,
                        statusMessage = reason,
                    ),
                )
            }
        }
        synchronized(syncJobLock) {
            activeSignInJob?.cancel()
            activeSignInJob = null
        }
    }

    fun signOut() {
        val deps = syncDependencies ?: return
        cancelPendingAndActiveSyncJobs()
        val config = deps.loadOAuthConfig()
        synchronized(authLock) {
            authGeneration.incrementAndGet()
            signInGeneration.incrementAndGet()
            deps.tokenStore.clear()
            _state.update { current ->
                current.copy(
                    syncState = current.syncState.copy(
                        isSignedIn = false,
                        isSigningIn = false,
                        isConfigured = config != null,
                        status = SyncStatusKind.SIGNED_OUT,
                        statusMessage = "Signed out",
                        lastSyncedAtEpochMs = null,
                    ),
                )
            }
        }
        showToast("Signed out of Google Drive")
    }

    fun syncNow(isBackground: Boolean = false): Job {
        if (!isBackground) {
            cancelPendingDebouncedSync()
        }
        val expectedGen = authGeneration.get()
        val job = synchronized(syncJobLock) {
            val launched = syncScope.launch(start = CoroutineStart.LAZY) {
                syncNowAndAwait(isBackground = isBackground, expectedAuthGeneration = expectedGen)
            }
            activeSyncJobs.add(launched)
            launched.invokeOnCompletion {
                synchronized(syncJobLock) {
                    activeSyncJobs.remove(launched)
                }
            }
            launched
        }
        job.start()
        return job
    }

    suspend fun syncNowAndAwait(
        isBackground: Boolean = false,
        expectedAuthGeneration: Long = authGeneration.get(),
    ): SyncResult? = syncMutex.withLock {
        runSyncLocked(isBackground = isBackground, expectedAuthGeneration = expectedAuthGeneration)
    }

    fun notifyLocalMutation() {
        scheduleDebouncedSync()
    }

    fun exportVaultToDirectory(outputDir: String): Job? {
        if (_state.value.exportState.isExporting) return null
        val store = inkCanvasStore ?: run {
            val message = "Ink storage is not configured for vault export"
            _state.update { it.copy(exportState = DesktopExportState(isExporting = false, statusMessage = message, isError = true)) }
            showToast(message)
            return null
        }

        _state.update {
            it.copy(
                exportState = DesktopExportState(
                    isExporting = true,
                    statusMessage = "Exporting vault…",
                    isError = false,
                ),
            )
        }

        val themePalette = _state.value.activeTheme.palette
        return syncScope.launch {
            try {
                val summary = VaultExporter(
                    repo = repository,
                    inkStore = store,
                    imageStore = imageAssetStore,
                ).exportToDirectory(outputDir, themePalette = themePalette)
                val message = formatExportSummary(summary, outputDir)
                _state.update {
                    it.copy(
                        exportState = DesktopExportState(
                            isExporting = false,
                            statusMessage = message,
                            isError = false,
                        ),
                    )
                }
                showToast(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = "Export failed: ${e.message ?: e::class.simpleName}"
                _state.update {
                    it.copy(
                        exportState = DesktopExportState(
                            isExporting = false,
                            statusMessage = message,
                            isError = true,
                        ),
                    )
                }
                showToast(message)
            }
        }
    }

    private fun formatExportSummary(summary: ExportSummary, outputDir: String): String {
        val notesLabel = if (summary.notesExported == 1) "1 note" else "${summary.notesExported} notes"
        val canvasesLabel = if (summary.canvasesExported == 1) "1 canvas" else "${summary.canvasesExported} canvases"
        val imagesLabel = if (summary.imagesExported == 1) "1 image" else "${summary.imagesExported} images"
        return "Exported $notesLabel, $canvasesLabel, $imagesLabel to $outputDir"
    }

    fun close() {
        cancelPendingAndActiveSyncJobs()
        syncScope.cancel()
    }

    private fun refreshSyncAuthState() {
        val deps = syncDependencies ?: return
        val config = deps.loadOAuthConfig()
        val hasTokens = deps.tokenStore.load() != null
        _state.update { current ->
            val prev = current.syncState
            val status = when {
                prev.isSigningIn -> prev.status
                prev.status == SyncStatusKind.SYNCING -> SyncStatusKind.SYNCING
                config == null -> SyncStatusKind.SIGNED_OUT
                !hasTokens -> if (prev.status == SyncStatusKind.AUTH_REQUIRED) {
                    SyncStatusKind.AUTH_REQUIRED
                } else {
                    SyncStatusKind.SIGNED_OUT
                }
                prev.status == SyncStatusKind.SYNCED -> SyncStatusKind.SYNCED
                prev.status == SyncStatusKind.AUTH_REQUIRED -> SyncStatusKind.AUTH_REQUIRED
                prev.status == SyncStatusKind.ERROR -> SyncStatusKind.ERROR
                else -> SyncStatusKind.IDLE
            }
            val statusMessage = when {
                prev.isSigningIn || prev.status == SyncStatusKind.SYNCING -> prev.statusMessage
                config == null -> "Paste your Google Desktop Client ID & Secret to enable sync"
                !hasTokens -> if (prev.status == SyncStatusKind.AUTH_REQUIRED) {
                    prev.statusMessage
                } else {
                    "Credentials saved. Sign in with Google to sync."
                }
                prev.status == SyncStatusKind.SYNCED ||
                    prev.status == SyncStatusKind.ERROR ||
                    prev.status == SyncStatusKind.AUTH_REQUIRED -> prev.statusMessage
                else -> "Connected to Google Drive"
            }
            current.copy(
                syncState = prev.copy(
                    status = status,
                    isConfigured = config != null,
                    isSignedIn = hasTokens,
                    statusMessage = statusMessage,
                    savedClientId = config?.clientId.orEmpty(),
                    hasSavedClientSecret = !config?.clientSecret.isNullOrBlank(),
                ),
            )
        }
    }

    private fun scheduleDebouncedSync() {
        val deps = syncDependencies ?: return
        val currentSync = _state.value.syncState
        if (!currentSync.isSignedIn ||
            !currentSync.isConfigured ||
            currentSync.status == SyncStatusKind.AUTH_REQUIRED
        ) {
            return
        }
        val expectedGen = authGeneration.get()
        synchronized(syncJobLock) {
            debounceJob?.cancel()
            debounceJob = syncScope.launch {
                delay(deps.debounceMs)
                syncMutex.withLock {
                    runSyncLocked(isBackground = true, expectedAuthGeneration = expectedGen)
                }
            }
        }
    }

    private fun cancelPendingDebouncedSync() {
        synchronized(syncJobLock) {
            debounceJob?.cancel()
            debounceJob = null
        }
    }

    private fun cancelPendingAndActiveSyncJobs() {
        synchronized(syncJobLock) {
            debounceJob?.cancel()
            debounceJob = null
            activeSyncJobs.toList().forEach { it.cancel() }
            activeSyncJobs.clear()
            activeSignInJob?.cancel()
            activeSignInJob = null
        }
    }

    private suspend fun runSyncLocked(
        isBackground: Boolean,
        expectedAuthGeneration: Long,
    ): SyncResult? {
        val deps = syncDependencies ?: run {
            if (!isBackground) {
                openSettings()
            }
            return null
        }
        if (authGeneration.get() != expectedAuthGeneration) return null

        val config = deps.loadOAuthConfig()
        val hasTokens = synchronized(authLock) {
            if (authGeneration.get() != expectedAuthGeneration) return null
            deps.tokenStore.load() != null
        }
        if (config == null || !hasTokens) {
            synchronized(authLock) {
                if (authGeneration.get() != expectedAuthGeneration) return null
                _state.update { current ->
                    val preserveAuthRequired = config != null &&
                        current.syncState.status == SyncStatusKind.AUTH_REQUIRED
                    current.copy(
                        syncState = current.syncState.copy(
                            isConfigured = config != null,
                            isSignedIn = false,
                            status = if (preserveAuthRequired) SyncStatusKind.AUTH_REQUIRED else SyncStatusKind.SIGNED_OUT,
                            statusMessage = when {
                                config == null -> "Configure Google OAuth credentials in Settings"
                                preserveAuthRequired -> "Google sign-in expired. Please sign in again."
                                else -> "Sign in with Google to sync"
                            },
                        ),
                    )
                }
            }
            if (!isBackground) {
                openSettings()
            }
            return SyncResult.AuthRequired
        }

        synchronized(authLock) {
            if (authGeneration.get() != expectedAuthGeneration) return null
            _state.update { current ->
                current.copy(
                    syncState = current.syncState.copy(
                        status = SyncStatusKind.SYNCING,
                        statusMessage = "Syncing with Google Drive…",
                    ),
                )
            }
        }

        val guardedTokens = GenerationGuardedTokenStore(
            delegate = deps.tokenStore,
            lock = authLock,
            expectedGeneration = expectedAuthGeneration,
            currentGeneration = authGeneration::get,
        )
        val engine = DriveSyncEngine(
            repo = repository,
            inkStore = deps.inkCanvasStore,
            imageStore = imageAssetStore,
            transport = deps.transportFactory(config),
            tokens = guardedTokens,
        )
        val result = engine.syncNow()
        if (authGeneration.get() != expectedAuthGeneration) return null

        when (result) {
            is SyncResult.Success -> {
                if (result.pulled > 0) {
                    reloadWorkspaceFromRepository()
                }
                val summary = formatSyncSummary(result)
                synchronized(authLock) {
                    if (authGeneration.get() != expectedAuthGeneration) return null
                    _state.update { current ->
                        current.copy(
                            syncState = current.syncState.copy(
                                status = SyncStatusKind.SYNCED,
                                isSignedIn = true,
                                statusMessage = summary,
                                lastSyncedAtEpochMs = clock(),
                            ),
                        )
                    }
                }
                if (!isBackground) {
                    showToast(summary)
                } else if (result.conflicts > 0) {
                    showToast("Synced with ${result.conflicts} conflict copy${if (result.conflicts == 1) "" else "ies"}")
                }
            }
            SyncResult.AuthRequired -> {
                cancelPendingDebouncedSync()
                synchronized(authLock) {
                    if (authGeneration.get() != expectedAuthGeneration) return null
                    deps.tokenStore.clear()
                    _state.update { current ->
                        current.copy(
                            syncState = current.syncState.copy(
                                status = SyncStatusKind.AUTH_REQUIRED,
                                isSignedIn = false,
                                statusMessage = "Google sign-in expired. Please sign in again.",
                            ),
                        )
                    }
                }
                if (!isBackground) {
                    openSettings()
                    showToast("Google Drive sign-in expired — please sign in again")
                }
            }
            is SyncResult.NetworkError -> {
                synchronized(authLock) {
                    if (authGeneration.get() != expectedAuthGeneration) return null
                    _state.update { current ->
                        current.copy(
                            syncState = current.syncState.copy(
                                status = SyncStatusKind.ERROR,
                                statusMessage = result.message,
                            ),
                        )
                    }
                }
                if (!isBackground) {
                    showToast("Sync failed: ${result.message}")
                }
            }
        }
        return result
    }

    private class GenerationGuardedTokenStore(
        private val delegate: TokenStore,
        private val lock: Any,
        private val expectedGeneration: Long,
        private val currentGeneration: () -> Long,
    ) : TokenStore {
        override fun load(): OAuthTokens? = synchronized(lock) {
            if (currentGeneration() == expectedGeneration) delegate.load() else null
        }

        override fun save(tokens: OAuthTokens) {
            synchronized(lock) {
                if (currentGeneration() == expectedGeneration) {
                    delegate.save(tokens)
                }
            }
        }

        override fun clear() {
            synchronized(lock) {
                if (currentGeneration() == expectedGeneration) {
                    delegate.clear()
                }
            }
        }
    }

    private fun recordLocalNoteEdit(noteId: NoteId) {
        lastEditedNoteId = noteId
        localEditVersion.incrementAndGet()
    }

    private fun reloadWorkspaceFromRepository() {
        val editVersionBeforeRead = localEditVersion.get()
        val activeNotes = repository.listActiveNotes()
        val trashedNotes = repository.listTrashedNotes()
        val activeLinkEdges = loadActiveLinkEdges()
        val availableThemes = repository.listAllAvailableThemes()
        val activeTheme = repository.resolveActiveTheme()

        var activeNoteId: NoteId? = null
        _state.update { current ->
            activeNoteId = null
            val currentEditor = current.editorState
            val refreshedActive = currentEditor?.let { editor ->
                activeNotes.firstOrNull { it.id == editor.note.id }
            }
            val preservedEditor = if (
                currentEditor != null &&
                refreshedActive != null &&
                (
                    currentEditor.note.updatedAtEpochMs > refreshedActive.updatedAtEpochMs ||
                        (localEditVersion.get() != editVersionBeforeRead && lastEditedNoteId == currentEditor.note.id)
                    )
            ) {
                currentEditor
            } else {
                null
            }
            val effectiveActiveNotes = if (preservedEditor != null) {
                activeNotes.map { existing ->
                    if (existing.id == preservedEditor.note.id) preservedEditor.note else existing
                }
            } else {
                activeNotes
            }
            val nextEditor = when {
                preservedEditor != null -> preservedEditor
                currentEditor != null && refreshedActive != null -> {
                    if (refreshedActive == currentEditor.note) {
                        currentEditor
                    } else {
                        val validFocus = currentEditor.focusedBlockId?.takeIf { fid ->
                            refreshedActive.blocks.any { it.id == fid }
                        }
                        currentEditor.copy(
                            note = refreshedActive,
                            focusedBlockId = validFocus,
                        )
                    }
                }
                else -> effectiveActiveNotes.firstOrNull()?.let { fallback ->
                    BlockEditorState(
                        note = fallback,
                        focusedBlockId = null,
                    )
                }
            }
            activeNoteId = nextEditor?.note?.id
            current.copy(
                activeNotes = effectiveActiveNotes,
                trashedNotes = trashedNotes,
                activeLinkEdges = activeLinkEdges,
                editorState = nextEditor,
                backlinks = if (activeNoteId == null) emptyList() else current.backlinks,
                syncReloadGeneration = current.syncReloadGeneration + 1,
                availableThemes = availableThemes,
                activeTheme = activeTheme,
            )
        }
        activeNoteId?.let { refreshBacklinks(it) }
    }

    private fun formatSyncSummary(result: SyncResult.Success): String = when {
        result.pushed == 0 && result.pulled == 0 -> "Up to date"
        result.conflicts > 0 ->
            "Synced (↑${result.pushed} ↓${result.pulled}, ${result.conflicts} conflict${if (result.conflicts == 1) "" else "s"})"
        else -> "Synced (↑${result.pushed} ↓${result.pulled})"
    }

    fun showToast(message: String) {
        _state.update { it.copy(toastMessage = message) }
    }

    fun dismissToast() {
        _state.update { it.copy(toastMessage = null) }
    }

    fun resolveLinkLabel(targetNoteId: NoteId, targetSectionId: BlockId?): ResolvedLink {
        val targetNote = _state.value.activeNotes.firstOrNull {
            it.id == targetNoteId && it.deletedAtEpochMs == null
        } ?: return ResolvedLink(title = "Missing Note", isResolved = false)

        if (targetSectionId == null) {
            return ResolvedLink(title = targetNote.title, isResolved = true)
        }

        val heading = targetNote.blocks
            .filterIsInstance<HeadingBlock>()
            .firstOrNull { it.id == targetSectionId }
            ?: return ResolvedLink(title = targetNote.title, isResolved = false)

        return ResolvedLink(
            title = "${targetNote.title} › ${heading.text}",
            isResolved = true,
        )
    }

    fun resolveLink(targetNoteId: NoteId, targetSectionId: BlockId?): ResolvedLink =
        resolveLinkLabel(targetNoteId, targetSectionId)

    fun importImagePayload(
        payload: ClipboardImagePayload,
        afterBlockId: BlockId? = null,
    ): Result<ImageBlock> {
        val currentEditor = _state.value.editorState
            ?: return Result.failure(IllegalStateException("No active note to insert image into"))

        val imported = imageImportService.importImage(
            bytes = payload.bytes,
            mimeType = payload.mimeType,
            width = payload.widthPx,
            height = payload.heightPx,
        )

        imported.fold(
            onSuccess = { imageBlock ->
                val targetAfter = afterBlockId
                    ?: currentEditor.focusedBlockId
                    ?: currentEditor.note.blocks.lastOrNull()?.id
                dispatchEditorAction(
                    EditorAction.InsertImageBlock(
                        afterBlockId = targetAfter,
                        imageId = imageBlock.imageId,
                        mimeType = imageBlock.mimeType,
                        widthPx = imageBlock.widthPx,
                        heightPx = imageBlock.heightPx,
                    ),
                )
            },
            onFailure = { error ->
                showToast(error.message ?: "Failed to import image")
            },
        )
        return imported
    }

    private fun loadInitialWorkspace() {
        var activeNotes = repository.listActiveNotes()
        val trashedNotes = repository.listTrashedNotes()

        if (activeNotes.isEmpty() && trashedNotes.isEmpty()) {
            val welcome = createWelcomeNote()
            repository.saveNote(welcome)
            activeNotes = repository.listActiveNotes()
        }

        val initialNote = activeNotes.firstOrNull()
        val backlinks = initialNote?.let { repository.getBacklinks(it.id) }.orEmpty()
        val activeLinkEdges = loadActiveLinkEdges()
        _state.value = DesktopWorkspaceState(
            activeNotes = activeNotes,
            trashedNotes = trashedNotes,
            activeLinkEdges = activeLinkEdges,
            editorState = initialNote?.let {
                BlockEditorState(
                    note = it,
                    focusedBlockId = null,
                )
            },
            backlinks = backlinks,
            availableThemes = repository.listAllAvailableThemes(),
            activeTheme = repository.resolveActiveTheme(),
        )
    }

    private fun refreshThemesState() {
        val availableThemes = repository.listAllAvailableThemes()
        val activeTheme = repository.resolveActiveTheme()
        _state.update { it.copy(availableThemes = availableThemes, activeTheme = activeTheme) }
    }

    private fun findTheme(id: ThemeId): SketchfyThemeDefinition? =
        _state.value.availableThemes.firstOrNull { it.id == id }
            ?: BuiltInThemes.byId(id)
            ?: repository.getCustomTheme(id)?.takeIf { it.deletedAtEpochMs == null }

    private fun duplicatedThemeName(sourceName: String): String {
        val suffix = " Copy"
        val base = sourceName.trim().take(MAX_THEME_NAME_LENGTH - suffix.length).trimEnd()
        return "$base$suffix"
    }

    private fun loadActiveLinkEdges(): List<RawNoteEdge> =
        repository.listActiveLinkEdges().map { (sourceId, targetId) ->
            RawNoteEdge(sourceId = sourceId, targetId = targetId)
        }

    private fun createWelcomeNote(): Note {
        val now = clock()
        return Note(
            id = newNoteId(),
            parentNoteId = null,
            title = "Welcome to Sketchfy",
            sortOrder = 0.0,
            blocks = listOf(
                HeadingBlock(
                    id = newBlockId(),
                    level = 1,
                    updatedAtEpochMs = now,
                    text = "Getting Started",
                ),
                TextBlock(
                    id = newBlockId(),
                    style = TextStyle.PARAGRAPH,
                    updatedAtEpochMs = now,
                    text = "Type / for block commands, [[ to link notes, Ctrl+K for Quick Search, or click ? Shortcuts in the sidebar.",
                ),
            ),
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
    }

    private fun refreshBacklinks(noteId: NoteId) {
        val backlinks = repository.getBacklinks(noteId)
        _state.update { current ->
            if (current.editorState?.note?.id == noteId) {
                current.copy(backlinks = backlinks)
            } else {
                current
            }
        }
    }

    private fun nextSortOrderForParent(notes: List<Note>, parentId: NoteId?): Double {
        val maxOrder = notes
            .asSequence()
            .filter { it.parentNoteId == parentId }
            .maxOfOrNull { it.sortOrder }
        return if (maxOrder == null) 0.0 else maxOrder + 1.0
    }

    private fun collectAncestorIds(notes: List<Note>, noteId: NoteId): Set<NoteId> {
        val byId = notes.associateBy { it.id }
        val ancestors = mutableSetOf<NoteId>()
        var current = byId[noteId]?.parentNoteId
        while (current != null && ancestors.add(current)) {
            current = byId[current]?.parentNoteId
        }
        return ancestors
    }
}

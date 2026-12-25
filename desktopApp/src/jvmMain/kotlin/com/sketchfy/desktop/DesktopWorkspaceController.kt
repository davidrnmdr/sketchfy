package com.sketchfy.desktop

import com.sketchfy.data.BacklinkRecord
import com.sketchfy.data.ImageAssetStore
import com.sketchfy.data.NoteRepository
import com.sketchfy.data.ResolvedLink
import com.sketchfy.data.SearchHit
import com.sketchfy.domain.model.BlockId
import com.sketchfy.domain.model.CanvasId
import com.sketchfy.domain.model.HeadingBlock
import com.sketchfy.domain.model.ImageBlock
import com.sketchfy.domain.model.Note
import com.sketchfy.domain.model.NoteId
import com.sketchfy.domain.model.TextBlock
import com.sketchfy.domain.model.TextStyle
import com.sketchfy.graph.RawNoteEdge
import com.sketchfy.ui.editor.BlockEditorReducer
import com.sketchfy.ui.editor.BlockEditorState
import com.sketchfy.ui.editor.EditorAction
import com.sketchfy.ui.editor.ImageImportService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class WorkspaceView {
    EDITOR,
    TRASH,
    GRAPH,
}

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
    val toastMessage: String? = null,
)

class DesktopWorkspaceController(
    private val repository: NoteRepository,
    val imageAssetStore: ImageAssetStore,
    private val imageImportService: ImageImportService = ImageImportService(imageAssetStore),
    private val clock: () -> Long = System::currentTimeMillis,
    private val newNoteId: () -> NoteId = NoteId::new,
    private val newBlockId: () -> BlockId = BlockId::new,
    private val newCanvasId: () -> CanvasId = CanvasId::new,
) {
    private val _state = MutableStateFlow(DesktopWorkspaceState())
    val state: StateFlow<DesktopWorkspaceState> = _state.asStateFlow()

    init {
        loadInitialWorkspace()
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

        noteToPersist?.let { repository.saveNote(it) }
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
        repository.saveNote(note)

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
            },
            onFailure = { error ->
                showToast(error.message ?: "Could not move note")
            },
        )
    }

    fun trashNote(noteId: NoteId) {
        repository.softDeleteSubtree(noteId)
        val activeNotes = repository.listActiveNotes()
        val trashedNotes = repository.listTrashedNotes()
        val activeLinkEdges = loadActiveLinkEdges()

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
    }

    fun restoreNote(noteId: NoteId) {
        repository.restoreSubtree(noteId)
        val activeNotes = repository.listActiveNotes()
        val trashedNotes = repository.listTrashedNotes()
        val activeLinkEdges = loadActiveLinkEdges()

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
    }

    fun purgeNote(noteId: NoteId) {
        repository.purgeNote(noteId)
        val activeNotes = repository.listActiveNotes()
        val trashedNotes = repository.listTrashedNotes()
        val activeLinkEdges = loadActiveLinkEdges()
        _state.update { current ->
            current.copy(
                activeNotes = activeNotes,
                trashedNotes = trashedNotes,
                activeLinkEdges = activeLinkEdges,
            )
        }
    }

    fun openTrash() {
        val trashedNotes = repository.listTrashedNotes()
        _state.update { current ->
            current.copy(
                trashedNotes = trashedNotes,
                activeView = WorkspaceView.TRASH,
                isQuickSearchOpen = false,
                isHelpOpen = false,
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
        _state.update { it.copy(isHelpOpen = true, isQuickSearchOpen = false) }
    }

    fun closeHelp() {
        _state.update { it.copy(isHelpOpen = false) }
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
            )
        }
    }

    fun closeGraph() {
        _state.update { it.copy(activeView = WorkspaceView.EDITOR) }
    }

    fun syncNowPlaceholder() {
        showToast("Cloud Sync arrives in Plan 5")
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
                    focusedBlockId = it.blocks.lastOrNull()?.id,
                )
            },
            backlinks = backlinks,
        )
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

package com.sketchify.data

import com.sketchify.db.SketchifyDatabase
import com.sketchify.domain.markdown.InlineMarkupParser
import com.sketchify.domain.model.Block
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CodeBlock
import com.sketchify.domain.model.HeadingBlock
import com.sketchify.domain.model.ImageBlock
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.SketchifyJson
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.ThemeId
import com.sketchify.domain.model.ThemePalette
import kotlinx.serialization.encodeToString

data class SearchHit(
    val noteId: NoteId,
    val sectionId: BlockId?,
    val title: String,
    val snippet: String,
)

data class BacklinkRecord(
    val sourceNoteId: NoteId,
    val sourceTitle: String,
    val targetSectionId: BlockId?,
    val snippet: String,
)

data class ResolvedLink(
    val title: String,
    val isResolved: Boolean,
)

data class SyncDirtyEntry(
    val entityType: String,
    val entityId: String,
    val updatedAtEpochMs: Long,
)

class NoteRepository(
    private val db: SketchifyDatabase,
    private val clock: () -> Long,
) {
    private val queries = db.sketchifyQueries

    fun saveNote(note: Note, markDirty: Boolean = true) {
        val blocksJson = SketchifyJson.encodeToString(note.blocks)
        db.transaction {
            queries.upsertNote(
                id = note.id.value,
                parent_note_id = note.parentNoteId?.value,
                title = note.title,
                sort_order = note.sortOrder,
                blocks_json = blocksJson,
                created_at = note.createdAtEpochMs,
                updated_at = note.updatedAtEpochMs,
                deleted_at = note.deletedAtEpochMs,
            )
            rebuildLinks(note)
            rebuildFts(note)
            if (markDirty) {
                markNoteDirty(note.id)
            }
        }
    }

    fun getNote(id: NoteId): Note? =
        queries.selectNoteById(id.value, ::toDomainNote).executeAsOneOrNull()

    fun listActiveNotes(): List<Note> =
        queries.selectActiveNotes(::toDomainNote).executeAsList()

    fun listTrashedNotes(): List<Note> =
        queries.selectTrashedNotes(::toDomainNote).executeAsList()

    fun reparentNote(id: NoteId, newParentId: NoteId?, newSortOrder: Double): Result<Unit> =
        db.transactionWithResult {
            val source = queries.selectNoteById(id.value).executeAsOneOrNull()
                ?: return@transactionWithResult Result.failure(
                    IllegalArgumentException("Note not found: ${id.value}"),
                )
            if (source.deleted_at != null) {
                return@transactionWithResult Result.failure(
                    IllegalArgumentException("Cannot reparent trashed note: ${id.value}"),
                )
            }
            if (newParentId == id) {
                return@transactionWithResult Result.failure(
                    IllegalArgumentException("Cannot reparent note onto itself: ${id.value}"),
                )
            }
            if (newParentId != null) {
                val parent = queries.selectNoteById(newParentId.value).executeAsOneOrNull()
                    ?: return@transactionWithResult Result.failure(
                        IllegalArgumentException("Parent note not found: ${newParentId.value}"),
                    )
                if (parent.deleted_at != null) {
                    return@transactionWithResult Result.failure(
                        IllegalArgumentException("Cannot reparent under trashed note: ${newParentId.value}"),
                    )
                }
                if (isDescendant(candidateAncestor = id, startNode = newParentId)) {
                    return@transactionWithResult Result.failure(
                        IllegalArgumentException(
                            "Cycle detected: cannot reparent ${id.value} under descendant ${newParentId.value}",
                        ),
                    )
                }
            }

            val now = clock()
            queries.updateNoteParentAndOrder(
                parent_note_id = newParentId?.value,
                sort_order = newSortOrder,
                updated_at = now,
                id = id.value,
            )
            markNoteDirty(id, now)
            Result.success(Unit)
        }

    fun softDeleteSubtree(id: NoteId) {
        db.transaction {
            val subtreeIds = collectSubtreeIds(id)
            if (subtreeIds.isEmpty()) return@transaction
            val now = clock()
            for (noteId in subtreeIds) {
                queries.updateNoteDeletedAt(deleted_at = now, updated_at = now, id = noteId.value)
                queries.deleteFtsForNote(noteId.value)
                markNoteDirty(noteId, now)
            }
        }
    }

    fun restoreSubtree(id: NoteId) {
        db.transaction {
            val root = queries.selectNoteById(id.value).executeAsOneOrNull() ?: return@transaction
            val subtreeIds = collectSubtreeIds(id)
            val now = clock()

            val rootParentId = root.parent_note_id
            if (rootParentId != null) {
                val parent = queries.selectNoteById(rootParentId).executeAsOneOrNull()
                if (parent == null || parent.deleted_at != null) {
                    queries.updateNoteParentAndOrder(
                        parent_note_id = null,
                        sort_order = root.sort_order,
                        updated_at = now,
                        id = id.value,
                    )
                }
            }

            for (noteId in subtreeIds) {
                queries.updateNoteDeletedAt(deleted_at = null, updated_at = now, id = noteId.value)
                val restored = queries.selectNoteById(noteId.value, ::toDomainNote).executeAsOneOrNull()
                if (restored != null) {
                    rebuildFts(restored)
                }
                markNoteDirty(noteId, now)
            }
        }
    }

    fun purgeNote(id: NoteId, markDirty: Boolean = true) {
        db.transaction {
            val now = clock()
            val toPurge = mutableListOf(id)
            val visited = mutableSetOf(id.value)
            val queue = ArrayDeque<String>()
            queue.addLast(id.value)

            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                for (childId in queries.selectChildIds(current).executeAsList()) {
                    if (!visited.add(childId)) continue
                    val child = queries.selectNoteById(childId).executeAsOneOrNull() ?: continue
                    if (child.deleted_at != null) {
                        toPurge.add(NoteId(childId))
                        queue.addLast(childId)
                    } else {
                        queries.updateNoteParentAndOrder(
                            parent_note_id = null,
                            sort_order = child.sort_order,
                            updated_at = now,
                            id = childId,
                        )
                        if (markDirty) {
                            markNoteDirty(NoteId(childId), now)
                        }
                    }
                }
            }

            for (purgeId in toPurge) {
                queries.deleteFtsForNote(purgeId.value)
                queries.deleteLinksForSource(purgeId.value)
                queries.deleteNoteById(purgeId.value)
                if (markDirty) {
                    markNoteDirty(purgeId, now)
                }
            }
        }
    }

    fun search(query: String): List<SearchHit> {
        val sanitized = sanitizeFtsQuery(query) ?: return emptyList()
        return queries.searchNotes(sanitized).executeAsList().mapNotNull { row ->
            val noteId = row.note_id ?: return@mapNotNull null
            SearchHit(
                noteId = NoteId(noteId),
                sectionId = row.section_id?.takeIf { it.isNotEmpty() }?.let(::BlockId),
                title = row.title.orEmpty(),
                snippet = row.snippet.orEmpty(),
            )
        }
    }

    fun getBacklinks(targetNoteId: NoteId): List<BacklinkRecord> =
        queries.selectBacklinks(targetNoteId.value).executeAsList().map { row ->
            BacklinkRecord(
                sourceNoteId = NoteId(row.source_note_id),
                sourceTitle = row.source_title,
                targetSectionId = row.target_section_id?.let(::BlockId),
                snippet = row.snippet,
            )
        }

    fun listActiveLinkEdges(): List<Pair<NoteId, NoteId>> =
        queries.selectActiveLinkEdges().executeAsList().map { row ->
            NoteId(row.source_note_id) to NoteId(row.target_note_id)
        }

    fun resolveLinkLabel(targetNoteId: NoteId, targetSectionId: BlockId?): ResolvedLink {
        val targetNote = getNote(targetNoteId)
        if (targetNote == null || targetNote.deletedAtEpochMs != null) {
            return ResolvedLink(title = "Missing Note", isResolved = false)
        }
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

    fun listDirtyEntries(): List<SyncDirtyEntry> =
        queries.selectAllSyncDirty().executeAsList().map { row ->
            SyncDirtyEntry(
                entityType = row.entity_type,
                entityId = row.entity_id,
                updatedAtEpochMs = row.updated_at,
            )
        }

    fun markEntityDirty(entityType: String, entityId: String, timestamp: Long = clock()) {
        queries.upsertSyncDirty(
            entity_type = entityType,
            entity_id = entityId,
            updated_at = timestamp,
        )
    }

    fun clearDirtyEntryIfUnchanged(entityType: String, entityId: String, expectedUpdatedAtMs: Long) {
        queries.deleteSyncDirtyIfUnchanged(
            entity_type = entityType,
            entity_id = entityId,
            updated_at = expectedUpdatedAtMs,
        )
    }

    fun getSyncState(key: String): String? =
        queries.selectSyncState(key).executeAsOneOrNull()

    fun setSyncState(key: String, value: String) {
        queries.upsertSyncState(key = key, value_ = value)
    }

    fun deleteSyncState(key: String) {
        queries.deleteSyncState(key)
    }

    fun saveCustomTheme(theme: SketchifyThemeDefinition, markDirty: Boolean = true) {
        require(theme.id.value.isNotBlank()) { "Custom Theme id cannot be blank" }
        require(!BuiltInThemes.isBuiltInId(theme.id)) {
            "Cannot overwrite built-in Theme: ${theme.id.value}"
        }
        val trimmedName = theme.name.trim()
        require(trimmedName.isNotEmpty()) { "Custom Theme name cannot be blank" }

        val paletteJson = SketchifyJson.encodeToString(theme.palette)
        db.transaction {
            queries.upsertTheme(
                id = theme.id.value,
                name = trimmedName,
                is_dark = if (theme.isDark) 1L else 0L,
                palette_json = paletteJson,
                updated_at = theme.updatedAtEpochMs,
                deleted_at = theme.deletedAtEpochMs,
            )
            if (markDirty) {
                markThemeDirty(theme.id)
            }
        }
    }

    fun getCustomTheme(id: ThemeId): SketchifyThemeDefinition? =
        queries.selectThemeById(id.value, ::toDomainTheme).executeAsOneOrNull()

    fun listActiveCustomThemes(): List<SketchifyThemeDefinition> =
        queries.selectActiveCustomThemes(::toDomainTheme).executeAsList()

    fun listAllAvailableThemes(): List<SketchifyThemeDefinition> =
        BuiltInThemes.all + listActiveCustomThemes()

    fun softDeleteCustomTheme(id: ThemeId, markDirty: Boolean = true): Result<Unit> {
        if (BuiltInThemes.isBuiltInId(id)) {
            return Result.failure(IllegalArgumentException("Cannot delete built-in Theme: ${id.value}"))
        }
        return db.transactionWithResult {
            val existing = queries.selectThemeById(id.value).executeAsOneOrNull()
                ?: return@transactionWithResult Result.failure(
                    IllegalArgumentException("Custom Theme not found: ${id.value}"),
                )
            if (existing.deleted_at == null) {
                val now = clock()
                queries.updateThemeDeletedAt(deleted_at = now, updated_at = now, id = id.value)
                if (markDirty) {
                    markThemeDirty(id, now)
                }
            }
            Result.success(Unit)
        }
    }

    fun getActiveThemeId(): ThemeId =
        getSyncState(KEY_ACTIVE_THEME_ID)?.takeIf { it.isNotBlank() }?.let(::ThemeId)
            ?: ThemeId.CATPPUCCIN_MOCHA

    fun setActiveThemeId(id: ThemeId) {
        setSyncState(KEY_ACTIVE_THEME_ID, id.value)
    }

    fun resolveActiveTheme(): SketchifyThemeDefinition {
        val activeId = getActiveThemeId()
        BuiltInThemes.byId(activeId)?.let { return it }
        val custom = getCustomTheme(activeId)
        return if (custom != null && custom.deletedAtEpochMs == null) {
            custom
        } else {
            BuiltInThemes.CatppuccinMocha
        }
    }

    private fun isDescendant(candidateAncestor: NoteId, startNode: NoteId): Boolean {
        val visited = mutableSetOf<String>()
        var current: String? = startNode.value
        while (current != null && visited.add(current)) {
            if (current == candidateAncestor.value) return true
            current = queries.selectParentId(current).executeAsOneOrNull()?.parent_note_id
        }
        return false
    }

    private fun collectSubtreeIds(rootId: NoteId): List<NoteId> {
        if (queries.selectNoteById(rootId.value).executeAsOneOrNull() == null) {
            return emptyList()
        }
        val result = mutableListOf<NoteId>()
        val visited = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        queue.addLast(rootId.value)
        visited.add(rootId.value)

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            result.add(NoteId(current))
            for (childId in queries.selectChildIds(current).executeAsList()) {
                if (visited.add(childId)) {
                    queue.addLast(childId)
                }
            }
        }
        return result
    }

    private fun rebuildLinks(note: Note) {
        queries.deleteLinksForSource(note.id.value)
        for (block in note.blocks) {
            val rawText = when (block) {
                is HeadingBlock -> block.text
                is TextBlock -> block.text
                is ImageBlock -> block.caption.orEmpty()
                is CodeBlock, is InkCanvasBlock -> ""
            }
            if (rawText.isEmpty()) continue
            val snippet = rawText.trim().take(MAX_SNIPPET_LENGTH)
            for (link in InlineMarkupParser.extractLinks(rawText)) {
                queries.insertNoteLink(
                    source_note_id = note.id.value,
                    target_note_id = link.targetNoteId.value,
                    target_section_id = link.targetSectionId?.value,
                    snippet = snippet,
                )
            }
        }
    }

    private fun rebuildFts(note: Note) {
        queries.deleteFtsForNote(note.id.value)
        if (note.deletedAtEpochMs != null) return

        val preamble = StringBuilder()
        var currentSectionId: String? = null
        var currentSectionTitle = note.title
        val currentBody = StringBuilder()

        fun flushSection() {
            val sectionId = currentSectionId ?: return
            queries.insertFtsEntry(
                note_id = note.id.value,
                section_id = sectionId,
                title = currentSectionTitle,
                body = currentBody.toString().trim(),
            )
            currentBody.clear()
        }

        for (block in note.blocks) {
            when (block) {
                is HeadingBlock -> {
                    flushSection()
                    currentSectionId = block.id.value
                    currentSectionTitle = "${note.title} › ${block.text}"
                }
                is TextBlock -> appendText(if (currentSectionId == null) preamble else currentBody, block.text)
                is CodeBlock -> appendText(if (currentSectionId == null) preamble else currentBody, block.code)
                is ImageBlock -> block.caption?.let {
                    appendText(if (currentSectionId == null) preamble else currentBody, it)
                }
                is InkCanvasBlock -> Unit
            }
        }
        flushSection()

        queries.insertFtsEntry(
            note_id = note.id.value,
            section_id = "",
            title = note.title,
            body = preamble.toString().trim(),
        )
    }

    private fun appendText(target: StringBuilder, text: String) {
        if (text.isBlank()) return
        if (target.isNotEmpty()) target.append('\n')
        target.append(text)
    }

    private fun markNoteDirty(id: NoteId, timestamp: Long = clock()) {
        queries.upsertSyncDirty(
            entity_type = ENTITY_TYPE_NOTE,
            entity_id = id.value,
            updated_at = timestamp,
        )
    }

    private fun markThemeDirty(id: ThemeId, timestamp: Long = clock()) {
        queries.upsertSyncDirty(
            entity_type = ENTITY_TYPE_THEME,
            entity_id = id.value,
            updated_at = timestamp,
        )
    }

    private fun toDomainTheme(
        id: String,
        name: String,
        isDark: Long,
        paletteJson: String,
        updatedAt: Long,
        deletedAt: Long?,
    ): SketchifyThemeDefinition = SketchifyThemeDefinition(
        id = ThemeId(id),
        name = name,
        isDark = isDark != 0L,
        palette = SketchifyJson.decodeFromString<ThemePalette>(paletteJson),
        isBuiltIn = false,
        updatedAtEpochMs = updatedAt,
        deletedAtEpochMs = deletedAt,
    )

    private fun toDomainNote(
        id: String,
        parentNoteId: String?,
        title: String,
        sortOrder: Double,
        blocksJson: String,
        createdAt: Long,
        updatedAt: Long,
        deletedAt: Long?,
    ): Note = Note(
        id = NoteId(id),
        parentNoteId = parentNoteId?.let(::NoteId),
        title = title,
        sortOrder = sortOrder,
        blocks = SketchifyJson.decodeFromString<List<Block>>(blocksJson),
        createdAtEpochMs = createdAt,
        updatedAtEpochMs = updatedAt,
        deletedAtEpochMs = deletedAt,
    )

    companion object {
        const val KEY_ACTIVE_THEME_ID = "ui.activeThemeId"
        private const val ENTITY_TYPE_NOTE = "note"
        private const val ENTITY_TYPE_THEME = "theme"
        private const val MAX_SNIPPET_LENGTH = 160

        internal fun sanitizeFtsQuery(raw: String): String? {
            val tokens = mutableListOf<String>()
            val current = StringBuilder()
            for (ch in raw) {
                if (ch.isLetterOrDigit() || ch == '_') {
                    current.append(ch)
                } else if (current.isNotEmpty()) {
                    tokens.add(current.toString())
                    current.clear()
                }
            }
            if (current.isNotEmpty()) {
                tokens.add(current.toString())
            }
            if (tokens.isEmpty()) return null
            return tokens.joinToString(separator = " ") { token -> "\"$token\"*" }
        }
    }
}

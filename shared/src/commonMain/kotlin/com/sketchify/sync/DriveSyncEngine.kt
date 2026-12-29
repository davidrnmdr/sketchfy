package com.sketchify.sync

import com.sketchify.data.ImageAssetStore
import com.sketchify.data.InkCanvasStore
import com.sketchify.data.NoteRepository
import com.sketchify.data.SyncDirtyEntry
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.ImageId
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.SketchifyJson
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.ThemeId
import kotlinx.serialization.SerializationException

class DriveSyncEngine(
    private val repo: NoteRepository,
    private val inkStore: InkCanvasStore,
    private val imageStore: ImageAssetStore,
    private val transport: DriveTransport,
    private val tokens: TokenStore,
) {
    suspend fun syncNow(): SyncResult {
        val initialTokens = tokens.load() ?: return SyncResult.AuthRequired
        if (initialTokens.accessToken.isBlank() && initialTokens.refreshToken.isBlank()) {
            return SyncResult.AuthRequired
        }

        val session = AuthSession(initialTokens)
        return try {
            val folders = ensureFolders(session)
            val pullOutcome = pullRemoteChanges(session, folders)
            val pushed = pushDirtyEntries(session, folders)
            SyncResult.Success(
                pushed = pushed,
                pulled = pullOutcome.pulled,
                conflicts = pullOutcome.conflicts,
            )
        } catch (_: DriveTransportException.Unauthorized) {
            SyncResult.AuthRequired
        } catch (e: DriveTransportException.NotFound) {
            clearCachedFolderIds()
            SyncResult.NetworkError(e.message ?: "Google Drive resource not found")
        } catch (e: DriveTransportException.Network) {
            SyncResult.NetworkError(e.message ?: "Google Drive network error")
        }
    }

    private inner class AuthSession(var current: OAuthTokens) {
        suspend fun <T> execute(call: suspend (accessToken: String) -> T): T {
            if (current.accessToken.isBlank()) {
                refresh()
            }
            return try {
                call(current.accessToken)
            } catch (_: DriveTransportException.Unauthorized) {
                refresh()
                call(current.accessToken)
            }
        }

        private suspend fun refresh() {
            if (current.refreshToken.isBlank()) {
                throw DriveTransportException.Unauthorized("Missing refresh token")
            }
            val refreshed = transport.refreshAccessToken(current.refreshToken)
            val merged = refreshed.copy(
                refreshToken = refreshed.refreshToken.ifBlank { current.refreshToken },
            )
            tokens.save(merged)
            current = merged
        }
    }

    private data class DriveFolders(
        val rootId: String,
        val notesId: String,
        val inkId: String,
        val imagesId: String,
        val conflictsId: String,
        val themesId: String,
    )

    private data class PullOutcome(
        val pulled: Int,
        val conflicts: Int,
    )

    private sealed interface PendingRemoteOp {
        class UpsertInk(val file: DriveFileMetadata, val canvas: InkCanvasData) : PendingRemoteOp
        class UpsertImage(val file: DriveFileMetadata, val imageId: ImageId, val ext: String, val bytes: ByteArray) : PendingRemoteOp
        class UpsertTheme(val file: DriveFileMetadata, val theme: SketchifyThemeDefinition) : PendingRemoteOp
        class UpsertNote(val file: DriveFileMetadata, val note: Note) : PendingRemoteOp
        class Remove(val fileId: String, val entityType: String, val entityId: String) : PendingRemoteOp
    }

    private suspend fun ensureFolders(session: AuthSession): DriveFolders {
        val rootId = ensureCachedFolder(session, KEY_FOLDER_ROOT, FOLDER_ROOT, parentId = null)
        val notesId = ensureCachedFolder(session, KEY_FOLDER_NOTES, FOLDER_NOTES, parentId = rootId)
        val inkId = ensureCachedFolder(session, KEY_FOLDER_INK, FOLDER_INK, parentId = rootId)
        val imagesId = ensureCachedFolder(session, KEY_FOLDER_IMAGES, FOLDER_IMAGES, parentId = rootId)
        val conflictsId = ensureCachedFolder(session, KEY_FOLDER_CONFLICTS, FOLDER_CONFLICTS, parentId = rootId)
        val themesId = ensureCachedFolder(session, KEY_FOLDER_THEMES, FOLDER_THEMES, parentId = rootId)
        return DriveFolders(rootId, notesId, inkId, imagesId, conflictsId, themesId)
    }

    private suspend fun ensureCachedFolder(
        session: AuthSession,
        stateKey: String,
        name: String,
        parentId: String?,
    ): String {
        repo.getSyncState(stateKey)?.let { return it }
        val folderId = session.execute { token -> transport.ensureFolder(token, name, parentId) }
        repo.setSyncState(stateKey, folderId)
        return folderId
    }

    private suspend fun pullRemoteChanges(session: AuthSession, folders: DriveFolders): PullOutcome {
        val savedToken = repo.getSyncState(KEY_START_PAGE_TOKEN)
        return if (savedToken == null) {
            pullInitialBootstrap(session, folders)
        } else {
            pullIncrementalChanges(session, folders, savedToken)
        }
    }

    private suspend fun pullInitialBootstrap(session: AuthSession, folders: DriveFolders): PullOutcome {
        val startToken = session.execute { token -> transport.getStartPageToken(token) }
        val inkFiles = session.execute { token -> transport.listFiles(token, folders.inkId) }.filterNot { it.trashed }
        val imageFiles = session.execute { token -> transport.listFiles(token, folders.imagesId) }.filterNot { it.trashed }
        val themeFiles = session.execute { token -> transport.listFiles(token, folders.themesId) }.filterNot { it.trashed }
        val noteFiles = session.execute { token -> transport.listFiles(token, folders.notesId) }.filterNot { it.trashed }

        val pending = mutableListOf<PendingRemoteOp>()
        for (file in inkFiles) {
            fetchUpsertOp(session, folders, file)?.let(pending::add)
        }
        for (file in imageFiles) {
            fetchUpsertOp(session, folders, file)?.let(pending::add)
        }
        for (file in themeFiles) {
            fetchUpsertOp(session, folders, file)?.let(pending::add)
        }
        for (file in noteFiles) {
            fetchUpsertOp(session, folders, file)?.let(pending::add)
        }

        val outcome = applyPendingOps(pending)
        repo.setSyncState(KEY_START_PAGE_TOKEN, startToken)
        return outcome
    }

    private suspend fun pullIncrementalChanges(
        session: AuthSession,
        folders: DriveFolders,
        startPageToken: String,
    ): PullOutcome {
        val latestByFileId = linkedMapOf<String, DriveChange>()
        var cursor: String? = startPageToken
        var nextStartToken: String? = null

        while (cursor != null) {
            val pageToken = cursor
            val page = session.execute { token -> transport.listChanges(token, pageToken) }
            for (change in page.changes) {
                latestByFileId[change.fileId] = change
            }
            if (page.newStartPageToken != null) {
                nextStartToken = page.newStartPageToken
            }
            cursor = page.nextPageToken
        }

        val assetOps = mutableListOf<PendingRemoteOp>()
        val noteOps = mutableListOf<PendingRemoteOp>()
        val removalOps = mutableListOf<PendingRemoteOp>()

        for (change in latestByFileId.values) {
            val file = change.file
            if (change.removed || file?.trashed == true) {
                resolveRemovedEntity(change, folders)?.let(removalOps::add)
                continue
            }
            if (file == null) continue
            val op = fetchUpsertOp(session, folders, file) ?: continue
            if (op is PendingRemoteOp.UpsertNote) {
                noteOps.add(op)
            } else {
                assetOps.add(op)
            }
        }

        val outcome = applyPendingOps(removalOps + assetOps + noteOps)
        if (nextStartToken != null) {
            repo.setSyncState(KEY_START_PAGE_TOKEN, nextStartToken)
        }
        return outcome
    }

    private suspend fun fetchUpsertOp(
        session: AuthSession,
        folders: DriveFolders,
        file: DriveFileMetadata,
    ): PendingRemoteOp? = when (file.parentId) {
        folders.inkId -> {
            if (!file.name.endsWith(".json")) return null
            val bytes = downloadOrNull(session, file.fileId) ?: return null
            val canvas = decodeOrNull<InkCanvasData>(bytes) ?: return null
            PendingRemoteOp.UpsertInk(file, canvas)
        }
        folders.imagesId -> {
            val parsed = parseImageFileName(file.name) ?: return null
            val bytes = downloadOrNull(session, file.fileId) ?: return null
            PendingRemoteOp.UpsertImage(file, parsed.first, parsed.second, bytes)
        }
        folders.themesId -> {
            if (!file.name.endsWith(".json")) return null
            val bytes = downloadOrNull(session, file.fileId) ?: return null
            val theme = decodeOrNull<SketchifyThemeDefinition>(bytes) ?: return null
            if (theme.id.value.isBlank() || BuiltInThemes.isBuiltInId(theme.id) || theme.name.isBlank()) {
                return null
            }
            PendingRemoteOp.UpsertTheme(file, theme.copy(name = theme.name.trim(), isBuiltIn = false))
        }
        folders.notesId -> {
            if (!file.name.endsWith(".json")) return null
            val bytes = downloadOrNull(session, file.fileId) ?: return null
            val note = decodeOrNull<Note>(bytes) ?: return null
            PendingRemoteOp.UpsertNote(file, note)
        }
        else -> null
    }

    private inline fun <reified T> decodeOrNull(bytes: ByteArray): T? = try {
        SketchifyJson.decodeFromString<T>(bytes.decodeToString())
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private suspend fun downloadOrNull(session: AuthSession, fileId: String): ByteArray? = try {
        session.execute { token -> transport.downloadFile(token, fileId) }
    } catch (_: DriveTransportException.NotFound) {
        null
    }

    private fun resolveRemovedEntity(change: DriveChange, folders: DriveFolders): PendingRemoteOp.Remove? {
        val file = change.file
        if (file != null) {
            val parsed = when (file.parentId) {
                folders.notesId -> file.name.removeSuffixIfPresent(".json")?.let { ENTITY_TYPE_NOTE to it }
                folders.inkId -> file.name.removeSuffixIfPresent(".json")?.let { ENTITY_TYPE_INK to it }
                folders.imagesId -> parseImageFileName(file.name)?.let { (id, ext) ->
                    ENTITY_TYPE_IMAGE to "${id.value}.$ext"
                }
                folders.themesId -> file.name.removeSuffixIfPresent(".json")?.let { ENTITY_TYPE_THEME to it }
                else -> null
            }
            if (parsed != null) {
                return PendingRemoteOp.Remove(change.fileId, parsed.first, parsed.second)
            }
        }
        val cached = repo.getSyncState(fileIdKey(change.fileId)) ?: return null
        val sep = cached.indexOf(':')
        if (sep <= 0 || sep == cached.lastIndex) return null
        return PendingRemoteOp.Remove(
            fileId = change.fileId,
            entityType = cached.substring(0, sep),
            entityId = cached.substring(sep + 1),
        )
    }

    private fun applyPendingOps(ops: List<PendingRemoteOp>): PullOutcome {
        var pulled = 0
        var conflicts = 0
        val pendingDirtyByKey = repo.listDirtyEntries().associateBy { it.entityType to it.entityId }

        for (op in ops) {
            when (op) {
                is PendingRemoteOp.UpsertInk -> {
                    if (applyPulledInk(op.file, op.canvas, pendingDirtyByKey)) {
                        pulled++
                    }
                }
                is PendingRemoteOp.UpsertImage -> {
                    if (applyPulledImage(op.file, op.imageId, op.ext, op.bytes, pendingDirtyByKey)) {
                        pulled++
                    }
                }
                is PendingRemoteOp.UpsertTheme -> {
                    if (applyPulledTheme(op.file, op.theme, pendingDirtyByKey)) {
                        pulled++
                    }
                }
                is PendingRemoteOp.UpsertNote -> {
                    val result = applyPulledNote(op.file, op.note, pendingDirtyByKey)
                    if (result.applied) pulled++
                    if (result.hadConflict) conflicts++
                }
                is PendingRemoteOp.Remove -> {
                    if (applyRemoval(op, pendingDirtyByKey)) {
                        pulled++
                    }
                }
            }
        }

        return PullOutcome(pulled = pulled, conflicts = conflicts)
    }

    private data class NoteApplyResult(val applied: Boolean, val hadConflict: Boolean)

    private fun applyPulledNote(
        file: DriveFileMetadata,
        remote: Note,
        pendingDirtyByKey: Map<Pair<String, String>, SyncDirtyEntry>,
    ): NoteApplyResult {
        cacheFileMapping(ENTITY_TYPE_NOTE, remote.id.value, file.fileId)
        val local = repo.getNote(remote.id)
        if (local == null) {
            val pendingTombstone = pendingDirtyByKey[ENTITY_TYPE_NOTE to remote.id.value]
            if (pendingTombstone != null && pendingTombstone.updatedAtEpochMs >= remote.updatedAtEpochMs) {
                return NoteApplyResult(applied = false, hadConflict = false)
            }
            repo.saveNote(remote, markDirty = false)
            setEntityLastSyncedAt(ENTITY_TYPE_NOTE, remote.id.value, remote.updatedAtEpochMs)
            clearPendingDirty(ENTITY_TYPE_NOTE, remote.id.value, pendingDirtyByKey)
            return NoteApplyResult(applied = true, hadConflict = false)
        }
        if (local == remote) {
            setEntityLastSyncedAt(ENTITY_TYPE_NOTE, remote.id.value, remote.updatedAtEpochMs)
            clearPendingDirty(ENTITY_TYPE_NOTE, remote.id.value, pendingDirtyByKey)
            return NoteApplyResult(applied = false, hadConflict = false)
        }

        val lastSyncedAtMs = getEntityLastSyncedAt(ENTITY_TYPE_NOTE, remote.id.value)
        val outcome = NoteConflictMerger.merge(
            local = local,
            remote = remote,
            lastSyncedAtMs = lastSyncedAtMs,
        )
        val changedLocally = outcome.merged != local
        val needsPushBack = outcome.merged != remote
        if (changedLocally) {
            repo.saveNote(outcome.merged, markDirty = needsPushBack)
        } else if (needsPushBack && (ENTITY_TYPE_NOTE to remote.id.value) !in pendingDirtyByKey) {
            repo.markEntityDirty(ENTITY_TYPE_NOTE, remote.id.value)
        }
        if (!needsPushBack) {
            setEntityLastSyncedAt(ENTITY_TYPE_NOTE, remote.id.value, outcome.merged.updatedAtEpochMs)
            clearPendingDirty(ENTITY_TYPE_NOTE, remote.id.value, pendingDirtyByKey)
        }
        return NoteApplyResult(applied = changedLocally, hadConflict = outcome.hadConflictCopy)
    }

    private fun applyPulledInk(
        file: DriveFileMetadata,
        remote: InkCanvasData,
        pendingDirtyByKey: Map<Pair<String, String>, SyncDirtyEntry>,
    ): Boolean {
        val local = try {
            inkStore.load(remote.canvasId)
        } catch (_: IllegalArgumentException) {
            return false
        }
        if (local == null) {
            val pendingTombstone = pendingDirtyByKey[ENTITY_TYPE_INK to remote.canvasId.value]
            if (pendingTombstone != null && pendingTombstone.updatedAtEpochMs >= remote.updatedAtEpochMs) {
                cacheFileMapping(ENTITY_TYPE_INK, remote.canvasId.value, file.fileId)
                return false
            }
            try {
                inkStore.save(remote, markDirty = false)
            } catch (_: IllegalArgumentException) {
                return false
            }
            cacheFileMapping(ENTITY_TYPE_INK, remote.canvasId.value, file.fileId)
            setEntityLastSyncedAt(ENTITY_TYPE_INK, remote.canvasId.value, remote.updatedAtEpochMs)
            clearPendingDirty(ENTITY_TYPE_INK, remote.canvasId.value, pendingDirtyByKey)
            return true
        }
        cacheFileMapping(ENTITY_TYPE_INK, remote.canvasId.value, file.fileId)
        if (local == remote) {
            setEntityLastSyncedAt(ENTITY_TYPE_INK, remote.canvasId.value, remote.updatedAtEpochMs)
            clearPendingDirty(ENTITY_TYPE_INK, remote.canvasId.value, pendingDirtyByKey)
            return false
        }

        val lastSyncedAtMs = getEntityLastSyncedAt(ENTITY_TYPE_INK, remote.canvasId.value)
        val merged = mergeInkCanvas(local, remote, lastSyncedAtMs)
        val changedLocally = merged != local
        val needsPushBack = merged != remote
        if (changedLocally) {
            try {
                inkStore.save(merged, markDirty = false)
            } catch (_: IllegalArgumentException) {
                return false
            }
        }
        if (needsPushBack) {
            if (changedLocally || (ENTITY_TYPE_INK to remote.canvasId.value) !in pendingDirtyByKey) {
                repo.markEntityDirty(ENTITY_TYPE_INK, remote.canvasId.value)
            }
        } else {
            setEntityLastSyncedAt(ENTITY_TYPE_INK, remote.canvasId.value, merged.updatedAtEpochMs)
            clearPendingDirty(ENTITY_TYPE_INK, remote.canvasId.value, pendingDirtyByKey)
        }
        return changedLocally
    }

    private fun mergeInkCanvas(
        local: InkCanvasData,
        remote: InkCanvasData,
        lastSyncedAtMs: Long,
    ): InkCanvasData {
        val localChanged = local.updatedAtEpochMs > lastSyncedAtMs
        val remoteChanged = remote.updatedAtEpochMs > lastSyncedAtMs
        if (!localChanged) return remote
        if (!remoteChanged) return local

        val (primary, secondary) = if (remote.updatedAtEpochMs >= local.updatedAtEpochMs) {
            remote to local
        } else {
            local to remote
        }
        val seenIds = primary.strokes.mapTo(HashSet()) { it.id }
        val combinedStrokes = primary.strokes + secondary.strokes.filter { it.id !in seenIds }
        return primary.copy(
            strokes = combinedStrokes,
            updatedAtEpochMs = maxOf(local.updatedAtEpochMs, remote.updatedAtEpochMs),
        )
    }

    private fun applyPulledImage(
        file: DriveFileMetadata,
        imageId: ImageId,
        ext: String,
        bytes: ByteArray,
        pendingDirtyByKey: Map<Pair<String, String>, SyncDirtyEntry>,
    ): Boolean {
        val entityKey = "${imageId.value}.$ext"
        val existing = try {
            imageStore.loadBytes(imageId, ext)
        } catch (_: IllegalArgumentException) {
            return false
        }
        if (existing != null && existing.contentEquals(bytes)) {
            cacheFileMapping(ENTITY_TYPE_IMAGE, entityKey, file.fileId)
            clearPendingDirty(ENTITY_TYPE_IMAGE, entityKey, pendingDirtyByKey)
            return false
        }
        try {
            imageStore.save(imageId, ext, bytes, markDirty = false)
        } catch (_: IllegalArgumentException) {
            return false
        }
        cacheFileMapping(ENTITY_TYPE_IMAGE, entityKey, file.fileId)
        clearPendingDirty(ENTITY_TYPE_IMAGE, entityKey, pendingDirtyByKey)
        return true
    }

    private fun applyPulledTheme(
        file: DriveFileMetadata,
        remote: SketchifyThemeDefinition,
        pendingDirtyByKey: Map<Pair<String, String>, SyncDirtyEntry>,
    ): Boolean {
        cacheFileMapping(ENTITY_TYPE_THEME, remote.id.value, file.fileId)
        val local = repo.getCustomTheme(remote.id)
        if (local == null) {
            val pendingTombstone = pendingDirtyByKey[ENTITY_TYPE_THEME to remote.id.value]
            if (pendingTombstone != null && pendingTombstone.updatedAtEpochMs >= remote.updatedAtEpochMs) {
                return false
            }
            repo.saveCustomTheme(remote, markDirty = false)
            setEntityLastSyncedAt(ENTITY_TYPE_THEME, remote.id.value, remote.updatedAtEpochMs)
            clearPendingDirty(ENTITY_TYPE_THEME, remote.id.value, pendingDirtyByKey)
            return true
        }
        if (local == remote) {
            setEntityLastSyncedAt(ENTITY_TYPE_THEME, remote.id.value, remote.updatedAtEpochMs)
            clearPendingDirty(ENTITY_TYPE_THEME, remote.id.value, pendingDirtyByKey)
            return false
        }

        val lastSyncedAtMs = getEntityLastSyncedAt(ENTITY_TYPE_THEME, remote.id.value)
        val localChanged = local.updatedAtEpochMs > lastSyncedAtMs
        val remoteWins = if (!localChanged) {
            remote.updatedAtEpochMs >= local.updatedAtEpochMs
        } else {
            remote.updatedAtEpochMs > local.updatedAtEpochMs
        }
        if (remoteWins) {
            repo.saveCustomTheme(remote, markDirty = false)
            setEntityLastSyncedAt(ENTITY_TYPE_THEME, remote.id.value, remote.updatedAtEpochMs)
            clearPendingDirty(ENTITY_TYPE_THEME, remote.id.value, pendingDirtyByKey)
            return true
        }
        if ((ENTITY_TYPE_THEME to remote.id.value) !in pendingDirtyByKey) {
            repo.markEntityDirty(ENTITY_TYPE_THEME, remote.id.value)
        }
        return false
    }

    private fun applyRemoval(
        op: PendingRemoteOp.Remove,
        pendingDirtyByKey: Map<Pair<String, String>, SyncDirtyEntry>,
    ): Boolean {
        val currentFileId = repo.getSyncState(entityFileKey(op.entityType, op.entityId))
        if (currentFileId != null && currentFileId != op.fileId) {
            repo.deleteSyncState(fileIdKey(op.fileId))
            return false
        }
        clearFileMapping(op.entityType, op.entityId, op.fileId)
        val hasPendingDirty = (op.entityType to op.entityId) in pendingDirtyByKey
        return when (op.entityType) {
            ENTITY_TYPE_NOTE -> {
                val noteId = NoteId(op.entityId)
                val local = repo.getNote(noteId)
                repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_NOTE, op.entityId))
                if (local == null) {
                    clearPendingDirty(ENTITY_TYPE_NOTE, op.entityId, pendingDirtyByKey)
                    false
                } else if (hasPendingDirty) {
                    // Preserve unsynced local edits; push phase will re-create the remote file.
                    false
                } else {
                    repo.purgeNote(noteId, markDirty = false)
                    true
                }
            }
            ENTITY_TYPE_INK -> {
                val canvasId = CanvasId(op.entityId)
                val local = try {
                    inkStore.load(canvasId)
                } catch (_: IllegalArgumentException) {
                    return false
                }
                repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_INK, op.entityId))
                if (local == null) {
                    clearPendingDirty(ENTITY_TYPE_INK, op.entityId, pendingDirtyByKey)
                    false
                } else if (hasPendingDirty) {
                    false
                } else {
                    try {
                        inkStore.delete(canvasId)
                    } catch (_: IllegalArgumentException) {
                        return false
                    }
                    true
                }
            }
            ENTITY_TYPE_IMAGE -> {
                val parsed = parseImageFileName(op.entityId) ?: return false
                val existsLocally = try {
                    imageStore.loadBytes(parsed.first, parsed.second) != null
                } catch (_: IllegalArgumentException) {
                    false
                }
                if (!existsLocally) {
                    clearPendingDirty(ENTITY_TYPE_IMAGE, op.entityId, pendingDirtyByKey)
                }
                false
            }
            ENTITY_TYPE_THEME -> {
                val themeId = ThemeId(op.entityId)
                if (BuiltInThemes.isBuiltInId(themeId)) return false
                val local = repo.getCustomTheme(themeId)
                repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_THEME, op.entityId))
                if (local == null) {
                    clearPendingDirty(ENTITY_TYPE_THEME, op.entityId, pendingDirtyByKey)
                    false
                } else if (hasPendingDirty) {
                    // Preserve unsynced local edits; push phase will re-create the remote file.
                    false
                } else if (local.deletedAtEpochMs != null) {
                    false
                } else {
                    repo.softDeleteCustomTheme(themeId, markDirty = false)
                    true
                }
            }
            else -> false
        }
    }

    private fun clearPendingDirty(
        entityType: String,
        entityId: String,
        pendingDirtyByKey: Map<Pair<String, String>, SyncDirtyEntry>,
    ) {
        val dirty = pendingDirtyByKey[entityType to entityId] ?: return
        repo.clearDirtyEntryIfUnchanged(dirty.entityType, dirty.entityId, dirty.updatedAtEpochMs)
    }

    private suspend fun pushDirtyEntries(session: AuthSession, folders: DriveFolders): Int {
        var pushed = 0
        for (entry in repo.listDirtyEntries()) {
            if (pushDirtyEntry(session, folders, entry)) {
                pushed++
            }
        }
        return pushed
    }

    private suspend fun pushDirtyEntry(
        session: AuthSession,
        folders: DriveFolders,
        entry: SyncDirtyEntry,
    ): Boolean = when (entry.entityType) {
        ENTITY_TYPE_NOTE -> pushNoteEntry(session, folders, entry)
        ENTITY_TYPE_INK -> pushInkEntry(session, folders, entry)
        ENTITY_TYPE_IMAGE -> pushImageEntry(session, folders, entry)
        ENTITY_TYPE_THEME -> pushThemeEntry(session, folders, entry)
        else -> false
    }

    private suspend fun pushNoteEntry(
        session: AuthSession,
        folders: DriveFolders,
        entry: SyncDirtyEntry,
    ): Boolean {
        val noteId = NoteId(entry.entityId)
        val note = repo.getNote(noteId)
        val existingFileId = repo.getSyncState(entityFileKey(ENTITY_TYPE_NOTE, entry.entityId))
        if (note == null) {
            val deleted = deleteRemoteIfKnown(session, ENTITY_TYPE_NOTE, entry.entityId, existingFileId)
            repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_NOTE, entry.entityId))
            repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
            return deleted
        }

        val bytes = SketchifyJson.encodeToString(Note.serializer(), note).encodeToByteArray()
        val uploaded = uploadWithStaleIdRecovery(
            session = session,
            entityType = ENTITY_TYPE_NOTE,
            entityId = entry.entityId,
            parentId = folders.notesId,
            name = "${note.id.value}.json",
            mimeType = MIME_JSON,
            bytes = bytes,
            existingFileId = existingFileId,
        )
        cacheFileMapping(ENTITY_TYPE_NOTE, entry.entityId, uploaded.fileId)
        setEntityLastSyncedAt(ENTITY_TYPE_NOTE, entry.entityId, note.updatedAtEpochMs)
        repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
        return true
    }

    private suspend fun pushInkEntry(
        session: AuthSession,
        folders: DriveFolders,
        entry: SyncDirtyEntry,
    ): Boolean {
        val canvasId = CanvasId(entry.entityId)
        val canvas = inkStore.load(canvasId)
        val existingFileId = repo.getSyncState(entityFileKey(ENTITY_TYPE_INK, entry.entityId))
        if (canvas == null) {
            val deleted = deleteRemoteIfKnown(session, ENTITY_TYPE_INK, entry.entityId, existingFileId)
            repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_INK, entry.entityId))
            repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
            return deleted
        }

        val bytes = SketchifyJson.encodeToString(InkCanvasData.serializer(), canvas).encodeToByteArray()
        val uploaded = uploadWithStaleIdRecovery(
            session = session,
            entityType = ENTITY_TYPE_INK,
            entityId = entry.entityId,
            parentId = folders.inkId,
            name = "${canvas.canvasId.value}.json",
            mimeType = MIME_JSON,
            bytes = bytes,
            existingFileId = existingFileId,
        )
        cacheFileMapping(ENTITY_TYPE_INK, entry.entityId, uploaded.fileId)
        setEntityLastSyncedAt(ENTITY_TYPE_INK, entry.entityId, canvas.updatedAtEpochMs)
        repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
        return true
    }

    private suspend fun pushImageEntry(
        session: AuthSession,
        folders: DriveFolders,
        entry: SyncDirtyEntry,
    ): Boolean {
        val parsed = parseImageFileName(entry.entityId) ?: run {
            repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
            return false
        }
        val (imageId, ext) = parsed
        val bytes = imageStore.loadBytes(imageId, ext)
        val existingFileId = repo.getSyncState(entityFileKey(ENTITY_TYPE_IMAGE, entry.entityId))
        if (bytes == null) {
            val deleted = deleteRemoteIfKnown(session, ENTITY_TYPE_IMAGE, entry.entityId, existingFileId)
            repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
            return deleted
        }

        val uploaded = uploadWithStaleIdRecovery(
            session = session,
            entityType = ENTITY_TYPE_IMAGE,
            entityId = entry.entityId,
            parentId = folders.imagesId,
            name = "${imageId.value}.$ext",
            mimeType = imageMimeTypeForExt(ext),
            bytes = bytes,
            existingFileId = existingFileId,
        )
        cacheFileMapping(ENTITY_TYPE_IMAGE, entry.entityId, uploaded.fileId)
        repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
        return true
    }

    private suspend fun pushThemeEntry(
        session: AuthSession,
        folders: DriveFolders,
        entry: SyncDirtyEntry,
    ): Boolean {
        val themeId = ThemeId(entry.entityId)
        if (BuiltInThemes.isBuiltInId(themeId)) {
            repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
            return false
        }
        val theme = repo.getCustomTheme(themeId)
        val existingFileId = repo.getSyncState(entityFileKey(ENTITY_TYPE_THEME, entry.entityId))
        if (theme == null) {
            val deleted = deleteRemoteIfKnown(session, ENTITY_TYPE_THEME, entry.entityId, existingFileId)
            repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_THEME, entry.entityId))
            repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
            return deleted
        }

        val bytes = SketchifyJson.encodeToString(SketchifyThemeDefinition.serializer(), theme).encodeToByteArray()
        val uploaded = uploadWithStaleIdRecovery(
            session = session,
            entityType = ENTITY_TYPE_THEME,
            entityId = entry.entityId,
            parentId = folders.themesId,
            name = "${theme.id.value}.json",
            mimeType = MIME_JSON,
            bytes = bytes,
            existingFileId = existingFileId,
        )
        cacheFileMapping(ENTITY_TYPE_THEME, entry.entityId, uploaded.fileId)
        setEntityLastSyncedAt(ENTITY_TYPE_THEME, entry.entityId, theme.updatedAtEpochMs)
        repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
        return true
    }

    private suspend fun uploadWithStaleIdRecovery(
        session: AuthSession,
        entityType: String,
        entityId: String,
        parentId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
        existingFileId: String?,
    ): DriveFileMetadata = try {
        session.execute { token ->
            transport.uploadFile(
                accessToken = token,
                parentId = parentId,
                name = name,
                mimeType = mimeType,
                bytes = bytes,
                existingFileId = existingFileId,
            )
        }
    } catch (e: DriveTransportException.NotFound) {
        if (existingFileId == null) throw e
        clearFileMapping(entityType, entityId, existingFileId)
        session.execute { token ->
            transport.uploadFile(
                accessToken = token,
                parentId = parentId,
                name = name,
                mimeType = mimeType,
                bytes = bytes,
                existingFileId = null,
            )
        }
    }

    private suspend fun deleteRemoteIfKnown(
        session: AuthSession,
        entityType: String,
        entityId: String,
        existingFileId: String?,
    ): Boolean {
        if (existingFileId == null) return false
        try {
            session.execute { token -> transport.deleteFile(token, existingFileId) }
        } catch (_: DriveTransportException.NotFound) {
            // Already absent on Drive
        }
        clearFileMapping(entityType, entityId, existingFileId)
        return true
    }

    private fun clearCachedFolderIds() {
        repo.deleteSyncState(KEY_FOLDER_ROOT)
        repo.deleteSyncState(KEY_FOLDER_NOTES)
        repo.deleteSyncState(KEY_FOLDER_INK)
        repo.deleteSyncState(KEY_FOLDER_IMAGES)
        repo.deleteSyncState(KEY_FOLDER_CONFLICTS)
        repo.deleteSyncState(KEY_FOLDER_THEMES)
    }

    private fun cacheFileMapping(entityType: String, entityId: String, fileId: String) {
        repo.setSyncState(entityFileKey(entityType, entityId), fileId)
        repo.setSyncState(fileIdKey(fileId), "$entityType:$entityId")
    }

    private fun clearFileMapping(entityType: String, entityId: String, fileId: String) {
        repo.deleteSyncState(entityFileKey(entityType, entityId))
        repo.deleteSyncState(fileIdKey(fileId))
    }

    private fun getEntityLastSyncedAt(entityType: String, entityId: String): Long =
        repo.getSyncState(lastSyncedKey(entityType, entityId))?.toLongOrNull() ?: 0L

    private fun setEntityLastSyncedAt(entityType: String, entityId: String, timestampMs: Long) {
        repo.setSyncState(lastSyncedKey(entityType, entityId), timestampMs.toString())
    }

    private fun entityFileKey(entityType: String, entityId: String): String =
        "drive.file.$entityType.$entityId"

    private fun fileIdKey(fileId: String): String =
        "drive.fileId.$fileId"

    private fun lastSyncedKey(entityType: String, entityId: String): String =
        "drive.lastSynced.$entityType.$entityId"

    private fun parseImageFileName(fileName: String): Pair<ImageId, String>? {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot == fileName.lastIndex) return null
        return ImageId(fileName.substring(0, dot)) to fileName.substring(dot + 1).lowercase()
    }

    private fun String.removeSuffixIfPresent(suffix: String): String? =
        if (endsWith(suffix) && length > suffix.length) removeSuffix(suffix) else null

    private fun imageMimeTypeForExt(ext: String): String = when (ext.lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "application/octet-stream"
    }

    companion object {
        const val ENTITY_TYPE_NOTE = "note"
        const val ENTITY_TYPE_INK = "ink"
        const val ENTITY_TYPE_IMAGE = "image"
        const val ENTITY_TYPE_THEME = "theme"

        const val KEY_START_PAGE_TOKEN = "drive.startPageToken"
        const val KEY_FOLDER_ROOT = "drive.folder.root"
        const val KEY_FOLDER_NOTES = "drive.folder.notes"
        const val KEY_FOLDER_INK = "drive.folder.ink"
        const val KEY_FOLDER_IMAGES = "drive.folder.images"
        const val KEY_FOLDER_CONFLICTS = "drive.folder.conflicts"
        const val KEY_FOLDER_THEMES = "drive.folder.themes"

        private const val FOLDER_ROOT = "Sketchify"
        private const val FOLDER_NOTES = "notes"
        private const val FOLDER_INK = "ink"
        private const val FOLDER_IMAGES = "images"
        private const val FOLDER_CONFLICTS = "conflicts"
        private const val FOLDER_THEMES = "themes"
        private const val MIME_JSON = "application/json"
    }
}

package com.sketchfy.sync

import com.sketchfy.data.ImageAssetStore
import com.sketchfy.data.InkCanvasStore
import com.sketchfy.data.NoteRepository
import com.sketchfy.data.SyncDirtyEntry
import com.sketchfy.domain.model.CanvasId
import com.sketchfy.domain.model.ImageId
import com.sketchfy.domain.model.InkCanvasData
import com.sketchfy.domain.model.Note
import com.sketchfy.domain.model.NoteId
import com.sketchfy.domain.model.SketchfyJson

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
    )

    private data class PullOutcome(
        val pulled: Int,
        val conflicts: Int,
    )

    private sealed interface PendingRemoteOp {
        class UpsertInk(val file: DriveFileMetadata, val canvas: InkCanvasData) : PendingRemoteOp
        class UpsertImage(val file: DriveFileMetadata, val imageId: ImageId, val ext: String, val bytes: ByteArray) : PendingRemoteOp
        class UpsertNote(val file: DriveFileMetadata, val note: Note) : PendingRemoteOp
        class Remove(val fileId: String, val entityType: String, val entityId: String) : PendingRemoteOp
    }

    private suspend fun ensureFolders(session: AuthSession): DriveFolders {
        val rootId = ensureCachedFolder(session, KEY_FOLDER_ROOT, FOLDER_ROOT, parentId = null)
        val notesId = ensureCachedFolder(session, KEY_FOLDER_NOTES, FOLDER_NOTES, parentId = rootId)
        val inkId = ensureCachedFolder(session, KEY_FOLDER_INK, FOLDER_INK, parentId = rootId)
        val imagesId = ensureCachedFolder(session, KEY_FOLDER_IMAGES, FOLDER_IMAGES, parentId = rootId)
        val conflictsId = ensureCachedFolder(session, KEY_FOLDER_CONFLICTS, FOLDER_CONFLICTS, parentId = rootId)
        return DriveFolders(rootId, notesId, inkId, imagesId, conflictsId)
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
        val noteFiles = session.execute { token -> transport.listFiles(token, folders.notesId) }.filterNot { it.trashed }

        val pending = mutableListOf<PendingRemoteOp>()
        for (file in inkFiles) {
            fetchUpsertOp(session, folders, file)?.let(pending::add)
        }
        for (file in imageFiles) {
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

        val outcome = applyPendingOps(assetOps + noteOps + removalOps)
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
            val canvas = SketchfyJson.decodeFromString<InkCanvasData>(bytes.decodeToString())
            PendingRemoteOp.UpsertInk(file, canvas)
        }
        folders.imagesId -> {
            val parsed = parseImageFileName(file.name) ?: return null
            val bytes = downloadOrNull(session, file.fileId) ?: return null
            PendingRemoteOp.UpsertImage(file, parsed.first, parsed.second, bytes)
        }
        folders.notesId -> {
            if (!file.name.endsWith(".json")) return null
            val bytes = downloadOrNull(session, file.fileId) ?: return null
            val note = SketchfyJson.decodeFromString<Note>(bytes.decodeToString())
            PendingRemoteOp.UpsertNote(file, note)
        }
        else -> null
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
                    if (applyPulledImage(op.file, op.imageId, op.ext, op.bytes)) {
                        pulled++
                    }
                }
                is PendingRemoteOp.UpsertNote -> {
                    val result = applyPulledNote(op.file, op.note, pendingDirtyByKey)
                    if (result.applied) pulled++
                    if (result.hadConflict) conflicts++
                }
                is PendingRemoteOp.Remove -> {
                    if (applyRemoval(op)) {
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
            return NoteApplyResult(applied = true, hadConflict = false)
        }
        if (local == remote) {
            setEntityLastSyncedAt(ENTITY_TYPE_NOTE, remote.id.value, remote.updatedAtEpochMs)
            return NoteApplyResult(applied = false, hadConflict = false)
        }

        val lastSyncedAtMs = getEntityLastSyncedAt(ENTITY_TYPE_NOTE, remote.id.value)
        val outcome = NoteConflictMerger.merge(
            local = local,
            remote = remote,
            lastSyncedAtMs = lastSyncedAtMs,
        )
        val needsPushBack = outcome.merged != remote
        repo.saveNote(outcome.merged, markDirty = needsPushBack)
        if (!needsPushBack) {
            setEntityLastSyncedAt(ENTITY_TYPE_NOTE, remote.id.value, outcome.merged.updatedAtEpochMs)
        }
        return NoteApplyResult(applied = true, hadConflict = outcome.hadConflictCopy)
    }

    private fun applyPulledInk(
        file: DriveFileMetadata,
        remote: InkCanvasData,
        pendingDirtyByKey: Map<Pair<String, String>, SyncDirtyEntry>,
    ): Boolean {
        cacheFileMapping(ENTITY_TYPE_INK, remote.canvasId.value, file.fileId)
        val local = inkStore.load(remote.canvasId)
        if (local == null) {
            val pendingTombstone = pendingDirtyByKey[ENTITY_TYPE_INK to remote.canvasId.value]
            if (pendingTombstone != null && pendingTombstone.updatedAtEpochMs >= remote.updatedAtEpochMs) {
                return false
            }
            inkStore.save(remote, markDirty = false)
            setEntityLastSyncedAt(ENTITY_TYPE_INK, remote.canvasId.value, remote.updatedAtEpochMs)
            return true
        }
        if (local == remote) {
            setEntityLastSyncedAt(ENTITY_TYPE_INK, remote.canvasId.value, remote.updatedAtEpochMs)
            return false
        }

        val lastSyncedAtMs = getEntityLastSyncedAt(ENTITY_TYPE_INK, remote.canvasId.value)
        val merged = mergeInkCanvas(local, remote, lastSyncedAtMs)
        val needsPushBack = merged != remote
        if (merged != local) {
            inkStore.save(merged, markDirty = false)
        }
        if (needsPushBack) {
            repo.markEntityDirty(ENTITY_TYPE_INK, remote.canvasId.value)
        } else {
            setEntityLastSyncedAt(ENTITY_TYPE_INK, remote.canvasId.value, merged.updatedAtEpochMs)
        }
        return merged != local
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
    ): Boolean {
        val entityKey = "${imageId.value}.$ext"
        cacheFileMapping(ENTITY_TYPE_IMAGE, entityKey, file.fileId)
        val existing = imageStore.loadBytes(imageId, ext)
        if (existing != null && existing.contentEquals(bytes)) {
            return false
        }
        imageStore.save(imageId, ext, bytes, markDirty = false)
        return true
    }

    private fun applyRemoval(op: PendingRemoteOp.Remove): Boolean {
        clearFileMapping(op.entityType, op.entityId, op.fileId)
        return when (op.entityType) {
            ENTITY_TYPE_NOTE -> {
                val noteId = NoteId(op.entityId)
                if (repo.getNote(noteId) == null) {
                    false
                } else {
                    repo.purgeNote(noteId, markDirty = false)
                    repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_NOTE, op.entityId))
                    true
                }
            }
            ENTITY_TYPE_INK -> {
                val canvasId = CanvasId(op.entityId)
                val existed = inkStore.load(canvasId) != null
                inkStore.delete(canvasId)
                repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_INK, op.entityId))
                existed
            }
            else -> false
        }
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
            deleteRemoteIfKnown(session, ENTITY_TYPE_NOTE, entry.entityId, existingFileId)
            repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_NOTE, entry.entityId))
            repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
            return true
        }

        val bytes = SketchfyJson.encodeToString(Note.serializer(), note).encodeToByteArray()
        val uploaded = session.execute { token ->
            transport.uploadFile(
                accessToken = token,
                parentId = folders.notesId,
                name = "${note.id.value}.json",
                mimeType = MIME_JSON,
                bytes = bytes,
                existingFileId = existingFileId,
            )
        }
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
            deleteRemoteIfKnown(session, ENTITY_TYPE_INK, entry.entityId, existingFileId)
            repo.deleteSyncState(lastSyncedKey(ENTITY_TYPE_INK, entry.entityId))
            repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
            return true
        }

        val bytes = SketchfyJson.encodeToString(InkCanvasData.serializer(), canvas).encodeToByteArray()
        val uploaded = session.execute { token ->
            transport.uploadFile(
                accessToken = token,
                parentId = folders.inkId,
                name = "${canvas.canvasId.value}.json",
                mimeType = MIME_JSON,
                bytes = bytes,
                existingFileId = existingFileId,
            )
        }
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
            deleteRemoteIfKnown(session, ENTITY_TYPE_IMAGE, entry.entityId, existingFileId)
            repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
            return true
        }

        val uploaded = session.execute { token ->
            transport.uploadFile(
                accessToken = token,
                parentId = folders.imagesId,
                name = "${imageId.value}.$ext",
                mimeType = imageMimeTypeForExt(ext),
                bytes = bytes,
                existingFileId = existingFileId,
            )
        }
        cacheFileMapping(ENTITY_TYPE_IMAGE, entry.entityId, uploaded.fileId)
        repo.clearDirtyEntryIfUnchanged(entry.entityType, entry.entityId, entry.updatedAtEpochMs)
        return true
    }

    private suspend fun deleteRemoteIfKnown(
        session: AuthSession,
        entityType: String,
        entityId: String,
        existingFileId: String?,
    ) {
        if (existingFileId == null) return
        try {
            session.execute { token -> transport.deleteFile(token, existingFileId) }
        } catch (_: DriveTransportException.NotFound) {
            // Already absent on Drive
        }
        clearFileMapping(entityType, entityId, existingFileId)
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

        const val KEY_START_PAGE_TOKEN = "drive.startPageToken"
        const val KEY_FOLDER_ROOT = "drive.folder.root"
        const val KEY_FOLDER_NOTES = "drive.folder.notes"
        const val KEY_FOLDER_INK = "drive.folder.ink"
        const val KEY_FOLDER_IMAGES = "drive.folder.images"
        const val KEY_FOLDER_CONFLICTS = "drive.folder.conflicts"

        private const val FOLDER_ROOT = "Sketchfy"
        private const val FOLDER_NOTES = "notes"
        private const val FOLDER_INK = "ink"
        private const val FOLDER_IMAGES = "images"
        private const val FOLDER_CONFLICTS = "conflicts"
        private const val MIME_JSON = "application/json"
    }
}

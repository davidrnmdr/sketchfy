package com.sketchify.sync

import com.sketchify.domain.model.Block
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.CodeBlock
import com.sketchify.domain.model.HeadingBlock
import com.sketchify.domain.model.ImageBlock
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.TextBlock

data class MergeOutcome(
    val merged: Note,
    val hadConflictCopy: Boolean,
)

object NoteConflictMerger {

    private const val CONFLICT_COPY_LABEL = "[Conflict Copy]"

    fun merge(local: Note, remote: Note, lastSyncedAtMs: Long): MergeOutcome {
        require(local.id == remote.id) {
            "Cannot merge notes with different ids: ${local.id.value} vs ${remote.id.value}"
        }

        val remoteById = remote.blocks.associateBy { it.id }
        val localIds = local.blocks.mapTo(HashSet()) { it.id }
        val usedIds = HashSet<BlockId>(local.blocks.size + remote.blocks.size).apply {
            addAll(localIds)
            remote.blocks.forEach { add(it.id) }
        }

        val mergedBlocks = mutableListOf<Block>()
        var hadConflictCopy = false
        val conflictTimestamp = maxOf(local.updatedAtEpochMs, remote.updatedAtEpochMs) + 1L

        for (localBlock in local.blocks) {
            val remoteBlock = remoteById[localBlock.id]
            if (remoteBlock == null) {
                if (shouldKeepSingleSideBlock(localBlock, remote.updatedAtEpochMs, lastSyncedAtMs)) {
                    mergedBlocks.add(localBlock)
                }
            } else {
                val pairOutcome = mergeBlockPair(localBlock, remoteBlock, lastSyncedAtMs, usedIds, conflictTimestamp)
                mergedBlocks.addAll(pairOutcome.blocks)
                if (pairOutcome.hadConflictCopy) {
                    hadConflictCopy = true
                }
            }
        }

        for (remoteBlock in remote.blocks) {
            if (remoteBlock.id !in localIds &&
                shouldKeepSingleSideBlock(remoteBlock, local.updatedAtEpochMs, lastSyncedAtMs)
            ) {
                mergedBlocks.add(remoteBlock)
            }
        }

        val metadataSource = if (remote.updatedAtEpochMs > local.updatedAtEpochMs) remote else local
        val mergedUpdatedAtMs = if (hadConflictCopy) {
            maxOf(local.updatedAtEpochMs, remote.updatedAtEpochMs, conflictTimestamp)
        } else {
            maxOf(local.updatedAtEpochMs, remote.updatedAtEpochMs)
        }
        val mergedNote = Note(
            id = local.id,
            parentNoteId = metadataSource.parentNoteId,
            title = metadataSource.title,
            sortOrder = metadataSource.sortOrder,
            blocks = mergedBlocks,
            createdAtEpochMs = minOf(local.createdAtEpochMs, remote.createdAtEpochMs),
            updatedAtEpochMs = mergedUpdatedAtMs,
            deletedAtEpochMs = metadataSource.deletedAtEpochMs,
        )

        return MergeOutcome(merged = mergedNote, hadConflictCopy = hadConflictCopy)
    }

    private data class BlockPairMerge(
        val blocks: List<Block>,
        val hadConflictCopy: Boolean,
    )

    private fun shouldKeepSingleSideBlock(
        block: Block,
        otherNoteUpdatedAtMs: Long,
        lastSyncedAtMs: Long,
    ): Boolean {
        val wasDeletedByOther = block.updatedAtEpochMs <= lastSyncedAtMs && otherNoteUpdatedAtMs > lastSyncedAtMs
        return !wasDeletedByOther
    }

    private fun mergeBlockPair(
        localBlock: Block,
        remoteBlock: Block,
        lastSyncedAtMs: Long,
        usedIds: MutableSet<BlockId>,
        conflictTimestamp: Long,
    ): BlockPairMerge {
        val localChanged = localBlock.updatedAtEpochMs > lastSyncedAtMs
        val remoteChanged = remoteBlock.updatedAtEpochMs > lastSyncedAtMs

        if (localChanged && !remoteChanged) {
            return BlockPairMerge(listOf(localBlock), hadConflictCopy = false)
        }
        if (!localChanged && remoteChanged) {
            return BlockPairMerge(listOf(remoteBlock), hadConflictCopy = false)
        }

        val (winner, loser) = if (remoteBlock.updatedAtEpochMs > localBlock.updatedAtEpochMs) {
            remoteBlock to localBlock
        } else {
            localBlock to remoteBlock
        }

        if (!localChanged || hasSameContent(localBlock, remoteBlock)) {
            return BlockPairMerge(listOf(winner), hadConflictCopy = false)
        }

        val copyId = allocateConflictId(winner.id, usedIds)
        return BlockPairMerge(
            blocks = listOf(winner, toConflictCopy(loser, copyId, conflictTimestamp)),
            hadConflictCopy = true,
        )
    }

    private fun hasSameContent(a: Block, b: Block): Boolean =
        a.withZeroTimestamp() == b.withZeroTimestamp()

    private fun Block.withZeroTimestamp(): Block = when (this) {
        is HeadingBlock -> copy(updatedAtEpochMs = 0L)
        is TextBlock -> copy(updatedAtEpochMs = 0L)
        is CodeBlock -> copy(updatedAtEpochMs = 0L)
        is ImageBlock -> copy(updatedAtEpochMs = 0L)
        is InkCanvasBlock -> copy(updatedAtEpochMs = 0L)
    }

    private fun toConflictCopy(block: Block, copyId: BlockId, conflictTimestamp: Long): Block = when (block) {
        is HeadingBlock -> block.copy(
            id = copyId,
            updatedAtEpochMs = conflictTimestamp,
            text = "$CONFLICT_COPY_LABEL ${block.text}",
        )
        is TextBlock -> block.copy(
            id = copyId,
            updatedAtEpochMs = conflictTimestamp,
            text = "$CONFLICT_COPY_LABEL ${block.text}",
        )
        is CodeBlock -> {
            val banner = "${codeCommentPrefix(block.language)} $CONFLICT_COPY_LABEL"
            block.copy(
                id = copyId,
                updatedAtEpochMs = conflictTimestamp,
                code = "$banner\n${block.code}",
            )
        }
        is ImageBlock -> {
            val caption = block.caption?.takeIf { it.isNotBlank() }
                ?.let { "$CONFLICT_COPY_LABEL $it" }
                ?: CONFLICT_COPY_LABEL
            block.copy(
                id = copyId,
                updatedAtEpochMs = conflictTimestamp,
                caption = caption,
            )
        }
        is InkCanvasBlock -> block.copy(
            id = copyId,
            updatedAtEpochMs = conflictTimestamp,
        )
    }

    private fun codeCommentPrefix(language: String): String =
        when (language.trim().lowercase()) {
            "python", "py", "bash", "sh", "shell", "ruby", "rb", "yaml", "yml", "toml", "r" -> "#"
            "sql", "lua", "haskell", "hs" -> "--"
            else -> "//"
        }

    private fun allocateConflictId(baseId: BlockId, usedIds: MutableSet<BlockId>): BlockId {
        val primary = BlockId("${baseId.value}-conflict")
        if (usedIds.add(primary)) {
            return primary
        }
        var suffix = 2
        while (true) {
            val candidate = BlockId("${baseId.value}-conflict-$suffix")
            if (usedIds.add(candidate)) {
                return candidate
            }
            suffix++
        }
    }
}

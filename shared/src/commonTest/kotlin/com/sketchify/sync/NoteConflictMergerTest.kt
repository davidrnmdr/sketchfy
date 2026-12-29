package com.sketchify.sync

import com.sketchify.domain.model.Block
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.CodeBlock
import com.sketchify.domain.model.HeadingBlock
import com.sketchify.domain.model.ImageBlock
import com.sketchify.domain.model.ImageId
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class NoteConflictMergerTest {

    private fun sampleNote(
        id: NoteId = NoteId("n-1"),
        parentNoteId: NoteId? = null,
        title: String = "Note",
        sortOrder: Double = 1.0,
        blocks: List<Block>,
        createdAtEpochMs: Long = 50L,
        updatedAtEpochMs: Long = 100L,
        deletedAtEpochMs: Long? = null,
    ): Note = Note(
        id = id,
        parentNoteId = parentNoteId,
        title = title,
        sortOrder = sortOrder,
        blocks = blocks,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
        deletedAtEpochMs = deletedAtEpochMs,
    )

    @Test
    fun mergesDistinctBlockEditsWithoutConflictCopy() {
        val local = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 200L, "local edit"),
                TextBlock(BlockId("b-2"), TextStyle.PARAGRAPH, 100L, "original 2"),
            ),
            updatedAtEpochMs = 200L,
        )
        val remote = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 100L, "original 1"),
                TextBlock(BlockId("b-2"), TextStyle.PARAGRAPH, 250L, "remote edit"),
            ),
            updatedAtEpochMs = 250L,
        )

        val outcome = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertFalse(outcome.hadConflictCopy)
        assertEquals(2, outcome.merged.blocks.size)
        assertEquals("local edit", assertIs<TextBlock>(outcome.merged.blocks[0]).text)
        assertEquals("remote edit", assertIs<TextBlock>(outcome.merged.blocks[1]).text)
    }

    @Test
    fun preservesBothVersionsOnConcurrentTextBlockConflict() {
        val local = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 200L, "local offline text"),
            ),
            updatedAtEpochMs = 200L,
        )
        val remote = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 300L, "remote newer text"),
            ),
            updatedAtEpochMs = 300L,
        )

        val outcome = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertTrue(outcome.hadConflictCopy)
        assertEquals(2, outcome.merged.blocks.size)

        val primary = assertIs<TextBlock>(outcome.merged.blocks[0])
        assertEquals(BlockId("b-1"), primary.id)
        assertEquals("remote newer text", primary.text)
        assertEquals(300L, primary.updatedAtEpochMs)

        val conflictCopy = assertIs<TextBlock>(outcome.merged.blocks[1])
        assertNotEquals(BlockId("b-1"), conflictCopy.id)
        assertEquals("[Conflict Copy] local offline text", conflictCopy.text)
        assertEquals(301L, conflictCopy.updatedAtEpochMs)
        assertEquals(301L, outcome.merged.updatedAtEpochMs)
    }

    @Test
    fun preservesBothVersionsOnConcurrentCodeBlockConflictWithCommentBanner() {
        val local = sampleNote(
            blocks = listOf(
                CodeBlock(BlockId("b-code"), 350L, "kotlin", "val x = 1"),
            ),
            updatedAtEpochMs = 350L,
        )
        val remote = sampleNote(
            blocks = listOf(
                CodeBlock(BlockId("b-code"), 220L, "kotlin", "val x = 2"),
            ),
            updatedAtEpochMs = 220L,
        )

        val outcome = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertTrue(outcome.hadConflictCopy)
        assertEquals(2, outcome.merged.blocks.size)

        val primary = assertIs<CodeBlock>(outcome.merged.blocks[0])
        assertEquals(BlockId("b-code"), primary.id)
        assertEquals("val x = 1", primary.code)

        val conflictCopy = assertIs<CodeBlock>(outcome.merged.blocks[1])
        assertNotEquals(BlockId("b-code"), conflictCopy.id)
        assertEquals("kotlin", conflictCopy.language)
        assertTrue(conflictCopy.code.startsWith("// [Conflict Copy]\n"))
        assertTrue(conflictCopy.code.endsWith("val x = 2"))
    }

    @Test
    fun usesHashCommentBannerForPythonCodeBlockConflict() {
        val local = sampleNote(
            blocks = listOf(
                CodeBlock(BlockId("b-py"), 200L, "python", "print('local')"),
            ),
            updatedAtEpochMs = 200L,
        )
        val remote = sampleNote(
            blocks = listOf(
                CodeBlock(BlockId("b-py"), 300L, "python", "print('remote')"),
            ),
            updatedAtEpochMs = 300L,
        )

        val outcome = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertTrue(outcome.hadConflictCopy)
        val conflictCopy = assertIs<CodeBlock>(outcome.merged.blocks[1])
        assertTrue(conflictCopy.code.startsWith("# [Conflict Copy]\n"))
        assertTrue(conflictCopy.code.endsWith("print('local')"))
    }

    @Test
    fun handlesConcurrentHeadingImageAndInkBlockConflicts() {
        val local = sampleNote(
            blocks = listOf(
                HeadingBlock(BlockId("b-h"), 1, 200L, "Local Heading"),
                ImageBlock(BlockId("b-i"), 200L, ImageId("img-1"), "image/png", 100, 100, "Local Cap"),
                InkCanvasBlock(BlockId("b-k"), 200L, CanvasId("c-1"), 1000f, 700f, PaperBackground.GRID),
            ),
            updatedAtEpochMs = 200L,
        )
        val remote = sampleNote(
            blocks = listOf(
                HeadingBlock(BlockId("b-h"), 2, 300L, "Remote Heading"),
                ImageBlock(BlockId("b-i"), 300L, ImageId("img-2"), "image/png", 200, 200, "Remote Cap"),
                InkCanvasBlock(BlockId("b-k"), 300L, CanvasId("c-2"), 1000f, 700f, PaperBackground.DOT),
            ),
            updatedAtEpochMs = 300L,
        )

        val outcome = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertTrue(outcome.hadConflictCopy)
        assertEquals(6, outcome.merged.blocks.size)

        val headingCopy = assertIs<HeadingBlock>(outcome.merged.blocks[1])
        assertEquals("[Conflict Copy] Local Heading", headingCopy.text)
        assertEquals(301L, headingCopy.updatedAtEpochMs)

        val imageCopy = assertIs<ImageBlock>(outcome.merged.blocks[3])
        assertEquals(ImageId("img-1"), imageCopy.imageId)
        assertEquals("[Conflict Copy] Local Cap", imageCopy.caption)
        assertEquals(301L, imageCopy.updatedAtEpochMs)

        val inkCopy = assertIs<InkCanvasBlock>(outcome.merged.blocks[5])
        assertEquals(CanvasId("c-1"), inkCopy.canvasId)
        assertNotEquals(BlockId("b-k"), inkCopy.id)
        assertEquals(301L, inkCopy.updatedAtEpochMs)
        assertEquals(301L, outcome.merged.updatedAtEpochMs)
    }

    @Test
    fun identicalConcurrentEditKeepsNewerTimestampWithoutConflictCopy() {
        val local = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 200L, "same text"),
            ),
            updatedAtEpochMs = 200L,
        )
        val remote = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 300L, "same text"),
            ),
            updatedAtEpochMs = 300L,
        )

        val outcome = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertFalse(outcome.hadConflictCopy)
        assertEquals(1, outcome.merged.blocks.size)
        assertEquals(300L, outcome.merged.blocks[0].updatedAtEpochMs)
    }

    @Test
    fun preservesNewBlocksAddedOnEitherSide() {
        val local = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 100L, "shared"),
                TextBlock(BlockId("b-local"), TextStyle.PARAGRAPH, 210L, "added locally"),
            ),
            updatedAtEpochMs = 210L,
        )
        val remote = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 100L, "shared"),
                TextBlock(BlockId("b-remote"), TextStyle.PARAGRAPH, 220L, "added remotely"),
            ),
            updatedAtEpochMs = 220L,
        )

        val outcome = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertFalse(outcome.hadConflictCopy)
        assertEquals(
            listOf(BlockId("b-1"), BlockId("b-local"), BlockId("b-remote")),
            outcome.merged.blocks.map { it.id },
        )
    }

    @Test
    fun honorsDeletionOfUnmodifiedBlockAndPreservesModifiedBlockDeletedOnOtherSide() {
        val local = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-keep"), TextStyle.PARAGRAPH, 100L, "shared"),
                TextBlock(BlockId("b-deleted-by-remote"), TextStyle.PARAGRAPH, 90L, "old unmodified"),
                TextBlock(BlockId("b-edited-locally"), TextStyle.PARAGRAPH, 250L, "edited offline"),
            ),
            updatedAtEpochMs = 250L,
        )
        val remote = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-keep"), TextStyle.PARAGRAPH, 100L, "shared"),
                TextBlock(BlockId("b-deleted-by-local"), TextStyle.PARAGRAPH, 80L, "remote unmodified"),
                TextBlock(BlockId("b-edited-remotely"), TextStyle.PARAGRAPH, 260L, "remote offline edit"),
            ),
            updatedAtEpochMs = 260L,
        )

        val outcome = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertFalse(outcome.hadConflictCopy)
        assertEquals(
            listOf(BlockId("b-keep"), BlockId("b-edited-locally"), BlockId("b-edited-remotely")),
            outcome.merged.blocks.map { it.id },
        )
    }

    @Test
    fun conflictCopyBlockIdIsDeterministicAndCollisionFree() {
        val local = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 200L, "local"),
                TextBlock(BlockId("b-1-conflict"), TextStyle.PARAGRAPH, 100L, "existing collision"),
            ),
            updatedAtEpochMs = 200L,
        )
        val remote = sampleNote(
            blocks = listOf(
                TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 300L, "remote"),
                TextBlock(BlockId("b-1-conflict"), TextStyle.PARAGRAPH, 100L, "existing collision"),
            ),
            updatedAtEpochMs = 300L,
        )

        val outcome1 = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)
        val outcome2 = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertEquals(outcome1, outcome2)
        val ids = outcome1.merged.blocks.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(BlockId("b-1-conflict-2"), outcome1.merged.blocks[1].id)
    }

    @Test
    fun mergesNoteMetadataPreferringNewerUpdatedAtAndKeepingMinCreatedMaxUpdated() {
        val local = sampleNote(
            parentNoteId = NoteId("p-old"),
            title = "Old Title",
            sortOrder = 1.0,
            blocks = emptyList(),
            createdAtEpochMs = 40L,
            updatedAtEpochMs = 200L,
            deletedAtEpochMs = null,
        )
        val remote = sampleNote(
            parentNoteId = NoteId("p-new"),
            title = "New Title",
            sortOrder = 2.5,
            blocks = emptyList(),
            createdAtEpochMs = 60L,
            updatedAtEpochMs = 300L,
            deletedAtEpochMs = 290L,
        )

        val outcome = NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)

        assertFalse(outcome.hadConflictCopy)
        assertEquals("New Title", outcome.merged.title)
        assertEquals(NoteId("p-new"), outcome.merged.parentNoteId)
        assertEquals(2.5, outcome.merged.sortOrder)
        assertEquals(290L, outcome.merged.deletedAtEpochMs)
        assertEquals(40L, outcome.merged.createdAtEpochMs)
        assertEquals(300L, outcome.merged.updatedAtEpochMs)
    }

    @Test
    fun rejectsNotesWithDifferentIds() {
        val local = sampleNote(id = NoteId("n-1"), blocks = emptyList())
        val remote = sampleNote(id = NoteId("n-2"), blocks = emptyList())

        assertFailsWith<IllegalArgumentException> {
            NoteConflictMerger.merge(local, remote, lastSyncedAtMs = 100L)
        }
    }
}

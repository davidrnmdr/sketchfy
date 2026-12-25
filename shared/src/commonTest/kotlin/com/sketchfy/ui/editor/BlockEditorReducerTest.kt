package com.sketchfy.ui.editor

import com.sketchfy.domain.model.Block
import com.sketchfy.domain.model.BlockId
import com.sketchfy.domain.model.CanvasId
import com.sketchfy.domain.model.CodeBlock
import com.sketchfy.domain.model.HeadingBlock
import com.sketchfy.domain.model.ImageBlock
import com.sketchfy.domain.model.ImageId
import com.sketchfy.domain.model.InkCanvasBlock
import com.sketchfy.domain.model.Note
import com.sketchfy.domain.model.NoteId
import com.sketchfy.domain.model.PaperBackground
import com.sketchfy.domain.model.TextBlock
import com.sketchfy.domain.model.TextStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class BlockEditorReducerTest {

    private fun textBlock(id: String, text: String = "", updatedAt: Long = 100L): TextBlock =
        TextBlock(
            id = BlockId(id),
            style = TextStyle.PARAGRAPH,
            updatedAtEpochMs = updatedAt,
            text = text,
        )

    private fun headingBlock(id: String, level: Int, text: String, updatedAt: Long = 100L): HeadingBlock =
        HeadingBlock(
            id = BlockId(id),
            level = level,
            updatedAtEpochMs = updatedAt,
            text = text,
        )

    private fun note(
        id: String,
        title: String,
        blocks: List<Block> = listOf(textBlock("b1")),
        deletedAtEpochMs: Long? = null,
    ): Note = Note(
        id = NoteId(id),
        parentNoteId = null,
        title = title,
        sortOrder = 0.0,
        blocks = blocks,
        createdAtEpochMs = 100L,
        updatedAtEpochMs = 100L,
        deletedAtEpochMs = deletedAtEpochMs,
    )

    @Test
    fun typingHeadingMarkdownShortcutsConvertsTextBlockInPlace() {
        val initial = BlockEditorState(note = note("n1", "Notes", listOf(textBlock("b1"))), focusedBlockId = BlockId("b1"))

        val h1State = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "# "),
            allNotes = listOf(initial.note),
            nowMs = 200L,
        )
        val h1 = assertIs<HeadingBlock>(h1State.note.blocks.single())
        assertEquals(BlockId("b1"), h1.id)
        assertEquals(1, h1.level)
        assertEquals("", h1.text)
        assertEquals(200L, h1.updatedAtEpochMs)
        assertEquals(200L, h1State.note.updatedAtEpochMs)

        val h2State = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "## Kinematics"),
            allNotes = listOf(initial.note),
            nowMs = 210L,
        )
        val h2 = assertIs<HeadingBlock>(h2State.note.blocks.single())
        assertEquals(2, h2.level)
        assertEquals("Kinematics", h2.text)

        val h3State = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "### Velocity"),
            allNotes = listOf(initial.note),
            nowMs = 220L,
        )
        val h3 = assertIs<HeadingBlock>(h3State.note.blocks.single())
        assertEquals(3, h3.level)
        assertEquals("Velocity", h3.text)
    }

    @Test
    fun typingCodeFenceMarkdownShortcutConvertsTextBlockToCodeBlock() {
        val initial = BlockEditorState(note = note("n1", "Notes", listOf(textBlock("b1"))), focusedBlockId = BlockId("b1"))

        val pythonState = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "```python\n"),
            allNotes = listOf(initial.note),
            nowMs = 300L,
        )
        val codeBlock = assertIs<CodeBlock>(pythonState.note.blocks.single())
        assertEquals(BlockId("b1"), codeBlock.id)
        assertEquals("python", codeBlock.language)
        assertEquals("", codeBlock.code)
        assertEquals(300L, codeBlock.updatedAtEpochMs)
        assertNull(pythonState.popup)

        val plainFenceState = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "```\nval x = 1"),
            allNotes = listOf(initial.note),
            nowMs = 310L,
        )
        val plainCode = assertIs<CodeBlock>(plainFenceState.note.blocks.single())
        assertEquals("", plainCode.language)
        assertEquals("val x = 1", plainCode.code)
    }

    @Test
    fun typingSlashInkOpensSlashMenuAndConfirmInsertsInkCanvasBlock() {
        val initial = BlockEditorState(note = note("n1", "Notes", listOf(textBlock("b1"))), focusedBlockId = BlockId("b1"))

        val opened = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "/ink"),
            allNotes = listOf(initial.note),
            nowMs = 400L,
        )
        val menu = assertIs<EditorPopup.SlashMenu>(opened.popup)
        assertEquals(BlockId("b1"), menu.blockId)
        assertEquals(0, menu.triggerOffset)
        assertEquals("ink", menu.query)
        assertEquals(0, menu.selectedIndex)

        val confirmed = BlockEditorReducer.reduce(
            state = opened,
            action = EditorAction.PopupConfirm,
            allNotes = listOf(opened.note),
            nowMs = 450L,
            newBlockId = { BlockId("b-new") },
            newCanvasId = { CanvasId("c-1") },
        )
        assertNull(confirmed.popup)
        val inkBlock = assertIs<InkCanvasBlock>(confirmed.note.blocks.single())
        assertEquals(BlockId("b1"), inkBlock.id)
        assertEquals(CanvasId("c-1"), inkBlock.canvasId)
        assertEquals(1000f, inkBlock.logicalWidth)
        assertEquals(700f, inkBlock.logicalHeight)
        assertEquals(PaperBackground.GRID, inkBlock.background)
        assertEquals(BlockId("b1"), confirmed.focusedBlockId)
    }

    @Test
    fun slashCommandsSupportMathImageAndMidTextInsertion() {
        val initial = BlockEditorState(note = note("n1", "Notes", listOf(textBlock("b1"))), focusedBlockId = BlockId("b1"))

        // /math replaces trigger with display math template while preserving surrounding text
        val mathOpened = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "Formula: /math end", cursorOffset = 14),
            allNotes = listOf(initial.note),
            nowMs = 500L,
        )
        assertIs<EditorPopup.SlashMenu>(mathOpened.popup)
        val mathConfirmed = BlockEditorReducer.reduce(
            state = mathOpened,
            action = EditorAction.PopupConfirm,
            allNotes = listOf(mathOpened.note),
            nowMs = 510L,
        )
        val mathText = assertIs<TextBlock>(mathConfirmed.note.blocks.single())
        assertEquals("Formula: $$  $$ end", mathText.text)
        assertNull(mathConfirmed.popup)

        // /image strips trigger and sets pendingImagePickerForBlockId
        val imageOpened = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "/image"),
            allNotes = listOf(initial.note),
            nowMs = 520L,
        )
        val imageConfirmed = BlockEditorReducer.reduce(
            state = imageOpened,
            action = EditorAction.PopupConfirm,
            allNotes = listOf(imageOpened.note),
            nowMs = 530L,
        )
        assertNull(imageConfirmed.popup)
        assertEquals(BlockId("b1"), imageConfirmed.pendingImagePickerForBlockId)
        assertEquals("", assertIs<TextBlock>(imageConfirmed.note.blocks.single()).text)

        // Slash inside a word does not open SlashMenu
        val noMenu = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "http://example"),
            allNotes = listOf(initial.note),
            nowMs = 540L,
        )
        assertNull(noMenu.popup)
    }

    @Test
    fun linkPickerMoveDownConfirmAndDismissPreserveSurroundingText() {
        val current = note("n-current", "Scratchpad", listOf(textBlock("b1")))
        val physics = note(
            id = "n-physics",
            title = "Physics",
            blocks = listOf(
                headingBlock("sec-1", 1, "Mechanics"),
                headingBlock("sec-2", 2, "Kinematics"),
            ),
        )
        val math = note("n-math", "Math")
        val allNotes = listOf(current, physics, math)

        // Two-step [[Physics# opens section picker for Physics
        val initial = BlockEditorState(note = current, focusedBlockId = BlockId("b1"))
        val opened = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(
                blockId = BlockId("b1"),
                text = "See [[Physics# for details",
                cursorOffset = 14,
            ),
            allNotes = allNotes,
            nowMs = 600L,
        )
        val picker = assertIs<EditorPopup.LinkPicker>(opened.popup)
        assertEquals(BlockId("b1"), picker.blockId)
        assertEquals(4, picker.triggerOffset)
        assertEquals(NoteId("n-physics"), picker.selectedNoteId)
        assertEquals("", picker.query)
        assertEquals(0, picker.selectedIndex)

        // MoveDown selects second heading (Kinematics) without mutating block text
        val movedDown = BlockEditorReducer.reduce(opened, EditorAction.PopupMoveDown, allNotes, nowMs = 610L)
        assertEquals(1, assertIs<EditorPopup.LinkPicker>(movedDown.popup).selectedIndex)
        assertEquals("See [[Physics# for details", assertIs<TextBlock>(movedDown.note.blocks.single()).text)

        // Confirm inserts [[note:n-physics#sec-2]] and preserves surrounding text
        val confirmed = BlockEditorReducer.reduce(movedDown, EditorAction.PopupConfirm, allNotes, nowMs = 620L)
        assertNull(confirmed.popup)
        assertEquals(
            "See [[note:n-physics#sec-2]] for details",
            assertIs<TextBlock>(confirmed.note.blocks.single()).text,
        )

        // Dismiss closes popup without mutating text
        val dismissed = BlockEditorReducer.reduce(movedDown, EditorAction.PopupDismiss, allNotes, nowMs = 630L)
        assertNull(dismissed.popup)
        assertEquals("See [[Physics# for details", assertIs<TextBlock>(dismissed.note.blocks.single()).text)
    }

    @Test
    fun linkPickerHandlesWholeNoteSelectionAndEmptyCandidatesSafely() {
        val current = note("n-current", "Scratchpad", listOf(textBlock("b1")))
        val alpha = note("n-alpha", "Alpha")
        val beta = note("n-beta", "Beta")
        val trashed = note("n-trashed", "Alpha Trashed", deletedAtEpochMs = 500L)
        val allNotes = listOf(current, alpha, beta, trashed)

        val initial = BlockEditorState(note = current, focusedBlockId = BlockId("b1"))
        val opened = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "Ref [[Al"),
            allNotes = allNotes,
            nowMs = 700L,
        )
        assertEquals(listOf(alpha), BlockEditorReducer.matchingLinkNotes("Al", allNotes))

        val confirmed = BlockEditorReducer.reduce(opened, EditorAction.PopupConfirm, allNotes, nowMs = 710L)
        assertEquals("Ref [[note:n-alpha]]", assertIs<TextBlock>(confirmed.note.blocks.single()).text)

        // Empty candidates: MoveUp, MoveDown, Confirm do not crash or mutate text
        val noMatch = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "Ref [[zzzzz"),
            allNotes = allNotes,
            nowMs = 720L,
        )
        val afterUp = BlockEditorReducer.reduce(noMatch, EditorAction.PopupMoveUp, allNotes, nowMs = 725L)
        val afterDown = BlockEditorReducer.reduce(afterUp, EditorAction.PopupMoveDown, allNotes, nowMs = 730L)
        val afterConfirm = BlockEditorReducer.reduce(afterDown, EditorAction.PopupConfirm, allNotes, nowMs = 735L)
        assertEquals("Ref [[zzzzz", assertIs<TextBlock>(afterConfirm.note.blocks.single()).text)
    }

    @Test
    fun navigateToTargetHandlesExistingSectionMissingSectionAndMissingNote() {
        val current = note("n-1", "Current")
        val target = note(
            id = "n-2",
            title = "Target",
            blocks = listOf(
                headingBlock("h-1", 1, "Overview"),
                textBlock("t-1", "Body"),
            ),
        )
        val trashed = note("n-trashed", "Old", deletedAtEpochMs = 999L)
        val allNotes = listOf(current, target, trashed)
        val initial = BlockEditorState(note = current, focusedBlockId = BlockId("b1"))

        // Existing section
        val ok = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.NavigateToTarget(NoteId("n-2"), BlockId("h-1")),
            allNotes = allNotes,
            nowMs = 800L,
        )
        assertEquals(target, ok.note)
        assertEquals(BlockId("h-1"), ok.highlightSectionId)
        assertEquals(BlockId("h-1"), ok.focusedBlockId)
        assertNull(ok.bannerMessage)

        // Review Focus #1: missing section opens target note with highlightSectionId = null and banner
        val missingSection = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.NavigateToTarget(NoteId("n-2"), BlockId("deleted-section")),
            allNotes = allNotes,
            nowMs = 810L,
        )
        assertEquals(target, missingSection.note)
        assertNull(missingSection.highlightSectionId)
        assertEquals("Section was removed", missingSection.bannerMessage)

        // Dismiss banner
        val cleared = BlockEditorReducer.reduce(missingSection, EditorAction.DismissBanner, allNotes, nowMs = 815L)
        assertNull(cleared.bannerMessage)

        // Missing or trashed note keeps current note and sets banner
        val missingNote = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.NavigateToTarget(NoteId("n-trashed"), null),
            allNotes = allNotes,
            nowMs = 820L,
        )
        assertEquals(current, missingNote.note)
        assertEquals("Linked note not found", missingNote.bannerMessage)
    }

    @Test
    fun blockCrudSplitMoveAndUpdateActionsWorkDeterministically() {
        val b1 = textBlock("b1", "Hello world")
        val b2 = CodeBlock(BlockId("b2"), 100L, "kotlin", "println(1)")
        val initial = BlockEditorState(note = note("n1", "Old Title", listOf(b1, b2)), focusedBlockId = BlockId("b1"))

        val titled = BlockEditorReducer.reduce(initial, EditorAction.UpdateTitle("New Title"), listOf(initial.note), 900L)
        assertEquals("New Title", titled.note.title)

        val split = BlockEditorReducer.reduce(
            state = titled,
            action = EditorAction.SplitBlock(BlockId("b1"), splitOffset = 5),
            allNotes = listOf(titled.note),
            nowMs = 910L,
            newBlockId = { BlockId("b-split") },
        )
        assertEquals(3, split.note.blocks.size)
        assertEquals("Hello", assertIs<TextBlock>(split.note.blocks[0]).text)
        assertEquals(" world", assertIs<TextBlock>(split.note.blocks[1]).text)
        assertEquals(BlockId("b-split"), split.focusedBlockId)

        val moved = BlockEditorReducer.reduce(split, EditorAction.MoveBlock(BlockId("b2"), toIndex = 0), listOf(split.note), 920L)
        assertEquals(listOf(BlockId("b2"), BlockId("b1"), BlockId("b-split")), moved.note.blocks.map { it.id })

        val codeUpdated = BlockEditorReducer.reduce(
            moved,
            EditorAction.UpdateCodeBlock(BlockId("b2"), language = "rust", code = "fn main() {}"),
            listOf(moved.note),
            930L,
        )
        val updatedCode = assertIs<CodeBlock>(codeUpdated.note.blocks[0])
        assertEquals("rust", updatedCode.language)
        assertEquals("fn main() {}", updatedCode.code)

        val withImage = BlockEditorReducer.reduce(
            codeUpdated.copy(pendingImagePickerForBlockId = BlockId("b1")),
            EditorAction.InsertImageBlock(
                afterBlockId = BlockId("b1"),
                imageId = ImageId("img-1"),
                mimeType = "image/png",
                widthPx = 800,
                heightPx = 600,
                caption = "Diagram",
            ),
            listOf(codeUpdated.note),
            940L,
            newBlockId = { BlockId("b-img") },
        )
        assertNull(withImage.pendingImagePickerForBlockId)
        val img = assertIs<ImageBlock>(withImage.note.blocks[2])
        assertEquals(ImageId("img-1"), img.imageId)

        val deleted = BlockEditorReducer.reduce(withImage, EditorAction.DeleteBlock(BlockId("b-img")), listOf(withImage.note), 950L)
        assertEquals(3, deleted.note.blocks.size)
        assertEquals(BlockId("b1"), deleted.focusedBlockId)
    }
}

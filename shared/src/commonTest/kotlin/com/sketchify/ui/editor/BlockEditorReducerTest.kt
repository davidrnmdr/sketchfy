package com.sketchify.ui.editor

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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

        // Existing section: highlights section and keeps focusedBlockId = null so it renders nicely
        val ok = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.NavigateToTarget(NoteId("n-2"), BlockId("h-1")),
            allNotes = allNotes,
            nowMs = 800L,
        )
        assertEquals(target, ok.note)
        assertEquals(BlockId("h-1"), ok.highlightSectionId)
        assertNull(ok.focusedBlockId)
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

        // Entering a whole note (sectionId == null) must NOT auto-focus its first block
        val wholeNote = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.NavigateToTarget(NoteId("n-2"), null),
            allNotes = allNotes,
            nowMs = 818L,
        )
        assertEquals(target, wholeNote.note)
        assertNull(wholeNote.focusedBlockId)
        assertNull(wholeNote.highlightSectionId)
        assertNull(missingSection.focusedBlockId)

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

    @Test
    fun selectLinkPickerNoteRewritesSliceToTitleHashAndSupportsSectionFilterTyping() {
        val current = note("n-current", "Scratchpad", listOf(textBlock("b1")))
        val physics = note(
            id = "n-physics",
            title = "Physics",
            blocks = listOf(
                headingBlock("sec-1", 1, "Mechanics"),
                headingBlock("sec-2", 2, "Kinematics"),
            ),
        )
        val allNotes = listOf(current, physics)

        val opened = BlockEditorReducer.reduce(
            state = BlockEditorState(note = current, focusedBlockId = BlockId("b1")),
            action = EditorAction.UpdateBlockText(BlockId("b1"), "See [[Ph later", cursorOffset = 8),
            allNotes = allNotes,
            nowMs = 1000L,
        )
        val initialPicker = assertIs<EditorPopup.LinkPicker>(opened.popup)
        assertNull(initialPicker.selectedNoteId)

        // Clicking "Sections ›" rewrites [[Ph -> [[Physics# and sets cursor right after '#'
        val drilled = BlockEditorReducer.reduce(
            state = opened,
            action = EditorAction.SelectLinkPickerNote(NoteId("n-physics")),
            allNotes = allNotes,
            nowMs = 1010L,
        )
        assertEquals("See [[Physics# later", assertIs<TextBlock>(drilled.note.blocks.single()).text)
        val drilledPicker = assertIs<EditorPopup.LinkPicker>(drilled.popup)
        assertEquals(NoteId("n-physics"), drilledPicker.selectedNoteId)
        assertEquals("", drilledPicker.query)
        assertEquals(4, drilledPicker.triggerOffset)
        assertEquals(14, drilledPicker.endOffset)
        assertEquals(BlockId("b1") to 14, drilled.pendingCursorOffset)

        // Subsequent typing filters Physics sections without resetting selectedNoteId
        val filtered = BlockEditorReducer.reduce(
            state = drilled,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "See [[Physics#Kin later", cursorOffset = 17),
            allNotes = allNotes,
            nowMs = 1020L,
        )
        val filteredPicker = assertIs<EditorPopup.LinkPicker>(filtered.popup)
        assertEquals(NoteId("n-physics"), filteredPicker.selectedNoteId)
        assertEquals("Kin", filteredPicker.query)
        assertNull(filtered.pendingCursorOffset)

        // Confirm replaces [[Physics#Kin and places cursor right after ]]
        val confirmed = BlockEditorReducer.reduce(filtered, EditorAction.PopupConfirm, allNotes, nowMs = 1030L)
        assertNull(confirmed.popup)
        assertEquals(
            "See [[note:n-physics#sec-2]] later",
            assertIs<TextBlock>(confirmed.note.blocks.single()).text,
        )
        assertEquals(BlockId("b1") to 28, confirmed.pendingCursorOffset)
    }

    @Test
    fun midTextPopupConfirmSetsExactPendingCursorOffsetForMathAndLinks() {
        val current = note("n-current", "Notes", listOf(textBlock("b1")))
        val alpha = note("n-alpha", "Alpha")
        val allNotes = listOf(current, alpha)

        // /math in the middle of text places cursor inside `$$ | $$`
        val mathOpened = BlockEditorReducer.reduce(
            state = BlockEditorState(note = current, focusedBlockId = BlockId("b1")),
            action = EditorAction.UpdateBlockText(BlockId("b1"), "Before /math after", cursorOffset = 12),
            allNotes = allNotes,
            nowMs = 1100L,
        )
        val mathConfirmed = BlockEditorReducer.reduce(mathOpened, EditorAction.PopupConfirm, allNotes, nowMs = 1110L)
        assertEquals("Before $$  $$ after", assertIs<TextBlock>(mathConfirmed.note.blocks.single()).text)
        // "Before " is length 7; "$$ " is length 3 -> cursor at 10 (inside `$$ | $$`)
        assertEquals(BlockId("b1") to 10, mathConfirmed.pendingCursorOffset)

        // [[Alpha mid-text places cursor right after ]]
        val linkOpened = BlockEditorReducer.reduce(
            state = BlockEditorState(note = current, focusedBlockId = BlockId("b1")),
            action = EditorAction.UpdateBlockText(BlockId("b1"), "Ref [[Al tail", cursorOffset = 8),
            allNotes = allNotes,
            nowMs = 1120L,
        )
        val linkConfirmed = BlockEditorReducer.reduce(linkOpened, EditorAction.PopupConfirm, allNotes, nowMs = 1130L)
        val token = "[[note:n-alpha]]"
        assertEquals("Ref $token tail", assertIs<TextBlock>(linkConfirmed.note.blocks.single()).text)
        assertEquals(BlockId("b1") to (4 + token.length), linkConfirmed.pendingCursorOffset)
    }

    @Test
    fun insertBlockAfterStampsNowMsOnInsertedBlock() {
        val initial = BlockEditorState(note = note("n1", "Notes", listOf(textBlock("b1", updatedAt = 100L))))
        val staleBlock = TextBlock(
            id = BlockId("b2"),
            style = TextStyle.PARAGRAPH,
            updatedAtEpochMs = 42L,
            text = "Fresh",
        )
        val inserted = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.InsertBlockAfter(afterBlockId = BlockId("b1"), block = staleBlock),
            allNotes = listOf(initial.note),
            nowMs = 5_000L,
        )
        assertEquals(2, inserted.note.blocks.size)
        assertEquals(5_000L, inserted.note.blocks[1].updatedAtEpochMs)
        assertEquals(5_000L, inserted.note.updatedAtEpochMs)
        assertEquals(BlockId("b2"), inserted.focusedBlockId)
    }

    @Test
    fun insertingInkFromSoleBlankBlockReplacesAnchorAndSubsequentInsertsAppendBelow() {
        val blankFirst = textBlock("b1", "")
        val initial = BlockEditorState(note = note("n1", "Math", listOf(blankFirst)), focusedBlockId = BlockId("b1"))
        val ink = InkCanvasBlock(BlockId("ink-1"), 0L, CanvasId("c-1"))

        assertTrue(isBottomAlignedGutterBlock(ink))
        assertFalse(isBottomAlignedGutterBlock(blankFirst))
        assertTrue(shouldReplaceBlankAnchor(isSoleBlock = true, anchor = blankFirst, inserted = ink))
        assertFalse(shouldReplaceBlankAnchor(isSoleBlock = true, anchor = blankFirst, inserted = textBlock("t2", "")))

        val withInk = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.InsertBlockAfter(
                afterBlockId = blankFirst.id,
                block = ink,
                replaceBlankAnchor = shouldReplaceBlankAnchor(true, blankFirst, ink),
            ),
            allNotes = listOf(initial.note),
            nowMs = 6_000L,
        )
        // No phantom empty text block left above the ink canvas
        assertEquals(listOf(BlockId("ink-1")), withInk.note.blocks.map { it.id })

        val belowInk = BlockEditorReducer.reduce(
            state = withInk,
            action = EditorAction.InsertBlockAfter(
                afterBlockId = BlockId("ink-1"),
                block = textBlock("b2", "Notes below ink"),
                replaceBlankAnchor = shouldReplaceBlankAnchor(true, ink, textBlock("b2", "Notes below ink")),
            ),
            allNotes = listOf(withInk.note),
            nowMs = 6_100L,
        )
        assertEquals(listOf(BlockId("ink-1"), BlockId("b2")), belowInk.note.blocks.map { it.id })
    }

    @Test
    fun slashCommandsSupportHeadingsH1ToH3AndCodeBlock() {
        val initial = BlockEditorState(note = note("n1", "Notes", listOf(textBlock("b1"))), focusedBlockId = BlockId("b1"))
        val allNotes = listOf(initial.note)

        // /h1, /h2, /h3 replace empty block in place
        for ((cmd, expectedLevel) in listOf("/h1" to 1, "/h2" to 2, "/h3" to 3)) {
            val opened = BlockEditorReducer.reduce(
                state = initial,
                action = EditorAction.UpdateBlockText(BlockId("b1"), cmd),
                allNotes = allNotes,
                nowMs = 1200L,
            )
            val confirmed = BlockEditorReducer.reduce(opened, EditorAction.PopupConfirm, allNotes, nowMs = 1210L)
            val heading = assertIs<HeadingBlock>(confirmed.note.blocks.single())
            assertEquals(expectedLevel, heading.level)
            assertEquals(BlockId("b1"), heading.id)
            assertNull(confirmed.popup)
        }

        // /code after existing prefix keeps prefix block and inserts CodeBlock below
        val codeOpened = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "Intro /code", cursorOffset = 11),
            allNotes = allNotes,
            nowMs = 1220L,
        )
        val codeConfirmed = BlockEditorReducer.reduce(
            state = codeOpened,
            action = EditorAction.PopupConfirm,
            allNotes = allNotes,
            nowMs = 1230L,
            newBlockId = { BlockId("b-code") },
        )
        assertEquals(2, codeConfirmed.note.blocks.size)
        assertEquals("Intro", assertIs<TextBlock>(codeConfirmed.note.blocks[0]).text)
        val codeBlock = assertIs<CodeBlock>(codeConfirmed.note.blocks[1])
        assertEquals(BlockId("b-code"), codeBlock.id)
        assertEquals(BlockId("b-code"), codeConfirmed.focusedBlockId)
    }

    @Test
    fun focusBlockSwitchesFocusAndClearsPopupAndPendingCursorOnUnfocus() {
        val initial = BlockEditorState(
            note = note("n1", "Notes", listOf(textBlock("b1"), textBlock("b2"))),
            focusedBlockId = BlockId("b1"),
        )
        val withPopup = BlockEditorReducer.reduce(
            state = initial,
            action = EditorAction.UpdateBlockText(BlockId("b1"), "/math"),
            allNotes = listOf(initial.note),
            nowMs = 1300L,
        ).copy(pendingCursorOffset = BlockId("b1") to 5)

        // Focusing another block switches focus and dismisses popup belonging to b1
        val switched = BlockEditorReducer.reduce(
            state = withPopup,
            action = EditorAction.FocusBlock(BlockId("b2")),
            allNotes = listOf(withPopup.note),
            nowMs = 1310L,
        )
        assertEquals(BlockId("b2"), switched.focusedBlockId)
        assertNull(switched.popup)
        assertNull(switched.pendingCursorOffset)

        // Focusing null exits edit mode cleanly
        val unfocused = BlockEditorReducer.reduce(
            state = withPopup,
            action = EditorAction.FocusBlock(null),
            allNotes = listOf(withPopup.note),
            nowMs = 1320L,
        )
        assertNull(unfocused.focusedBlockId)
        assertNull(unfocused.popup)
        assertNull(unfocused.pendingCursorOffset)
    }
}

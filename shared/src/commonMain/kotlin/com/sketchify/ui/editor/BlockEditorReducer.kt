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
import com.sketchify.ink.tools.MIN_CANVAS_HEIGHT

data class BlockEditorState(
    val note: Note,
    val focusedBlockId: BlockId? = null,
    val highlightSectionId: BlockId? = null,
    val popup: EditorPopup? = null,
    val bannerMessage: String? = null,
    val pendingImagePickerForBlockId: BlockId? = null,
    val pendingCursorOffset: Pair<BlockId, Int>? = null,
)

sealed interface EditorPopup {
    val blockId: BlockId
    val triggerOffset: Int
    val query: String
    val selectedIndex: Int
    val endOffset: Int

    data class SlashMenu(
        override val blockId: BlockId,
        override val triggerOffset: Int,
        override val query: String,
        override val selectedIndex: Int = 0,
        override val endOffset: Int = triggerOffset + 1 + query.length,
    ) : EditorPopup

    data class LinkPicker(
        override val blockId: BlockId,
        override val triggerOffset: Int,
        override val query: String,
        val selectedNoteId: NoteId? = null,
        override val selectedIndex: Int = 0,
        override val endOffset: Int = triggerOffset + 2 + query.length,
    ) : EditorPopup
}

enum class SlashCommand(
    val command: String,
    val label: String,
    val description: String,
) {
    H1("h1", "Heading 1", "Large section heading"),
    H2("h2", "Heading 2", "Medium section heading"),
    H3("h3", "Heading 3", "Small section heading"),
    CODE("code", "Code Block", "Monospace code block"),
    MATH("math", "Math Formula", "Display LaTeX formula"),
    IMAGE("image", "Image", "Insert image from file"),
    INK("ink", "Ink Canvas", "Embedded handwriting canvas"),
}

sealed interface EditorAction {
    data class UpdateTitle(val title: String) : EditorAction

    data class UpdateBlockText(
        val blockId: BlockId,
        val text: String,
        val cursorOffset: Int = text.length,
    ) : EditorAction

    data class UpdateCodeBlock(
        val blockId: BlockId,
        val language: String,
        val code: String,
    ) : EditorAction

    data class UpdateInkBlock(
        val blockId: BlockId,
        val logicalHeight: Float,
        val background: PaperBackground,
    ) : EditorAction

    data class InsertBlockAfter(
        val afterBlockId: BlockId?,
        val block: Block,
        val replaceBlankAnchor: Boolean = false,
    ) : EditorAction

    data class InsertImageBlock(
        val afterBlockId: BlockId?,
        val imageId: ImageId,
        val mimeType: String,
        val widthPx: Int,
        val heightPx: Int,
        val caption: String? = null,
    ) : EditorAction

    data class DeleteBlock(val blockId: BlockId) : EditorAction

    data class MoveBlock(val blockId: BlockId, val toIndex: Int) : EditorAction

    data class FocusBlock(val blockId: BlockId?) : EditorAction

    data class SplitBlock(val blockId: BlockId, val splitOffset: Int) : EditorAction

    data object PopupMoveUp : EditorAction

    data object PopupMoveDown : EditorAction

    data object PopupConfirm : EditorAction

    data object PopupDismiss : EditorAction

    data class SelectLinkPickerNote(val noteId: NoteId) : EditorAction

    data class NavigateToTarget(
        val targetNoteId: NoteId,
        val targetSectionId: BlockId? = null,
    ) : EditorAction

    data object DismissBanner : EditorAction

    data object ClearPendingImagePicker : EditorAction
}

object BlockEditorReducer {
    private const val MISSING_SECTION_BANNER = "Section was removed"
    private const val MISSING_NOTE_BANNER = "Linked note not found"
    private const val DEFAULT_INK_WIDTH = 1000f
    private const val DEFAULT_INK_HEIGHT = 700f
    private const val MATH_TEMPLATE = "$$  $$"

    fun reduce(
        state: BlockEditorState,
        action: EditorAction,
        allNotes: List<Note>,
        nowMs: Long,
        newBlockId: () -> BlockId = BlockId::new,
        newCanvasId: () -> CanvasId = CanvasId::new,
        allowInsertInkCanvas: Boolean = true,
    ): BlockEditorState = when (action) {
        is EditorAction.UpdateTitle -> state.copy(
            note = state.note.copy(title = action.title, updatedAtEpochMs = nowMs),
        )

        is EditorAction.UpdateBlockText -> updateBlockText(state, action, allNotes, nowMs)

        is EditorAction.UpdateCodeBlock -> updateCodeBlock(state, action, nowMs)

        is EditorAction.UpdateInkBlock -> updateInkBlock(state, action, nowMs)

        is EditorAction.InsertBlockAfter -> if (!allowInsertInkCanvas && action.block is InkCanvasBlock) {
            state
        } else {
            insertBlockAfter(state, action.afterBlockId, action.block, nowMs, action.replaceBlankAnchor)
        }

        is EditorAction.InsertImageBlock -> {
            val imageBlock = ImageBlock(
                id = newBlockId(),
                updatedAtEpochMs = nowMs,
                imageId = action.imageId,
                mimeType = action.mimeType,
                widthPx = action.widthPx,
                heightPx = action.heightPx,
                caption = action.caption,
            )
            insertBlockAfter(state, action.afterBlockId, imageBlock, nowMs)
                .copy(pendingImagePickerForBlockId = null)
        }

        is EditorAction.DeleteBlock -> deleteBlock(state, action.blockId, nowMs)

        is EditorAction.MoveBlock -> moveBlock(state, action.blockId, action.toIndex, nowMs)

        is EditorAction.FocusBlock -> state.copy(
            focusedBlockId = action.blockId,
            popup = state.popup?.takeIf { it.blockId == action.blockId },
            pendingCursorOffset = null,
        )

        is EditorAction.SplitBlock -> splitBlock(state, action.blockId, action.splitOffset, nowMs, newBlockId)

        EditorAction.PopupMoveUp -> movePopupSelection(
            state = state,
            delta = -1,
            allNotes = allNotes,
            allowInsertInkCanvas = allowInsertInkCanvas,
        )

        EditorAction.PopupMoveDown -> movePopupSelection(
            state = state,
            delta = 1,
            allNotes = allNotes,
            allowInsertInkCanvas = allowInsertInkCanvas,
        )

        EditorAction.PopupConfirm -> confirmPopup(
            state = state,
            allNotes = allNotes,
            nowMs = nowMs,
            newBlockId = newBlockId,
            newCanvasId = newCanvasId,
            allowInsertInkCanvas = allowInsertInkCanvas,
        )

        EditorAction.PopupDismiss -> state.copy(popup = null, pendingCursorOffset = null)

        is EditorAction.SelectLinkPickerNote -> selectLinkPickerNote(state, action.noteId, allNotes, nowMs)

        is EditorAction.NavigateToTarget -> navigateToTarget(state, action, allNotes)

        EditorAction.DismissBanner -> state.copy(bannerMessage = null)

        EditorAction.ClearPendingImagePicker -> state.copy(pendingImagePickerForBlockId = null)
    }

    fun matchingSlashCommands(
        query: String,
        allowInsertInkCanvas: Boolean = true,
    ): List<SlashCommand> {
        val allowed = if (allowInsertInkCanvas) {
            SlashCommand.entries
        } else {
            SlashCommand.entries.filter { it != SlashCommand.INK }
        }
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return allowed
        return allowed.filter {
            it.command.contains(trimmed, ignoreCase = true) ||
                it.label.contains(trimmed, ignoreCase = true)
        }
    }

    fun matchingLinkNotes(query: String, allNotes: List<Note>): List<Note> {
        val trimmed = query.trim()
        return allNotes.filter { note ->
            note.deletedAtEpochMs == null &&
                (trimmed.isEmpty() || note.title.contains(trimmed, ignoreCase = true))
        }
    }

    fun matchingLinkSections(noteId: NoteId, query: String, allNotes: List<Note>): List<HeadingBlock> {
        val target = allNotes.firstOrNull { it.id == noteId && it.deletedAtEpochMs == null }
            ?: return emptyList()
        val trimmed = query.trim()
        return target.blocks.filterIsInstance<HeadingBlock>().filter { heading ->
            trimmed.isEmpty() || heading.text.contains(trimmed, ignoreCase = true)
        }
    }

    private fun updateBlockText(
        state: BlockEditorState,
        action: EditorAction.UpdateBlockText,
        allNotes: List<Note>,
        nowMs: Long,
    ): BlockEditorState {
        val index = state.note.blocks.indexOfFirst { it.id == action.blockId }
        if (index == -1) return state

        val block = state.note.blocks[index]
        if (block is TextBlock) {
            val shortcutBlock = tryApplyMarkdownShortcut(block, action.text, nowMs)
            if (shortcutBlock != null) {
                return state.copy(
                    note = state.note.replaceBlockAt(index, shortcutBlock, nowMs),
                    focusedBlockId = shortcutBlock.id,
                    popup = null,
                    pendingCursorOffset = null,
                )
            }
        }

        val updatedBlock = when (block) {
            is TextBlock -> block.copy(text = action.text, updatedAtEpochMs = nowMs)
            is HeadingBlock -> block.copy(text = action.text, updatedAtEpochMs = nowMs)
            is ImageBlock -> block.copy(caption = action.text.ifBlank { null }, updatedAtEpochMs = nowMs)
            else -> return state
        }
        val popup = if (block is ImageBlock) {
            null
        } else {
            detectPopup(
                blockId = action.blockId,
                text = action.text,
                cursorOffset = action.cursorOffset,
                allowSlash = block is TextBlock,
                allNotes = allNotes,
                previousPopup = state.popup,
            )
        }
        return state.copy(
            note = state.note.replaceBlockAt(index, updatedBlock, nowMs),
            focusedBlockId = action.blockId,
            popup = popup,
            pendingCursorOffset = null,
        )
    }

    private fun tryApplyMarkdownShortcut(block: TextBlock, text: String, nowMs: Long): Block? = when {
        text.startsWith("# ") -> HeadingBlock(
            id = block.id,
            level = 1,
            updatedAtEpochMs = nowMs,
            text = text.removePrefix("# "),
        )

        text.startsWith("## ") -> HeadingBlock(
            id = block.id,
            level = 2,
            updatedAtEpochMs = nowMs,
            text = text.removePrefix("## "),
        )

        text.startsWith("### ") -> HeadingBlock(
            id = block.id,
            level = 3,
            updatedAtEpochMs = nowMs,
            text = text.removePrefix("### "),
        )

        text.startsWith("```") -> {
            val newlineIdx = text.indexOf('\n')
            if (newlineIdx >= 3) {
                val language = text.substring(3, newlineIdx).trim()
                if (language.none { it.isWhitespace() || it == '`' }) {
                    CodeBlock(
                        id = block.id,
                        updatedAtEpochMs = nowMs,
                        language = language,
                        code = text.substring(newlineIdx + 1),
                    )
                } else {
                    null
                }
            } else {
                null
            }
        }

        else -> null
    }

    private fun detectPopup(
        blockId: BlockId,
        text: String,
        cursorOffset: Int,
        allowSlash: Boolean,
        allNotes: List<Note>,
        previousPopup: EditorPopup? = null,
    ): EditorPopup? {
        val cursor = cursorOffset.coerceIn(0, text.length)

        if (cursor >= 2) {
            val openIdx = text.lastIndexOf("[[", startIndex = cursor - 2)
            if (openIdx >= 0) {
                val between = text.substring(openIdx + 2, cursor)
                if (!between.contains("]]") && !between.contains('\n')) {
                    return buildLinkPicker(blockId, openIdx, cursor, between, allNotes, previousPopup)
                }
            }
        }

        if (allowSlash && cursor >= 1) {
            var i = cursor - 1
            while (i >= 0 && !text[i].isWhitespace() && text[i] != '/') {
                i--
            }
            if (i >= 0 && text[i] == '/' && (i == 0 || text[i - 1].isWhitespace())) {
                val query = text.substring(i + 1, cursor)
                return EditorPopup.SlashMenu(
                    blockId = blockId,
                    triggerOffset = i,
                    query = query,
                    selectedIndex = 0,
                    endOffset = cursor,
                )
            }
        }

        return null
    }

    private fun buildLinkPicker(
        blockId: BlockId,
        openIdx: Int,
        cursor: Int,
        between: String,
        allNotes: List<Note>,
        previousPopup: EditorPopup? = null,
    ): EditorPopup.LinkPicker {
        val hashIdx = between.indexOf('#')
        if (hashIdx != -1) {
            val notePart = between.substring(0, hashIdx).trim()
            val sectionPart = between.substring(hashIdx + 1)
            val previouslySelected = (previousPopup as? EditorPopup.LinkPicker)?.selectedNoteId?.let { prevId ->
                allNotes.firstOrNull {
                    it.id == prevId && it.deletedAtEpochMs == null && it.title.equals(notePart, ignoreCase = true)
                }
            }
            val matchedNote = previouslySelected ?: findBestMatchingNote(notePart, allNotes)
            if (matchedNote != null) {
                return EditorPopup.LinkPicker(
                    blockId = blockId,
                    triggerOffset = openIdx,
                    query = sectionPart,
                    selectedNoteId = matchedNote.id,
                    selectedIndex = 0,
                    endOffset = cursor,
                )
            }
        }
        return EditorPopup.LinkPicker(
            blockId = blockId,
            triggerOffset = openIdx,
            query = between,
            selectedNoteId = null,
            selectedIndex = 0,
            endOffset = cursor,
        )
    }

    private fun findBestMatchingNote(query: String, allNotes: List<Note>): Note? {
        if (query.isEmpty()) return null
        val active = allNotes.filter { it.deletedAtEpochMs == null }
        return active.firstOrNull { it.title.equals(query, ignoreCase = true) }
            ?: active.firstOrNull { it.title.startsWith(query, ignoreCase = true) }
            ?: active.firstOrNull { it.title.contains(query, ignoreCase = true) }
    }

    private fun movePopupSelection(
        state: BlockEditorState,
        delta: Int,
        allNotes: List<Note>,
        allowInsertInkCanvas: Boolean,
    ): BlockEditorState {
        val popup = state.popup ?: return state
        val count = when (popup) {
            is EditorPopup.SlashMenu -> matchingSlashCommands(popup.query, allowInsertInkCanvas).size
            is EditorPopup.LinkPicker -> if (popup.selectedNoteId == null) {
                matchingLinkNotes(popup.query, allNotes).size
            } else {
                matchingLinkSections(popup.selectedNoteId, popup.query, allNotes).size
            }
        }
        if (count <= 0) return state
        val nextIndex = (popup.selectedIndex + delta).mod(count)
        val updated = when (popup) {
            is EditorPopup.SlashMenu -> popup.copy(selectedIndex = nextIndex)
            is EditorPopup.LinkPicker -> popup.copy(selectedIndex = nextIndex)
        }
        return state.copy(popup = updated)
    }

    private fun confirmPopup(
        state: BlockEditorState,
        allNotes: List<Note>,
        nowMs: Long,
        newBlockId: () -> BlockId,
        newCanvasId: () -> CanvasId,
        allowInsertInkCanvas: Boolean,
    ): BlockEditorState = when (val popup = state.popup) {
        null -> state
        is EditorPopup.SlashMenu -> confirmSlashMenu(
            state = state,
            popup = popup,
            nowMs = nowMs,
            newBlockId = newBlockId,
            newCanvasId = newCanvasId,
            allowInsertInkCanvas = allowInsertInkCanvas,
        )
        is EditorPopup.LinkPicker -> confirmLinkPicker(state, popup, allNotes, nowMs)
    }

    private fun confirmSlashMenu(
        state: BlockEditorState,
        popup: EditorPopup.SlashMenu,
        nowMs: Long,
        newBlockId: () -> BlockId,
        newCanvasId: () -> CanvasId,
        allowInsertInkCanvas: Boolean,
    ): BlockEditorState {
        val candidates = matchingSlashCommands(popup.query, allowInsertInkCanvas)
        if (candidates.isEmpty()) return state

        val index = state.note.blocks.indexOfFirst { it.id == popup.blockId }
        if (index == -1) return state.copy(popup = null)

        val block = state.note.blocks[index]
        val currentText = block.textOrNull() ?: return state.copy(popup = null)
        val start = popup.triggerOffset.coerceIn(0, currentText.length)
        val end = popup.endOffset.coerceIn(start, currentText.length)
        val before = currentText.substring(0, start)
        val after = currentText.substring(end)
        val command = candidates[popup.selectedIndex.coerceIn(0, candidates.lastIndex)]

        return when (command) {
            SlashCommand.MATH -> {
                val updated = block.withText(before + MATH_TEMPLATE + after, nowMs)
                state.copy(
                    note = state.note.replaceBlockAt(index, updated, nowMs),
                    focusedBlockId = block.id,
                    popup = null,
                    pendingCursorOffset = block.id to (start + MATH_TEMPLATE.length / 2),
                )
            }

            SlashCommand.IMAGE -> {
                val updated = block.withText(before + after, nowMs)
                state.copy(
                    note = state.note.replaceBlockAt(index, updated, nowMs),
                    focusedBlockId = block.id,
                    popup = null,
                    pendingImagePickerForBlockId = block.id,
                    pendingCursorOffset = block.id to start,
                )
            }

            SlashCommand.H1, SlashCommand.H2, SlashCommand.H3 -> {
                val level = when (command) {
                    SlashCommand.H1 -> 1
                    SlashCommand.H2 -> 2
                    else -> 3
                }
                replaceOrInsertBlock(
                    state = state,
                    index = index,
                    block = block,
                    before = before,
                    after = after,
                    nowMs = nowMs,
                    createBlock = { id -> HeadingBlock(id, level, nowMs, after.trimStart()) },
                    newBlockId = newBlockId,
                )
            }

            SlashCommand.CODE -> replaceOrInsertBlock(
                state = state,
                index = index,
                block = block,
                before = before,
                after = after,
                nowMs = nowMs,
                createBlock = { id -> CodeBlock(id, nowMs, language = "", code = after.trimStart()) },
                newBlockId = newBlockId,
            )

            SlashCommand.INK -> {
                val remaining = before + after
                if (remaining.isBlank()) {
                    val inkBlock = InkCanvasBlock(
                        id = block.id,
                        updatedAtEpochMs = nowMs,
                        canvasId = newCanvasId(),
                        logicalWidth = DEFAULT_INK_WIDTH,
                        logicalHeight = DEFAULT_INK_HEIGHT,
                        background = PaperBackground.GRID,
                    )
                    state.copy(
                        note = state.note.replaceBlockAt(index, inkBlock, nowMs),
                        focusedBlockId = inkBlock.id,
                        popup = null,
                        pendingCursorOffset = null,
                    )
                } else {
                    val kept = block.withText(remaining, nowMs)
                    val inkBlock = InkCanvasBlock(
                        id = newBlockId(),
                        updatedAtEpochMs = nowMs,
                        canvasId = newCanvasId(),
                        logicalWidth = DEFAULT_INK_WIDTH,
                        logicalHeight = DEFAULT_INK_HEIGHT,
                        background = PaperBackground.GRID,
                    )
                    val blocks = state.note.blocks.toMutableList().apply {
                        this[index] = kept
                        add(index + 1, inkBlock)
                    }
                    state.copy(
                        note = state.note.copy(blocks = blocks, updatedAtEpochMs = nowMs),
                        focusedBlockId = inkBlock.id,
                        popup = null,
                        pendingCursorOffset = null,
                    )
                }
            }
        }
    }

    private fun replaceOrInsertBlock(
        state: BlockEditorState,
        index: Int,
        block: Block,
        before: String,
        after: String,
        nowMs: Long,
        createBlock: (BlockId) -> Block,
        newBlockId: () -> BlockId,
    ): BlockEditorState = if (before.isBlank()) {
        val replacement = createBlock(block.id)
        state.copy(
            note = state.note.replaceBlockAt(index, replacement, nowMs),
            focusedBlockId = replacement.id,
            popup = null,
            pendingCursorOffset = null,
        )
    } else {
        val kept = block.withText(before.trimEnd(), nowMs)
        val inserted = createBlock(newBlockId())
        val blocks = state.note.blocks.toMutableList().apply {
            this[index] = kept
            add(index + 1, inserted)
        }
        state.copy(
            note = state.note.copy(blocks = blocks, updatedAtEpochMs = nowMs),
            focusedBlockId = inserted.id,
            popup = null,
            pendingCursorOffset = null,
        )
    }

    private fun confirmLinkPicker(
        state: BlockEditorState,
        popup: EditorPopup.LinkPicker,
        allNotes: List<Note>,
        nowMs: Long,
    ): BlockEditorState {
        val token = if (popup.selectedNoteId == null) {
            val candidates = matchingLinkNotes(popup.query, allNotes)
            if (candidates.isEmpty()) return state
            val chosen = candidates[popup.selectedIndex.coerceIn(0, candidates.lastIndex)]
            "[[note:${chosen.id.value}]]"
        } else {
            val candidates = matchingLinkSections(popup.selectedNoteId, popup.query, allNotes)
            if (candidates.isEmpty()) return state
            val chosen = candidates[popup.selectedIndex.coerceIn(0, candidates.lastIndex)]
            "[[note:${popup.selectedNoteId.value}#${chosen.id.value}]]"
        }

        val index = state.note.blocks.indexOfFirst { it.id == popup.blockId }
        if (index == -1) return state.copy(popup = null, pendingCursorOffset = null)

        val block = state.note.blocks[index]
        val currentText = block.textOrNull() ?: return state.copy(popup = null, pendingCursorOffset = null)
        val start = popup.triggerOffset.coerceIn(0, currentText.length)
        val end = popup.endOffset.coerceIn(start, currentText.length)
        val replaced = currentText.substring(0, start) + token + currentText.substring(end)

        return state.copy(
            note = state.note.replaceBlockAt(index, block.withText(replaced, nowMs), nowMs),
            focusedBlockId = block.id,
            popup = null,
            pendingCursorOffset = block.id to (start + token.length),
        )
    }

    private fun selectLinkPickerNote(
        state: BlockEditorState,
        noteId: NoteId,
        allNotes: List<Note>,
        nowMs: Long,
    ): BlockEditorState {
        val popup = state.popup as? EditorPopup.LinkPicker ?: return state
        val targetNote = allNotes.firstOrNull { it.id == noteId && it.deletedAtEpochMs == null }
            ?: return state
        val index = state.note.blocks.indexOfFirst { it.id == popup.blockId }
        if (index == -1) return state.copy(popup = null, pendingCursorOffset = null)

        val block = state.note.blocks[index]
        val currentText = block.textOrNull() ?: return state.copy(popup = null, pendingCursorOffset = null)
        val start = popup.triggerOffset.coerceIn(0, currentText.length)
        val end = popup.endOffset.coerceIn(start, currentText.length)
        val prefix = "[[${targetNote.title}#"
        val replaced = currentText.substring(0, start) + prefix + currentText.substring(end)
        val newEndOffset = start + prefix.length

        return state.copy(
            note = state.note.replaceBlockAt(index, block.withText(replaced, nowMs), nowMs),
            focusedBlockId = block.id,
            popup = popup.copy(
                triggerOffset = start,
                endOffset = newEndOffset,
                selectedNoteId = noteId,
                query = "",
                selectedIndex = 0,
            ),
            pendingCursorOffset = block.id to newEndOffset,
        )
    }

    private fun navigateToTarget(
        state: BlockEditorState,
        action: EditorAction.NavigateToTarget,
        allNotes: List<Note>,
    ): BlockEditorState {
        val targetNote = allNotes.firstOrNull {
            it.id == action.targetNoteId && it.deletedAtEpochMs == null
        } ?: return state.copy(
            popup = null,
            bannerMessage = MISSING_NOTE_BANNER,
            pendingCursorOffset = null,
        )

        val targetSectionId = action.targetSectionId
        if (targetSectionId == null) {
            return state.copy(
                note = targetNote,
                focusedBlockId = null,
                highlightSectionId = null,
                popup = null,
                bannerMessage = null,
                pendingImagePickerForBlockId = null,
                pendingCursorOffset = null,
            )
        }

        val hasSection = targetNote.blocks.any { it is HeadingBlock && it.id == targetSectionId }
        return if (hasSection) {
            state.copy(
                note = targetNote,
                focusedBlockId = null,
                highlightSectionId = targetSectionId,
                popup = null,
                bannerMessage = null,
                pendingImagePickerForBlockId = null,
                pendingCursorOffset = null,
            )
        } else {
            state.copy(
                note = targetNote,
                focusedBlockId = null,
                highlightSectionId = null,
                popup = null,
                bannerMessage = MISSING_SECTION_BANNER,
                pendingImagePickerForBlockId = null,
                pendingCursorOffset = null,
            )
        }
    }

    private fun updateCodeBlock(
        state: BlockEditorState,
        action: EditorAction.UpdateCodeBlock,
        nowMs: Long,
    ): BlockEditorState {
        val index = state.note.blocks.indexOfFirst { it.id == action.blockId }
        if (index == -1) return state
        val block = state.note.blocks[index] as? CodeBlock ?: return state
        val updated = block.copy(
            language = action.language,
            code = action.code,
            updatedAtEpochMs = nowMs,
        )
        return state.copy(
            note = state.note.replaceBlockAt(index, updated, nowMs),
            focusedBlockId = block.id,
            pendingCursorOffset = null,
        )
    }

    private fun updateInkBlock(
        state: BlockEditorState,
        action: EditorAction.UpdateInkBlock,
        nowMs: Long,
    ): BlockEditorState {
        val index = state.note.blocks.indexOfFirst { it.id == action.blockId }
        if (index == -1) return state
        val block = state.note.blocks[index] as? InkCanvasBlock ?: return state
        val sanitizedHeight = if (action.logicalHeight.isFinite()) {
            action.logicalHeight.coerceAtLeast(MIN_CANVAS_HEIGHT)
        } else {
            block.logicalHeight
        }
        if (block.logicalHeight == sanitizedHeight && block.background == action.background) {
            return state
        }
        val updated = block.copy(
            logicalHeight = sanitizedHeight,
            background = action.background,
            updatedAtEpochMs = nowMs,
        )
        return state.copy(
            note = state.note.replaceBlockAt(index, updated, nowMs),
        )
    }

    private fun insertBlockAfter(
        state: BlockEditorState,
        afterBlockId: BlockId?,
        block: Block,
        nowMs: Long,
        replaceBlankAnchor: Boolean = false,
    ): BlockEditorState {
        val stamped = block.withUpdatedAt(nowMs)
        val blocks = state.note.blocks.toMutableList()
        val afterIndex = afterBlockId?.let { id -> blocks.indexOfFirst { it.id == id } } ?: -1
        val anchorIsSoleBlankText = replaceBlankAnchor &&
            blocks.size == 1 &&
            afterIndex == 0 &&
            (blocks[0] as? TextBlock)?.text?.isBlank() == true
        when {
            anchorIsSoleBlankText -> blocks[0] = stamped
            afterIndex == -1 -> blocks.add(stamped)
            else -> blocks.add(afterIndex + 1, stamped)
        }
        return state.copy(
            note = state.note.copy(blocks = blocks, updatedAtEpochMs = nowMs),
            focusedBlockId = stamped.id,
            popup = null,
            pendingCursorOffset = null,
        )
    }

    private fun deleteBlock(state: BlockEditorState, blockId: BlockId, nowMs: Long): BlockEditorState {
        val index = state.note.blocks.indexOfFirst { it.id == blockId }
        if (index == -1) return state
        val blocks = state.note.blocks.toMutableList().apply { removeAt(index) }
        val nextFocus = when {
            blocks.isEmpty() -> null
            index > 0 -> blocks[index - 1].id
            else -> blocks[0].id
        }
        return state.copy(
            note = state.note.copy(blocks = blocks, updatedAtEpochMs = nowMs),
            focusedBlockId = nextFocus,
            highlightSectionId = state.highlightSectionId.takeUnless { it == blockId },
            popup = state.popup?.takeUnless { it.blockId == blockId },
            pendingImagePickerForBlockId = state.pendingImagePickerForBlockId.takeUnless { it == blockId },
            pendingCursorOffset = null,
        )
    }

    private fun moveBlock(
        state: BlockEditorState,
        blockId: BlockId,
        toIndex: Int,
        nowMs: Long,
    ): BlockEditorState {
        val fromIndex = state.note.blocks.indexOfFirst { it.id == blockId }
        if (fromIndex == -1 || state.note.blocks.size <= 1) return state
        val targetIndex = toIndex.coerceIn(0, state.note.blocks.lastIndex)
        if (fromIndex == targetIndex) return state
        val blocks = state.note.blocks.toMutableList()
        val moved = blocks.removeAt(fromIndex)
        blocks.add(targetIndex, moved)
        return state.copy(
            note = state.note.copy(blocks = blocks, updatedAtEpochMs = nowMs),
        )
    }

    private fun splitBlock(
        state: BlockEditorState,
        blockId: BlockId,
        splitOffset: Int,
        nowMs: Long,
        newBlockId: () -> BlockId,
    ): BlockEditorState {
        val index = state.note.blocks.indexOfFirst { it.id == blockId }
        if (index == -1) return state
        val block = state.note.blocks[index]
        val text = block.textOrNull() ?: return state
        val offset = splitOffset.coerceIn(0, text.length)
        val firstPart = text.substring(0, offset)
        val secondPart = text.substring(offset)

        val updatedFirst = block.withText(firstPart, nowMs)
        val inserted = TextBlock(
            id = newBlockId(),
            style = TextStyle.PARAGRAPH,
            updatedAtEpochMs = nowMs,
            text = secondPart,
        )
        val blocks = state.note.blocks.toMutableList().apply {
            this[index] = updatedFirst
            add(index + 1, inserted)
        }
        return state.copy(
            note = state.note.copy(blocks = blocks, updatedAtEpochMs = nowMs),
            focusedBlockId = inserted.id,
            popup = null,
            pendingCursorOffset = inserted.id to 0,
        )
    }

    private fun Note.replaceBlockAt(index: Int, block: Block, nowMs: Long): Note {
        val updated = blocks.toMutableList().apply { this[index] = block }
        return copy(blocks = updated, updatedAtEpochMs = nowMs)
    }

    private fun Block.textOrNull(): String? = when (this) {
        is TextBlock -> text
        is HeadingBlock -> text
        else -> null
    }

    private fun Block.withText(newText: String, nowMs: Long): Block = when (this) {
        is TextBlock -> copy(text = newText, updatedAtEpochMs = nowMs)
        is HeadingBlock -> copy(text = newText, updatedAtEpochMs = nowMs)
        else -> this
    }

    private fun Block.withUpdatedAt(nowMs: Long): Block = when (this) {
        is HeadingBlock -> copy(updatedAtEpochMs = nowMs)
        is TextBlock -> copy(updatedAtEpochMs = nowMs)
        is CodeBlock -> copy(updatedAtEpochMs = nowMs)
        is ImageBlock -> copy(updatedAtEpochMs = nowMs)
        is InkCanvasBlock -> copy(updatedAtEpochMs = nowMs)
    }
}

package com.sketchify.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchify.data.BacklinkRecord
import com.sketchify.data.ImageAssetStore
import com.sketchify.data.ResolvedLink
import com.sketchify.domain.model.Block
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.CodeBlock
import com.sketchify.domain.model.HeadingBlock
import com.sketchify.domain.model.ImageBlock
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle as BlockTextStyle
import com.sketchify.ui.theme.SketchifyTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

@Composable
fun NoteEditorScreen(
    state: BlockEditorState,
    backlinks: List<BacklinkRecord>,
    resolveLink: (NoteId, BlockId?) -> ResolvedLink,
    onAction: (EditorAction) -> Unit,
    onNavigateLink: (NoteId, BlockId?) -> Unit,
    onPasteImage: () -> Unit,
    inkCanvasSlot: @Composable (InkCanvasBlock) -> Unit,
    allNotes: List<Note> = emptyList(),
    imageAssetStore: ImageAssetStore? = null,
    onRequestImagePicker: ((afterBlockId: BlockId?) -> Unit)? = null,
    allowInsertInkCanvas: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = SketchifyTheme.colors
    val latestOnPasteImage by rememberUpdatedState(onPasteImage)
    val latestOnRequestImagePicker by rememberUpdatedState(onRequestImagePicker)
    val latestOnAction by rememberUpdatedState(onAction)

    LaunchedEffect(state.pendingImagePickerForBlockId) {
        val targetBlockId = state.pendingImagePickerForBlockId ?: return@LaunchedEffect
        val picker = latestOnRequestImagePicker
        if (picker != null) {
            picker(targetBlockId)
        } else {
            latestOnPasteImage()
        }
        latestOnAction(EditorAction.ClearPendingImagePicker)
    }

    val scrollState = rememberScrollState()
    val blockYPositions = remember(state.note.id) { mutableStateMapOf<BlockId, Int>() }

    LaunchedEffect(state.note.id) {
        if (state.highlightSectionId == null) {
            scrollState.scrollTo(0)
        }
    }

    LaunchedEffect(state.note.id, state.highlightSectionId) {
        val targetSectionId = state.highlightSectionId ?: return@LaunchedEffect
        val targetY = snapshotFlow { blockYPositions[targetSectionId] }
            .filterNotNull()
            .first()
        scrollState.animateScrollTo(targetY.coerceAtLeast(0))
    }

    val unfocusBlockIfNeeded = {
        if (state.focusedBlockId != null) {
            onAction(EditorAction.FocusBlock(null))
        }
    }
    val latestUnfocusBlockIfNeeded by rememberUpdatedState(unfocusBlockIfNeeded)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            // Pointer-only tap detection so Modifier.clickable's Key.Spacebar handler never unfocuses a focused text block.
            .pointerInput(Unit) {
                detectTapGestures(onTap = { latestUnfocusBlockIfNeeded() })
            }
            .verticalScroll(scrollState),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 840.dp)
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            state.bannerMessage?.let { message ->
                EditorBanner(
                    message = message,
                    onDismiss = { onAction(EditorAction.DismissBanner) },
                )
            }

            NoteTitleField(
                noteId = state.note.id,
                title = state.note.title,
                onChangeTitle = { onAction(EditorAction.UpdateTitle(it)) },
                onFocus = unfocusBlockIfNeeded,
            )

            HorizontalDivider(color = colors.surface0, thickness = 1.dp)

            if (state.note.blocks.isEmpty()) {
                EmptyNotePrompt(
                    onAddBlock = {
                        onAction(
                            EditorAction.InsertBlockAfter(
                                afterBlockId = null,
                                block = TextBlock(
                                    id = BlockId.new(),
                                    style = BlockTextStyle.PARAGRAPH,
                                    updatedAtEpochMs = 0L,
                                    text = "",
                                ),
                            ),
                        )
                    },
                )
            } else {
                val isSoleBlock = state.note.blocks.size == 1
                state.note.blocks.forEach { block ->
                    key(block.id.value) {
                        EditorBlockRow(
                            block = block,
                            isSoleBlock = isSoleBlock,
                            isFocused = block.id == state.focusedBlockId,
                            isHighlighted = block.id == state.highlightSectionId,
                            activePopup = state.popup?.takeIf { it.blockId == block.id },
                            pendingCursorOffset = state.pendingCursorOffset
                                ?.takeIf { it.first == block.id }
                                ?.second,
                            allNotes = allNotes,
                            imageAssetStore = imageAssetStore,
                            resolveLink = resolveLink,
                            onAction = onAction,
                            onNavigateLink = onNavigateLink,
                            onPasteImage = onPasteImage,
                            onUnfocusTextBlock = unfocusBlockIfNeeded,
                            onRequestImage = {
                                val picker = onRequestImagePicker
                                if (picker != null) picker(block.id) else onPasteImage()
                            },
                            allowInsertInkCanvas = allowInsertInkCanvas,
                            inkCanvasSlot = inkCanvasSlot,
                            modifier = Modifier.onGloballyPositioned { coords ->
                                blockYPositions[block.id] = coords.positionInParent().y.toInt()
                            },
                        )
                    }
                }

                val lastBlockId = state.note.blocks.lastOrNull()?.id
                AppendBlockFooter(
                    allowInsertInkCanvas = allowInsertInkCanvas,
                    onInsertBlock = { newBlock ->
                        val replaceBlank = shouldReplaceBlankAnchor(
                            isSoleBlock = isSoleBlock,
                            anchor = state.note.blocks.firstOrNull(),
                            inserted = newBlock,
                        )
                        onAction(
                            EditorAction.InsertBlockAfter(
                                afterBlockId = lastBlockId,
                                block = newBlock,
                                replaceBlankAnchor = replaceBlank,
                            ),
                        )
                    },
                    onInsertImage = {
                        val picker = onRequestImagePicker
                        if (picker != null) picker(lastBlockId) else onPasteImage()
                    },
                    onInsertLink = {
                        val linkBlock = TextBlock(
                            id = BlockId.new(),
                            style = BlockTextStyle.PARAGRAPH,
                            updatedAtEpochMs = 0L,
                            text = "",
                        )
                        onAction(EditorAction.InsertBlockAfter(afterBlockId = lastBlockId, block = linkBlock))
                        onAction(EditorAction.UpdateBlockText(blockId = linkBlock.id, text = "[[", cursorOffset = 2))
                    },
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            BacklinksFooter(
                backlinks = backlinks,
                onNavigateLink = onNavigateLink,
            )
        }
    }
}

@Composable
private fun EditorBanner(
    message: String,
    onDismiss: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = colors.warning.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                color = colors.warning,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "Dismiss",
                color = colors.subtext1,
                fontSize = 12.sp,
                modifier = Modifier
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun NoteTitleField(
    noteId: NoteId,
    title: String,
    onChangeTitle: (String) -> Unit,
    onFocus: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    val titleState = remember(noteId) { TextFieldState(initialText = title) }
    var lastEmitted by remember(noteId) { mutableStateOf(title) }
    var wasFocused by remember(noteId) { mutableStateOf(false) }
    val latestOnChangeTitle by rememberUpdatedState(onChangeTitle)
    val latestOnFocus by rememberUpdatedState(onFocus)

    LaunchedEffect(noteId, title) {
        if (title != lastEmitted && title != titleState.text.toString()) {
            lastEmitted = title
            titleState.setTextAndPlaceCursorAtEnd(title)
        }
    }

    LaunchedEffect(titleState, noteId) {
        snapshotFlow { titleState.text.toString() }
            .distinctUntilChanged()
            .collect { current ->
                if (current != lastEmitted) {
                    lastEmitted = current
                    latestOnChangeTitle(current)
                }
            }
    }

    BasicTextField(
        state = titleState,
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focusState ->
                if (focusState.isFocused && !wasFocused) {
                    latestOnFocus()
                }
                wasFocused = focusState.isFocused
            }
            .padding(vertical = 4.dp),
        textStyle = TextStyle(
            color = colors.text,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 36.sp,
        ),
        cursorBrush = SolidColor(colors.primary),
        lineLimits = TextFieldLineLimits.SingleLine,
        decorator = { innerTextField ->
            Box(modifier = Modifier.fillMaxWidth()) {
                if (titleState.text.isEmpty()) {
                    Text(
                        text = "Untitled Note",
                        color = colors.overlay0,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
private fun EmptyNotePrompt(onAddBlock: () -> Unit) {
    val colors = SketchifyTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onAddBlock),
        shape = RoundedCornerShape(8.dp),
        color = colors.panel,
        border = BorderStroke(1.dp, colors.surface0),
    ) {
        Text(
            text = "+ Click to add your first block (or type / for commands)",
            color = colors.overlay1,
            fontSize = 14.sp,
            modifier = Modifier.padding(14.dp),
        )
    }
}

@Composable
private fun AppendBlockFooter(
    allowInsertInkCanvas: Boolean,
    onInsertBlock: (Block) -> Unit,
    onInsertImage: () -> Unit,
    onInsertLink: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()

    Box(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (isHovered || menuExpanded) colors.surface0 else Color.Transparent)
                .hoverable(interaction)
                .clickable { menuExpanded = true }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "+",
                color = if (isHovered || menuExpanded) colors.primary else colors.overlay1,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "Add block below",
                color = if (isHovered || menuExpanded) colors.text else colors.overlay1,
                fontSize = 13.sp,
            )
        }

        BlockContextMenu(
            expanded = menuExpanded,
            allowInsertInkCanvas = allowInsertInkCanvas,
            onDismiss = { menuExpanded = false },
            onInsertBlock = { newBlock ->
                menuExpanded = false
                onInsertBlock(newBlock)
            },
            onInsertImage = {
                menuExpanded = false
                onInsertImage()
            },
            onInsertLink = {
                menuExpanded = false
                onInsertLink()
            },
            onDeleteBlock = null,
        )
    }
}

internal fun isBottomAlignedGutterBlock(block: Block): Boolean = block is InkCanvasBlock

internal fun shouldReplaceBlankAnchor(
    isSoleBlock: Boolean,
    anchor: Block?,
    inserted: Block,
): Boolean {
    if (!isSoleBlock) return false
    val anchorText = anchor as? TextBlock ?: return false
    if (anchorText.text.isNotBlank()) return false
    return !(inserted is TextBlock && inserted.text.isBlank())
}

@Composable
private fun EditorBlockRow(
    block: Block,
    isSoleBlock: Boolean,
    isFocused: Boolean,
    isHighlighted: Boolean,
    activePopup: EditorPopup?,
    pendingCursorOffset: Int?,
    allNotes: List<Note>,
    imageAssetStore: ImageAssetStore?,
    resolveLink: (NoteId, BlockId?) -> ResolvedLink,
    onAction: (EditorAction) -> Unit,
    onNavigateLink: (NoteId, BlockId?) -> Unit,
    onPasteImage: () -> Unit,
    onUnfocusTextBlock: () -> Unit,
    onRequestImage: () -> Unit,
    allowInsertInkCanvas: Boolean,
    inkCanvasSlot: @Composable (InkCanvasBlock) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SketchifyTheme.colors
    var menuExpanded by remember(block.id) { mutableStateOf(false) }
    val plusInteraction = remember { MutableInteractionSource() }
    val isPlusHovered by plusInteraction.collectIsHoveredAsState()
    val isBottomGutter = isBottomAlignedGutterBlock(block)

    val highlightModifier = if (isHighlighted) {
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.primary.copy(alpha = 0.08f))
            .border(1.dp, colors.primary.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(block.id) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            menuExpanded = true
                        }
                    }
                }
            },
        verticalAlignment = if (isBottomGutter) Alignment.Bottom else Alignment.Top,
    ) {
        Box(modifier = if (isBottomGutter) Modifier.padding(bottom = 4.dp) else Modifier.padding(top = 2.dp)) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (isPlusHovered || menuExpanded) colors.surface0 else Color.Transparent)
                    .hoverable(plusInteraction)
                    .clickable { menuExpanded = true },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+",
                    color = if (isPlusHovered || menuExpanded) colors.primary else colors.overlay1,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            BlockContextMenu(
                expanded = menuExpanded,
                allowInsertInkCanvas = allowInsertInkCanvas,
                onDismiss = { menuExpanded = false },
                onInsertBlock = { newBlock ->
                    menuExpanded = false
                    onAction(
                        EditorAction.InsertBlockAfter(
                            afterBlockId = block.id,
                            block = newBlock,
                            replaceBlankAnchor = shouldReplaceBlankAnchor(isSoleBlock, block, newBlock),
                        ),
                    )
                },
                onInsertImage = {
                    menuExpanded = false
                    onRequestImage()
                },
                onInsertLink = {
                    menuExpanded = false
                    val linkBlock = TextBlock(
                        id = BlockId.new(),
                        style = BlockTextStyle.PARAGRAPH,
                        updatedAtEpochMs = 0L,
                        text = "",
                    )
                    onAction(EditorAction.InsertBlockAfter(afterBlockId = block.id, block = linkBlock))
                    onAction(EditorAction.UpdateBlockText(blockId = linkBlock.id, text = "[[", cursorOffset = 2))
                },
                onDeleteBlock = {
                    menuExpanded = false
                    onAction(EditorAction.DeleteBlock(block.id))
                },
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .then(highlightModifier),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (block) {
                is HeadingBlock -> {
                    if (isFocused) {
                        EditableTextBlockField(
                            blockId = block.id,
                            text = block.text,
                            headingLevel = block.level,
                            hasActivePopup = activePopup != null,
                            pendingCursorOffset = pendingCursorOffset,
                            onChangeText = { text, cursor ->
                                onAction(EditorAction.UpdateBlockText(block.id, text, cursor))
                            },
                            onAction = onAction,
                            onPasteImage = onPasteImage,
                        )
                    } else {
                        RenderedBlockView(
                            rawText = block.text,
                            isHeadingLevel = block.level,
                            resolveLink = resolveLink,
                            onClickLink = onNavigateLink,
                            onRequestEdit = { onAction(EditorAction.FocusBlock(block.id)) },
                        )
                    }
                }

                is TextBlock -> {
                    if (isFocused) {
                        EditableTextBlockField(
                            blockId = block.id,
                            text = block.text,
                            headingLevel = null,
                            hasActivePopup = activePopup != null,
                            pendingCursorOffset = pendingCursorOffset,
                            onChangeText = { text, cursor ->
                                onAction(EditorAction.UpdateBlockText(block.id, text, cursor))
                            },
                            onAction = onAction,
                            onPasteImage = onPasteImage,
                        )
                    } else {
                        RenderedBlockView(
                            rawText = block.text,
                            isHeadingLevel = null,
                            resolveLink = resolveLink,
                            onClickLink = onNavigateLink,
                            onRequestEdit = { onAction(EditorAction.FocusBlock(block.id)) },
                        )
                    }
                }

                is CodeBlock -> {
                    CodeBlockView(
                        block = block,
                        onChangeLanguage = { lang ->
                            onAction(EditorAction.UpdateCodeBlock(block.id, lang, block.code))
                        },
                        onChangeSource = { source ->
                            onAction(EditorAction.UpdateCodeBlock(block.id, block.language, source))
                        },
                        onDelete = { onAction(EditorAction.DeleteBlock(block.id)) },
                        onFocus = onUnfocusTextBlock,
                    )
                }

                is ImageBlock -> {
                    ImageBlockView(
                        block = block,
                        imageAssetStore = imageAssetStore,
                        onChangeCaption = { caption ->
                            onAction(EditorAction.UpdateBlockText(block.id, caption))
                        },
                        onDelete = { onAction(EditorAction.DeleteBlock(block.id)) },
                        onFocus = onUnfocusTextBlock,
                    )
                }

                is InkCanvasBlock -> {
                    inkCanvasSlot(block)
                }
            }

            when (activePopup) {
                is EditorPopup.SlashMenu -> SlashMenuPopup(
                    popup = activePopup,
                    allowInsertInkCanvas = allowInsertInkCanvas,
                    onSelectIndex = { targetIndex ->
                        selectAndConfirmPopupIndex(activePopup.selectedIndex, targetIndex, onAction)
                    },
                )

                is EditorPopup.LinkPicker -> LinkPickerPopup(
                    popup = activePopup,
                    allNotes = allNotes,
                    onSelectIndex = { targetIndex ->
                        selectAndConfirmPopupIndex(activePopup.selectedIndex, targetIndex, onAction)
                    },
                    onDrillIntoSections = { noteId ->
                        onAction(EditorAction.SelectLinkPickerNote(noteId))
                    },
                )

                null -> Unit
            }
        }
    }
}

private fun selectAndConfirmPopupIndex(
    currentIndex: Int,
    targetIndex: Int,
    onAction: (EditorAction) -> Unit,
) {
    val delta = targetIndex - currentIndex
    if (delta > 0) {
        repeat(delta) { onAction(EditorAction.PopupMoveDown) }
    } else if (delta < 0) {
        repeat(-delta) { onAction(EditorAction.PopupMoveUp) }
    }
    onAction(EditorAction.PopupConfirm)
}

@Composable
private fun EditableTextBlockField(
    blockId: BlockId,
    text: String,
    headingLevel: Int?,
    hasActivePopup: Boolean,
    pendingCursorOffset: Int?,
    onChangeText: (String, Int) -> Unit,
    onAction: (EditorAction) -> Unit,
    onPasteImage: () -> Unit,
) {
    val textState = remember(blockId) {
        val initialCursor = pendingCursorOffset?.coerceIn(0, text.length) ?: text.length
        TextFieldState(initialText = text, initialSelection = TextRange(initialCursor))
    }
    var lastEmitted by remember(blockId) { mutableStateOf(text) }
    val focusRequester = remember(blockId) { FocusRequester() }
    val latestOnChangeText by rememberUpdatedState(onChangeText)
    val latestHasPopup by rememberUpdatedState(hasActivePopup)

    LaunchedEffect(blockId) {
        focusRequester.requestFocus()
    }

    LaunchedEffect(blockId, text, pendingCursorOffset) {
        val targetCursor = pendingCursorOffset?.coerceIn(0, text.length)
        val externalTextChanged = text != lastEmitted && text != textState.text.toString()
        if (targetCursor != null) {
            lastEmitted = text
            textState.edit {
                if (asCharSequence().toString() != text) {
                    replace(0, length, text)
                }
                selection = TextRange(targetCursor)
            }
            focusRequester.requestFocus()
        } else if (externalTextChanged) {
            lastEmitted = text
            textState.setTextAndPlaceCursorAtEnd(text)
        }
    }

    LaunchedEffect(textState, blockId) {
        snapshotFlow { textState.text.toString() to textState.selection.end }
            .distinctUntilChanged()
            .collect { (current, cursor) ->
                if (current != lastEmitted) {
                    lastEmitted = current
                    latestOnChangeText(current, cursor)
                }
            }
    }

    val colors = SketchifyTheme.colors
    val textStyle = remember(headingLevel, colors.text) {
        editorTextStyleForHeading(headingLevel, colors.text)
    }

    BasicTextField(
        state = textState,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .clip(RoundedCornerShape(6.dp))
            .background(colors.panel)
            .border(1.dp, colors.secondary.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (latestHasPopup) {
                    when (event.key) {
                        Key.DirectionUp -> {
                            onAction(EditorAction.PopupMoveUp)
                            true
                        }
                        Key.DirectionDown -> {
                            onAction(EditorAction.PopupMoveDown)
                            true
                        }
                        Key.Enter, Key.NumPadEnter -> {
                            onAction(EditorAction.PopupConfirm)
                            true
                        }
                        Key.Escape -> {
                            onAction(EditorAction.PopupDismiss)
                            true
                        }
                        else -> false
                    }
                } else {
                    when {
                        (event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isShiftPressed -> {
                            val currentText = textState.text.toString()
                            if (headingLevel == null && isPendingCodeFence(currentText)) {
                                false
                            } else {
                                if (currentText != lastEmitted) {
                                    lastEmitted = currentText
                                    latestOnChangeText(currentText, textState.selection.end)
                                }
                                onAction(EditorAction.SplitBlock(blockId, textState.selection.start))
                                true
                            }
                        }
                        event.key == Key.Escape -> {
                            onAction(EditorAction.FocusBlock(null))
                            true
                        }
                        (event.isCtrlPressed || event.isMetaPressed) && event.isShiftPressed && event.key == Key.V -> {
                            onPasteImage()
                            true
                        }
                        else -> false
                    }
                }
            },
        textStyle = textStyle,
        cursorBrush = SolidColor(colors.primary),
        decorator = { innerTextField ->
            Box(modifier = Modifier.fillMaxWidth()) {
                if (textState.text.isEmpty()) {
                    Text(
                        text = if (headingLevel != null) "Heading $headingLevel" else "Type '/' for commands or '[[' to link...",
                        color = colors.overlay0,
                        style = textStyle,
                    )
                }
                innerTextField()
            }
        },
    )
}

private fun isPendingCodeFence(text: String): Boolean {
    if (!text.startsWith("```") || text.contains('\n')) return false
    val language = text.substring(3).trim()
    return language.none { it.isWhitespace() || it == '`' }
}

private fun editorTextStyleForHeading(level: Int?, textColor: Color): TextStyle = when (level) {
    1 -> TextStyle(color = textColor, fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
    2 -> TextStyle(color = textColor, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp)
    3 -> TextStyle(color = textColor, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp)
    else -> TextStyle(color = textColor, fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp)
}

@Composable
private fun BlockContextMenu(
    expanded: Boolean,
    allowInsertInkCanvas: Boolean,
    onDismiss: () -> Unit,
    onInsertBlock: (Block) -> Unit,
    onInsertImage: () -> Unit,
    onInsertLink: () -> Unit,
    onDeleteBlock: (() -> Unit)?,
) {
    val colors = SketchifyTheme.colors
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = colors.surface0,
    ) {
        DropdownMenuItem(
            text = { Text("Heading 1", color = colors.text, fontSize = 13.sp) },
            onClick = { onInsertBlock(HeadingBlock(BlockId.new(), 1, 0L, "")) },
        )
        DropdownMenuItem(
            text = { Text("Heading 2", color = colors.text, fontSize = 13.sp) },
            onClick = { onInsertBlock(HeadingBlock(BlockId.new(), 2, 0L, "")) },
        )
        DropdownMenuItem(
            text = { Text("Text", color = colors.text, fontSize = 13.sp) },
            onClick = { onInsertBlock(TextBlock(BlockId.new(), BlockTextStyle.PARAGRAPH, 0L, "")) },
        )
        DropdownMenuItem(
            text = { Text("Code Block", color = colors.text, fontSize = 13.sp) },
            onClick = { onInsertBlock(CodeBlock(BlockId.new(), 0L, language = "kotlin", code = "")) },
        )
        DropdownMenuItem(
            text = { Text("LaTeX Math", color = colors.text, fontSize = 13.sp) },
            onClick = { onInsertBlock(TextBlock(BlockId.new(), BlockTextStyle.PARAGRAPH, 0L, "$$  $$")) },
        )
        DropdownMenuItem(
            text = { Text("Image Block", color = colors.text, fontSize = 13.sp) },
            onClick = onInsertImage,
        )
        if (allowInsertInkCanvas) {
            DropdownMenuItem(
                text = { Text("Ink Canvas", color = colors.text, fontSize = 13.sp) },
                onClick = { onInsertBlock(InkCanvasBlock(BlockId.new(), 0L, CanvasId.new())) },
            )
        }
        DropdownMenuItem(
            text = { Text("Link", color = colors.blue, fontSize = 13.sp) },
            onClick = onInsertLink,
        )
        if (onDeleteBlock != null) {
            HorizontalDivider(color = colors.surface1)
            DropdownMenuItem(
                text = { Text("Delete Block", color = colors.danger, fontSize = 13.sp) },
                onClick = onDeleteBlock,
            )
        }
    }
}

@Composable
private fun SlashMenuPopup(
    popup: EditorPopup.SlashMenu,
    allowInsertInkCanvas: Boolean,
    onSelectIndex: (Int) -> Unit,
) {
    val colors = SketchifyTheme.colors
    val commands = remember(popup.query, allowInsertInkCanvas) {
        BlockEditorReducer.matchingSlashCommands(popup.query, allowInsertInkCanvas = allowInsertInkCanvas)
    }
    Surface(
        modifier = Modifier
            .widthIn(min = 240.dp, max = 340.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        shape = RoundedCornerShape(8.dp),
        color = colors.surface0,
        border = BorderStroke(1.dp, colors.surface2),
        shadowElevation = 6.dp,
    ) {
        Column(modifier = Modifier.padding(4.dp)) {
            if (commands.isEmpty()) {
                Text(
                    text = "No matching commands",
                    color = colors.overlay0,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            } else {
                commands.forEachIndexed { index, cmd ->
                    val selected = index == popup.selectedIndex.coerceIn(0, commands.lastIndex)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) colors.surface1 else Color.Transparent)
                            .clickable { onSelectIndex(index) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = cmd.label,
                                color = if (selected) colors.primary else colors.text,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = cmd.description,
                                color = colors.subtext0,
                                fontSize = 11.sp,
                            )
                        }
                        Text(
                            text = "/${cmd.command}",
                            color = colors.overlay1,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkPickerPopup(
    popup: EditorPopup.LinkPicker,
    allNotes: List<Note>,
    onSelectIndex: (Int) -> Unit,
    onDrillIntoSections: (NoteId) -> Unit,
) {
    val colors = SketchifyTheme.colors
    Surface(
        modifier = Modifier
            .widthIn(min = 260.dp, max = 380.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        shape = RoundedCornerShape(8.dp),
        color = colors.surface0,
        border = BorderStroke(1.dp, colors.surface2),
        shadowElevation = 6.dp,
    ) {
        Column(modifier = Modifier.padding(4.dp)) {
            val selectedNoteId = popup.selectedNoteId
            if (selectedNoteId == null) {
                val notes = remember(popup.query, allNotes) {
                    BlockEditorReducer.matchingLinkNotes(popup.query, allNotes)
                }
                if (notes.isEmpty()) {
                    Text(
                        text = "No matching notes",
                        color = colors.overlay0,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                } else {
                    notes.forEachIndexed { index, note ->
                        val selected = index == popup.selectedIndex.coerceIn(0, notes.lastIndex)
                        val hasHeadings = note.blocks.any { it is HeadingBlock }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (selected) colors.surface1 else Color.Transparent)
                                .clickable { onSelectIndex(index) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = note.title.ifBlank { "Untitled" },
                                color = if (selected) colors.secondary else colors.text,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (hasHeadings) {
                                Text(
                                    text = "Sections ›",
                                    color = colors.blue,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .clickable { onDrillIntoSections(note.id) }
                                        .padding(start = 8.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                val noteTitle = allNotes.firstOrNull { it.id == selectedNoteId }?.title.orEmpty()
                Text(
                    text = "Sections in ${noteTitle.ifBlank { "Untitled" }}",
                    color = colors.subtext0,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
                HorizontalDivider(color = colors.surface1)
                val sections = remember(selectedNoteId, popup.query, allNotes) {
                    BlockEditorReducer.matchingLinkSections(selectedNoteId, popup.query, allNotes)
                }
                if (sections.isEmpty()) {
                    Text(
                        text = "No matching sections",
                        color = colors.overlay0,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                } else {
                    sections.forEachIndexed { index, heading ->
                        val selected = index == popup.selectedIndex.coerceIn(0, sections.lastIndex)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (selected) colors.surface1 else Color.Transparent)
                                .clickable { onSelectIndex(index) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "#".repeat(heading.level.coerceIn(1, 3)) + " " + heading.text,
                                color = if (selected) colors.primary else colors.text,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BacklinksFooter(
    backlinks: List<BacklinkRecord>,
    onNavigateLink: (NoteId, BlockId?) -> Unit,
) {
    val colors = SketchifyTheme.colors
    var expanded by remember(backlinks.isNotEmpty()) { mutableStateOf(backlinks.isNotEmpty()) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HorizontalDivider(color = colors.surface0, thickness = 1.dp)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (expanded) "▾" else "▸",
                color = colors.overlay2,
                fontSize = 12.sp,
            )
            Text(
                text = "Backlinks (${backlinks.size})",
                color = colors.subtext0,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (expanded) {
            if (backlinks.isEmpty()) {
                Text(
                    text = "No notes link here yet.",
                    color = colors.overlay0,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 18.dp),
                )
            } else {
                backlinks.forEach { record ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onNavigateLink(record.sourceNoteId, null) },
                        shape = RoundedCornerShape(8.dp),
                        color = colors.surface0,
                        border = BorderStroke(1.dp, colors.surface1),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = record.sourceTitle.ifBlank { "Untitled" },
                                color = colors.blue,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            if (record.snippet.isNotBlank()) {
                                Text(
                                    text = record.snippet,
                                    color = colors.subtext0,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

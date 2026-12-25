package com.sketchfy.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchfy.data.SearchHit
import com.sketchfy.ui.theme.CatppuccinMocha
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun QuickSearchModal(
    isOpen: Boolean,
    onQuery: (String) -> Unit,
    hits: List<SearchHit>,
    onSelectHit: (SearchHit) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!isOpen) return

    QuickSearchModalContent(
        onQuery = onQuery,
        hits = hits,
        onSelectHit = onSelectHit,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

@Composable
private fun QuickSearchModalContent(
    onQuery: (String) -> Unit,
    hits: List<SearchHit>,
    onSelectHit: (SearchHit) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textFieldState = remember { TextFieldState() }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var selectedIndex by remember { mutableIntStateOf(0) }
    var keyboardScrollNonce by remember { mutableIntStateOf(0) }

    val latestOnQuery by rememberUpdatedState(onQuery)
    val latestHits by rememberUpdatedState(hits)
    val latestOnSelectHit by rememberUpdatedState(onSelectHit)
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .distinctUntilChanged()
            .collect { query ->
                selectedIndex = 0
                latestOnQuery(query)
            }
    }

    LaunchedEffect(hits.size) {
        selectedIndex = if (hits.isEmpty()) 0 else selectedIndex.coerceIn(0, hits.lastIndex)
    }

    val safeSelectedIndex = if (hits.isEmpty()) -1 else selectedIndex.coerceIn(0, hits.lastIndex)

    LaunchedEffect(keyboardScrollNonce) {
        if (keyboardScrollNonce == 0 || safeSelectedIndex !in hits.indices) return@LaunchedEffect
        val layoutInfo = listState.layoutInfo
        val visibleItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == safeSelectedIndex }
        val isFullyVisible = visibleItem != null &&
            visibleItem.offset >= layoutInfo.viewportStartOffset &&
            visibleItem.offset + visibleItem.size <= layoutInfo.viewportEndOffset
        if (!isFullyVisible) {
            listState.animateScrollToItem(safeSelectedIndex)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CatppuccinMocha.Crust.copy(alpha = 0.72f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Escape -> {
                        latestOnDismiss()
                        true
                    }
                    Key.DirectionDown -> {
                        if (latestHits.isNotEmpty()) {
                            selectedIndex = (selectedIndex + 1).coerceAtMost(latestHits.lastIndex)
                            keyboardScrollNonce++
                        }
                        true
                    }
                    Key.DirectionUp -> {
                        if (latestHits.isNotEmpty()) {
                            selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                            keyboardScrollNonce++
                        }
                        true
                    }
                    Key.Enter, Key.NumPadEnter -> {
                        if (latestHits.isNotEmpty()) {
                            val idx = selectedIndex.coerceIn(0, latestHits.lastIndex)
                            latestOnSelectHit(latestHits[idx])
                        }
                        true
                    }
                    else -> false
                }
            }
            .padding(top = 72.dp, start = 24.dp, end = 24.dp, bottom = 24.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 360.dp, max = 620.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(12.dp),
            color = CatppuccinMocha.Mantle,
            border = BorderStroke(1.dp, CatppuccinMocha.Surface1),
            shadowElevation = 16.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SearchInputBar(
                    state = textFieldState,
                    focusRequester = focusRequester,
                )

                HorizontalDivider(color = CatppuccinMocha.Surface1, thickness = 1.dp)

                val queryText = textFieldState.text.toString()
                if (hits.isEmpty()) {
                    SearchEmptyState(isQueryBlank = queryText.isBlank())
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .padding(vertical = 6.dp, horizontal = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        itemsIndexed(
                            items = hits,
                            key = { index, hit -> "${hit.noteId.value}:${hit.sectionId?.value.orEmpty()}:$index" },
                        ) { index, hit ->
                            SearchHitRow(
                                hit = hit,
                                isSelected = index == safeSelectedIndex,
                                onHover = { selectedIndex = index },
                                onClick = { onSelectHit(hit) },
                            )
                        }
                    }
                }

                HorizontalDivider(color = CatppuccinMocha.Surface1, thickness = 1.dp)

                SearchFooterHints()
            }
        }
    }
}

@Composable
private fun SearchInputBar(
    state: TextFieldState,
    focusRequester: FocusRequester,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "⌘",
            color = CatppuccinMocha.Mauve,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Box(modifier = Modifier.weight(1f)) {
            if (state.text.isEmpty()) {
                Text(
                    text = "Search notes and sections…",
                    style = TextStyle(
                        color = CatppuccinMocha.Overlay0,
                        fontSize = 15.sp,
                    ),
                )
            }
            BasicTextField(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(
                    color = CatppuccinMocha.Text,
                    fontSize = 15.sp,
                ),
                cursorBrush = SolidColor(CatppuccinMocha.Mauve),
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        KeycapBadge(label = "Esc")
    }
}

@Composable
private fun SearchEmptyState(isQueryBlank: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp, horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (isQueryBlank) {
                "Type to jump to any Note or Section"
            } else {
                "No matching Notes or Sections"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = CatppuccinMocha.Subtext0,
        )
    }
}

@Composable
private fun SearchHitRow(
    hit: SearchHit,
    isSelected: Boolean,
    onHover: () -> Unit,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    LaunchedEffect(isHovered) {
        if (isHovered) onHover()
    }

    val isSection = hit.sectionId != null
    val badgeColor = if (isSection) CatppuccinMocha.Blue else CatppuccinMocha.Mauve
    val badgeLabel = if (isSection) "Section" else "Note"

    val backgroundColor = when {
        isSelected -> CatppuccinMocha.Surface0
        isHovered -> CatppuccinMocha.Base
        else -> CatppuccinMocha.Mantle
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(backgroundColor)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(badgeColor.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = badgeLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeColor,
                )
            }
            Text(
                text = hit.title.ifBlank { "Untitled Note" },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (isSelected) CatppuccinMocha.Lavender else CatppuccinMocha.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (hit.snippet.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = hit.snippet,
                style = MaterialTheme.typography.bodySmall,
                color = CatppuccinMocha.Subtext0,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SearchFooterHints() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CatppuccinMocha.Base)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FooterHint(key = "↑↓", label = "Navigate")
        FooterHint(key = "Enter", label = "Open")
        FooterHint(key = "Esc", label = "Dismiss")
    }
}

@Composable
private fun FooterHint(key: String, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        KeycapBadge(label = key)
        Text(
            text = label,
            fontSize = 11.sp,
            color = CatppuccinMocha.Overlay0,
        )
    }
}

@Composable
private fun KeycapBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = CatppuccinMocha.Surface0,
        border = BorderStroke(1.dp, CatppuccinMocha.Surface1),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = CatppuccinMocha.Subtext0,
        )
    }
}

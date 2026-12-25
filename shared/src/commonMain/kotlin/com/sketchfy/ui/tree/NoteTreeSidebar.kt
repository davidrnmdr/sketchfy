package com.sketchfy.ui.tree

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sketchfy.domain.model.Note
import com.sketchfy.domain.model.NoteId
import com.sketchfy.ui.theme.CatppuccinMocha

private val ExpandedSidebarWidth = 260.dp
private val CollapsedSidebarWidth = 48.dp
private val IndentPerDepth = 16.dp

@Composable
fun NoteTreeSidebar(
    nodes: List<NoteTreeNode>,
    activeNoteId: NoteId?,
    trashedCount: Int,
    onSelectNote: (NoteId) -> Unit,
    onCreateNote: (NoteId?) -> Unit,
    onReparent: (NoteId, NoteId?) -> Unit,
    onTrashNote: (NoteId) -> Unit,
    onOpenGraph: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenHelp: () -> Unit,
    onSyncNow: () -> Unit,
    onToggleExpand: (NoteId) -> Unit = {},
    allNotes: List<Note> = nodes.map { it.note },
    syncStatusLabel: String? = null,
    syncStatusColor: Color = CatppuccinMocha.Blue,
    onOpenSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var collapsed by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .width(if (collapsed) CollapsedSidebarWidth else ExpandedSidebarWidth)
            .fillMaxHeight()
            .background(CatppuccinMocha.Mantle),
    ) {
        SidebarHeader(
            collapsed = collapsed,
            onToggleCollapse = { collapsed = !collapsed },
            onCreateRootNote = { onCreateNote(null) },
        )

        HorizontalDivider(color = CatppuccinMocha.Surface1, thickness = 1.dp)

        if (collapsed) {
            Spacer(modifier = Modifier.weight(1f))
            CollapsedFooter(
                onOpenGraph = onOpenGraph,
                onOpenTrash = onOpenTrash,
                onOpenHelp = onOpenHelp,
                onOpenSettings = onOpenSettings,
                onSyncNow = onSyncNow,
                syncStatusColor = syncStatusColor,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 6.dp, horizontal = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(nodes, key = { it.note.id.value }) { node ->
                    NoteTreeRow(
                        node = node,
                        isActive = node.note.id == activeNoteId,
                        allNotes = allNotes,
                        onSelect = { onSelectNote(node.note.id) },
                        onToggleExpand = { onToggleExpand(node.note.id) },
                        onCreateChild = { onCreateNote(node.note.id) },
                        onReparent = { targetId -> onReparent(node.note.id, targetId) },
                        onTrash = { onTrashNote(node.note.id) },
                    )
                }
            }

            HorizontalDivider(color = CatppuccinMocha.Surface1, thickness = 1.dp)

            SidebarFooter(
                trashedCount = trashedCount,
                onOpenGraph = onOpenGraph,
                onOpenTrash = onOpenTrash,
                onOpenHelp = onOpenHelp,
                onOpenSettings = onOpenSettings,
                onSyncNow = onSyncNow,
                syncStatusLabel = syncStatusLabel,
                syncStatusColor = syncStatusColor,
            )
        }
    }
}

@Composable
private fun SidebarHeader(
    collapsed: Boolean,
    onToggleCollapse: () -> Unit,
    onCreateRootNote: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.SpaceBetween,
    ) {
        if (!collapsed) {
            Text(
                text = "Notes",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = CatppuccinMocha.Text,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!collapsed) {
                SmallIconButton(
                    label = "+",
                    contentColor = CatppuccinMocha.Mauve,
                    onClick = onCreateRootNote,
                )
            }
            SmallIconButton(
                label = if (collapsed) "›" else "‹",
                contentColor = CatppuccinMocha.Subtext0,
                onClick = onToggleCollapse,
            )
        }
    }
}

@Composable
private fun NoteTreeRow(
    node: NoteTreeNode,
    isActive: Boolean,
    allNotes: List<Note>,
    onSelect: () -> Unit,
    onToggleExpand: () -> Unit,
    onCreateChild: () -> Unit,
    onReparent: (NoteId?) -> Unit,
    onTrash: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var menuExpanded by remember { mutableStateOf(false) }
    var showReparentTargets by remember { mutableStateOf(false) }

    val rowBackground = when {
        isActive -> CatppuccinMocha.Surface0
        isHovered -> CatppuccinMocha.Surface0.copy(alpha = 0.55f)
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(rowBackground)
            .hoverable(interactionSource)
            .clickable(onClick = onSelect)
            .padding(
                start = 6.dp + IndentPerDepth * node.depth,
                end = 4.dp,
                top = 5.dp,
                bottom = 5.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(4.dp))
                .then(
                    if (node.hasChildren) Modifier.clickable(onClick = onToggleExpand) else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (node.hasChildren) {
                Text(
                    text = if (node.isExpanded) "▾" else "▸",
                    style = MaterialTheme.typography.labelSmall,
                    color = CatppuccinMocha.Overlay2,
                )
            }
        }

        Spacer(modifier = Modifier.width(4.dp))

        Text(
            text = node.note.title.ifBlank { "Untitled" },
            style = MaterialTheme.typography.bodyMedium,
            color = if (isActive) CatppuccinMocha.Mauve else CatppuccinMocha.Text,
            fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (isHovered || isActive || menuExpanded) {
            SmallIconButton(
                label = "+",
                contentColor = CatppuccinMocha.Subtext0,
                onClick = onCreateChild,
            )

            Box {
                SmallIconButton(
                    label = "⋮",
                    contentColor = CatppuccinMocha.Subtext0,
                    onClick = {
                        showReparentTargets = false
                        menuExpanded = true
                    },
                )

                NoteContextMenu(
                    expanded = menuExpanded,
                    showReparentTargets = showReparentTargets,
                    note = node.note,
                    allNotes = allNotes,
                    onDismiss = {
                        menuExpanded = false
                        showReparentTargets = false
                    },
                    onCreateChild = {
                        menuExpanded = false
                        onCreateChild()
                    },
                    onOpenReparentTargets = { showReparentTargets = true },
                    onBackFromReparent = { showReparentTargets = false },
                    onReparent = { targetId ->
                        menuExpanded = false
                        showReparentTargets = false
                        onReparent(targetId)
                    },
                    onTrash = {
                        menuExpanded = false
                        onTrash()
                    },
                )
            }
        }
    }
}

@Composable
private fun NoteContextMenu(
    expanded: Boolean,
    showReparentTargets: Boolean,
    note: Note,
    allNotes: List<Note>,
    onDismiss: () -> Unit,
    onCreateChild: () -> Unit,
    onOpenReparentTargets: () -> Unit,
    onBackFromReparent: () -> Unit,
    onReparent: (NoteId?) -> Unit,
    onTrash: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = CatppuccinMocha.Surface0,
    ) {
        if (!showReparentTargets) {
            DropdownMenuItem(
                text = { Text("New child note", color = CatppuccinMocha.Text) },
                onClick = onCreateChild,
            )
            DropdownMenuItem(
                text = { Text("Move to…", color = CatppuccinMocha.Text) },
                onClick = onOpenReparentTargets,
            )
            HorizontalDivider(color = CatppuccinMocha.Surface1)
            DropdownMenuItem(
                text = { Text("Move to Trash", color = CatppuccinMocha.Red) },
                onClick = onTrash,
            )
        } else {
            DropdownMenuItem(
                text = { Text("← Back", color = CatppuccinMocha.Subtext0) },
                onClick = onBackFromReparent,
            )
            HorizontalDivider(color = CatppuccinMocha.Surface1)
            if (note.parentNoteId != null && canReparent(allNotes, note.id, null)) {
                DropdownMenuItem(
                    text = { Text("Root level", color = CatppuccinMocha.Lavender) },
                    onClick = { onReparent(null) },
                )
            }
            val candidates = allNotes.filter { candidate ->
                candidate.id != note.parentNoteId && canReparent(allNotes, note.id, candidate.id)
            }
            if (candidates.isEmpty() && note.parentNoteId == null) {
                DropdownMenuItem(
                    text = { Text("No valid targets", color = CatppuccinMocha.Overlay0) },
                    onClick = onBackFromReparent,
                    enabled = false,
                )
            } else {
                candidates.forEach { candidate ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = candidate.title.ifBlank { "Untitled" },
                                color = CatppuccinMocha.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = { onReparent(candidate.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SidebarFooter(
    trashedCount: Int,
    onOpenGraph: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onSyncNow: () -> Unit,
    syncStatusLabel: String?,
    syncStatusColor: Color,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        FooterRowButton(label = "Graph", onClick = onOpenGraph)
        FooterRowButton(
            label = if (trashedCount > 0) "Trash ($trashedCount)" else "Trash",
            accentColor = if (trashedCount > 0) CatppuccinMocha.Subtext1 else CatppuccinMocha.Subtext0,
            onClick = onOpenTrash,
        )
        FooterRowButton(label = "? Shortcuts", onClick = onOpenHelp)
        if (onOpenSettings != null) {
            FooterRowButton(label = "Settings", onClick = onOpenSettings)
        }
        SyncFooterRowButton(
            statusLabel = syncStatusLabel,
            statusColor = syncStatusColor,
            onClick = onSyncNow,
        )
    }
}

@Composable
private fun SyncFooterRowButton(
    statusLabel: String?,
    statusColor: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (isHovered) CatppuccinMocha.Surface0 else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "Sync",
            style = MaterialTheme.typography.bodySmall,
            color = statusColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!statusLabel.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(statusColor.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CollapsedFooter(
    onOpenGraph: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onSyncNow: () -> Unit,
    syncStatusColor: Color,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SmallIconButton(label = "◎", contentColor = CatppuccinMocha.Subtext0, onClick = onOpenGraph)
        SmallIconButton(label = "⌫", contentColor = CatppuccinMocha.Subtext0, onClick = onOpenTrash)
        SmallIconButton(label = "?", contentColor = CatppuccinMocha.Subtext0, onClick = onOpenHelp)
        if (onOpenSettings != null) {
            SmallIconButton(label = "⚙", contentColor = CatppuccinMocha.Subtext0, onClick = onOpenSettings)
        }
        SmallIconButton(label = "↻", contentColor = syncStatusColor, onClick = onSyncNow)
    }
}

@Composable
private fun FooterRowButton(
    label: String,
    accentColor: Color = CatppuccinMocha.Subtext0,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (isHovered) CatppuccinMocha.Surface0 else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SmallIconButton(
    label: String,
    contentColor: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (isHovered) CatppuccinMocha.Surface1 else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
        )
    }
}

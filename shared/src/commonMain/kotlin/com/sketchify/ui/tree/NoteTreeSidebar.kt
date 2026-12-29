package com.sketchify.ui.tree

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
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.ui.icons.SketchifyIcons
import com.sketchify.ui.theme.SketchifyTheme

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
    syncStatusColor: Color = SketchifyTheme.colors.blue,
    onOpenSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = SketchifyTheme.colors
    var collapsed by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .width(if (collapsed) CollapsedSidebarWidth else ExpandedSidebarWidth)
            .fillMaxHeight()
            .background(colors.panel),
    ) {
        SidebarHeader(
            collapsed = collapsed,
            onToggleCollapse = { collapsed = !collapsed },
            onCreateRootNote = { onCreateNote(null) },
        )

        HorizontalDivider(color = colors.surface1, thickness = 1.dp)

        if (collapsed) {
            Spacer(modifier = Modifier.weight(1f))
            CollapsedFooter(
                trashedCount = trashedCount,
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

            HorizontalDivider(color = colors.surface1, thickness = 1.dp)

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
    val colors = SketchifyTheme.colors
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
                color = colors.text,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!collapsed) {
                SmallIconButton(
                    label = "+",
                    contentColor = colors.primary,
                    onClick = onCreateRootNote,
                )
            }
            SmallIconButton(
                label = if (collapsed) "›" else "‹",
                contentColor = colors.subtext0,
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
    val colors = SketchifyTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var menuExpanded by remember { mutableStateOf(false) }
    var showReparentTargets by remember { mutableStateOf(false) }

    val rowBackground = when {
        isActive -> colors.surface0
        isHovered -> colors.surface0.copy(alpha = 0.55f)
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
                    color = colors.overlay2,
                )
            }
        }

        Spacer(modifier = Modifier.width(4.dp))

        Text(
            text = node.note.title.ifBlank { "Untitled" },
            style = MaterialTheme.typography.bodyMedium,
            color = if (isActive) colors.primary else colors.text,
            fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (isHovered || isActive || menuExpanded) {
            SmallIconButton(
                label = "+",
                contentColor = colors.subtext0,
                onClick = onCreateChild,
            )

            Box {
                SmallIconButton(
                    label = "⋮",
                    contentColor = colors.subtext0,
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
    val colors = SketchifyTheme.colors
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = colors.surface0,
    ) {
        if (!showReparentTargets) {
            DropdownMenuItem(
                text = { Text("New child note", color = colors.text) },
                onClick = onCreateChild,
            )
            DropdownMenuItem(
                text = { Text("Move to…", color = colors.text) },
                onClick = onOpenReparentTargets,
            )
            HorizontalDivider(color = colors.surface1)
            DropdownMenuItem(
                text = { Text("Move to Trash", color = colors.danger) },
                onClick = onTrash,
            )
        } else {
            DropdownMenuItem(
                text = { Text("← Back", color = colors.subtext0) },
                onClick = onBackFromReparent,
            )
            HorizontalDivider(color = colors.surface1)
            if (note.parentNoteId != null && canReparent(allNotes, note.id, null)) {
                DropdownMenuItem(
                    text = { Text("Root level", color = colors.secondary) },
                    onClick = { onReparent(null) },
                )
            }
            val candidates = allNotes.filter { candidate ->
                candidate.id != note.parentNoteId && canReparent(allNotes, note.id, candidate.id)
            }
            if (candidates.isEmpty() && note.parentNoteId == null) {
                DropdownMenuItem(
                    text = { Text("No valid targets", color = colors.overlay0) },
                    onClick = onBackFromReparent,
                    enabled = false,
                )
            } else {
                candidates.forEach { candidate ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = candidate.title.ifBlank { "Untitled" },
                                color = colors.text,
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
    val colors = SketchifyTheme.colors
    val trashAccent = if (trashedCount > 0) colors.danger else colors.warm
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        FooterRowButton(
            label = "Graph",
            icon = SketchifyIcons.Graph,
            iconTint = colors.primary,
            onClick = onOpenGraph,
        )
        FooterRowButton(
            label = if (trashedCount > 0) "Trash ($trashedCount)" else "Trash",
            icon = SketchifyIcons.Trash,
            iconTint = trashAccent,
            labelColor = if (trashedCount > 0) colors.subtext1 else colors.subtext0,
            onClick = onOpenTrash,
        )
        FooterRowButton(
            label = "Shortcuts",
            icon = SketchifyIcons.Shortcuts,
            iconTint = colors.teal,
            onClick = onOpenHelp,
        )
        if (onOpenSettings != null) {
            FooterRowButton(
                label = "Settings",
                icon = SketchifyIcons.Settings,
                iconTint = colors.blue,
                onClick = onOpenSettings,
            )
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
    val colors = SketchifyTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(if (isHovered) colors.surface0 else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            modifier = Modifier.weight(1f),
        ) {
            SectionIconBadge(
                icon = SketchifyIcons.Sync,
                tint = statusColor,
                contentDescription = "Sync",
                highlighted = isHovered,
            )
            Text(
                text = "Sync",
                style = MaterialTheme.typography.bodySmall,
                color = statusColor,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
    trashedCount: Int,
    onOpenGraph: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onSyncNow: () -> Unit,
    syncStatusColor: Color,
) {
    val colors = SketchifyTheme.colors
    val trashAccent = if (trashedCount > 0) colors.danger else colors.warm
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CollapsedSectionIconButton(
            icon = SketchifyIcons.Graph,
            tint = colors.primary,
            contentDescription = "Graph",
            onClick = onOpenGraph,
        )
        CollapsedSectionIconButton(
            icon = SketchifyIcons.Trash,
            tint = trashAccent,
            contentDescription = "Trash",
            onClick = onOpenTrash,
        )
        CollapsedSectionIconButton(
            icon = SketchifyIcons.Shortcuts,
            tint = colors.teal,
            contentDescription = "Shortcuts",
            onClick = onOpenHelp,
        )
        if (onOpenSettings != null) {
            CollapsedSectionIconButton(
                icon = SketchifyIcons.Settings,
                tint = colors.blue,
                contentDescription = "Settings",
                onClick = onOpenSettings,
            )
        }
        CollapsedSectionIconButton(
            icon = SketchifyIcons.Sync,
            tint = syncStatusColor,
            contentDescription = "Sync",
            onClick = onSyncNow,
        )
    }
}

@Composable
private fun FooterRowButton(
    label: String,
    icon: ImageVector,
    iconTint: Color,
    labelColor: Color = SketchifyTheme.colors.subtext0,
    onClick: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(if (isHovered) colors.surface0 else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        SectionIconBadge(
            icon = icon,
            tint = iconTint,
            contentDescription = label,
            highlighted = isHovered,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = if (isHovered) colors.text else labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SectionIconBadge(
    icon: ImageVector,
    tint: Color,
    contentDescription: String,
    highlighted: Boolean,
) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(tint.copy(alpha = if (highlighted) 0.22f else 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun CollapsedSectionIconButton(
    icon: ImageVector,
    tint: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(tint.copy(alpha = if (isHovered) 0.22f else 0.11f))
            .hoverable(interactionSource)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun SmallIconButton(
    label: String,
    contentColor: Color,
    onClick: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (isHovered) colors.surface1 else Color.Transparent)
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

package com.sketchfy.ui.trash

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.sp
import com.sketchfy.domain.model.Note
import com.sketchfy.domain.model.NoteId
import com.sketchfy.ui.theme.CatppuccinMocha

@Composable
fun TrashScreen(
    trashedNotes: List<Note>,
    onRestore: (NoteId) -> Unit,
    onPurge: (NoteId) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingPurgeId by remember { mutableStateOf<NoteId?>(null) }

    LaunchedEffect(trashedNotes) {
        if (pendingPurgeId != null && trashedNotes.none { it.id == pendingPurgeId }) {
            pendingPurgeId = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CatppuccinMocha.Base),
    ) {
        TrashHeader(
            count = trashedNotes.size,
            onClose = onClose,
        )

        HorizontalDivider(color = CatppuccinMocha.Surface1, thickness = 1.dp)

        if (trashedNotes.isEmpty()) {
            TrashEmptyState(modifier = Modifier.weight(1f))
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(trashedNotes, key = { it.id.value }) { note ->
                        TrashNoteRow(
                            note = note,
                            isConfirmingPurge = pendingPurgeId == note.id,
                            onRestore = {
                                if (pendingPurgeId == note.id) pendingPurgeId = null
                                onRestore(note.id)
                            },
                            onRequestPurge = { pendingPurgeId = note.id },
                            onCancelPurge = { pendingPurgeId = null },
                            onConfirmPurge = {
                                pendingPurgeId = null
                                onPurge(note.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrashHeader(
    count: Int,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CatppuccinMocha.Mantle)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Trash",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = CatppuccinMocha.Text,
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(CatppuccinMocha.Surface0)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "$count",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = CatppuccinMocha.Subtext0,
                )
            }
        }

        TrashActionButton(
            label = "Close",
            textColor = CatppuccinMocha.Subtext0,
            backgroundColor = CatppuccinMocha.Surface0,
            borderColor = CatppuccinMocha.Surface1,
            onClick = onClose,
        )
    }
}

@Composable
private fun TrashEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Trash is empty",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = CatppuccinMocha.Text,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Deleted notes appear here so you can restore them or remove them permanently.",
            style = MaterialTheme.typography.bodySmall,
            color = CatppuccinMocha.Overlay0,
        )
    }
}

@Composable
private fun TrashNoteRow(
    note: Note,
    isConfirmingPurge: Boolean,
    onRestore: () -> Unit,
    onRequestPurge: () -> Unit,
    onCancelPurge: () -> Unit,
    onConfirmPurge: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = CatppuccinMocha.Mantle,
        border = BorderStroke(
            width = 1.dp,
            color = if (isConfirmingPurge) CatppuccinMocha.Red.copy(alpha = 0.6f) else CatppuccinMocha.Surface1,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = note.title.ifBlank { "Untitled Note" },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = CatppuccinMocha.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                val blockCount = note.blocks.size
                val blockLabel = if (blockCount == 1) "1 block" else "$blockCount blocks"
                Text(
                    text = blockLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = CatppuccinMocha.Overlay0,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isConfirmingPurge) {
                    TrashActionButton(
                        label = "Cancel",
                        textColor = CatppuccinMocha.Subtext0,
                        backgroundColor = CatppuccinMocha.Surface0,
                        borderColor = CatppuccinMocha.Surface1,
                        onClick = onCancelPurge,
                    )
                    TrashActionButton(
                        label = "Confirm Delete?",
                        textColor = CatppuccinMocha.Crust,
                        backgroundColor = CatppuccinMocha.Red,
                        borderColor = CatppuccinMocha.Red,
                        onClick = onConfirmPurge,
                    )
                } else {
                    TrashActionButton(
                        label = "Restore",
                        textColor = CatppuccinMocha.Green,
                        backgroundColor = CatppuccinMocha.Green.copy(alpha = 0.14f),
                        borderColor = CatppuccinMocha.Green.copy(alpha = 0.4f),
                        onClick = onRestore,
                    )
                    TrashActionButton(
                        label = "Delete Permanently",
                        textColor = CatppuccinMocha.Red,
                        backgroundColor = CatppuccinMocha.Red.copy(alpha = 0.12f),
                        borderColor = CatppuccinMocha.Red.copy(alpha = 0.35f),
                        onClick = onRequestPurge,
                    )
                }
            }
        }
    }
}

@Composable
private fun TrashActionButton(
    label: String,
    textColor: Color,
    backgroundColor: Color,
    borderColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(6.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = textColor,
        )
    }
}

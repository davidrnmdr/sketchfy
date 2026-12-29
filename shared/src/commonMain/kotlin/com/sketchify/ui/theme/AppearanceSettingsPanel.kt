package com.sketchify.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.ThemeColorSlot
import com.sketchify.domain.model.ThemeId
import com.sketchify.domain.model.ThemeSlotGroup
import com.sketchify.ui.editor.highlightCode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

private const val MAX_DISPLAYED_NAME_LENGTH = 60

private data class PanelFeedback(
    val message: String,
    val isError: Boolean = false,
)

private fun templateCopyName(sourceName: String): String {
    val suffix = " Copy"
    val base = sourceName.trim().take(MAX_DISPLAYED_NAME_LENGTH - suffix.length).trimEnd()
    return "$base$suffix"
}

@Composable
fun AppearanceSettingsPanel(
    themes: List<SketchifyThemeDefinition>,
    activeThemeId: ThemeId,
    onSelectTheme: (ThemeId) -> Unit,
    onSaveCustomTheme: (SketchifyThemeDefinition) -> Unit,
    onDuplicateTheme: (ThemeId) -> Unit,
    onDeleteCustomTheme: (ThemeId) -> Unit,
    onImportThemeJson: (String) -> Result<SketchifyThemeDefinition>,
    onCopyThemeJson: (ThemeId) -> Boolean,
    modifier: Modifier = Modifier,
) {
    var draft by remember { mutableStateOf<ThemeEditorDraft?>(null) }
    var feedback by remember { mutableStateOf<PanelFeedback?>(null) }

    LaunchedEffect(themes, draft?.editingId) {
        val editingId = draft?.editingId ?: return@LaunchedEffect
        val stillExists = themes.any { it.id == editingId && it.deletedAtEpochMs == null }
        if (!stillExists) {
            draft = null
            feedback = PanelFeedback("The Theme you were editing was deleted.")
        }
    }

    val currentDraft = draft
    if (currentDraft == null) {
        ThemeListContent(
            themes = themes,
            activeThemeId = activeThemeId,
            feedback = feedback,
            onClearFeedback = { feedback = null },
            onSelectTheme = onSelectTheme,
            onStartNewFromTemplate = { template ->
                feedback = null
                draft = ThemeEditorDraft.fromTemplate(template, templateCopyName(template.name))
            },
            onEditCustomTheme = { theme ->
                feedback = null
                draft = ThemeEditorDraft.fromExisting(theme)
            },
            onDuplicateTheme = { themeId ->
                onDuplicateTheme(themeId)
                feedback = PanelFeedback("Duplicated Theme.")
            },
            onDeleteCustomTheme = { themeId ->
                onDeleteCustomTheme(themeId)
                feedback = PanelFeedback("Deleted custom Theme.")
            },
            onImportThemeJson = { rawJson ->
                val result = onImportThemeJson(rawJson)
                result.onSuccess { imported ->
                    feedback = PanelFeedback("Imported \"${imported.name}\".")
                }
                result
            },
            onCopyThemeJson = { themeId ->
                val copied = onCopyThemeJson(themeId)
                feedback = if (copied) {
                    PanelFeedback("Copied Theme JSON to clipboard.")
                } else {
                    PanelFeedback("Could not copy Theme JSON.", isError = true)
                }
            },
            modifier = modifier,
        )
    } else {
        ThemeEditorContent(
            draft = currentDraft,
            onDraftChange = { draft = it },
            onCancel = { draft = null },
            onSave = { definition ->
                onSaveCustomTheme(definition)
                feedback = PanelFeedback("Saved \"${definition.name}\".")
                draft = null
            },
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeListContent(
    themes: List<SketchifyThemeDefinition>,
    activeThemeId: ThemeId,
    feedback: PanelFeedback?,
    onClearFeedback: () -> Unit,
    onSelectTheme: (ThemeId) -> Unit,
    onStartNewFromTemplate: (SketchifyThemeDefinition) -> Unit,
    onEditCustomTheme: (SketchifyThemeDefinition) -> Unit,
    onDuplicateTheme: (ThemeId) -> Unit,
    onDeleteCustomTheme: (ThemeId) -> Unit,
    onImportThemeJson: (String) -> Result<SketchifyThemeDefinition>,
    onCopyThemeJson: (ThemeId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SketchifyTheme.colors
    var showTemplateChooser by remember { mutableStateOf(false) }
    var showImportBox by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var pendingDeleteId by remember { mutableStateOf<ThemeId?>(null) }

    val builtInThemes = remember(themes) { themes.filter { it.isBuiltIn } }
    val customThemes = remember(themes) { themes.filter { !it.isBuiltIn && it.deletedAtEpochMs == null } }

    LaunchedEffect(customThemes) {
        if (pendingDeleteId != null && customThemes.none { it.id == pendingDeleteId }) {
            pendingDeleteId = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionPill(
                label = "+ New Theme",
                textColor = colors.primary,
                backgroundColor = colors.primary.copy(alpha = 0.14f),
                borderColor = colors.primary.copy(alpha = 0.45f),
                onClick = {
                    showImportBox = false
                    importError = null
                    showTemplateChooser = !showTemplateChooser
                },
            )
            ActionPill(
                label = "Import JSON",
                textColor = colors.text,
                backgroundColor = colors.surface0,
                borderColor = colors.surface1,
                onClick = {
                    showTemplateChooser = false
                    importError = null
                    showImportBox = !showImportBox
                },
            )
        }

        if (feedback != null) {
            val accent = if (feedback.isError) colors.danger else colors.success
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = accent.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = feedback.message,
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Dismiss",
                        color = colors.subtext0,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clickable(onClick = onClearFeedback)
                            .padding(start = 8.dp),
                    )
                }
            }
        }

        if (showTemplateChooser) {
            TemplateChooserCard(
                templates = themes.filter { it.deletedAtEpochMs == null },
                onPick = { template ->
                    showTemplateChooser = false
                    onStartNewFromTemplate(template)
                },
                onCancel = { showTemplateChooser = false },
            )
        }

        if (showImportBox) {
            ImportJsonCard(
                jsonText = importText,
                errorMessage = importError,
                onJsonTextChange = {
                    importText = it
                    importError = null
                },
                onCancel = {
                    showImportBox = false
                    importError = null
                },
                onImport = {
                    val result = onImportThemeJson(importText)
                    result
                        .onSuccess {
                            importText = ""
                            importError = null
                            showImportBox = false
                        }
                        .onFailure { error ->
                            importError = error.message ?: "Invalid Theme JSON."
                        }
                },
            )
        }

        SectionHeader(title = "Built-in Themes")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            builtInThemes.forEach { theme ->
                ThemeCard(
                    theme = theme,
                    isActive = theme.id == activeThemeId,
                    isConfirmingDelete = false,
                    onSelect = { onSelectTheme(theme.id) },
                    onDuplicate = { onDuplicateTheme(theme.id) },
                    onCopyJson = { onCopyThemeJson(theme.id) },
                    onEdit = null,
                    onRequestDelete = null,
                    onCancelDelete = null,
                    onConfirmDelete = null,
                )
            }
        }

        SectionHeader(title = "Custom Themes")
        if (customThemes.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = colors.panel,
                border = BorderStroke(1.dp, colors.surface1),
            ) {
                Text(
                    text = "No custom Themes yet. Click + New Theme or Duplicate an existing Theme.",
                    color = colors.subtext0,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                customThemes.forEach { theme ->
                    ThemeCard(
                        theme = theme,
                        isActive = theme.id == activeThemeId,
                        isConfirmingDelete = pendingDeleteId == theme.id,
                        onSelect = { onSelectTheme(theme.id) },
                        onDuplicate = { onDuplicateTheme(theme.id) },
                        onCopyJson = { onCopyThemeJson(theme.id) },
                        onEdit = { onEditCustomTheme(theme) },
                        onRequestDelete = { pendingDeleteId = theme.id },
                        onCancelDelete = { pendingDeleteId = null },
                        onConfirmDelete = {
                            pendingDeleteId = null
                            onDeleteCustomTheme(theme.id)
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplateChooserCard(
    templates: List<SketchifyThemeDefinition>,
    onPick: (SketchifyThemeDefinition) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = colors.surface0,
        border = BorderStroke(1.dp, colors.surface2),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Start from a Theme template",
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Cancel",
                    color = colors.subtext0,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable(onClick = onCancel),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                templates.forEach { template ->
                    ActionPill(
                        label = template.name,
                        textColor = colors.text,
                        backgroundColor = colors.panel,
                        borderColor = colors.surface1,
                        onClick = { onPick(template) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImportJsonCard(
    jsonText: String,
    errorMessage: String?,
    onJsonTextChange: (String) -> Unit,
    onCancel: () -> Unit,
    onImport: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = colors.surface0,
        border = BorderStroke(1.dp, if (errorMessage != null) colors.danger else colors.surface2),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Paste Theme JSON",
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            SyncedBasicTextField(
                value = jsonText,
                onValueChange = onJsonTextChange,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 8),
                textStyle = TextStyle(
                    color = colors.text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                ),
                cursorColor = colors.primary,
                placeholder = "{ \"version\": 1, \"name\": \"...\", \"isDark\": true, \"colors\": { ... } }",
                placeholderStyle = TextStyle(
                    color = colors.overlay0,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.panel)
                    .border(
                        width = 1.dp,
                        color = if (errorMessage != null) colors.danger else colors.surface1,
                        shape = RoundedCornerShape(6.dp),
                    )
                    .padding(10.dp),
            )
            if (errorMessage != null) {
                Text(
                    text = errorMessage,
                    color = colors.danger,
                    fontSize = 12.sp,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                ActionPill(
                    label = "Cancel",
                    textColor = colors.subtext0,
                    backgroundColor = colors.panel,
                    borderColor = colors.surface1,
                    onClick = onCancel,
                )
                ActionPill(
                    label = "Import",
                    textColor = MaterialTheme.colorScheme.onPrimary,
                    backgroundColor = colors.primary,
                    borderColor = colors.primary,
                    onClick = onImport,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeCard(
    theme: SketchifyThemeDefinition,
    isActive: Boolean,
    isConfirmingDelete: Boolean,
    onSelect: () -> Unit,
    onDuplicate: () -> Unit,
    onCopyJson: () -> Unit,
    onEdit: (() -> Unit)?,
    onRequestDelete: (() -> Unit)?,
    onCancelDelete: (() -> Unit)?,
    onConfirmDelete: (() -> Unit)?,
) {
    val colors = SketchifyTheme.colors
    val cardBorder = when {
        isConfirmingDelete -> colors.danger.copy(alpha = 0.7f)
        isActive -> colors.primary
        else -> colors.surface1
    }
    val cardBg = if (isActive) colors.surface0 else colors.panel

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(10.dp),
        color = cardBg,
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, cardBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ThemeSwatchStrip(theme = theme)
                Text(
                    text = theme.name,
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                PolarityBadge(isDark = theme.isDark)
                if (isActive) {
                    Text(
                        text = "✓",
                        color = colors.primary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ActionPill(
                    label = "Duplicate",
                    textColor = colors.subtext1,
                    backgroundColor = colors.background,
                    borderColor = colors.surface1,
                    onClick = onDuplicate,
                )
                ActionPill(
                    label = "Copy JSON",
                    textColor = colors.subtext1,
                    backgroundColor = colors.background,
                    borderColor = colors.surface1,
                    onClick = onCopyJson,
                )
                if (onEdit != null) {
                    ActionPill(
                        label = "Edit",
                        textColor = colors.primary,
                        backgroundColor = colors.primary.copy(alpha = 0.12f),
                        borderColor = colors.primary.copy(alpha = 0.35f),
                        onClick = onEdit,
                    )
                }
                if (isConfirmingDelete && onCancelDelete != null && onConfirmDelete != null) {
                    ActionPill(
                        label = "Cancel",
                        textColor = colors.subtext0,
                        backgroundColor = colors.background,
                        borderColor = colors.surface1,
                        onClick = onCancelDelete,
                    )
                    ActionPill(
                        label = "Confirm Delete",
                        textColor = MaterialTheme.colorScheme.onError,
                        backgroundColor = colors.danger,
                        borderColor = colors.danger,
                        onClick = onConfirmDelete,
                    )
                } else if (onRequestDelete != null) {
                    ActionPill(
                        label = "Delete",
                        textColor = colors.danger,
                        backgroundColor = colors.danger.copy(alpha = 0.12f),
                        borderColor = colors.danger.copy(alpha = 0.35f),
                        onClick = onRequestDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeSwatchStrip(theme: SketchifyThemeDefinition) {
    val colors = SketchifyTheme.colors
    val swatches = remember(theme.palette) {
        listOf(
            Color(theme.palette.background),
            Color(theme.palette.panel),
            Color(theme.palette.text),
            Color(theme.palette.primary),
            Color(theme.palette.success),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        swatches.forEach { swatch ->
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(swatch)
                    .border(1.dp, colors.surface2, CircleShape),
            )
        }
    }
}

@Composable
private fun PolarityBadge(isDark: Boolean) {
    val colors = SketchifyTheme.colors
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(colors.background)
            .border(1.dp, colors.surface1, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = if (isDark) "Dark" else "Light",
            color = colors.subtext0,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ThemeEditorContent(
    draft: ThemeEditorDraft,
    onDraftChange: (ThemeEditorDraft) -> Unit,
    onCancel: () -> Unit,
    onSave: (SketchifyThemeDefinition) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SketchifyTheme.colors
    var saveError by remember { mutableStateOf<String?>(null) }
    val invalidSlots = remember(draft.hexInputs) { draft.invalidSlots() }
    val trimmedNameLength = draft.name.trim().length
    val nameError = when {
        trimmedNameLength == 0 -> "Theme name is required."
        trimmedNameLength > MAX_DISPLAYED_NAME_LENGTH -> "Name must be $MAX_DISPLAYED_NAME_LENGTH characters or fewer."
        else -> null
    }

    val previewTheme = remember(draft.editingId, draft.name, draft.isDark, draft.palette) {
        SketchifyThemeDefinition(
            id = draft.editingId ?: ThemeId("preview"),
            name = draft.name.ifBlank { "Preview" },
            isDark = draft.isDark,
            palette = draft.palette,
        )
    }

    val groupedSlots = remember {
        val byGroup = ThemeColorSlot.entries.groupBy { it.group }
        listOf(
            ThemeSlotGroup.SURFACES to byGroup[ThemeSlotGroup.SURFACES].orEmpty(),
            ThemeSlotGroup.TEXT to byGroup[ThemeSlotGroup.TEXT].orEmpty(),
            ThemeSlotGroup.ACCENTS to byGroup[ThemeSlotGroup.ACCENTS].orEmpty(),
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = if (draft.editingId == null) "New Custom Theme" else "Edit Custom Theme",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Theme Name",
                color = colors.subtext0,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            SyncedBasicTextField(
                value = draft.name,
                onValueChange = {
                    saveError = null
                    onDraftChange(draft.withName(it))
                },
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(
                    color = colors.text,
                    fontSize = 14.sp,
                ),
                cursorColor = colors.primary,
                placeholder = "My Theme",
                placeholderStyle = TextStyle(
                    color = colors.overlay0,
                    fontSize = 14.sp,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.panel)
                    .border(
                        width = 1.dp,
                        color = if (nameError != null) colors.danger else colors.surface2,
                        shape = RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            )
            if (nameError != null) {
                Text(text = nameError, color = colors.danger, fontSize = 11.sp)
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Polarity",
                color = colors.subtext0,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            PolarityTogglePill(
                label = "Dark",
                selected = draft.isDark,
                onClick = { onDraftChange(draft.withIsDark(true)) },
            )
            PolarityTogglePill(
                label = "Light",
                selected = !draft.isDark,
                onClick = { onDraftChange(draft.withIsDark(false)) },
            )
        }

        ThemeLivePreviewCard(previewTheme = previewTheme)

        groupedSlots.forEach { (group, slots) ->
            val groupTitle = when (group) {
                ThemeSlotGroup.SURFACES -> "Surfaces & Borders (${slots.size})"
                ThemeSlotGroup.TEXT -> "Text (${slots.size})"
                ThemeSlotGroup.ACCENTS -> "Accents (${slots.size})"
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(title = groupTitle)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = colors.panel,
                    border = BorderStroke(1.dp, colors.surface1),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        slots.forEachIndexed { index, slot ->
                            ThemeColorSlotRow(
                                slot = slot,
                                argb = slot.read(draft.palette),
                                hexInput = draft.hexInputs[slot].orEmpty(),
                                isInvalid = slot in invalidSlots,
                                isExpanded = draft.expandedSlot == slot,
                                onToggleExpanded = {
                                    onDraftChange(draft.toggleExpanded(slot))
                                },
                                onHexChange = { raw ->
                                    saveError = null
                                    onDraftChange(draft.withHexInput(slot, raw))
                                },
                                onHsvChange = { hsv ->
                                    saveError = null
                                    onDraftChange(draft.withHsv(slot, hsv))
                                },
                            )
                            if (index < slots.lastIndex) {
                                HorizontalDivider(color = colors.surface1, thickness = 1.dp)
                            }
                        }
                    }
                }
            }
        }

        if (saveError != null) {
            Text(
                text = saveError.orEmpty(),
                color = colors.danger,
                fontSize = 12.sp,
            )
        }

        HorizontalDivider(color = colors.surface1, thickness = 1.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionPill(
                label = "Cancel",
                textColor = colors.subtext0,
                backgroundColor = colors.surface0,
                borderColor = colors.surface1,
                onClick = onCancel,
            )
            val canSave = draft.canSave()
            ActionPill(
                label = "Save Theme",
                enabled = canSave,
                textColor = if (canSave) MaterialTheme.colorScheme.onPrimary else colors.overlay0,
                backgroundColor = if (canSave) colors.primary else colors.surface0,
                borderColor = if (canSave) colors.primary else colors.surface1,
                onClick = {
                    draft.toDefinition()
                        .onSuccess(onSave)
                        .onFailure { error ->
                            saveError = error.message ?: "Unable to save Theme."
                        }
                },
            )
        }
    }
}

@Composable
private fun ThemeLivePreviewCard(previewTheme: SketchifyThemeDefinition) {
    SketchifyTheme(theme = previewTheme) {
        val previewColors = SketchifyTheme.colors
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = previewColors.background,
            border = BorderStroke(1.dp, previewColors.surface2),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Sample Note",
                        color = previewColors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = previewColors.primary.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, previewColors.primary),
                    ) {
                        Text(
                            text = "Graph Blob",
                            color = previewColors.text,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Notes link cleanly to",
                        color = previewColors.subtext1,
                        fontSize = 12.sp,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(previewColors.blue.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "[[Ideas]]",
                            color = previewColors.blue,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                val highlighted = remember(previewColors) {
                    highlightCode("val sum = 42 // preview", "kotlin", previewColors)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(previewColors.backdrop)
                        .border(1.dp, previewColors.surface0, RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = highlighted,
                        color = previewColors.text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(previewColors.panel)
                        .border(1.dp, previewColors.surface1, RoundedCornerShape(6.dp)),
                ) {
                    val step = 14.dp.toPx()
                    var x = step
                    while (x < size.width) {
                        drawLine(
                            color = previewColors.surface1.copy(alpha = 0.55f),
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = 1f,
                        )
                        x += step
                    }
                    var y = step
                    while (y < size.height) {
                        drawLine(
                            color = previewColors.surface1.copy(alpha = 0.55f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1f,
                        )
                        y += step
                    }

                    val w = size.width
                    val h = size.height
                    val strokeStyle = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

                    drawPath(
                        path = Path().apply {
                            moveTo(w * 0.08f, h * 0.68f)
                            quadraticTo(w * 0.19f, h * 0.2f, w * 0.34f, h * 0.58f)
                        },
                        color = previewColors.text,
                        style = strokeStyle,
                    )
                    drawPath(
                        path = Path().apply {
                            moveTo(w * 0.38f, h * 0.52f)
                            quadraticTo(w * 0.52f, h * 0.85f, w * 0.66f, h * 0.32f)
                        },
                        color = previewColors.primary,
                        style = strokeStyle,
                    )
                    drawPath(
                        path = Path().apply {
                            moveTo(w * 0.70f, h * 0.66f)
                            quadraticTo(w * 0.81f, h * 0.28f, w * 0.92f, h * 0.5f)
                        },
                        color = previewColors.warning,
                        style = strokeStyle,
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeColorSlotRow(
    slot: ThemeColorSlot,
    argb: Int,
    hexInput: String,
    isInvalid: Boolean,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    onHexChange: (String) -> Unit,
    onHsvChange: (HsvColor) -> Unit,
) {
    val colors = SketchifyTheme.colors
    var sliderHsv by remember(slot) { mutableStateOf(argbToHsv(argb)) }

    // Preserve hue when S or V hits 0, while still syncing when hex input changes externally.
    LaunchedEffect(argb) {
        if (hsvToArgb(sliderHsv) != argb) {
            sliderHsv = argbToHsv(argb)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(argb))
                    .border(
                        width = if (isExpanded) 2.dp else 1.dp,
                        color = if (isExpanded) colors.primary else colors.surface2,
                        shape = RoundedCornerShape(6.dp),
                    )
                    .clickable(onClick = onToggleExpanded),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = slot.label,
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = slot.hint,
                    color = colors.subtext0,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            SyncedBasicTextField(
                value = hexInput,
                onValueChange = onHexChange,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(
                    color = colors.text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                ),
                cursorColor = colors.primary,
                modifier = Modifier
                    .width(84.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.background)
                    .border(
                        width = 1.dp,
                        color = if (isInvalid) colors.danger else colors.surface2,
                        shape = RoundedCornerShape(6.dp),
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }

        if (isExpanded) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = colors.background,
                border = BorderStroke(1.dp, colors.surface1),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    HsvSliderRow(
                        label = "H",
                        valueLabel = "${sliderHsv.hue.roundToInt()}°",
                        value = sliderHsv.hue,
                        valueRange = 0f..360f,
                        onValueChange = { hue ->
                            val next = sliderHsv.copy(hue = hue)
                            sliderHsv = next
                            onHsvChange(next)
                        },
                    )
                    HsvSliderRow(
                        label = "S",
                        valueLabel = "${(sliderHsv.saturation * 100f).roundToInt()}%",
                        value = sliderHsv.saturation,
                        valueRange = 0f..1f,
                        onValueChange = { saturation ->
                            val next = sliderHsv.copy(saturation = saturation)
                            sliderHsv = next
                            onHsvChange(next)
                        },
                    )
                    HsvSliderRow(
                        label = "V",
                        valueLabel = "${(sliderHsv.value * 100f).roundToInt()}%",
                        value = sliderHsv.value,
                        valueRange = 0f..1f,
                        onValueChange = { value ->
                            val next = sliderHsv.copy(value = value)
                            sliderHsv = next
                            onHsvChange(next)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HsvSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    val colors = SketchifyTheme.colors
    val clamped = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val sliderState = remember(valueRange) {
        SliderState(value = clamped, trackRange = valueRange)
    }
    LaunchedEffect(clamped) {
        if (sliderState.value != clamped) {
            sliderState.value = clamped
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            color = colors.subtext0,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(14.dp),
        )
        Slider(
            state = sliderState,
            onValueChange = { next ->
                sliderState.value = next
                onValueChange(next)
            },
            colors = SliderDefaults.colors(
                thumbColor = colors.primary,
                activeTrackColor = colors.primary,
                inactiveTrackColor = colors.surface2,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = valueLabel,
            color = colors.subtext1,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            modifier = Modifier.width(38.dp),
        )
    }
}

@Composable
private fun SyncedBasicTextField(
    value: String,
    onValueChange: (String) -> Unit,
    lineLimits: TextFieldLineLimits,
    textStyle: TextStyle,
    cursorColor: Color,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    placeholderStyle: TextStyle = textStyle,
) {
    val textState = remember { TextFieldState(initialText = value) }
    var lastEmitted by remember { mutableStateOf(value) }
    val latestOnValueChange by rememberUpdatedState(onValueChange)

    LaunchedEffect(value) {
        if (value != lastEmitted && value != textState.text.toString()) {
            lastEmitted = value
            textState.setTextAndPlaceCursorAtEnd(value)
        }
    }

    LaunchedEffect(textState) {
        snapshotFlow { textState.text.toString() }
            .distinctUntilChanged()
            .collect { current ->
                if (current != lastEmitted) {
                    lastEmitted = current
                    latestOnValueChange(current)
                }
            }
    }

    BasicTextField(
        state = textState,
        modifier = modifier,
        textStyle = textStyle,
        cursorBrush = SolidColor(cursorColor),
        lineLimits = lineLimits,
        decorator = { innerTextField ->
            Box(modifier = Modifier.fillMaxWidth()) {
                if (placeholder != null && textState.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = placeholderStyle,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
private fun SectionHeader(title: String) {
    val colors = SketchifyTheme.colors
    Text(
        text = title,
        color = colors.subtext0,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun PolarityTogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    ActionPill(
        label = label,
        textColor = if (selected) colors.primary else colors.subtext0,
        backgroundColor = if (selected) colors.primary.copy(alpha = 0.16f) else colors.surface0,
        borderColor = if (selected) colors.primary.copy(alpha = 0.55f) else colors.surface1,
        onClick = onClick,
    )
}

@Composable
private fun ActionPill(
    label: String,
    textColor: Color,
    backgroundColor: Color,
    borderColor: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(6.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

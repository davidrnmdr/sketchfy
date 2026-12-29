package com.sketchify.ui.help

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchify.ui.theme.SketchifyColors
import com.sketchify.ui.theme.SketchifyTheme

enum class ShortcutCategory(val displayName: String) {
    MARKDOWN("Markdown"),
    SLASH("Slash Commands"),
    KEYBOARD("Keyboard"),
    STYLUS("Stylus"),
}

data class ShortcutEntry(
    val category: ShortcutCategory,
    val trigger: String,
    val description: String,
)

object ShortcutsCatalog {
    val entries: List<ShortcutEntry> = listOf(
        // Markdown
        ShortcutEntry(ShortcutCategory.MARKDOWN, "# ", "Heading 1 (Section)"),
        ShortcutEntry(ShortcutCategory.MARKDOWN, "## ", "Heading 2 (Subsection)"),
        ShortcutEntry(ShortcutCategory.MARKDOWN, "### ", "Heading 3"),
        ShortcutEntry(ShortcutCategory.MARKDOWN, "```", "Insert syntax-highlighted Code Block"),
        ShortcutEntry(ShortcutCategory.MARKDOWN, "$...$", "Inline LaTeX math expression"),
        ShortcutEntry(ShortcutCategory.MARKDOWN, "$$...$$", "Display LaTeX math equation"),
        ShortcutEntry(ShortcutCategory.MARKDOWN, "[[", "Link to another Note or Section"),
        // Slash Commands
        ShortcutEntry(ShortcutCategory.SLASH, "/h1", "Insert a Heading 1 block"),
        ShortcutEntry(ShortcutCategory.SLASH, "/h2", "Insert a Heading 2 block"),
        ShortcutEntry(ShortcutCategory.SLASH, "/h3", "Insert a Heading 3 block"),
        ShortcutEntry(ShortcutCategory.SLASH, "/ink", "Insert an Ink Canvas block"),
        ShortcutEntry(ShortcutCategory.SLASH, "/code", "Insert a Code Block"),
        ShortcutEntry(ShortcutCategory.SLASH, "/image", "Insert an Image Block"),
        ShortcutEntry(ShortcutCategory.SLASH, "/math", "Insert a LaTeX math block"),
        // Keyboard
        ShortcutEntry(ShortcutCategory.KEYBOARD, "Ctrl+K", "Open Quick Search for Notes and Sections"),
        ShortcutEntry(ShortcutCategory.KEYBOARD, "Ctrl+V", "Paste clipboard image as an Image Block"),
        ShortcutEntry(ShortcutCategory.KEYBOARD, "Escape", "Exit block edit / close modal"),
        ShortcutEntry(ShortcutCategory.KEYBOARD, "Right-click / +", "Open block actions or insert a new block"),
        ShortcutEntry(ShortcutCategory.KEYBOARD, "Undo / Redo", "Undo (Ctrl+Z) or Redo (Ctrl+Y / Ctrl+Shift+Z)"),
        // Stylus
        ShortcutEntry(ShortcutCategory.STYLUS, "Barrel Button", "Hold to temporarily switch stylus to Eraser"),
    )
}

@Composable
fun ShortcutsHelpPanel(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!isOpen) return

    val colors = SketchifyTheme.colors
    val focusRequester = remember { FocusRequester() }
    val scrollState = rememberScrollState()
    val entriesByCategory = remember { ShortcutsCatalog.entries.groupBy { it.category } }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backdrop.copy(alpha = 0.72f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onDismiss()
                    true
                } else {
                    false
                }
            }
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(12.dp),
            color = colors.panel,
            border = BorderStroke(1.dp, colors.surface1),
            shadowElevation = 16.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ShortcutsPanelHeader(onDismiss = onDismiss)

                HorizontalDivider(color = colors.surface1, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(scrollState)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    for (category in ShortcutCategory.entries) {
                        val items = entriesByCategory[category].orEmpty()
                        if (items.isNotEmpty()) {
                            ShortcutCategorySection(
                                category = category,
                                entries = items,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutsPanelHeader(onDismiss: () -> Unit) {
    val colors = SketchifyTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "Shortcuts & Commands",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
        )

        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onDismiss),
            shape = RoundedCornerShape(6.dp),
            color = colors.surface0,
            border = BorderStroke(1.dp, colors.surface1),
        ) {
            Text(
                text = "Close",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.subtext0,
            )
        }
    }
}

@Composable
private fun ShortcutCategorySection(
    category: ShortcutCategory,
    entries: List<ShortcutEntry>,
) {
    val colors = SketchifyTheme.colors
    val accentColor = categoryAccent(category, colors)

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = category.displayName,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = accentColor,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (entry in entries) {
                ShortcutEntryRow(entry = entry)
            }
        }
    }
}

@Composable
private fun ShortcutEntryRow(entry: ShortcutEntry) {
    val colors = SketchifyTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(colors.background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = colors.surface0,
            border = BorderStroke(1.dp, colors.surface1),
        ) {
            Text(
                text = entry.trigger,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.secondary,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = entry.description,
            style = MaterialTheme.typography.bodySmall,
            color = colors.text,
        )
    }
}

private fun categoryAccent(category: ShortcutCategory, colors: SketchifyColors): Color = when (category) {
    ShortcutCategory.MARKDOWN -> colors.primary
    ShortcutCategory.SLASH -> colors.blue
    ShortcutCategory.KEYBOARD -> colors.secondary
    ShortcutCategory.STYLUS -> colors.success
}

package com.sketchify.ui.help

import kotlin.test.Test
import kotlin.test.assertTrue

class ShortcutsCatalogTest {

    @Test
    fun catalogCoversAllFourCategories() {
        val grouped = ShortcutsCatalog.entries.groupBy { it.category }

        for (category in ShortcutCategory.entries) {
            assertTrue(
                grouped[category].orEmpty().isNotEmpty(),
                "Expected at least one shortcut entry for category $category",
            )
        }
        assertTrue(ShortcutCategory.MARKDOWN in grouped)
        assertTrue(ShortcutCategory.SLASH in grouped)
        assertTrue(ShortcutCategory.KEYBOARD in grouped)
        assertTrue(ShortcutCategory.STYLUS in grouped)
    }

    @Test
    fun catalogIncludesAllRequiredTriggersAndDescriptions() {
        val triggers = ShortcutsCatalog.entries.map { it.trigger }.toSet()
        val requiredTriggers = listOf(
            "# ",
            "## ",
            "### ",
            "```",
            "$...$",
            "$$...$$",
            "[[",
            "/h1",
            "/h2",
            "/h3",
            "/ink",
            "/code",
            "/image",
            "/math",
            "Ctrl+K",
            "Ctrl+V",
            "Escape",
            "Right-click / +",
            "Barrel Button",
            "Undo / Redo",
        )

        for (trigger in requiredTriggers) {
            assertTrue(
                trigger in triggers,
                "Expected ShortcutsCatalog.entries to include trigger '$trigger'",
            )
        }

        assertTrue(
            ShortcutsCatalog.entries.all { it.trigger.isNotBlank() && it.description.isNotBlank() },
            "All shortcut entries must have non-blank trigger and description",
        )
    }
}

package com.sketchify.ui.icons

import kotlin.test.Test
import kotlin.test.assertTrue

class SketchifyIconsTest {
    @Test
    fun allCustomIconsBuildWithNonEmptyVectorGeometry() {
        val icons = listOf(
            SketchifyIcons.BrandMark,
            SketchifyIcons.Graph,
            SketchifyIcons.Trash,
            SketchifyIcons.Shortcuts,
            SketchifyIcons.Settings,
            SketchifyIcons.Sync,
            SketchifyIcons.WindowMinimize,
            SketchifyIcons.WindowMaximize,
            SketchifyIcons.WindowRestore,
            SketchifyIcons.WindowClose,
        )

        icons.forEach { vector ->
            assertTrue(vector.viewportWidth > 0f, "${vector.name} viewportWidth must be positive")
            assertTrue(vector.viewportHeight > 0f, "${vector.name} viewportHeight must be positive")
            assertTrue(vector.root.size > 0, "${vector.name} must contain at least one vector path")
        }
    }
}

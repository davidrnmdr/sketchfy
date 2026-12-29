package com.sketchify.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DesktopWindowChromeTest {
    @Test
    fun computeWorkAreaBoundsSubtractsTaskbarInsets() {
        val workArea = computeWorkAreaBounds(
            screenX = 0,
            screenY = 0,
            screenWidth = 1920,
            screenHeight = 1080,
            insetTop = 0,
            insetBottom = 40,
            insetLeft = 0,
            insetRight = 0,
        )

        assertEquals(WindowBoundsPx(x = 0, y = 0, width = 1920, height = 1040), workArea)
    }

    @Test
    fun computeResizedWindowBoundsClampsToMinimumDimensionsOnAllEdges() {
        val start = WindowBoundsPx(x = 100, y = 100, width = 1000, height = 700)

        val rightExpanded = computeResizedWindowBounds(start, deltaX = 120, deltaY = 0, edge = WindowResizeEdge.RIGHT)
        assertEquals(WindowBoundsPx(100, 100, 1120, 700), rightExpanded)

        val leftClamped = computeResizedWindowBounds(start, deltaX = 500, deltaY = 0, edge = WindowResizeEdge.LEFT)
        assertEquals(WindowBoundsPx(280, 100, MIN_DESKTOP_WINDOW_WIDTH_PX, 700), leftClamped)

        val topLeftClamped = computeResizedWindowBounds(start, deltaX = 400, deltaY = 400, edge = WindowResizeEdge.TOP_LEFT)
        assertEquals(
            WindowBoundsPx(280, 260, MIN_DESKTOP_WINDOW_WIDTH_PX, MIN_DESKTOP_WINDOW_HEIGHT_PX),
            topLeftClamped,
        )

        val bottomRightExpanded = computeResizedWindowBounds(start, deltaX = -50, deltaY = 80, edge = WindowResizeEdge.BOTTOM_RIGHT)
        assertEquals(WindowBoundsPx(100, 100, 950, 780), bottomRightExpanded)
    }

    @Test
    fun desktopAppIconResourceLoadsCleanly() {
        assertNotNull(loadDesktopAppIconPainter(), "Expected /icons/sketchify.png to load as Compose Painter")
    }
}

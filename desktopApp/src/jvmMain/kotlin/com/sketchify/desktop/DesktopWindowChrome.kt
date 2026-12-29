package com.sketchify.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import com.sketchify.ui.icons.SketchifyIcons
import com.sketchify.ui.icons.SketchifyLogoMark
import com.sketchify.ui.theme.SketchifyTheme
import java.awt.Cursor
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import javax.imageio.ImageIO

internal const val MIN_DESKTOP_WINDOW_WIDTH_PX = 820
internal const val MIN_DESKTOP_WINDOW_HEIGHT_PX = 540
private val TITLE_BAR_HEIGHT = 36.dp
private val RESIZE_EDGE_THICKNESS = 5.dp
private val RESIZE_CORNER_SIZE = 10.dp

internal enum class WindowResizeEdge(val awtCursor: Int) {
    LEFT(Cursor.W_RESIZE_CURSOR),
    RIGHT(Cursor.E_RESIZE_CURSOR),
    TOP(Cursor.N_RESIZE_CURSOR),
    BOTTOM(Cursor.S_RESIZE_CURSOR),
    TOP_LEFT(Cursor.NW_RESIZE_CURSOR),
    TOP_RIGHT(Cursor.NE_RESIZE_CURSOR),
    BOTTOM_LEFT(Cursor.SW_RESIZE_CURSOR),
    BOTTOM_RIGHT(Cursor.SE_RESIZE_CURSOR),
}

internal data class WindowBoundsPx(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

/**
 * Pure work-area calculation so maximizing an undecorated Windows [ComposeWindow] never covers the taskbar.
 */
internal fun computeWorkAreaBounds(
    screenX: Int,
    screenY: Int,
    screenWidth: Int,
    screenHeight: Int,
    insetTop: Int,
    insetBottom: Int,
    insetLeft: Int,
    insetRight: Int,
): WindowBoundsPx = WindowBoundsPx(
    x = screenX + insetLeft,
    y = screenY + insetTop,
    width = (screenWidth - insetLeft - insetRight).coerceAtLeast(MIN_DESKTOP_WINDOW_WIDTH_PX),
    height = (screenHeight - insetTop - insetBottom).coerceAtLeast(MIN_DESKTOP_WINDOW_HEIGHT_PX),
)

/**
 * Pure screen-delta resize math with minimum-size clamping for left/top/right/bottom edges and corners.
 */
internal fun computeResizedWindowBounds(
    start: WindowBoundsPx,
    deltaX: Int,
    deltaY: Int,
    edge: WindowResizeEdge,
    minWidth: Int = MIN_DESKTOP_WINDOW_WIDTH_PX,
    minHeight: Int = MIN_DESKTOP_WINDOW_HEIGHT_PX,
): WindowBoundsPx {
    var left = start.x
    var top = start.y
    var right = start.x + start.width
    var bottom = start.y + start.height

    val adjustsLeft = edge == WindowResizeEdge.LEFT ||
        edge == WindowResizeEdge.TOP_LEFT ||
        edge == WindowResizeEdge.BOTTOM_LEFT
    val adjustsRight = edge == WindowResizeEdge.RIGHT ||
        edge == WindowResizeEdge.TOP_RIGHT ||
        edge == WindowResizeEdge.BOTTOM_RIGHT
    val adjustsTop = edge == WindowResizeEdge.TOP ||
        edge == WindowResizeEdge.TOP_LEFT ||
        edge == WindowResizeEdge.TOP_RIGHT
    val adjustsBottom = edge == WindowResizeEdge.BOTTOM ||
        edge == WindowResizeEdge.BOTTOM_LEFT ||
        edge == WindowResizeEdge.BOTTOM_RIGHT

    if (adjustsLeft) {
        val maxLeft = right - minWidth
        left = (start.x + deltaX).coerceAtMost(maxLeft)
    }
    if (adjustsRight) {
        right = (start.x + start.width + deltaX).coerceAtLeast(left + minWidth)
    }
    if (adjustsTop) {
        val maxTop = bottom - minHeight
        top = (start.y + deltaY).coerceAtMost(maxTop)
    }
    if (adjustsBottom) {
        bottom = (start.y + start.height + deltaY).coerceAtLeast(top + minHeight)
    }

    return WindowBoundsPx(
        x = left,
        y = top,
        width = right - left,
        height = bottom - top,
    )
}

internal fun applyTaskbarSafeMaximizedBounds(window: ComposeWindow) {
    val gc = window.graphicsConfiguration ?: return
    val screen = gc.bounds
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
    val workArea = computeWorkAreaBounds(
        screenX = screen.x,
        screenY = screen.y,
        screenWidth = screen.width,
        screenHeight = screen.height,
        insetTop = insets.top,
        insetBottom = insets.bottom,
        insetLeft = insets.left,
        insetRight = insets.right,
    )
    window.maximizedBounds = Rectangle(workArea.x, workArea.y, workArea.width, workArea.height)
}

internal fun loadDesktopAppIconPainter(): Painter? = runCatching {
    val stream = SketchifyDesktopAppIconLoader::class.java.getResourceAsStream("/icons/sketchify.png")
        ?: return null
    stream.use { input ->
        val buffered = ImageIO.read(input) ?: return null
        BitmapPainter(buffered.toComposeImageBitmap())
    }
}.getOrNull()

private object SketchifyDesktopAppIconLoader

@Composable
internal fun WindowScope.DesktopWindowTitleBar(
    subtitle: String?,
    isMaximized: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.panel),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(TITLE_BAR_HEIGHT),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WindowDraggableArea(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { onToggleMaximize() })
                    },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(start = 12.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SketchifyLogoMark(
                        tint = colors.primary,
                        modifier = Modifier.height(18.dp),
                    )
                    Text(
                        text = "Sketchify",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        maxLines = 1,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = "—",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.overlay0,
                            maxLines = 1,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.subtext0,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                }
            }

            Row(
                modifier = Modifier.fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WindowCaptionButton(
                    icon = SketchifyIcons.WindowMinimize,
                    contentDescription = "Minimize",
                    hoverBackground = colors.surface0,
                    hoverIconColor = colors.text,
                    onClick = onMinimize,
                )
                WindowCaptionButton(
                    icon = if (isMaximized) SketchifyIcons.WindowRestore else SketchifyIcons.WindowMaximize,
                    contentDescription = if (isMaximized) "Restore" else "Maximize",
                    hoverBackground = colors.surface0,
                    hoverIconColor = colors.text,
                    onClick = onToggleMaximize,
                )
                WindowCaptionButton(
                    icon = SketchifyIcons.WindowClose,
                    contentDescription = "Close",
                    hoverBackground = colors.danger,
                    hoverIconColor = MaterialTheme.colorScheme.onError,
                    onClick = onClose,
                )
            }
        }
        HorizontalDivider(color = colors.surface1, thickness = 1.dp)
    }
}

@Composable
private fun WindowCaptionButton(
    icon: ImageVector,
    contentDescription: String,
    hoverBackground: Color,
    hoverIconColor: Color,
    onClick: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Box(
        modifier = Modifier
            .width(44.dp)
            .fillMaxHeight()
            .background(if (isHovered) hoverBackground else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (isHovered) hoverIconColor else colors.subtext1,
            modifier = Modifier.size(14.dp),
        )
    }
}

/**
 * Adds thin invisible edge & corner resize handles to an undecorated floating [ComposeWindow].
 * Uses global screen cursor coordinates so top/left resizing never jitters as the origin shifts.
 */
@Composable
internal fun BoxScope.DesktopWindowResizeHandles(
    window: ComposeWindow,
    windowState: WindowState,
) {
    if (windowState.placement != WindowPlacement.Floating) return

    // Edges
    ResizeStrip(
        window = window,
        edge = WindowResizeEdge.TOP,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .padding(horizontal = RESIZE_CORNER_SIZE)
            .height(RESIZE_EDGE_THICKNESS),
    )
    ResizeStrip(
        window = window,
        edge = WindowResizeEdge.BOTTOM,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = RESIZE_CORNER_SIZE)
            .height(RESIZE_EDGE_THICKNESS),
    )
    ResizeStrip(
        window = window,
        edge = WindowResizeEdge.LEFT,
        modifier = Modifier
            .align(Alignment.CenterStart)
            .fillMaxHeight()
            .padding(vertical = RESIZE_CORNER_SIZE)
            .width(RESIZE_EDGE_THICKNESS),
    )
    ResizeStrip(
        window = window,
        edge = WindowResizeEdge.RIGHT,
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(vertical = RESIZE_CORNER_SIZE)
            .width(RESIZE_EDGE_THICKNESS),
    )

    // Corners
    ResizeStrip(
        window = window,
        edge = WindowResizeEdge.TOP_LEFT,
        modifier = Modifier
            .align(Alignment.TopStart)
            .size(RESIZE_CORNER_SIZE),
    )
    ResizeStrip(
        window = window,
        edge = WindowResizeEdge.TOP_RIGHT,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .size(RESIZE_CORNER_SIZE),
    )
    ResizeStrip(
        window = window,
        edge = WindowResizeEdge.BOTTOM_LEFT,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .size(RESIZE_CORNER_SIZE),
    )
    ResizeStrip(
        window = window,
        edge = WindowResizeEdge.BOTTOM_RIGHT,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .size(RESIZE_CORNER_SIZE),
    )
}

@Composable
private fun ResizeStrip(
    window: ComposeWindow,
    edge: WindowResizeEdge,
    modifier: Modifier,
) {
    val cursor = remember(edge) { PointerIcon(Cursor.getPredefinedCursor(edge.awtCursor)) }
    Box(
        modifier = modifier
            .pointerHoverIcon(cursor)
            .pointerInput(window, edge) {
                var startBounds: WindowBoundsPx? = null
                var startMouseX = 0
                var startMouseY = 0
                detectDragGestures(
                    onDragStart = {
                        val pointer = MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                        startMouseX = pointer.x
                        startMouseY = pointer.y
                        startBounds = WindowBoundsPx(window.x, window.y, window.width, window.height)
                    },
                    onDragEnd = { startBounds = null },
                    onDragCancel = { startBounds = null },
                    onDrag = { change, _ ->
                        val initial = startBounds ?: return@detectDragGestures
                        val pointer = MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                        change.consume()
                        val updated = computeResizedWindowBounds(
                            start = initial,
                            deltaX = pointer.x - startMouseX,
                            deltaY = pointer.y - startMouseY,
                            edge = edge,
                        )
                        window.setBounds(updated.x, updated.y, updated.width, updated.height)
                    },
                )
            },
    )
}

package com.sketchify.ink.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchify.data.InkCanvasStore
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.InkColorRole
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample
import com.sketchify.ink.InkEngine
import com.sketchify.ink.InkEngineState
import com.sketchify.ink.input.StylusInputSource
import com.sketchify.ink.render.InkBandCache
import com.sketchify.ink.render.drawInkCanvas
import com.sketchify.ink.tools.ActiveToolKind
import com.sketchify.ink.tools.BarrelAction
import com.sketchify.ui.theme.SketchifyTheme
import kotlin.math.abs
import kotlin.math.roundToInt

private const val DEFAULT_MOUSE_PRESSURE: Float = 0.5f

enum class InlineTapAction {
    NONE,
    OPEN_FOCUS_VIEWER,
}

data class InkInteractionPolicy(val readOnly: Boolean) {
    val showDrawingToolbar: Boolean get() = !readOnly
    val acceptsStylusDrawing: Boolean get() = !readOnly
    val inlineTapAction: InlineTapAction
        get() = if (readOnly) InlineTapAction.OPEN_FOCUS_VIEWER else InlineTapAction.NONE
    val allowFocusPinchZoom: Boolean get() = readOnly
}

/**
 * Read-only view over an [InkCanvasStore] used by Android UI surfaces so UI gestures can never
 * write or delete ink canvases; only DriveSyncEngine holds the writable store.
 */
class ReadOnlyInkCanvasStore(
    private val delegate: InkCanvasStore,
) : InkCanvasStore {
    override fun load(canvasId: CanvasId): InkCanvasData? = delegate.load(canvasId)
    override fun save(canvas: InkCanvasData, markDirty: Boolean) = Unit
    override fun delete(canvasId: CanvasId) = Unit
}

data class InkColorPreset(
    val name: String,
    val role: InkColorRole,
)

data class InkWidthPreset(
    val label: String,
    val baseWidth: Float,
)

object InkToolbarPresets {
    val PenColors: List<InkColorPreset> = listOf(
        InkColorPreset("Text", InkColorRole.TEXT),
        InkColorPreset("Sky", InkColorRole.SKY),
        InkColorPreset("Primary", InkColorRole.PRIMARY),
        InkColorPreset("Warm", InkColorRole.WARM),
        InkColorPreset("Success", InkColorRole.SUCCESS),
        InkColorPreset("Danger", InkColorRole.DANGER),
        InkColorPreset("Warning", InkColorRole.WARNING),
    )

    val HighlighterColors: List<InkColorPreset> = listOf(
        InkColorPreset("Warning", InkColorRole.WARNING),
        InkColorPreset("Pink", InkColorRole.PINK),
        InkColorPreset("Teal", InkColorRole.TEAL),
        InkColorPreset("Warm", InkColorRole.WARM),
    )

    val PenWidths: List<InkWidthPreset> = listOf(
        InkWidthPreset("Fine", 1.6f),
        InkWidthPreset("Medium", 2.4f),
        InkWidthPreset("Thick", 4.2f),
    )
}

@Composable
fun InlineInkCanvasBlock(
    block: InkCanvasBlock,
    store: InkCanvasStore,
    stylusSource: StylusInputSource?,
    policy: InkInteractionPolicy,
    onExpandFocus: (CanvasId) -> Unit,
    onHeightChanged: (Float) -> Unit,
    onBackgroundChanged: (PaperBackground) -> Unit = {},
    onInteract: () -> Unit = {},
    onSaveError: (String) -> Unit = {},
    surfaceRegistry: InkSurfaceRegistry? = null,
    modifier: Modifier = Modifier,
    refreshKey: Int = 0,
    clockMs: (() -> Long)? = null,
) {
    val latestOnHeightChanged by rememberUpdatedState(onHeightChanged)
    val latestOnBackgroundChanged by rememberUpdatedState(onBackgroundChanged)
    val latestOnExpandFocus by rememberUpdatedState(onExpandFocus)
    val latestOnInteract by rememberUpdatedState(onInteract)
    val latestOnSaveError by rememberUpdatedState(onSaveError)

    val saver = remember(block.canvasId, store, refreshKey) {
        CoalescedCanvasSaver(
            store = store,
            onSaveError = { latestOnSaveError(it) },
        )
    }

    val engine = remember(block.canvasId, store, refreshKey) {
        val loaded = try {
            store.load(block.canvasId)
        } catch (_: Exception) {
            null
        } ?: InkCanvasData(
            canvasId = block.canvasId,
            logicalWidth = block.logicalWidth,
            logicalHeight = block.logicalHeight,
            background = block.background,
            strokes = emptyList(),
            updatedAtEpochMs = block.updatedAtEpochMs,
        )
        var lastNotifiedHeight = loaded.logicalHeight
        var lastNotifiedBackground = loaded.background
        InkEngine(
            initial = loaded,
            onCommit = { updated ->
                saver.enqueue(updated)
                if (updated.logicalHeight != lastNotifiedHeight) {
                    lastNotifiedHeight = updated.logicalHeight
                    latestOnHeightChanged(updated.logicalHeight)
                }
                if (updated.background != lastNotifiedBackground) {
                    lastNotifiedBackground = updated.background
                    latestOnBackgroundChanged(updated.background)
                }
            },
            clockMs = clockMs,
        )
    }

    val engineState by engine.state.collectAsState()
    val bandCache = remember(block.canvasId, store, refreshKey) { InkBandCache() }
    val viewportState = remember(block.canvasId) { mutableStateOf<SurfaceViewport?>(null) }
    val gestureLatch = remember(block.canvasId) {
        SurfaceGestureLatch(canvasId = block.canvasId, layer = SurfaceLayer.INLINE)
    }
    val focusRequester = remember(block.canvasId) { FocusRequester() }

    val handleExpandFocus: () -> Unit = {
        saver.flushPending()
        latestOnExpandFocus(block.canvasId)
    }

    DisposableEffect(surfaceRegistry, block.canvasId, policy.acceptsStylusDrawing) {
        if (!policy.acceptsStylusDrawing) {
            surfaceRegistry?.unregisterSurface(block.canvasId, SurfaceLayer.INLINE)
        }
        onDispose {
            surfaceRegistry?.unregisterSurface(block.canvasId, SurfaceLayer.INLINE)
        }
    }

    DisposableEffect(bandCache) {
        onDispose {
            bandCache.clear()
        }
    }

    DisposableEffect(saver) {
        onDispose {
            saver.close()
        }
    }

    LaunchedEffect(stylusSource, engine, policy.acceptsStylusDrawing) {
        gestureLatch.reset()
        if (stylusSource == null || !policy.acceptsStylusDrawing) return@LaunchedEffect
        stylusSource.samples.collect { batch ->
            val viewport = viewportState.value ?: return@collect
            val filtered = gestureLatch.filterForSurface(
                samples = batch,
                registry = surfaceRegistry,
                fallbackViewport = viewport,
            )
            if (filtered.isNotEmpty()) {
                if (filtered.any { it.action == StylusAction.DOWN }) {
                    latestOnInteract()
                    focusRequester.requestFocus()
                }
                engine.onStylusSamples(filtered) { xPx, yPx ->
                    viewport.toCanvasCoords(xPx, yPx)
                }
            }
        }
    }

    val focusAndShortcutModifier = if (!policy.readOnly) {
        Modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val primaryMod = event.isCtrlPressed || event.isMetaPressed
                when {
                    (event.key == Key.Delete || event.key == Key.Backspace) &&
                        engine.state.value.selectedStrokeIds.isNotEmpty() -> {
                        engine.deleteSelectedStrokes()
                        true
                    }
                    primaryMod && (
                        (event.key == Key.Z && event.isShiftPressed) ||
                            event.key == Key.Y
                        ) -> {
                        engine.redo()
                        true
                    }
                    primaryMod && event.key == Key.Z -> {
                        engine.undo()
                        true
                    }
                    else -> false
                }
            }
    } else {
        Modifier
    }

    val colors = SketchifyTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(focusAndShortcutModifier),
        shape = RoundedCornerShape(10.dp),
        color = colors.panel,
        border = BorderStroke(1.dp, colors.surface1),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (policy.showDrawingToolbar) {
                InkDrawingToolbar(
                    state = engineState,
                    onSelectTool = engine::setTool,
                    onSelectPenColorRole = { role ->
                        engine.setPenColorRole(role, colors.colorFor(role).toArgb())
                    },
                    onSelectHighlighterColorRole = { role ->
                        engine.setHighlighterColorRole(role, colors.colorFor(role).toArgb())
                    },
                    onSelectPenWidth = engine::setPenWidth,
                    onChangeSmoothing = engine::setSmoothing,
                    onSelectBackground = engine::setBackground,
                    onSelectBarrelAction = engine::setBarrelAction,
                    onUndo = engine::undo,
                    onRedo = engine::redo,
                    onDeleteSelection = engine::deleteSelectedStrokes,
                    onAddSpace = { engine.addVerticalSpace() },
                    trailingContent = {
                        ToolbarPillButton(
                            label = "Expand",
                            accent = colors.primary,
                            onClick = handleExpandFocus,
                        )
                    },
                )
                HorizontalDivider(color = colors.surface0, thickness = 1.dp)
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val density = LocalDensity.current
                val logicalWidth = engineState.canvas.logicalWidth.coerceAtLeast(1f)
                val logicalHeight = engineState.canvas.logicalHeight.coerceAtLeast(1f)
                val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                val fitScale = widthPx / logicalWidth
                val fitScaleState = rememberUpdatedState(fitScale)
                val heightDp = with(density) { (logicalHeight * fitScale).toDp() }

                val interactionModifier = if (policy.inlineTapAction == InlineTapAction.OPEN_FOCUS_VIEWER) {
                    Modifier.clickable(onClick = handleExpandFocus)
                } else {
                    Modifier.mouseDrawingInput(
                        enabled = policy.acceptsStylusDrawing,
                        engine = engine,
                        toCanvasCoordsLocal = { localX, localY ->
                            val s = fitScaleState.value.coerceAtLeast(0.0001f)
                            (localX / s) to (localY / s)
                        },
                        onGestureStart = {
                            latestOnInteract()
                            focusRequester.requestFocus()
                        },
                    )
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heightDp)
                        .clipToBounds()
                        .onGloballyPositioned { coords ->
                            val bounds = coords.boundsInWindow()
                            val origin = coords.positionInWindow()
                            val viewport = SurfaceViewport(
                                leftPx = bounds.left,
                                topPx = bounds.top,
                                rightPx = bounds.right,
                                bottomPx = bounds.bottom,
                                scale = fitScaleState.value,
                                panX = 0f,
                                panY = 0f,
                                originXPx = origin.x,
                                originYPx = origin.y,
                            )
                            viewportState.value = viewport
                            if (policy.acceptsStylusDrawing) {
                                surfaceRegistry?.registerSurface(
                                    canvasId = block.canvasId,
                                    viewport = viewport,
                                    layer = SurfaceLayer.INLINE,
                                )
                            }
                        }
                        .then(interactionModifier),
                ) {
                    val vp = viewportState.value
                    val visibleTop = if (vp != null) {
                        ((vp.topPx - vp.originYPx) / fitScale).coerceIn(0f, logicalHeight)
                    } else {
                        0f
                    }
                    val visibleBottom = if (vp != null) {
                        ((vp.bottomPx - vp.originYPx) / fitScale).coerceIn(visibleTop, logicalHeight)
                    } else {
                        logicalHeight
                    }
                    drawInkCanvas(
                        canvas = engineState.canvas,
                        activeStroke = engineState.activeStroke,
                        lassoPolygon = engineState.lassoPolygon,
                        verticalDividerY = engineState.verticalDividerY,
                        scale = fitScale,
                        bandCache = bandCache,
                        selectedStrokeIds = engineState.selectedStrokeIds,
                        visibleTopLogical = visibleTop,
                        visibleBottomLogical = visibleBottom,
                        colors = colors,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InkDrawingToolbar(
    state: InkEngineState,
    onSelectTool: (ActiveToolKind) -> Unit,
    onSelectPenColorRole: (InkColorRole) -> Unit,
    onSelectHighlighterColorRole: (InkColorRole) -> Unit,
    onSelectPenWidth: (Float) -> Unit,
    onChangeSmoothing: (Float) -> Unit,
    onSelectBackground: (PaperBackground) -> Unit,
    onSelectBarrelAction: (BarrelAction) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onDeleteSelection: () -> Unit,
    onAddSpace: () -> Unit,
    trailingContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SketchifyTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.backdrop)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ToolButton("Pen", state.activeTool == ActiveToolKind.PEN) {
                onSelectTool(ActiveToolKind.PEN)
            }
            ToolButton("Highlight", state.activeTool == ActiveToolKind.HIGHLIGHTER) {
                onSelectTool(ActiveToolKind.HIGHLIGHTER)
            }
            ToolButton("Stroke Erase", state.activeTool == ActiveToolKind.STROKE_ERASER) {
                onSelectTool(ActiveToolKind.STROKE_ERASER)
            }
            ToolButton("Area Erase", state.activeTool == ActiveToolKind.AREA_ERASER) {
                onSelectTool(ActiveToolKind.AREA_ERASER)
            }
            ToolButton("Lasso", state.activeTool == ActiveToolKind.LASSO) {
                onSelectTool(ActiveToolKind.LASSO)
            }
            ToolButton("V-Space", state.activeTool == ActiveToolKind.VERTICAL_SPACE) {
                onSelectTool(ActiveToolKind.VERTICAL_SPACE)
            }

            ToolbarDivider()

            ToolbarPillButton(
                label = "Undo",
                enabled = state.canUndo,
                onClick = onUndo,
            )
            ToolbarPillButton(
                label = "Redo",
                enabled = state.canRedo,
                onClick = onRedo,
            )

            if (state.selectedStrokeIds.isNotEmpty()) {
                ToolbarPillButton(
                    label = "Delete Selection",
                    accent = colors.danger,
                    onClick = onDeleteSelection,
                )
            }

            ToolbarPillButton(
                label = "+ Add space",
                onClick = onAddSpace,
            )

            trailingContent()
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val isHighlighter = state.activeTool == ActiveToolKind.HIGHLIGHTER
            val presets = if (isHighlighter) InkToolbarPresets.HighlighterColors else InkToolbarPresets.PenColors
            val activeRole = if (isHighlighter) state.highlighterColorRole else state.penColorRole

            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                presets.forEach { preset ->
                    ColorSwatchButton(
                        color = colors.colorFor(preset.role),
                        selected = activeRole == preset.role,
                        onClick = {
                            if (isHighlighter) {
                                onSelectHighlighterColorRole(preset.role)
                            } else {
                                onSelectPenColorRole(preset.role)
                            }
                        },
                    )
                }
            }

            ToolbarDivider()

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InkToolbarPresets.PenWidths.forEach { widthPreset ->
                    val selected = abs(state.penBaseWidth - widthPreset.baseWidth) < 0.05f
                    ToolButton(
                        label = widthPreset.label,
                        selected = selected,
                        onClick = { onSelectPenWidth(widthPreset.baseWidth) },
                    )
                }
            }

            ToolbarDivider()

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val pct = (state.smoothing * 100f).roundToInt()
                Text(
                    text = "Smooth $pct%",
                    color = colors.subtext0,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                CompactSlider(
                    value = state.smoothing,
                    onValueChange = onChangeSmoothing,
                    modifier = Modifier.width(84.dp).height(20.dp),
                )
            }

            ToolbarDivider()

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PaperBackground.entries.forEach { bg ->
                    ToolButton(
                        label = bg.displayLabel(),
                        selected = state.canvas.background == bg,
                        onClick = { onSelectBackground(bg) },
                    )
                }
            }

            ToolbarDivider()

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Barrel:",
                    color = colors.overlay1,
                    fontSize = 11.sp,
                )
                ToolButton(
                    label = "Erase",
                    selected = state.barrelAction == BarrelAction.STROKE_ERASER,
                    onClick = { onSelectBarrelAction(BarrelAction.STROKE_ERASER) },
                )
                ToolButton(
                    label = "Pan",
                    selected = state.barrelAction == BarrelAction.PAN,
                    onClick = { onSelectBarrelAction(BarrelAction.PAN) },
                )
            }
        }
    }
}

@Composable
internal fun ToolbarPillButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    accent: Color = SketchifyTheme.colors.text,
) {
    val colors = SketchifyTheme.colors
    val bgColor = if (enabled) colors.surface0 else colors.panel
    val borderColor = if (enabled && accent != colors.text) {
        accent.copy(alpha = 0.55f)
    } else {
        colors.surface1
    }
    val textColor = if (enabled) accent else colors.overlay0

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ToolButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    val bgColor = if (selected) colors.primary.copy(alpha = 0.22f) else colors.panel
    val borderColor = if (selected) colors.primary else colors.surface1
    val textColor = if (selected) colors.primary else colors.subtext1

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun ColorSwatchButton(
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = SketchifyTheme.colors
    val ringColor = if (selected) colors.primary else colors.surface2
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(ringColor)
            .clickable(onClick = onClick)
            .padding(if (selected) 2.5.dp else 1.5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(15.dp)
                .clip(CircleShape)
                .background(color),
        )
    }
}

@Composable
private fun CompactSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SketchifyTheme.colors
    val latestOnChange by rememberUpdatedState(onValueChange)
    val clamped = value.coerceIn(0f, 1f)

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            val thumbRadiusPx = 5.5.dp.toPx()
            fun positionToValue(x: Float): Float {
                val usableWidth = (size.width.toFloat() - thumbRadiusPx * 2f).coerceAtLeast(1f)
                return ((x - thumbRadiusPx) / usableWidth).coerceIn(0f, 1f)
            }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                latestOnChange(positionToValue(down.position.x))

                val pointerId = down.id
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                    change.consume()
                    latestOnChange(positionToValue(change.position.x))
                    if (!change.pressed) break
                }
            }
        },
    ) {
        val trackHeight = 3.dp.toPx()
        val thumbRadius = 5.5.dp.toPx()
        val usableWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)
        val centerY = size.height * 0.5f
        val thumbX = thumbRadius + clamped * usableWidth

        drawRoundRect(
            color = colors.surface1,
            topLeft = Offset(thumbRadius, centerY - trackHeight * 0.5f),
            size = Size(usableWidth, trackHeight),
            cornerRadius = CornerRadius(trackHeight * 0.5f, trackHeight * 0.5f),
        )
        drawRoundRect(
            color = colors.primary,
            topLeft = Offset(thumbRadius, centerY - trackHeight * 0.5f),
            size = Size((thumbX - thumbRadius).coerceAtLeast(0f), trackHeight),
            cornerRadius = CornerRadius(trackHeight * 0.5f, trackHeight * 0.5f),
        )
        drawCircle(
            color = colors.backdrop,
            radius = thumbRadius + 1.5.dp.toPx(),
            center = Offset(thumbX, centerY),
        )
        drawCircle(
            color = colors.primary,
            radius = thumbRadius,
            center = Offset(thumbX, centerY),
        )
    }
}

@Composable
private fun ToolbarDivider() {
    Spacer(
        modifier = Modifier
            .width(1.dp)
            .height(18.dp)
            .background(SketchifyTheme.colors.surface1),
    )
}

private fun PaperBackground.displayLabel(): String = when (this) {
    PaperBackground.BLANK -> "Blank"
    PaperBackground.RULED -> "Ruled"
    PaperBackground.GRID -> "Grid"
    PaperBackground.DOT -> "Dot"
}

internal fun Modifier.mouseDrawingInput(
    enabled: Boolean,
    engine: InkEngine,
    toCanvasCoordsLocal: (Float, Float) -> Pair<Float, Float>,
    onGestureStart: () -> Unit = {},
): Modifier = if (!enabled) {
    this
} else {
    pointerInput(engine, enabled) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.type != PointerType.Mouse) return@awaitEachGesture
            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture

            down.consume()
            onGestureStart()
            var lastX = down.position.x
            var lastY = down.position.y
            var lastTimestampUs = down.uptimeMillis * 1_000L
            engine.onStylusSamples(
                samples = listOf(
                    StylusSample(
                        xPx = lastX,
                        yPx = lastY,
                        pressure = DEFAULT_MOUSE_PRESSURE,
                        isBarrelPressed = false,
                        isEraserTip = false,
                        action = StylusAction.DOWN,
                        timestampUs = lastTimestampUs,
                    ),
                ),
                toCanvasCoords = toCanvasCoordsLocal,
            )

            val pointerId = down.id
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pointerId }
                if (change == null) {
                    engine.onStylusSamples(
                        samples = listOf(
                            StylusSample(
                                xPx = lastX,
                                yPx = lastY,
                                pressure = DEFAULT_MOUSE_PRESSURE,
                                isBarrelPressed = false,
                                isEraserTip = false,
                                action = StylusAction.CANCEL,
                                timestampUs = lastTimestampUs,
                            ),
                        ),
                        toCanvasCoords = toCanvasCoordsLocal,
                    )
                    break
                }
                if (!change.pressed) {
                    change.consume()
                    engine.onStylusSamples(
                        samples = listOf(
                            StylusSample(
                                xPx = change.position.x,
                                yPx = change.position.y,
                                pressure = DEFAULT_MOUSE_PRESSURE,
                                isBarrelPressed = false,
                                isEraserTip = false,
                                action = StylusAction.UP,
                                timestampUs = change.uptimeMillis * 1_000L,
                            ),
                        ),
                        toCanvasCoords = toCanvasCoordsLocal,
                    )
                    break
                } else if (change.position != change.previousPosition) {
                    change.consume()
                    lastX = change.position.x
                    lastY = change.position.y
                    lastTimestampUs = change.uptimeMillis * 1_000L
                    engine.onStylusSamples(
                        samples = listOf(
                            StylusSample(
                                xPx = lastX,
                                yPx = lastY,
                                pressure = DEFAULT_MOUSE_PRESSURE,
                                isBarrelPressed = false,
                                isEraserTip = false,
                                action = StylusAction.MOVE,
                                timestampUs = lastTimestampUs,
                            ),
                        ),
                        toCanvasCoords = toCanvasCoordsLocal,
                    )
                }
            }
        }
    }
}

package com.sketchify.ink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke as ComposeStroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed as isPointerCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed as isPointerMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed as isPointerShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchify.data.InkCanvasStore
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.StylusAction
import com.sketchify.ink.InkEngine
import com.sketchify.ink.input.StylusInputSource
import com.sketchify.ink.render.InkBandCache
import com.sketchify.ink.render.drawInkCanvas
import com.sketchify.ui.theme.SketchifyTheme
import kotlin.math.roundToInt

const val MIN_FOCUS_ZOOM: Float = 0.5f
const val MAX_FOCUS_ZOOM: Float = 4.0f
private const val DEFAULT_LOGICAL_WIDTH: Float = 1000f
private const val DEFAULT_LOGICAL_HEIGHT: Float = 700f
private const val FOCUS_ZOOM_STEP_FACTOR: Float = 1.25f
private const val FOCUS_ZOOM_WHEEL_FACTOR: Float = 1.12f
private const val FOCUS_WHEEL_PAN_STEP_PX: Float = 48f

data class FocusCameraState(
    val scale: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
)

fun zoomAroundFocalPoint(
    camera: FocusCameraState,
    zoomMultiplier: Float,
    focalXInCanvasPx: Float,
    focalYInCanvasPx: Float,
    minScale: Float = MIN_FOCUS_ZOOM,
    maxScale: Float = MAX_FOCUS_ZOOM,
): FocusCameraState {
    if (!zoomMultiplier.isFinite() || zoomMultiplier <= 0f) return camera
    val newScale = (camera.scale * zoomMultiplier).coerceIn(minScale, maxScale)
    if (newScale == camera.scale) return camera
    val ratio = newScale / camera.scale
    val newPanX = focalXInCanvasPx - (focalXInCanvasPx - camera.panX) * ratio
    val newPanY = focalYInCanvasPx - (focalYInCanvasPx - camera.panY) * ratio
    return FocusCameraState(
        scale = newScale,
        panX = newPanX,
        panY = newPanY,
    )
}

fun fitFocusCamera(
    viewportWidthPx: Float,
    logicalWidth: Float,
    horizontalPaddingPx: Float = 48f,
    topPaddingPx: Float = 24f,
): FocusCameraState {
    if (viewportWidthPx <= 0f || logicalWidth <= 0f) return FocusCameraState()
    val availableWidth = (viewportWidthPx - horizontalPaddingPx * 2f).coerceAtLeast(100f)
    val initialScale = (availableWidth / logicalWidth).coerceIn(MIN_FOCUS_ZOOM, 1.5f)
    val centeredPanX = (viewportWidthPx - logicalWidth * initialScale) * 0.5f
    return FocusCameraState(
        scale = initialScale,
        panX = centeredPanX,
        panY = topPaddingPx,
    )
}

private class FocusLayoutRef {
    var viewport: SurfaceViewport? = null
    var origin: Offset = Offset.Zero
    var size: Size = Size.Zero
    var initializedCamera: Boolean = false
}

@Composable
fun InkFocusOverlay(
    canvasId: CanvasId,
    store: InkCanvasStore,
    stylusSource: StylusInputSource?,
    policy: InkInteractionPolicy,
    onClose: () -> Unit,
    onCanvasMetadataChanged: (logicalHeight: Float, background: PaperBackground) -> Unit = { _, _ -> },
    onSaveError: (String) -> Unit = {},
    surfaceRegistry: InkSurfaceRegistry? = null,
    isFocusActive: Boolean = true,
    clockMs: (() -> Long)? = null,
) {
    val latestOnClose by rememberUpdatedState(onClose)
    val latestOnMetadataChanged by rememberUpdatedState(onCanvasMetadataChanged)
    val latestOnSaveError by rememberUpdatedState(onSaveError)
    val latestIsFocusActive by rememberUpdatedState(isFocusActive)

    val cameraState = remember(canvasId) { mutableStateOf(FocusCameraState()) }
    val zoomPercentState = remember(canvasId) {
        derivedStateOf { (cameraState.value.scale * 100f).roundToInt() }
    }
    val layoutRef = remember(canvasId) { FocusLayoutRef() }

    val saver = remember(canvasId, store) {
        CoalescedCanvasSaver(
            store = store,
            onSaveError = { latestOnSaveError(it) },
        )
    }

    val engine = remember(canvasId, store) {
        val loaded = try {
            store.load(canvasId)
        } catch (_: Exception) {
            null
        } ?: InkCanvasData(
            canvasId = canvasId,
            logicalWidth = DEFAULT_LOGICAL_WIDTH,
            logicalHeight = DEFAULT_LOGICAL_HEIGHT,
            background = PaperBackground.GRID,
            strokes = emptyList(),
            updatedAtEpochMs = 0L,
        )
        var lastNotifiedHeight = loaded.logicalHeight
        var lastNotifiedBackground = loaded.background
        InkEngine(
            initial = loaded,
            onCommit = { updated ->
                saver.enqueue(updated)
                if (updated.logicalHeight != lastNotifiedHeight || updated.background != lastNotifiedBackground) {
                    lastNotifiedHeight = updated.logicalHeight
                    lastNotifiedBackground = updated.background
                    latestOnMetadataChanged(updated.logicalHeight, updated.background)
                }
            },
            onPanDelta = { dx, dy ->
                val cur = cameraState.value
                cameraState.value = cur.copy(panX = cur.panX + dx, panY = cur.panY + dy)
            },
            clockMs = clockMs,
        )
    }

    val engineState by engine.state.collectAsState()
    val bandCache = remember(canvasId, store) { InkBandCache() }
    val gestureLatch = remember(canvasId) {
        SurfaceGestureLatch(canvasId = canvasId, layer = SurfaceLayer.FOCUS)
    }
    val focusRequester = remember(canvasId) { FocusRequester() }

    val handleClose: () -> Unit = {
        saver.flushPending()
        latestOnClose()
    }

    DisposableEffect(surfaceRegistry, canvasId, policy.acceptsStylusDrawing) {
        surfaceRegistry?.setFocusedCanvas(canvasId)
        val existingViewport = layoutRef.viewport
        if (existingViewport != null) {
            if (policy.acceptsStylusDrawing) {
                surfaceRegistry?.registerSurface(
                    canvasId = canvasId,
                    viewport = existingViewport,
                    layer = SurfaceLayer.FOCUS,
                )
            } else {
                surfaceRegistry?.unregisterSurface(canvasId, SurfaceLayer.FOCUS)
            }
        }
        onDispose {
            surfaceRegistry?.unregisterSurface(canvasId, SurfaceLayer.FOCUS)
            if (surfaceRegistry?.focusedCanvasId == canvasId) {
                surfaceRegistry.setFocusedCanvas(null)
            }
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

    LaunchedEffect(canvasId, isFocusActive) {
        if (isFocusActive) {
            focusRequester.requestFocus()
        }
    }

    LaunchedEffect(stylusSource, engine, policy.acceptsStylusDrawing) {
        gestureLatch.reset()
        if (stylusSource == null || !policy.acceptsStylusDrawing) return@LaunchedEffect
        stylusSource.samples.collect { batch ->
            val viewport = layoutRef.viewport ?: return@collect
            val filtered = gestureLatch.filterForSurface(
                samples = batch,
                registry = surfaceRegistry,
                fallbackViewport = viewport,
            )
            if (filtered.isNotEmpty()) {
                if (latestIsFocusActive && filtered.any { it.action == StylusAction.DOWN }) {
                    focusRequester.requestFocus()
                }
                engine.onStylusSamples(filtered) { xPx, yPx ->
                    val cam = cameraState.value
                    val origin = layoutRef.origin
                    val safeScale = if (cam.scale.isFinite() && cam.scale > 0f) cam.scale else 1f
                    ((xPx - origin.x - cam.panX) / safeScale) to
                        ((yPx - origin.y - cam.panY) / safeScale)
                }
            }
        }
    }

    val zoomByButton: (Float) -> Unit = { multiplier ->
        val centerX = layoutRef.size.width * 0.5f
        val centerY = layoutRef.size.height * 0.5f
        cameraState.value = zoomAroundFocalPoint(
            camera = cameraState.value,
            zoomMultiplier = multiplier,
            focalXInCanvasPx = centerX,
            focalYInCanvasPx = centerY,
        )
    }

    val resetCamera: () -> Unit = {
        cameraState.value = fitFocusCamera(
            viewportWidthPx = layoutRef.size.width,
            logicalWidth = engine.state.value.canvas.logicalWidth,
        )
    }

    val closeLabel = if (policy.readOnly) "Close" else "Close (Esc)"
    val colors = SketchifyTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.backdrop)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val primaryMod = event.isCtrlPressed || event.isMetaPressed
                when {
                    event.key == Key.Escape -> {
                        handleClose()
                        true
                    }
                    !policy.readOnly &&
                        (event.key == Key.Delete || event.key == Key.Backspace) &&
                        engine.state.value.selectedStrokeIds.isNotEmpty() -> {
                        engine.deleteSelectedStrokes()
                        true
                    }
                    !policy.readOnly && primaryMod && (
                        (event.key == Key.Z && event.isShiftPressed) ||
                            event.key == Key.Y
                        ) -> {
                        engine.redo()
                        true
                    }
                    !policy.readOnly && primaryMod && event.key == Key.Z -> {
                        engine.undo()
                        true
                    }
                    else -> false
                }
            },
    ) {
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
                    FocusZoomAndCloseControls(
                        zoomPercentProvider = { zoomPercentState.value },
                        closeLabel = closeLabel,
                        onZoomOut = { zoomByButton(1f / FOCUS_ZOOM_STEP_FACTOR) },
                        onResetZoom = resetCamera,
                        onZoomIn = { zoomByButton(FOCUS_ZOOM_STEP_FACTOR) },
                        onClose = handleClose,
                    )
                },
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.backdrop)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Ink Viewer",
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.weight(1f))
                FocusZoomAndCloseControls(
                    zoomPercentProvider = { zoomPercentState.value },
                    closeLabel = closeLabel,
                    onZoomOut = { zoomByButton(1f / FOCUS_ZOOM_STEP_FACTOR) },
                    onResetZoom = resetCamera,
                    onZoomIn = { zoomByButton(FOCUS_ZOOM_STEP_FACTOR) },
                    onClose = handleClose,
                )
            }
        }

        HorizontalDivider(color = colors.surface0, thickness = 1.dp)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
        ) {
            val pinchModifier = if (policy.allowFocusPinchZoom) {
                Modifier.pointerInput(canvasId, policy.allowFocusPinchZoom) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val zoomed = zoomAroundFocalPoint(
                            camera = cameraState.value,
                            zoomMultiplier = zoom,
                            focalXInCanvasPx = centroid.x,
                            focalYInCanvasPx = centroid.y,
                        )
                        cameraState.value = zoomed.copy(
                            panX = zoomed.panX + pan.x,
                            panY = zoomed.panY + pan.y,
                        )
                    }
                }
            } else {
                Modifier
            }

            val wheelModifier = Modifier.pointerInput(canvasId, "focusWheel") {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll) {
                            val change = event.changes.firstOrNull() ?: continue
                            val scrollDelta = change.scrollDelta
                            change.consume()
                            val cur = cameraState.value
                            if (event.keyboardModifiers.isPointerCtrlPressed ||
                                event.keyboardModifiers.isPointerMetaPressed
                            ) {
                                val factor = when {
                                    scrollDelta.y < 0f -> FOCUS_ZOOM_WHEEL_FACTOR
                                    scrollDelta.y > 0f -> 1f / FOCUS_ZOOM_WHEEL_FACTOR
                                    else -> 1f
                                }
                                cameraState.value = zoomAroundFocalPoint(
                                    camera = cur,
                                    zoomMultiplier = factor,
                                    focalXInCanvasPx = change.position.x,
                                    focalYInCanvasPx = change.position.y,
                                )
                            } else if (event.keyboardModifiers.isPointerShiftPressed) {
                                val dx = -(scrollDelta.y + scrollDelta.x) * FOCUS_WHEEL_PAN_STEP_PX
                                cameraState.value = cur.copy(panX = cur.panX + dx)
                            } else {
                                cameraState.value = cur.copy(
                                    panX = cur.panX - scrollDelta.x * FOCUS_WHEEL_PAN_STEP_PX,
                                    panY = cur.panY - scrollDelta.y * FOCUS_WHEEL_PAN_STEP_PX,
                                )
                            }
                        }
                    }
                }
            }

            val middleMousePanModifier = Modifier.pointerInput(canvasId, "focusMiddlePan") {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEvent.buttons.isTertiaryPressed) return@awaitEachGesture
                    down.consume()
                    val pointerId = down.id
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        val delta = change.position - change.previousPosition
                        if (delta != Offset.Zero) {
                            change.consume()
                            val cur = cameraState.value
                            cameraState.value = cur.copy(
                                panX = cur.panX + delta.x,
                                panY = cur.panY + delta.y,
                            )
                        }
                    }
                }
            }

            val focusOnPressModifier = Modifier.pointerInput(focusRequester) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press && latestIsFocusActive) {
                            focusRequester.requestFocus()
                        }
                    }
                }
            }

            val mouseDrawModifier = Modifier.mouseDrawingInput(
                enabled = policy.acceptsStylusDrawing,
                engine = engine,
                toCanvasCoordsLocal = { localX, localY ->
                    val cam = cameraState.value
                    val safeScale = if (cam.scale > 0f) cam.scale else 1f
                    ((localX - cam.panX) / safeScale) to ((localY - cam.panY) / safeScale)
                },
            )

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coords ->
                        val bounds = coords.boundsInWindow()
                        val origin = coords.positionInWindow()
                        val newSize = Size(
                            coords.size.width.toFloat(),
                            coords.size.height.toFloat(),
                        )
                        val viewport = SurfaceViewport(
                            leftPx = bounds.left,
                            topPx = bounds.top,
                            rightPx = bounds.right,
                            bottomPx = bounds.bottom,
                            scale = 1f,
                            panX = 0f,
                            panY = 0f,
                            originXPx = origin.x,
                            originYPx = origin.y,
                        )
                        layoutRef.viewport = viewport
                        layoutRef.origin = origin
                        layoutRef.size = newSize
                        if (policy.acceptsStylusDrawing) {
                            surfaceRegistry?.registerSurface(
                                canvasId = canvasId,
                                viewport = viewport,
                                layer = SurfaceLayer.FOCUS,
                            )
                        } else {
                            surfaceRegistry?.unregisterSurface(canvasId, SurfaceLayer.FOCUS)
                        }
                        if (!layoutRef.initializedCamera && newSize.width > 0f) {
                            layoutRef.initializedCamera = true
                            cameraState.value = fitFocusCamera(
                                viewportWidthPx = newSize.width,
                                logicalWidth = engine.state.value.canvas.logicalWidth,
                            )
                        }
                    }
                    .then(focusOnPressModifier)
                    .then(pinchModifier)
                    .then(wheelModifier)
                    .then(middleMousePanModifier)
                    .then(mouseDrawModifier),
            ) {
                val cam = cameraState.value
                val logicalWidth = engineState.canvas.logicalWidth
                val logicalHeight = engineState.canvas.logicalHeight
                val visibleTop = (-cam.panY / cam.scale).coerceIn(0f, logicalHeight)
                val visibleBottom = ((size.height - cam.panY) / cam.scale).coerceIn(visibleTop, logicalHeight)

                translate(left = cam.panX, top = cam.panY) {
                    drawInkCanvas(
                        canvas = engineState.canvas,
                        activeStroke = engineState.activeStroke,
                        lassoPolygon = engineState.lassoPolygon,
                        verticalDividerY = engineState.verticalDividerY,
                        scale = cam.scale,
                        bandCache = bandCache,
                        selectedStrokeIds = engineState.selectedStrokeIds,
                        visibleTopLogical = visibleTop,
                        visibleBottomLogical = visibleBottom,
                        colors = colors,
                    )
                    drawRect(
                        color = colors.surface1,
                        topLeft = Offset.Zero,
                        size = Size(logicalWidth * cam.scale, logicalHeight * cam.scale),
                        style = ComposeStroke(width = 1.5f),
                    )
                }
            }
        }
    }
}

@Composable
private fun FocusZoomAndCloseControls(
    zoomPercentProvider: () -> Int,
    closeLabel: String,
    onZoomOut: () -> Unit,
    onResetZoom: () -> Unit,
    onZoomIn: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolbarPillButton(label = "-", onClick = onZoomOut)
        ToolbarPillButton(
            label = "${zoomPercentProvider()}%",
            onClick = onResetZoom,
        )
        ToolbarPillButton(label = "+", onClick = onZoomIn)
        ToolbarPillButton(
            label = closeLabel,
            accent = SketchifyTheme.colors.primary,
            onClick = onClose,
        )
    }
}

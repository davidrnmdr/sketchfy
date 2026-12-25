package com.sketchfy.graph

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchfy.domain.model.Note
import com.sketchfy.domain.model.NoteId
import com.sketchfy.ink.geometry.RectF
import com.sketchfy.ui.theme.CatppuccinMocha
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max

private val BlobAccentPalette = listOf(
    CatppuccinMocha.Mauve,
    CatppuccinMocha.Blue,
    CatppuccinMocha.Teal,
    CatppuccinMocha.Peach,
    CatppuccinMocha.Pink,
    CatppuccinMocha.Green,
)

private const val MAX_FRAME_DT_SEC = 0.05f
private const val MORPH_SMOOTHING_RATE = 10f
private const val BASE_FLUID_AMPLITUDE = 4.8f
private const val HOVER_FLUID_AMPLITUDE = BlobGraphLayoutEngine.MAX_FLUID_AMPLITUDE
private const val WHEEL_ZOOM_STEP = 1.12f
private const val DIMMED_ALPHA_MULTIPLIER = 0.32f
private const val GEOM_SETTLED_EPS = 0.05f
private const val EDGE_CURVE_RATIO = 0.14f
private const val EDGE_CURVE_MIN = 14f
private const val EDGE_CURVE_MAX = 64f
private const val ARROW_LENGTH = 10f
private const val ARROW_HALF_WIDTH = 4.8f

private class AnimatedBlobGeom(
    var cx: Float,
    var cy: Float,
    var radius: Float,
    var hoverBoost: Float = 0f,
)

private data class BadgeTypography(
    val headerFontSize: TextUnit,
    val leafFontSize: TextUnit,
    val countFontSize: TextUnit,
)

@Composable
fun BlobGraphScreen(
    activeNotes: List<Note>,
    rawEdges: List<RawNoteEdge>,
    activeNoteId: NoteId?,
    onOpenNote: (NoteId) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var mode by remember { mutableStateOf(GraphMode.GLOBAL) }
    var collapsedIds by remember { mutableStateOf<Set<NoteId>>(emptySet()) }
    var camera by remember { mutableStateOf(GraphCamera()) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var hasFittedInitial by remember { mutableStateOf(false) }
    var hoveredNoteId by remember { mutableStateOf<NoteId?>(null) }

    val projection = remember(activeNotes, rawEdges, mode, activeNoteId, collapsedIds) {
        GraphProjection.project(
            activeNotes = activeNotes,
            rawEdges = rawEdges,
            mode = mode,
            focusNoteId = activeNoteId,
            collapsedIds = collapsedIds,
        )
    }
    val scene = remember(projection) {
        BlobGraphLayoutEngine.layout(projection.first, projection.second)
    }
    val accentByNoteId = remember(projection.first) {
        assignAccentColors(projection.first)
    }
    val highlightedIds = remember(hoveredNoteId, scene.edges) {
        computeHighlightedIds(hoveredNoteId, scene.edges)
    }

    val latestScene by rememberUpdatedState(scene)
    val latestHoveredId by rememberUpdatedState(hoveredNoteId)
    val latestOnOpenNote by rememberUpdatedState(onOpenNote)
    val latestOnClose by rememberUpdatedState(onClose)

    // Only read inside Canvas draw scope so 60 fps fluid motion causes zero toolbar recomposition.
    val animTimeSec = remember { mutableFloatStateOf(0f) }
    val animatedStates = remember { HashMap<NoteId, AnimatedBlobGeom>() }
    val scratchPath = remember { Path() }
    val textMeasurer = rememberTextMeasurer(cacheSize = 128)
    val focusRequester = remember { FocusRequester() }

    val density = LocalDensity.current
    val badgeTypography = remember(density) {
        with(density) {
            BadgeTypography(
                headerFontSize = 12f.toSp(),
                leafFontSize = 11f.toSp(),
                countFontSize = 10f.toSp(),
            )
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    LaunchedEffect(Unit) {
        var lastFrameNanos = 0L
        var elapsedSec = 0f
        val liveIds = HashSet<NoteId>()
        while (true) {
            withFrameNanos { frameNanos ->
                val dt = if (lastFrameNanos == 0L) {
                    0f
                } else {
                    ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, MAX_FRAME_DT_SEC)
                }
                lastFrameNanos = frameNanos
                elapsedSec += dt

                val blend = if (dt > 0f) 1f - exp(-MORPH_SMOOTHING_RATE * dt) else 1f
                val currentScene = latestScene
                val currentHover = latestHoveredId

                liveIds.clear()
                for (blob in currentScene.blobs) {
                    liveIds.add(blob.id)
                    val targetHover = if (blob.id == currentHover) 1f else 0f
                    val existing = animatedStates[blob.id]
                    if (existing == null) {
                        animatedStates[blob.id] = AnimatedBlobGeom(
                            cx = blob.center.x,
                            cy = blob.center.y,
                            radius = blob.radius,
                            hoverBoost = targetHover,
                        )
                    } else {
                        existing.cx += (blob.center.x - existing.cx) * blend
                        existing.cy += (blob.center.y - existing.cy) * blend
                        existing.radius += (blob.radius - existing.radius) * blend
                        existing.hoverBoost += (targetHover - existing.hoverBoost) * blend
                    }
                }
                if (animatedStates.size > liveIds.size) {
                    animatedStates.keys.retainAll(liveIds)
                }

                animTimeSec.floatValue = elapsedSec
            }
        }
    }

    LaunchedEffect(viewportSize, scene.blobs.isEmpty()) {
        if (!hasFittedInitial && viewportSize.width > 0 && viewportSize.height > 0 && scene.blobs.isNotEmpty()) {
            camera = GraphHitTester.fitCamera(
                scene = scene,
                viewportWidth = viewportSize.width.toFloat(),
                viewportHeight = viewportSize.height.toFloat(),
            )
            hasFittedInitial = true
        }
    }

    LaunchedEffect(mode) {
        if (hasFittedInitial && viewportSize.width > 0 && viewportSize.height > 0 && scene.blobs.isNotEmpty()) {
            camera = GraphHitTester.fitCamera(
                scene = scene,
                viewportWidth = viewportSize.width.toFloat(),
                viewportHeight = viewportSize.height.toFloat(),
            )
        }
    }

    val fitView: () -> Unit = {
        if (viewportSize.width > 0 && viewportSize.height > 0) {
            camera = GraphHitTester.fitCamera(
                scene = scene,
                viewportWidth = viewportSize.width.toFloat(),
                viewportHeight = viewportSize.height.toFloat(),
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CatppuccinMocha.Crust)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    latestOnClose()
                    true
                } else {
                    false
                }
            },
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { newSize -> viewportSize = newSize }
                .pointerHoverIcon(if (hoveredNoteId != null) PointerIcon.Hand else PointerIcon.Default)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            when (event.type) {
                                PointerEventType.Scroll -> {
                                    val change = event.changes.firstOrNull() ?: continue
                                    val deltaY = change.scrollDelta.y
                                    if (deltaY != 0f) {
                                        change.consume()
                                        val factor = if (deltaY < 0f) WHEEL_ZOOM_STEP else 1f / WHEEL_ZOOM_STEP
                                        val vp = viewportSize
                                        camera = GraphHitTester.zoomAt(
                                            camera = camera,
                                            screenAnchor = Point2D(change.position.x, change.position.y),
                                            viewportWidth = vp.width.toFloat(),
                                            viewportHeight = vp.height.toFloat(),
                                            zoomFactor = factor,
                                        )
                                    }
                                }

                                PointerEventType.Move -> {
                                    val pos = event.changes.firstOrNull()?.position ?: continue
                                    val vp = viewportSize
                                    val worldPt = GraphHitTester.screenToWorld(
                                        screenPoint = Point2D(pos.x, pos.y),
                                        camera = camera,
                                        viewportWidth = vp.width.toFloat(),
                                        viewportHeight = vp.height.toFloat(),
                                    )
                                    hoveredNoteId = GraphHitTester.hitTestNodeForHover(latestScene, worldPt)
                                }

                                PointerEventType.Exit -> {
                                    hoveredNoteId = null
                                }

                                else -> Unit
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        var nextCamera = camera
                        if (zoom != 1f) {
                            val vp = viewportSize
                            nextCamera = GraphHitTester.zoomAt(
                                camera = nextCamera,
                                screenAnchor = Point2D(centroid.x, centroid.y),
                                viewportWidth = vp.width.toFloat(),
                                viewportHeight = vp.height.toFloat(),
                                zoomFactor = zoom,
                            )
                        }
                        if (pan != Offset.Zero) {
                            nextCamera = nextCamera.copy(
                                panX = nextCamera.panX + pan.x,
                                panY = nextCamera.panY + pan.y,
                            )
                        }
                        camera = nextCamera
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        focusRequester.requestFocus()
                        val vp = viewportSize
                        val worldPt = GraphHitTester.screenToWorld(
                            screenPoint = Point2D(offset.x, offset.y),
                            camera = camera,
                            viewportWidth = vp.width.toFloat(),
                            viewportHeight = vp.height.toFloat(),
                        )
                        when (val hit = GraphHitTester.hitTest(latestScene, worldPt)) {
                            is GraphHit.ToggleCollapse -> {
                                collapsedIds = if (hit.noteId in collapsedIds) {
                                    collapsedIds - hit.noteId
                                } else {
                                    collapsedIds + hit.noteId
                                }
                            }

                            is GraphHit.OpenNote -> latestOnOpenNote(hit.noteId)
                            GraphHit.None -> Unit
                        }
                    }
                },
        ) {
            val timeSec = animTimeSec.floatValue
            val currentScene = scene
            if (currentScene.blobs.isEmpty()) return@Canvas

            val safeZoom = if (camera.zoom.isFinite() && camera.zoom > 0f) camera.zoom else 1f
            val animatedBlobs = ArrayList<LaidOutBlob>(currentScene.blobs.size)
            val animatedById = HashMap<NoteId, LaidOutBlob>(currentScene.blobs.size)
            val hoverBoostById = HashMap<NoteId, Float>(currentScene.blobs.size)

            for (blob in currentScene.blobs) {
                val geom = animatedStates[blob.id]
                val animated = if (geom != null) {
                    buildAnimatedBlob(blob, geom)
                } else {
                    blob
                }
                animatedBlobs.add(animated)
                animatedById[blob.id] = animated
                hoverBoostById[blob.id] = geom?.hoverBoost ?: 0f
            }

            withTransform({
                translate(
                    left = camera.panX + size.width * 0.5f,
                    top = camera.panY + size.height * 0.5f,
                )
                scale(scaleX = safeZoom, scaleY = safeZoom, pivot = Offset.Zero)
            }) {
                // 1. Render fluid blobs outer-to-inner
                for (blob in animatedBlobs) {
                    val accent = accentByNoteId[blob.id] ?: CatppuccinMocha.Mauve
                    val isHovered = blob.id == hoveredNoteId
                    val isActive = blob.id == activeNoteId
                    val dimAlpha = if (highlightedIds == null || blob.id in highlightedIds) {
                        1f
                    } else {
                        DIMMED_ALPHA_MULTIPLIER
                    }
                    val hoverBoost = hoverBoostById[blob.id] ?: 0f
                    val amplitude = (BASE_FLUID_AMPLITUDE + (HOVER_FLUID_AMPLITUDE - BASE_FLUID_AMPLITUDE) * hoverBoost)
                        .coerceAtMost(BlobGraphLayoutEngine.MAX_FLUID_AMPLITUDE)

                    drawFluidBlob(
                        blob = blob,
                        timeSec = timeSec,
                        amplitude = amplitude,
                        accent = accent,
                        isHovered = isHovered,
                        isActive = isActive,
                        dimAlpha = dimAlpha,
                        zoom = safeZoom,
                        path = scratchPath,
                    )
                }

                // 2. Render curved Bezier link edges + arrowheads + linkCount badges
                for (edge in currentScene.edges) {
                    val source = animatedById[edge.sourceId] ?: continue
                    val target = animatedById[edge.targetId] ?: continue
                    drawLinkEdge(
                        edge = edge,
                        source = source,
                        target = target,
                        hoveredNoteId = hoveredNoteId,
                        activeNoteId = activeNoteId,
                        zoom = safeZoom,
                        path = scratchPath,
                        textMeasurer = textMeasurer,
                        countFontSize = badgeTypography.countFontSize,
                    )
                }

                // 3. Render title badges & collapse pills on top (hovered blob last so it stays crispest)
                var hoveredBlob: LaidOutBlob? = null
                for (blob in animatedBlobs) {
                    if (blob.id == hoveredNoteId) {
                        hoveredBlob = blob
                        continue
                    }
                    drawBlobBadges(
                        blob = blob,
                        accent = accentByNoteId[blob.id] ?: CatppuccinMocha.Mauve,
                        isHovered = false,
                        isActive = blob.id == activeNoteId,
                        dimAlpha = if (highlightedIds == null || blob.id in highlightedIds) {
                            1f
                        } else {
                            DIMMED_ALPHA_MULTIPLIER
                        },
                        zoom = safeZoom,
                        textMeasurer = textMeasurer,
                        typography = badgeTypography,
                    )
                }
                hoveredBlob?.let { blob ->
                    drawBlobBadges(
                        blob = blob,
                        accent = accentByNoteId[blob.id] ?: CatppuccinMocha.Mauve,
                        isHovered = true,
                        isActive = blob.id == activeNoteId,
                        dimAlpha = 1f,
                        zoom = safeZoom,
                        textMeasurer = textMeasurer,
                        typography = badgeTypography,
                    )
                }
            }
        }

        if (scene.blobs.isEmpty()) {
            GraphEmptyState(
                mode = mode,
                hasActiveNote = activeNoteId != null,
                onSwitchToGlobal = { mode = GraphMode.GLOBAL },
                modifier = Modifier.align(Alignment.Center),
            )
        }

        FloatingGraphTopBar(
            mode = mode,
            onSelectMode = { mode = it },
            onFitView = fitView,
            onClose = onClose,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 16.dp, start = 16.dp, end = 16.dp),
        )
    }
}

private fun assignAccentColors(roots: List<LayoutTreeNode>): Map<NoteId, Color> {
    val result = HashMap<NoteId, Color>()
    fun walk(node: LayoutTreeNode, rootIndex: Int) {
        val colorIndex = (rootIndex + node.depth) % BlobAccentPalette.size
        result[node.id] = BlobAccentPalette[colorIndex]
        for (child in node.children) {
            walk(child, rootIndex)
        }
    }
    roots.forEachIndexed { index, root -> walk(root, index) }
    return result
}

private fun computeHighlightedIds(
    hoveredNoteId: NoteId?,
    edges: List<LaidOutEdge>,
): Set<NoteId>? {
    if (hoveredNoteId == null) return null
    val highlighted = HashSet<NoteId>()
    highlighted.add(hoveredNoteId)
    for (edge in edges) {
        if (edge.sourceId == hoveredNoteId) highlighted.add(edge.targetId)
        if (edge.targetId == hoveredNoteId) highlighted.add(edge.sourceId)
    }
    return highlighted
}

private fun buildAnimatedBlob(blob: LaidOutBlob, geom: AnimatedBlobGeom): LaidOutBlob {
    val settled = abs(geom.cx - blob.center.x) < GEOM_SETTLED_EPS &&
        abs(geom.cy - blob.center.y) < GEOM_SETTLED_EPS &&
        abs(geom.radius - blob.radius) < GEOM_SETTLED_EPS
    if (settled) return blob

    val scale = if (blob.radius > 1e-4f) geom.radius / blob.radius else 1f
    val shiftedContour = blob.contour.map { pt ->
        Point2D(
            x = geom.cx + (pt.x - blob.center.x) * scale,
            y = geom.cy + (pt.y - blob.center.y) * scale,
        )
    }
    return blob.copy(
        center = Point2D(geom.cx, geom.cy),
        radius = geom.radius,
        contour = shiftedContour,
    )
}

private fun DrawScope.drawFluidBlob(
    blob: LaidOutBlob,
    timeSec: Float,
    amplitude: Float,
    accent: Color,
    isHovered: Boolean,
    isActive: Boolean,
    dimAlpha: Float,
    zoom: Float,
    path: Path,
) {
    val deformed = BlobGraphLayoutEngine.deformFluidBlob(blob, timeSec, amplitude)
    if (deformed.size < 3) return
    buildSmoothClosedPath(deformed, path)

    val baseFillAlpha = if (blob.isContainer) {
        (0.15f + (blob.depth.coerceAtMost(3) * 0.02f)).coerceIn(0.15f, 0.21f)
    } else {
        0.22f
    }
    val fillAlpha = (if (isHovered) (baseFillAlpha + 0.04f).coerceAtMost(0.26f) else baseFillAlpha) * dimAlpha
    val borderAlpha = (if (isHovered || isActive) 0.95f else 0.78f) * dimAlpha
    val baseStrokeWidth = when {
        isActive -> 2.4f
        isHovered -> 2.1f
        else -> 1.6f
    }
    val strokeWidth = (baseStrokeWidth / zoom).coerceIn(1.2f, 4.5f)

    drawPath(
        path = path,
        color = accent.copy(alpha = fillAlpha),
        style = Fill,
    )
    drawPath(
        path = path,
        color = accent.copy(alpha = borderAlpha),
        style = Stroke(width = strokeWidth, join = StrokeJoin.Round, cap = StrokeCap.Round),
    )
}

private fun buildSmoothClosedPath(points: List<Point2D>, target: Path) {
    target.reset()
    val n = points.size
    if (n < 3) return
    val last = points[n - 1]
    val first = points[0]
    target.moveTo((last.x + first.x) * 0.5f, (last.y + first.y) * 0.5f)
    for (i in 0 until n) {
        val curr = points[i]
        val next = points[(i + 1) % n]
        target.quadraticTo(
            curr.x,
            curr.y,
            (curr.x + next.x) * 0.5f,
            (curr.y + next.y) * 0.5f,
        )
    }
    target.close()
}

private fun DrawScope.drawLinkEdge(
    edge: LaidOutEdge,
    source: LaidOutBlob,
    target: LaidOutBlob,
    hoveredNoteId: NoteId?,
    activeNoteId: NoteId?,
    zoom: Float,
    path: Path,
    textMeasurer: TextMeasurer,
    countFontSize: TextUnit,
) {
    val p0 = source.center
    val p2 = target.center
    val dx = p2.x - p0.x
    val dy = p2.y - p0.y
    val dist = hypot(dx, dy)
    if (!dist.isFinite() || dist < 1e-3f) return

    val midX = (p0.x + p2.x) * 0.5f
    val midY = (p0.y + p2.y) * 0.5f
    val nx = -dy / dist
    val ny = dx / dist
    val curveOffset = (dist * EDGE_CURVE_RATIO).coerceIn(EDGE_CURVE_MIN, EDGE_CURVE_MAX)
    val p1 = Point2D(midX + nx * curveOffset, midY + ny * curveOffset)

    val connectedToHover = hoveredNoteId != null &&
        (edge.sourceId == hoveredNoteId || edge.targetId == hoveredNoteId)
    val connectedToActive = activeNoteId != null &&
        (edge.sourceId == activeNoteId || edge.targetId == activeNoteId)

    val edgeColor = when {
        connectedToHover -> CatppuccinMocha.Lavender.copy(alpha = 0.95f)
        hoveredNoteId != null -> CatppuccinMocha.Overlay1.copy(alpha = 0.18f)
        connectedToActive -> CatppuccinMocha.Blue.copy(alpha = 0.85f)
        else -> CatppuccinMocha.Overlay1.copy(alpha = 0.58f)
    }
    val baseStroke = if (connectedToHover) 2.2f else 1.5f
    val strokeWidth = (baseStroke / zoom).coerceIn(1.1f, 4.0f)

    // Place arrowhead cleanly at target outer rim when separated, or at t = 0.68 when nested/close.
    val trimToRim = dist > source.radius + target.radius + 18f
    val arrowT = if (trimToRim) {
        (1f - (target.radius + 4f) / dist).coerceIn(0.55f, 0.94f)
    } else {
        0.68f
    }

    val tip = evalQuadBezier(p0, p1, p2, arrowT)
    val tangent = evalQuadBezierTangent(p0, p1, p2, arrowT)
    val tanLen = hypot(tangent.x, tangent.y)

    path.reset()
    path.moveTo(p0.x, p0.y)
    if (trimToRim) {
        // Exact De Casteljau subdivision for [0, arrowT]
        val subCtrlX = p0.x + (p1.x - p0.x) * arrowT
        val subCtrlY = p0.y + (p1.y - p0.y) * arrowT
        path.quadraticTo(subCtrlX, subCtrlY, tip.x, tip.y)
    } else {
        path.quadraticTo(p1.x, p1.y, p2.x, p2.y)
    }
    drawPath(
        path = path,
        color = edgeColor,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
    )

    if (tanLen.isFinite() && tanLen > 1e-3f) {
        val ux = tangent.x / tanLen
        val uy = tangent.y / tanLen
        val arrowLen = ARROW_LENGTH
        val arrowHalfW = ARROW_HALF_WIDTH
        path.reset()
        path.moveTo(tip.x, tip.y)
        path.lineTo(
            tip.x - ux * arrowLen - uy * arrowHalfW,
            tip.y - uy * arrowLen + ux * arrowHalfW,
        )
        path.lineTo(
            tip.x - ux * arrowLen + uy * arrowHalfW,
            tip.y - uy * arrowLen - ux * arrowHalfW,
        )
        path.close()
        drawPath(path = path, color = edgeColor, style = Fill)
    }

    if (edge.linkCount > 1) {
        val labelCenter = evalQuadBezier(p0, p1, p2, 0.5f)
        val labelText = edge.linkCount.toString()
        val dimAlpha = if (hoveredNoteId != null && !connectedToHover) DIMMED_ALPHA_MULTIPLIER else 1f
        val layout = textMeasurer.measure(
            text = labelText,
            style = TextStyle(
                color = CatppuccinMocha.Text.copy(alpha = dimAlpha),
                fontSize = countFontSize,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
        )
        val pillW = max(18f, layout.size.width + 10f)
        val pillH = 16f
        val topLeft = Offset(labelCenter.x - pillW * 0.5f, labelCenter.y - pillH * 0.5f)
        val pillSize = Size(pillW, pillH)
        val corner = CornerRadius(pillH * 0.5f, pillH * 0.5f)

        drawRoundRect(
            color = CatppuccinMocha.Surface0.copy(alpha = 0.95f * dimAlpha),
            topLeft = topLeft,
            size = pillSize,
            cornerRadius = corner,
        )
        drawRoundRect(
            color = edgeColor,
            topLeft = topLeft,
            size = pillSize,
            cornerRadius = corner,
            style = Stroke(width = (1.1f / zoom).coerceIn(0.8f, 2.5f)),
        )
        drawText(
            textLayoutResult = layout,
            topLeft = Offset(
                x = topLeft.x + (pillW - layout.size.width) * 0.5f,
                y = topLeft.y + (pillH - layout.size.height) * 0.5f,
            ),
        )
    }
}

private fun DrawScope.drawBlobBadges(
    blob: LaidOutBlob,
    accent: Color,
    isHovered: Boolean,
    isActive: Boolean,
    dimAlpha: Float,
    zoom: Float,
    textMeasurer: TextMeasurer,
    typography: BadgeTypography,
) {
    val isHeader = GraphHitTester.hasCollapseControl(blob)
    val titleRect = GraphHitTester.titleBadgeRect(blob)
    val titleBg = if (isHovered || isActive) CatppuccinMocha.Surface0 else CatppuccinMocha.Mantle
    val titleBorder = if (isHovered || isActive) accent else CatppuccinMocha.Surface2
    val borderStroke = (1.2f / zoom).coerceIn(0.9f, 2.8f)

    drawBadgePill(
        rect = titleRect,
        fillColor = titleBg.copy(alpha = 0.94f * dimAlpha),
        borderColor = titleBorder.copy(alpha = (if (isHovered || isActive) 0.95f else 0.8f) * dimAlpha),
        borderWidth = borderStroke,
        text = blob.title.ifBlank { "Untitled" },
        textColor = CatppuccinMocha.Text.copy(alpha = dimAlpha),
        fontSize = if (isHeader) typography.headerFontSize else typography.leafFontSize,
        fontWeight = if (isHeader || isActive) FontWeight.SemiBold else FontWeight.Medium,
        textMeasurer = textMeasurer,
    )

    val collapseRect = GraphHitTester.collapseBadgeRect(blob) ?: return
    val collapseText = if (blob.isCollapsed) "+${blob.hiddenChildCount}" else "−"
    val collapseBg = if (blob.isCollapsed) {
        accent.copy(alpha = 0.22f * dimAlpha)
    } else {
        CatppuccinMocha.Surface0.copy(alpha = 0.94f * dimAlpha)
    }
    val collapseBorder = if (blob.isCollapsed || isHovered) {
        accent.copy(alpha = 0.92f * dimAlpha)
    } else {
        CatppuccinMocha.Surface2.copy(alpha = 0.85f * dimAlpha)
    }
    val collapseTextColor = if (blob.isCollapsed) {
        accent.copy(alpha = dimAlpha)
    } else {
        CatppuccinMocha.Subtext1.copy(alpha = dimAlpha)
    }

    drawBadgePill(
        rect = collapseRect,
        fillColor = collapseBg,
        borderColor = collapseBorder,
        borderWidth = borderStroke,
        text = collapseText,
        textColor = collapseTextColor,
        fontSize = typography.headerFontSize,
        fontWeight = FontWeight.SemiBold,
        textMeasurer = textMeasurer,
    )
}

private fun DrawScope.drawBadgePill(
    rect: RectF,
    fillColor: Color,
    borderColor: Color,
    borderWidth: Float,
    text: String,
    textColor: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight,
    textMeasurer: TextMeasurer,
) {
    val rectWidth = (rect.right - rect.left).coerceAtLeast(1f)
    val rectHeight = (rect.bottom - rect.top).coerceAtLeast(1f)
    val topLeft = Offset(rect.left, rect.top)
    val pillSize = Size(rectWidth, rectHeight)
    val corner = CornerRadius(rectHeight * 0.45f, rectHeight * 0.45f)

    drawRoundRect(
        color = fillColor,
        topLeft = topLeft,
        size = pillSize,
        cornerRadius = corner,
    )
    drawRoundRect(
        color = borderColor,
        topLeft = topLeft,
        size = pillSize,
        cornerRadius = corner,
        style = Stroke(width = borderWidth),
    )

    val maxTextWidth = (rectWidth - 10f).coerceAtLeast(1f).toInt()
    val layout = textMeasurer.measure(
        text = text,
        style = TextStyle(
            color = textColor,
            fontSize = fontSize,
            fontWeight = fontWeight,
        ),
        overflow = TextOverflow.Ellipsis,
        softWrap = false,
        maxLines = 1,
        constraints = Constraints(maxWidth = maxTextWidth),
    )
    drawText(
        textLayoutResult = layout,
        topLeft = Offset(
            x = rect.left + (rectWidth - layout.size.width) * 0.5f,
            y = rect.top + (rectHeight - layout.size.height) * 0.5f,
        ),
    )
}

private fun evalQuadBezier(p0: Point2D, p1: Point2D, p2: Point2D, t: Float): Point2D {
    val mt = 1f - t
    return Point2D(
        x = mt * mt * p0.x + 2f * mt * t * p1.x + t * t * p2.x,
        y = mt * mt * p0.y + 2f * mt * t * p1.y + t * t * p2.y,
    )
}

private fun evalQuadBezierTangent(p0: Point2D, p1: Point2D, p2: Point2D, t: Float): Point2D {
    val mt = 1f - t
    return Point2D(
        x = 2f * mt * (p1.x - p0.x) + 2f * t * (p2.x - p1.x),
        y = 2f * mt * (p1.y - p0.y) + 2f * t * (p2.y - p1.y),
    )
}

@Composable
private fun FloatingGraphTopBar(
    mode: GraphMode,
    onSelectMode: (GraphMode) -> Unit,
    onFitView: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = CatppuccinMocha.Mantle.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, CatppuccinMocha.Surface1),
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(CatppuccinMocha.Crust)
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ModeSegmentButton(
                    label = "Global",
                    selected = mode == GraphMode.GLOBAL,
                    onClick = { onSelectMode(GraphMode.GLOBAL) },
                )
                ModeSegmentButton(
                    label = "Local",
                    selected = mode == GraphMode.LOCAL,
                    onClick = { onSelectMode(GraphMode.LOCAL) },
                )
            }

            GraphToolbarButton(
                label = "Fit View",
                textColor = CatppuccinMocha.Subtext1,
                backgroundColor = CatppuccinMocha.Surface0,
                borderColor = CatppuccinMocha.Surface1,
                onClick = onFitView,
            )

            GraphToolbarButton(
                label = "Close",
                textColor = CatppuccinMocha.Mauve,
                backgroundColor = CatppuccinMocha.Mauve.copy(alpha = 0.14f),
                borderColor = CatppuccinMocha.Mauve.copy(alpha = 0.45f),
                onClick = onClose,
            )
        }
    }
}

@Composable
private fun ModeSegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(6.dp),
        color = if (selected) CatppuccinMocha.Mauve.copy(alpha = 0.22f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, CatppuccinMocha.Mauve.copy(alpha = 0.55f)) else null,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) CatppuccinMocha.Mauve else CatppuccinMocha.Subtext0,
        )
    }
}

@Composable
private fun GraphToolbarButton(
    label: String,
    textColor: Color,
    backgroundColor: Color,
    borderColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(7.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = textColor,
        )
    }
}

@Composable
private fun GraphEmptyState(
    mode: GraphMode,
    hasActiveNote: Boolean,
    onSwitchToGlobal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = if (mode == GraphMode.LOCAL && !hasActiveNote) {
                "No active note selected"
            } else {
                "No notes to visualize"
            },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = CatppuccinMocha.Text,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (mode == GraphMode.LOCAL && !hasActiveNote) {
                "Open a note or switch to Global Graph to explore your workspace."
            } else {
                "Create notes and add [[wiki-links]] to see nested Blobs and connections."
            },
            style = MaterialTheme.typography.bodySmall,
            color = CatppuccinMocha.Subtext0,
        )
        if (mode == GraphMode.LOCAL) {
            Spacer(modifier = Modifier.height(14.dp))
            GraphToolbarButton(
                label = "Switch to Global",
                textColor = CatppuccinMocha.Mauve,
                backgroundColor = CatppuccinMocha.Mauve.copy(alpha = 0.16f),
                borderColor = CatppuccinMocha.Mauve.copy(alpha = 0.45f),
                onClick = onSwitchToGlobal,
            )
        }
    }
}

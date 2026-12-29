package com.sketchify.graph

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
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
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.ink.geometry.RectF
import com.sketchify.ui.theme.SketchifyColors
import com.sketchify.ui.theme.SketchifyTheme
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow

private const val MAX_FRAME_DT_SEC = 0.05f
private const val MORPH_SMOOTHING_RATE = 10f
private const val BASE_FLUID_AMPLITUDE = 4.8f
private const val HOVER_FLUID_AMPLITUDE = BlobGraphLayoutEngine.MAX_FLUID_AMPLITUDE
private const val WHEEL_ZOOM_STEP = 1.12f
private const val DIMMED_ALPHA_MULTIPLIER = 0.32f
private const val GEOM_SETTLED_EPS = 0.05f
private const val TOP_BAR_FIT_PADDING_DP = 88f
private const val ARROW_LENGTH = 10f
private const val ARROW_HALF_WIDTH = 4.8f
private const val SHAFT_PULLBACK_RATIO = 0.65f
private const val ORIGIN_DOT_BASE_RADIUS = 3.0f
private const val ORIGIN_DOT_MIN_RADIUS = 2.2f
private const val ORIGIN_DOT_MAX_RADIUS = 4.5f
private const val EDGE_ALPHA_EMPHASIZED = 0.98f
private const val EDGE_ALPHA_NORMAL = 0.72f
private const val EDGE_ALPHA_DIMMED = 0.16f
private const val EDGE_STROKE_EMPHASIZED = 2.4f
private const val EDGE_STROKE_NORMAL = 1.6f

internal fun edgeColorAlpha(
    connectedToHover: Boolean,
    connectedToActive: Boolean,
    anyHovered: Boolean,
): Float = when {
    connectedToHover -> EDGE_ALPHA_EMPHASIZED
    anyHovered -> EDGE_ALPHA_DIMMED
    connectedToActive -> EDGE_ALPHA_EMPHASIZED
    else -> EDGE_ALPHA_NORMAL
}

private class AnimatedBlobGeom(
    var cx: Float,
    var cy: Float,
    var radius: Float,
    var hoverBoost: Float = 0f,
)

private class ContourScratchBuffers(initialCapacity: Int = 64) {
    var xs = FloatArray(initialCapacity)
    var ys = FloatArray(initialCapacity)
    var count: Int = 0

    fun ensureCapacity(required: Int) {
        if (required > xs.size) {
            xs = FloatArray(required)
            ys = FloatArray(required)
        }
    }
}

private data class BadgeTypography(
    val headerFontSize: TextUnit,
    val leafFontSize: TextUnit,
    val countFontSize: TextUnit,
)

private data class PreMeasuredBadgeLayouts(
    val titlesByNoteId: Map<NoteId, TextLayoutResult>,
    val collapseByLabel: Map<String, TextLayoutResult>,
    val linkCounts: Map<Int, TextLayoutResult>,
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
    val colors = SketchifyTheme.colors
    val accentPalette = remember(colors) {
        listOf(colors.primary, colors.blue, colors.teal, colors.warm, colors.pink, colors.success)
    }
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
    val accentByNoteId = remember(projection.first, accentPalette) {
        assignAccentColors(projection.first, accentPalette)
    }
    val effectiveHoveredId = remember(hoveredNoteId, scene.blobs) {
        hoveredNoteId?.takeIf { id -> scene.blobs.any { it.id == id } }
    }
    val highlightedIds = remember(effectiveHoveredId, scene.edges) {
        computeHighlightedIds(effectiveHoveredId, scene.edges)
    }

    val edgeFanOffsets = remember(scene) {
        BlobGraphLayoutEngine.computeEdgeFanOffsets(
            edges = scene.edges,
            blobsById = scene.blobs.associateBy { it.id },
        )
    }

    val contourCache = remember { HashMap<NoteId, ContourScratchBuffers>() }

    LaunchedEffect(scene) {
        val current = hoveredNoteId
        if (current != null && scene.blobs.none { it.id == current }) {
            hoveredNoteId = null
        }
        val activeIds = HashSet<NoteId>(scene.blobs.size)
        for (blob in scene.blobs) activeIds.add(blob.id)
        contourCache.keys.retainAll(activeIds)
    }

    val density = LocalDensity.current
    val densityScale = density.density.takeIf { it.isFinite() && it > 0f } ?: 1f

    val latestScene by rememberUpdatedState(scene)
    val latestHoveredId by rememberUpdatedState(effectiveHoveredId)
    val latestDensityScale by rememberUpdatedState(densityScale)
    val latestOnOpenNote by rememberUpdatedState(onOpenNote)
    val latestOnClose by rememberUpdatedState(onClose)

    // Only read inside Canvas draw scope so 60 fps fluid motion causes zero toolbar recomposition.
    val animTimeSec = remember { mutableFloatStateOf(0f) }
    val animatedStates = remember { HashMap<NoteId, AnimatedBlobGeom>() }
    val animatedBlobs = remember { ArrayList<LaidOutBlob>() }
    val animatedById = remember { HashMap<NoteId, LaidOutBlob>() }
    val hoverBoostById = remember { HashMap<NoteId, Float>() }
    val scratchPath = remember { Path() }
    val textMeasurer = rememberTextMeasurer(cacheSize = 512)
    val focusRequester = remember { FocusRequester() }

    val badgeTypography = remember {
        BadgeTypography(
            headerFontSize = 12.sp,
            leafFontSize = 11.sp,
            countFontSize = 10.sp,
        )
    }
    val badgeLayouts = remember(scene, badgeTypography, density, activeNoteId) {
        preMeasureBadgeLayouts(
            scene = scene,
            activeNoteId = activeNoteId,
            typography = badgeTypography,
            densityScale = densityScale,
            textMeasurer = textMeasurer,
        )
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    LaunchedEffect(scene.blobs.isEmpty()) {
        if (scene.blobs.isEmpty()) {
            animatedStates.clear()
            return@LaunchedEffect
        }
        var lastFrameNanos = 0L
        var elapsedSec = animTimeSec.floatValue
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

    LaunchedEffect(viewportSize, scene.blobs.isEmpty(), densityScale) {
        if (!hasFittedInitial && viewportSize.width > 0 && viewportSize.height > 0 && scene.blobs.isNotEmpty()) {
            camera = GraphHitTester.fitCamera(
                scene = scene,
                viewportWidth = viewportSize.width / densityScale,
                viewportHeight = viewportSize.height / densityScale,
                topPaddingPx = TOP_BAR_FIT_PADDING_DP,
            )
            hasFittedInitial = true
        }
    }

    LaunchedEffect(mode) {
        if (hasFittedInitial && viewportSize.width > 0 && viewportSize.height > 0 && scene.blobs.isNotEmpty()) {
            camera = GraphHitTester.fitCamera(
                scene = scene,
                viewportWidth = viewportSize.width / densityScale,
                viewportHeight = viewportSize.height / densityScale,
                topPaddingPx = TOP_BAR_FIT_PADDING_DP,
            )
        }
    }

    val fitView: () -> Unit = {
        if (viewportSize.width > 0 && viewportSize.height > 0) {
            camera = GraphHitTester.fitCamera(
                scene = scene,
                viewportWidth = viewportSize.width / densityScale,
                viewportHeight = viewportSize.height / densityScale,
                topPaddingPx = TOP_BAR_FIT_PADDING_DP,
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backdrop)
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
                .pointerHoverIcon(if (effectiveHoveredId != null) PointerIcon.Hand else PointerIcon.Default)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            when (event.type) {
                                PointerEventType.Scroll -> {
                                    val change = event.changes.firstOrNull() ?: continue
                                    val deltaY = change.scrollDelta.y
                                    if (deltaY != 0f && deltaY.isFinite()) {
                                        change.consume()
                                        val factor = WHEEL_ZOOM_STEP.toDouble()
                                            .pow((-deltaY).coerceIn(-3f, 3f).toDouble())
                                            .toFloat()
                                        val vp = viewportSize
                                        val d = latestDensityScale
                                        camera = GraphHitTester.zoomAt(
                                            camera = camera,
                                            screenAnchor = Point2D(change.position.x / d, change.position.y / d),
                                            viewportWidth = vp.width / d,
                                            viewportHeight = vp.height / d,
                                            zoomFactor = factor,
                                        )
                                    }
                                }

                                PointerEventType.Press -> {
                                    if (event.changes.any { it.type == PointerType.Touch }) {
                                        hoveredNoteId = null
                                    }
                                }

                                PointerEventType.Move -> {
                                    val change = event.changes.firstOrNull() ?: continue
                                    if (change.type != PointerType.Touch && !change.pressed) {
                                        val pos = change.position
                                        val vp = viewportSize
                                        val d = latestDensityScale
                                        val worldPt = GraphHitTester.screenToWorld(
                                            screenPoint = Point2D(pos.x / d, pos.y / d),
                                            camera = camera,
                                            viewportWidth = vp.width / d,
                                            viewportHeight = vp.height / d,
                                        )
                                        hoveredNoteId = GraphHitTester.hitTestNodeForHover(latestScene, worldPt)
                                    }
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
                        if (hoveredNoteId != null) {
                            hoveredNoteId = null
                        }
                        val d = latestDensityScale
                        var nextCamera = camera
                        if (zoom != 1f) {
                            val vp = viewportSize
                            nextCamera = GraphHitTester.zoomAt(
                                camera = nextCamera,
                                screenAnchor = Point2D(centroid.x / d, centroid.y / d),
                                viewportWidth = vp.width / d,
                                viewportHeight = vp.height / d,
                                zoomFactor = zoom,
                            )
                        }
                        if (pan != Offset.Zero) {
                            nextCamera = nextCamera.copy(
                                panX = nextCamera.panX + pan.x / d,
                                panY = nextCamera.panY + pan.y / d,
                            )
                        }
                        camera = nextCamera
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        focusRequester.requestFocus()
                        val vp = viewportSize
                        val d = latestDensityScale
                        val worldPt = GraphHitTester.screenToWorld(
                            screenPoint = Point2D(offset.x / d, offset.y / d),
                            camera = camera,
                            viewportWidth = vp.width / d,
                            viewportHeight = vp.height / d,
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
            animatedBlobs.clear()
            animatedById.clear()
            hoverBoostById.clear()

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

            val canvasScale = safeZoom * densityScale
            withTransform({
                translate(
                    left = camera.panX * densityScale + size.width * 0.5f,
                    top = camera.panY * densityScale + size.height * 0.5f,
                )
                scale(scaleX = canvasScale, scaleY = canvasScale, pivot = Offset.Zero)
            }) {
                // 1. Render fluid blobs outer-to-inner
                for (blob in animatedBlobs) {
                    val accent = accentByNoteId[blob.id] ?: colors.primary
                    val isHovered = blob.id == effectiveHoveredId
                    val isActive = blob.id == activeNoteId
                    val dimAlpha = if (highlightedIds == null || blob.id in highlightedIds) {
                        1f
                    } else {
                        DIMMED_ALPHA_MULTIPLIER
                    }
                    val hoverBoost = hoverBoostById[blob.id] ?: 0f
                    val amplitude = (BASE_FLUID_AMPLITUDE + (HOVER_FLUID_AMPLITUDE - BASE_FLUID_AMPLITUDE) * hoverBoost)
                        .coerceAtMost(BlobGraphLayoutEngine.MAX_FLUID_AMPLITUDE)

                    val contourBuffer = contourCache.getOrPut(blob.id) { ContourScratchBuffers() }
                    drawFluidBlob(
                        blob = blob,
                        timeSec = timeSec,
                        amplitude = amplitude,
                        accent = accent,
                        isHovered = isHovered,
                        isActive = isActive,
                        dimAlpha = dimAlpha,
                        zoom = safeZoom,
                        contourScratch = contourBuffer,
                        path = scratchPath,
                    )
                }

                // 2. Render margin-anchored source-colored Bezier link edges + origin dots + arrowheads + linkCount badges
                for (edgeIndex in currentScene.edges.indices) {
                    val edge = currentScene.edges[edgeIndex]
                    val source = animatedById[edge.sourceId] ?: continue
                    val target = animatedById[edge.targetId] ?: continue
                    val sourceContour = contourCache[edge.sourceId] ?: continue
                    val targetContour = contourCache[edge.targetId] ?: continue
                    val fanOffset = if (edgeIndex < edgeFanOffsets.size) edgeFanOffsets[edgeIndex] else 0f
                    val sourceAccent = accentByNoteId[edge.sourceId] ?: colors.primary
                    drawLinkEdge(
                        edge = edge,
                        source = source,
                        target = target,
                        sourceContour = sourceContour,
                        targetContour = targetContour,
                        sourceAccent = sourceAccent,
                        fanAngleOffsetRad = fanOffset,
                        hoveredNoteId = effectiveHoveredId,
                        activeNoteId = activeNoteId,
                        zoom = safeZoom,
                        densityScale = densityScale,
                        path = scratchPath,
                        countLayout = badgeLayouts.linkCounts[edge.linkCount],
                        colors = colors,
                    )
                }

                // 3. Render title badges & collapse pills on top (hovered blob last so it stays crispest)
                var hoveredBlob: LaidOutBlob? = null
                for (blob in animatedBlobs) {
                    if (blob.id == effectiveHoveredId) {
                        hoveredBlob = blob
                        continue
                    }
                    drawBlobBadges(
                        blob = blob,
                        accent = accentByNoteId[blob.id] ?: colors.primary,
                        isHovered = false,
                        isActive = blob.id == activeNoteId,
                        dimAlpha = if (highlightedIds == null || blob.id in highlightedIds) {
                            1f
                        } else {
                            DIMMED_ALPHA_MULTIPLIER
                        },
                        zoom = safeZoom,
                        densityScale = densityScale,
                        badgeLayouts = badgeLayouts,
                        colors = colors,
                    )
                }
                hoveredBlob?.let { blob ->
                    drawBlobBadges(
                        blob = blob,
                        accent = accentByNoteId[blob.id] ?: colors.primary,
                        isHovered = true,
                        isActive = blob.id == activeNoteId,
                        dimAlpha = 1f,
                        zoom = safeZoom,
                        densityScale = densityScale,
                        badgeLayouts = badgeLayouts,
                        colors = colors,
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

private fun assignAccentColors(
    roots: List<LayoutTreeNode>,
    accentPalette: List<Color>,
): Map<NoteId, Color> {
    val result = HashMap<NoteId, Color>()
    fun walk(node: LayoutTreeNode, rootIndex: Int) {
        val colorIndex = (rootIndex + node.depth) % accentPalette.size
        result[node.id] = accentPalette[colorIndex]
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

private fun preMeasureBadgeLayouts(
    scene: GraphScene,
    activeNoteId: NoteId?,
    typography: BadgeTypography,
    densityScale: Float,
    textMeasurer: TextMeasurer,
): PreMeasuredBadgeLayouts {
    if (scene.blobs.isEmpty()) {
        return PreMeasuredBadgeLayouts(
            titlesByNoteId = emptyMap(),
            collapseByLabel = emptyMap(),
            linkCounts = emptyMap(),
        )
    }

    val titlesByNoteId = HashMap<NoteId, TextLayoutResult>(scene.blobs.size)
    val collapseByLabel = HashMap<String, TextLayoutResult>()
    val linkCounts = HashMap<Int, TextLayoutResult>()

    for (blob in scene.blobs) {
        val isHeader = GraphHitTester.hasCollapseControl(blob)
        val titleRect = GraphHitTester.titleBadgeRect(blob)
        val titleRectWidth = (titleRect.right - titleRect.left).coerceAtLeast(1f)
        val maxTitleWidthPx = ((titleRectWidth - 10f) * densityScale).coerceAtLeast(1f).toInt()
        val fontSize = if (isHeader) typography.headerFontSize else typography.leafFontSize
        val fontWeight = if (isHeader || blob.id == activeNoteId) FontWeight.SemiBold else FontWeight.Medium

        titlesByNoteId[blob.id] = textMeasurer.measure(
            text = blob.title.ifBlank { "Untitled" },
            style = TextStyle(
                fontSize = fontSize,
                fontWeight = fontWeight,
            ),
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxTitleWidthPx),
        )

        val collapseRect = GraphHitTester.collapseBadgeRect(blob)
        if (collapseRect != null) {
            val collapseLabel = if (blob.isCollapsed) "+${blob.hiddenChildCount}" else "−"
            if (collapseLabel !in collapseByLabel) {
                val collapseRectWidth = (collapseRect.right - collapseRect.left).coerceAtLeast(1f)
                val maxCollapseWidthPx = ((collapseRectWidth - 10f) * densityScale).coerceAtLeast(1f).toInt()
                collapseByLabel[collapseLabel] = textMeasurer.measure(
                    text = collapseLabel,
                    style = TextStyle(
                        fontSize = typography.headerFontSize,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = maxCollapseWidthPx),
                )
            }
        }
    }

    for (edge in scene.edges) {
        if (edge.linkCount > 1 && edge.linkCount !in linkCounts) {
            linkCounts[edge.linkCount] = textMeasurer.measure(
                text = edge.linkCount.toString(),
                style = TextStyle(
                    fontSize = typography.countFontSize,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
            )
        }
    }

    return PreMeasuredBadgeLayouts(
        titlesByNoteId = titlesByNoteId,
        collapseByLabel = collapseByLabel,
        linkCounts = linkCounts,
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
    contourScratch: ContourScratchBuffers,
    path: Path,
) {
    val vertexCount = blob.contour.size
    if (vertexCount < 3) {
        contourScratch.count = 0
        return
    }
    contourScratch.ensureCapacity(vertexCount)
    val count = BlobGraphLayoutEngine.deformFluidBlobInto(
        blob = blob,
        timeSec = timeSec,
        maxAmplitude = amplitude,
        outXs = contourScratch.xs,
        outYs = contourScratch.ys,
    )
    contourScratch.count = count
    if (count < 3) return
    buildSmoothClosedPath(contourScratch.xs, contourScratch.ys, count, path)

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

private fun buildSmoothClosedPath(xs: FloatArray, ys: FloatArray, count: Int, target: Path) {
    target.reset()
    if (count < 3) return
    val lastIdx = count - 1
    target.moveTo((xs[lastIdx] + xs[0]) * 0.5f, (ys[lastIdx] + ys[0]) * 0.5f)
    for (i in 0 until count) {
        val next = if (i + 1 < count) i + 1 else 0
        target.quadraticTo(
            xs[i],
            ys[i],
            (xs[i] + xs[next]) * 0.5f,
            (ys[i] + ys[next]) * 0.5f,
        )
    }
    target.close()
}

private fun DrawScope.drawLinkEdge(
    edge: LaidOutEdge,
    source: LaidOutBlob,
    target: LaidOutBlob,
    sourceContour: ContourScratchBuffers,
    targetContour: ContourScratchBuffers,
    sourceAccent: Color,
    fanAngleOffsetRad: Float,
    hoveredNoteId: NoteId?,
    activeNoteId: NoteId?,
    zoom: Float,
    densityScale: Float,
    path: Path,
    countLayout: TextLayoutResult?,
    colors: SketchifyColors,
) {
    val anchors = BlobGraphLayoutEngine.resolveEdgeMarginAnchors(
        source = source,
        target = target,
        sourceXs = sourceContour.xs,
        sourceYs = sourceContour.ys,
        sourceCount = sourceContour.count,
        targetXs = targetContour.xs,
        targetYs = targetContour.ys,
        targetCount = targetContour.count,
        fanAngleOffsetRad = fanAngleOffsetRad,
    )
    val span = hypot(anchors.end.x - anchors.start.x, anchors.end.y - anchors.start.y)
    if (!span.isFinite() || span < 1e-3f) return

    val anyHovered = hoveredNoteId != null
    val connectedToHover = anyHovered &&
        (edge.sourceId == hoveredNoteId || edge.targetId == hoveredNoteId)
    val connectedToActive = activeNoteId != null &&
        (edge.sourceId == activeNoteId || edge.targetId == activeNoteId)

    val edgeColor = sourceAccent.copy(
        alpha = edgeColorAlpha(
            connectedToHover = connectedToHover,
            connectedToActive = connectedToActive,
            anyHovered = anyHovered,
        ),
    )
    val isEmphasized = connectedToHover || (!anyHovered && connectedToActive)
    val baseStroke = if (isEmphasized) EDGE_STROKE_EMPHASIZED else EDGE_STROKE_NORMAL
    val strokeWidth = (baseStroke / zoom).coerceIn(1.1f, 4.0f)

    var tanX = anchors.end.x - anchors.control.x
    var tanY = anchors.end.y - anchors.control.y
    var tanLen = hypot(tanX, tanY)
    if (!tanLen.isFinite() || tanLen < 1e-3f) {
        tanX = anchors.end.x - anchors.start.x
        tanY = anchors.end.y - anchors.start.y
        tanLen = hypot(tanX, tanY)
    }
    val hasTangent = tanLen.isFinite() && tanLen >= 1e-3f
    val ux = if (hasTangent) tanX / tanLen else 0f
    val uy = if (hasTangent) tanY / tanLen else 0f

    // Shorten the shaft back along the end tangent so StrokeCap.Round never pokes past the sharp arrowhead tip.
    val shaftEndX: Float
    val shaftEndY: Float
    if (hasTangent && span > ARROW_LENGTH) {
        val pullback = minOf(ARROW_LENGTH * SHAFT_PULLBACK_RATIO, tanLen * 0.5f)
        shaftEndX = anchors.end.x - ux * pullback
        shaftEndY = anchors.end.y - uy * pullback
    } else {
        shaftEndX = anchors.end.x
        shaftEndY = anchors.end.y
    }

    path.reset()
    path.moveTo(anchors.start.x, anchors.start.y)
    path.quadraticTo(anchors.control.x, anchors.control.y, shaftEndX, shaftEndY)
    drawPath(
        path = path,
        color = edgeColor,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
    )

    drawCircle(
        color = edgeColor,
        radius = (ORIGIN_DOT_BASE_RADIUS / zoom).coerceIn(ORIGIN_DOT_MIN_RADIUS, ORIGIN_DOT_MAX_RADIUS),
        center = Offset(anchors.start.x, anchors.start.y),
    )

    if (hasTangent) {
        val tipX = anchors.end.x
        val tipY = anchors.end.y
        path.reset()
        path.moveTo(tipX, tipY)
        path.lineTo(
            tipX - ux * ARROW_LENGTH - uy * ARROW_HALF_WIDTH,
            tipY - uy * ARROW_LENGTH + ux * ARROW_HALF_WIDTH,
        )
        path.lineTo(
            tipX - ux * ARROW_LENGTH + uy * ARROW_HALF_WIDTH,
            tipY - uy * ARROW_LENGTH - ux * ARROW_HALF_WIDTH,
        )
        path.close()
        drawPath(path = path, color = edgeColor, style = Fill)
    }

    if (edge.linkCount > 1 && countLayout != null) {
        val labelCenter = evalQuadBezier(anchors.start, anchors.control, anchors.end, 0.5f)
        val dimAlpha = if (anyHovered && !connectedToHover) DIMMED_ALPHA_MULTIPLIER else 1f
        val textWidthDp = countLayout.size.width / densityScale
        val textHeightDp = countLayout.size.height / densityScale
        val pillW = max(18f, textWidthDp + 10f)
        val pillH = 16f
        val topLeft = Offset(labelCenter.x - pillW * 0.5f, labelCenter.y - pillH * 0.5f)
        val pillSize = Size(pillW, pillH)
        val corner = CornerRadius(pillH * 0.5f, pillH * 0.5f)

        drawRoundRect(
            color = colors.surface0.copy(alpha = 0.95f * dimAlpha),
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
        drawDensityScaledText(
            layout = countLayout,
            color = colors.text.copy(alpha = dimAlpha),
            left = topLeft.x + (pillW - textWidthDp) * 0.5f,
            top = topLeft.y + (pillH - textHeightDp) * 0.5f,
            densityScale = densityScale,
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
    densityScale: Float,
    badgeLayouts: PreMeasuredBadgeLayouts,
    colors: SketchifyColors,
) {
    val titleRect = GraphHitTester.titleBadgeRect(blob)
    val titleBg = if (isHovered || isActive) colors.surface0 else colors.panel
    val titleBorder = if (isHovered || isActive) accent else colors.surface2
    val borderStroke = (1.2f / zoom).coerceIn(0.9f, 2.8f)

    badgeLayouts.titlesByNoteId[blob.id]?.let { titleLayout ->
        drawBadgePill(
            rect = titleRect,
            fillColor = titleBg.copy(alpha = 0.94f * dimAlpha),
            borderColor = titleBorder.copy(alpha = (if (isHovered || isActive) 0.95f else 0.8f) * dimAlpha),
            borderWidth = borderStroke,
            textLayout = titleLayout,
            textColor = colors.text.copy(alpha = dimAlpha),
            densityScale = densityScale,
        )
    }

    val collapseRect = GraphHitTester.collapseBadgeRect(blob) ?: return
    val collapseText = if (blob.isCollapsed) "+${blob.hiddenChildCount}" else "−"
    val collapseLayout = badgeLayouts.collapseByLabel[collapseText] ?: return
    val collapseBg = if (blob.isCollapsed) {
        accent.copy(alpha = 0.22f * dimAlpha)
    } else {
        colors.surface0.copy(alpha = 0.94f * dimAlpha)
    }
    val collapseBorder = if (blob.isCollapsed || isHovered) {
        accent.copy(alpha = 0.92f * dimAlpha)
    } else {
        colors.surface2.copy(alpha = 0.85f * dimAlpha)
    }
    val collapseTextColor = if (blob.isCollapsed) {
        accent.copy(alpha = dimAlpha)
    } else {
        colors.subtext1.copy(alpha = dimAlpha)
    }

    drawBadgePill(
        rect = collapseRect,
        fillColor = collapseBg,
        borderColor = collapseBorder,
        borderWidth = borderStroke,
        textLayout = collapseLayout,
        textColor = collapseTextColor,
        densityScale = densityScale,
    )
}

private fun DrawScope.drawBadgePill(
    rect: RectF,
    fillColor: Color,
    borderColor: Color,
    borderWidth: Float,
    textLayout: TextLayoutResult,
    textColor: Color,
    densityScale: Float,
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

    val textWidthDp = textLayout.size.width / densityScale
    val textHeightDp = textLayout.size.height / densityScale
    drawDensityScaledText(
        layout = textLayout,
        color = textColor,
        left = rect.left + (rectWidth - textWidthDp) * 0.5f,
        top = rect.top + (rectHeight - textHeightDp) * 0.5f,
        densityScale = densityScale,
    )
}

private fun DrawScope.drawDensityScaledText(
    layout: TextLayoutResult,
    color: Color,
    left: Float,
    top: Float,
    densityScale: Float,
) {
    val invDensity = 1f / densityScale
    withTransform({
        translate(left = left, top = top)
        scale(scaleX = invDensity, scaleY = invDensity, pivot = Offset.Zero)
    }) {
        drawText(
            textLayoutResult = layout,
            color = color,
            topLeft = Offset.Zero,
        )
    }
}

private fun evalQuadBezier(p0: Point2D, p1: Point2D, p2: Point2D, t: Float): Point2D {
    val mt = 1f - t
    return Point2D(
        x = mt * mt * p0.x + 2f * mt * t * p1.x + t * t * p2.x,
        y = mt * mt * p0.y + 2f * mt * t * p1.y + t * t * p2.y,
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
    val colors = SketchifyTheme.colors
    val barInteractionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier.clickable(
            interactionSource = barInteractionSource,
            indication = null,
            onClick = {},
        ),
        shape = RoundedCornerShape(12.dp),
        color = colors.panel.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, colors.surface1),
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
                    .background(colors.backdrop)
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
                textColor = colors.subtext1,
                backgroundColor = colors.surface0,
                borderColor = colors.surface1,
                onClick = onFitView,
            )

            GraphToolbarButton(
                label = "Close",
                textColor = colors.primary,
                backgroundColor = colors.primary.copy(alpha = 0.14f),
                borderColor = colors.primary.copy(alpha = 0.45f),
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
    val colors = SketchifyTheme.colors
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(6.dp),
        color = if (selected) colors.primary.copy(alpha = 0.22f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = 0.55f)) else null,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.primary else colors.subtext0,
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
    val colors = SketchifyTheme.colors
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
            color = colors.text,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (mode == GraphMode.LOCAL && !hasActiveNote) {
                "Open a note or switch to Global Graph to explore your workspace."
            } else {
                "Create notes and add [[wiki-links]] to see nested Blobs and connections."
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.subtext0,
        )
        if (mode == GraphMode.LOCAL) {
            Spacer(modifier = Modifier.height(14.dp))
            GraphToolbarButton(
                label = "Switch to Global",
                textColor = colors.primary,
                backgroundColor = colors.primary.copy(alpha = 0.16f),
                borderColor = colors.primary.copy(alpha = 0.45f),
                onClick = onSwitchToGlobal,
            )
        }
    }
}

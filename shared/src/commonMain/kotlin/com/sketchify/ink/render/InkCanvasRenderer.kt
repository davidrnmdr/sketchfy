package com.sketchify.ink.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as ComposeStroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokeTool
import com.sketchify.ink.geometry.RectF
import com.sketchify.ink.geometry.StrokeGeometry
import com.sketchify.ui.theme.SketchifyColors
import com.sketchify.ui.theme.toComposeColors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

const val DEFAULT_BAND_HEIGHT: Float = 512f
const val DEFAULT_MAX_CACHED_BANDS: Int = 10
const val MAX_BAND_BITMAP_PX: Int = 2048
const val HIGHLIGHTER_ALPHA: Float = 0.32f

private const val MIN_RENDER_SCALE: Float = 0.25f
private const val SCALE_QUANTIZATION_STEPS: Float = 4f
private const val RULED_LINE_SPACING: Float = 36f
private const val GRID_SPACING: Float = 32f
private const val DOT_SPACING: Float = 32f
private const val DOT_RADIUS: Float = 1.25f
private const val PATTERN_STROKE_WIDTH: Float = 1f
private const val A4_PAGE_BREAK_INTERVAL: Float = 1414f
private const val A4_GUIDE_STROKE_WIDTH: Float = 1.25f
private const val A4_GUIDE_ALPHA: Float = 0.65f
private const val SELECTION_BOX_PADDING: Float = 6f
private const val SELECTION_BOX_STROKE_WIDTH: Float = 1.5f
private const val LASSO_STROKE_WIDTH: Float = 2f
private const val VERTICAL_DIVIDER_STROKE_WIDTH: Float = 2f

private val A4_DASH_EFFECT by lazy { PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) }
private val LASSO_DASH_EFFECT by lazy { PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) }
private val SELECTION_DASH_EFFECT by lazy { PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f) }

/**
 * Resolves a [Stroke]'s render color from the active **Theme** using its semantic role,
 * falling back to its stored raw ARGB for legacy strokes with `colorRole == null`.
 */
fun resolveStrokeColor(stroke: Stroke, colors: SketchifyColors): Color =
    stroke.colorRole?.let(colors::colorFor) ?: Color(stroke.colorArgb)

/**
 * Dark-paper stroke ordering: partitions Highlighters strictly BEFORE Pens
 * while preserving relative insertion order within each pass.
 */
fun orderStrokesForDarkPaper(strokes: List<Stroke>): List<Stroke> {
    if (strokes.size <= 1) return strokes
    val (highlighters, pens) = strokes.partition { it.tool == StrokeTool.HIGHLIGHTER }
    return highlighters + pens
}

/**
 * Returns the exact 0-based vertical band index range covering [bounds.top, bounds.bottom],
 * clamped to non-negative indices.
 */
fun affectedBandIndices(bounds: RectF, bandHeight: Float = DEFAULT_BAND_HEIGHT): IntRange {
    require(bandHeight > 0f) { "bandHeight must be positive, got $bandHeight" }
    val top = minOf(bounds.top, bounds.bottom)
    val bottom = maxOf(bounds.top, bounds.bottom)
    val start = floor(top / bandHeight).toInt().coerceAtLeast(0)
    val end = floor(bottom / bandHeight).toInt().coerceAtLeast(start)
    return start..end
}

/**
 * Quantizes [requestedScale] and caps it so an offscreen band bitmap never exceeds
 * [MAX_BAND_BITMAP_PX] in width or height (preventing OOM at high zoom levels).
 */
fun effectiveBandScale(
    logicalWidth: Float,
    bandHeight: Float = DEFAULT_BAND_HEIGHT,
    requestedScale: Float,
): Float {
    require(logicalWidth > 0f) { "logicalWidth must be positive, got $logicalWidth" }
    require(bandHeight > 0f) { "bandHeight must be positive, got $bandHeight" }
    val safeRequested = if (requestedScale.isNaN()) MIN_RENDER_SCALE else requestedScale.coerceAtLeast(MIN_RENDER_SCALE)
    val quantized = (safeRequested * SCALE_QUANTIZATION_STEPS).roundToInt() / SCALE_QUANTIZATION_STEPS
    val maxScaleByWidth = MAX_BAND_BITMAP_PX.toFloat() / logicalWidth
    val maxScaleByHeight = MAX_BAND_BITMAP_PX.toFloat() / bandHeight
    return minOf(quantized, maxScaleByWidth, maxScaleByHeight).coerceAtLeast(MIN_RENDER_SCALE / 4f)
}

/**
 * Pure dirty-band detector: compares [previousStrokes] and [currentStrokes] by [StrokeId]
 * and returns only the band indices touched by added, removed, or modified strokes.
 */
fun computeDirtyBands(
    previousStrokes: Map<StrokeId, Stroke>,
    currentStrokes: List<Stroke>,
    bandHeight: Float = DEFAULT_BAND_HEIGHT,
): Set<Int> {
    val dirty = mutableSetOf<Int>()
    val currentIds = HashSet<StrokeId>(currentStrokes.size)

    for (stroke in currentStrokes) {
        currentIds.add(stroke.id)
        val previous = previousStrokes[stroke.id]
        if (previous == null) {
            addStrokeBands(stroke, bandHeight, dirty)
        } else if (previous != stroke) {
            addStrokeBands(previous, bandHeight, dirty)
            addStrokeBands(stroke, bandHeight, dirty)
        }
    }

    for ((id, previous) in previousStrokes) {
        if (id !in currentIds) {
            addStrokeBands(previous, bandHeight, dirty)
        }
    }

    return dirty
}

private fun addStrokeBands(stroke: Stroke, bandHeight: Float, target: MutableSet<Int>) {
    if (stroke.points.isEmpty()) return
    for (band in affectedBandIndices(StrokeGeometry.boundingBox(stroke), bandHeight)) {
        target.add(band)
    }
}

private fun maxBandIndex(logicalHeight: Float, bandHeight: Float): Int {
    if (logicalHeight <= 0f) return 0
    return floor((logicalHeight - 0.001f).coerceAtLeast(0f) / bandHeight).toInt().coerceAtLeast(0)
}

private fun bandLogicalHeight(bandIndex: Int, logicalHeight: Float, bandHeight: Float): Float {
    val top = bandIndex * bandHeight
    return (logicalHeight - top).coerceIn(0f, bandHeight)
}

/**
 * Offscreen vertical-band tile cache for committed ink strokes + paper background.
 * Invalidates only bands touched by changed strokes, or all bands when paper background,
 * logical width, or quantized render scale changes.
 */
class InkBandCache(
    val bandHeight: Float = DEFAULT_BAND_HEIGHT,
    val maxCachedBands: Int = DEFAULT_MAX_CACHED_BANDS,
) {
    init {
        require(bandHeight > 0f) { "bandHeight must be positive, got $bandHeight" }
        require(maxCachedBands > 0) { "maxCachedBands must be positive, got $maxCachedBands" }
    }

    private data class CachedBand(
        val bitmap: ImageBitmap,
        val logicalHeight: Float,
    )

    private val bands = mutableMapOf<Int, CachedBand>()
    private var initialized: Boolean = false
    private var lastStrokesRef: List<Stroke>? = null
    private var lastStrokesById: Map<StrokeId, Stroke> = emptyMap()
    private var lastBackground: PaperBackground? = null
    private var lastColors: SketchifyColors? = null
    private var lastLogicalWidth: Float = -1f
    private var lastLogicalHeight: Float = -1f
    private var lastEffectiveScale: Float = -1f

    /**
     * Synchronizes cache state against [canvas], [renderScale], and active [colors],
     * evicting only affected bands. Takes an O(1) zero-allocation fast path when
     * [canvas.strokes] is the same list reference and paper dimensions/background/theme/scale
     * are unchanged. Returns the set of band indices invalidated by this sync.
     */
    fun sync(
        canvas: InkCanvasData,
        renderScale: Float,
        colors: SketchifyColors = BuiltInThemes.CatppuccinMocha.toComposeColors(),
    ): Set<Int> {
        if (canvas.logicalWidth <= 0f || canvas.logicalHeight <= 0f) {
            clear()
            return emptySet()
        }

        val effectiveScale = effectiveBandScale(canvas.logicalWidth, bandHeight, renderScale)
        val maxBand = maxBandIndex(canvas.logicalHeight, bandHeight)

        if (!initialized ||
            lastBackground != canvas.background ||
            lastColors != colors ||
            lastLogicalWidth != canvas.logicalWidth ||
            lastEffectiveScale != effectiveScale
        ) {
            bands.clear()
            initialized = true
            lastBackground = canvas.background
            lastColors = colors
            lastLogicalWidth = canvas.logicalWidth
            lastLogicalHeight = canvas.logicalHeight
            lastEffectiveScale = effectiveScale
            lastStrokesRef = canvas.strokes
            lastStrokesById = canvas.strokes.associateBy { it.id }
            return (0..maxBand).toSet()
        }

        if (canvas.strokes === lastStrokesRef) {
            if (canvas.logicalHeight == lastLogicalHeight) {
                return emptySet()
            }
            lastLogicalHeight = canvas.logicalHeight
            return pruneStaleBands(canvas.logicalHeight, maxBand)
        }

        val dirty = computeDirtyBands(lastStrokesById, canvas.strokes, bandHeight).toMutableSet()
        for (bandIndex in dirty) {
            bands.remove(bandIndex)
        }

        if (canvas.logicalHeight != lastLogicalHeight) {
            lastLogicalHeight = canvas.logicalHeight
            dirty.addAll(pruneStaleBands(canvas.logicalHeight, maxBand))
        }

        lastStrokesRef = canvas.strokes
        if (dirty.isNotEmpty() || canvas.strokes.size != lastStrokesById.size) {
            lastStrokesById = canvas.strokes.associateBy { it.id }
        }
        return dirty
    }

    private fun pruneStaleBands(logicalHeight: Float, maxBand: Int): Set<Int> {
        if (bands.isEmpty()) return emptySet()
        var invalidated: MutableSet<Int>? = null
        val iterator = bands.entries.iterator()
        while (iterator.hasNext()) {
            val (index, cached) = iterator.next()
            if (index > maxBand || cached.logicalHeight != bandLogicalHeight(index, logicalHeight, bandHeight)) {
                iterator.remove()
                if (index <= maxBand) {
                    if (invalidated == null) invalidated = mutableSetOf()
                    invalidated.add(index)
                }
            }
        }
        return invalidated ?: emptySet()
    }

    fun hasCachedBand(bandIndex: Int): Boolean = bandIndex in bands

    fun cachedBandCount(): Int = bands.size

    fun invalidateAll() {
        bands.clear()
        initialized = false
    }

    fun clear() {
        bands.clear()
        initialized = false
        lastStrokesRef = null
        lastStrokesById = emptyMap()
        lastBackground = null
        lastColors = null
        lastLogicalWidth = -1f
        lastLogicalHeight = -1f
        lastEffectiveScale = -1f
    }

    internal fun getOrRenderBand(
        bandIndex: Int,
        canvas: InkCanvasData,
        colors: SketchifyColors,
        density: Density,
        layoutDirection: LayoutDirection,
        orderedStrokesProvider: () -> List<Pair<Stroke, RectF>>,
    ): ImageBitmap? {
        val bandTop = bandIndex * bandHeight
        val currentBandHeight = bandLogicalHeight(bandIndex, canvas.logicalHeight, bandHeight)
        if (currentBandHeight <= 0f) return null

        val existing = bands[bandIndex]
        if (existing != null && existing.logicalHeight == currentBandHeight) {
            return existing.bitmap
        }

        val effectiveScale = lastEffectiveScale.coerceAtLeast(MIN_RENDER_SCALE / 4f)
        val pixelWidth = (canvas.logicalWidth * effectiveScale).roundToInt().coerceIn(1, MAX_BAND_BITMAP_PX)
        val pixelHeight = (currentBandHeight * effectiveScale).roundToInt().coerceIn(1, MAX_BAND_BITMAP_PX)

        val bitmap = ImageBitmap(width = pixelWidth, height = pixelHeight)
        val offscreenCanvas = Canvas(bitmap)
        val bandRect = RectF(
            left = 0f,
            top = bandTop,
            right = canvas.logicalWidth,
            bottom = bandTop + currentBandHeight,
        )

        val scaleX = pixelWidth.toFloat() / canvas.logicalWidth
        val scaleY = pixelHeight.toFloat() / currentBandHeight

        CanvasDrawScope().draw(
            density = density,
            layoutDirection = layoutDirection,
            canvas = offscreenCanvas,
            size = Size(pixelWidth.toFloat(), pixelHeight.toFloat()),
        ) {
            scale(scaleX = scaleX, scaleY = scaleY, pivot = Offset.Zero) {
                translate(top = -bandTop) {
                    drawPaperAndGuides(
                        background = canvas.background,
                        logicalWidth = canvas.logicalWidth,
                        logicalHeight = canvas.logicalHeight,
                        bandTop = bandTop,
                        bandBottom = bandTop + currentBandHeight,
                        colors = colors,
                    )
                    for ((stroke, bounds) in orderedStrokesProvider()) {
                        if (bounds.intersects(bandRect)) {
                            drawStroke(stroke, colors)
                        }
                    }
                }
            }
        }

        putCachedBand(bandIndex = bandIndex, bitmap = bitmap, logicalHeight = currentBandHeight)
        return bitmap
    }

    internal fun putCachedBand(bandIndex: Int, bitmap: ImageBitmap, logicalHeight: Float) {
        bands[bandIndex] = CachedBand(bitmap = bitmap, logicalHeight = logicalHeight)
        evictExcessBands(anchorBandIndex = bandIndex)
    }

    internal fun evictExcessBands(anchorBandIndex: Int) {
        while (bands.size > maxCachedBands) {
            var farthestIndex: Int? = null
            var maxDistance = -1
            for (index in bands.keys) {
                if (index == anchorBandIndex) continue
                val distance = abs(index - anchorBandIndex)
                if (distance > maxDistance) {
                    maxDistance = distance
                    farthestIndex = index
                }
            }
            val toRemove = farthestIndex ?: break
            bands.remove(toRemove)
        }
    }
}

/**
 * Renders the **Ink Canvas** paper in the active **Theme**, offscreen-cached stroke bands,
 * live [activeStroke], selection boxes, [lassoPolygon], and [verticalDividerY].
 */
fun DrawScope.drawInkCanvas(
    canvas: InkCanvasData,
    activeStroke: Stroke?,
    lassoPolygon: List<Pair<Float, Float>>,
    verticalDividerY: Float?,
    scale: Float,
    bandCache: InkBandCache,
    selectedStrokeIds: Set<StrokeId> = emptySet(),
    visibleTopLogical: Float = 0f,
    visibleBottomLogical: Float = canvas.logicalHeight,
    colors: SketchifyColors = BuiltInThemes.CatppuccinMocha.toComposeColors(),
) {
    if (canvas.logicalWidth <= 0f || canvas.logicalHeight <= 0f || scale <= 0f) return

    bandCache.sync(canvas, scale, colors)

    val canvasWidthPx = canvas.logicalWidth * scale
    val canvasHeightPx = canvas.logicalHeight * scale
    drawRect(
        color = colors.panel,
        topLeft = Offset.Zero,
        size = Size(canvasWidthPx, canvasHeightPx),
    )

    val clampedTop = visibleTopLogical.coerceIn(0f, canvas.logicalHeight)
    val clampedBottom = visibleBottomLogical.coerceIn(clampedTop, canvas.logicalHeight)
    val visibleBands = affectedBandIndices(
        RectF(0f, clampedTop, canvas.logicalWidth, clampedBottom),
        bandCache.bandHeight,
    )
    val maxBand = maxBandIndex(canvas.logicalHeight, bandCache.bandHeight)

    var orderedStrokesWithBounds: List<Pair<Stroke, RectF>>? = null
    val strokesProvider: () -> List<Pair<Stroke, RectF>> = {
        orderedStrokesWithBounds ?: orderStrokesForDarkPaper(canvas.strokes)
            .map { it to StrokeGeometry.boundingBox(it) }
            .also { orderedStrokesWithBounds = it }
    }

    val dstWidthPx = canvasWidthPx.roundToInt().coerceAtLeast(1)
    for (bandIndex in visibleBands.first..minOf(visibleBands.last, maxBand)) {
        val bitmap = bandCache.getOrRenderBand(
            bandIndex = bandIndex,
            canvas = canvas,
            colors = colors,
            density = this,
            layoutDirection = layoutDirection,
            orderedStrokesProvider = strokesProvider,
        ) ?: continue

        val bandTop = bandIndex * bandCache.bandHeight
        val bandBottom = (bandTop + bandCache.bandHeight).coerceAtMost(canvas.logicalHeight)
        val topPx = (bandTop * scale).roundToInt()
        val bottomPx = (bandBottom * scale).roundToInt()
        val dstHeightPx = (bottomPx - topPx).coerceAtLeast(1)

        drawImage(
            image = bitmap,
            dstOffset = IntOffset(0, topPx),
            dstSize = IntSize(dstWidthPx, dstHeightPx),
        )
    }

    scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero) {
        if (activeStroke != null) {
            drawStroke(activeStroke, colors)
        }
        if (selectedStrokeIds.isNotEmpty()) {
            drawSelectionBoxes(canvas.strokes, selectedStrokeIds, colors)
        }
        if (lassoPolygon.size >= 2) {
            drawLassoPolygon(lassoPolygon, colors)
        }
        if (verticalDividerY != null) {
            drawLine(
                color = colors.warm,
                start = Offset(0f, verticalDividerY),
                end = Offset(canvas.logicalWidth, verticalDividerY),
                strokeWidth = VERTICAL_DIVIDER_STROKE_WIDTH,
            )
        }
    }
}

private fun DrawScope.drawPaperAndGuides(
    background: PaperBackground,
    logicalWidth: Float,
    logicalHeight: Float,
    bandTop: Float,
    bandBottom: Float,
    colors: SketchifyColors,
) {
    drawRect(
        color = colors.panel,
        topLeft = Offset(0f, bandTop),
        size = Size(logicalWidth, bandBottom - bandTop),
    )

    when (background) {
        PaperBackground.BLANK -> Unit
        PaperBackground.RULED -> drawHorizontalLines(
            spacing = RULED_LINE_SPACING,
            logicalWidth = logicalWidth,
            bandTop = bandTop,
            bandBottom = bandBottom,
            color = colors.surface0,
        )
        PaperBackground.GRID -> {
            drawHorizontalLines(
                spacing = GRID_SPACING,
                logicalWidth = logicalWidth,
                bandTop = bandTop,
                bandBottom = bandBottom,
                color = colors.surface0,
            )
            drawVerticalLines(
                spacing = GRID_SPACING,
                logicalWidth = logicalWidth,
                bandTop = bandTop,
                bandBottom = bandBottom,
                color = colors.surface0,
            )
        }
        PaperBackground.DOT -> drawDotGrid(
            spacing = DOT_SPACING,
            logicalWidth = logicalWidth,
            bandTop = bandTop,
            bandBottom = bandBottom,
            color = colors.surface0,
        )
    }

    drawA4PageBreakGuides(
        logicalWidth = logicalWidth,
        logicalHeight = logicalHeight,
        bandTop = bandTop,
        bandBottom = bandBottom,
        color = colors.surface1,
    )
}

private fun DrawScope.drawHorizontalLines(
    spacing: Float,
    logicalWidth: Float,
    bandTop: Float,
    bandBottom: Float,
    color: Color,
) {
    val firstIndex = floor(bandTop / spacing).toInt().coerceAtLeast(1)
    val lastIndex = ceil(bandBottom / spacing).toInt()
    for (i in firstIndex..lastIndex) {
        val y = i * spacing
        if (y in bandTop..bandBottom) {
            drawLine(
                color = color,
                start = Offset(0f, y),
                end = Offset(logicalWidth, y),
                strokeWidth = PATTERN_STROKE_WIDTH,
            )
        }
    }
}

private fun DrawScope.drawVerticalLines(
    spacing: Float,
    logicalWidth: Float,
    bandTop: Float,
    bandBottom: Float,
    color: Color,
) {
    var x = spacing
    while (x < logicalWidth) {
        drawLine(
            color = color,
            start = Offset(x, bandTop),
            end = Offset(x, bandBottom),
            strokeWidth = PATTERN_STROKE_WIDTH,
        )
        x += spacing
    }
}

private fun DrawScope.drawDotGrid(
    spacing: Float,
    logicalWidth: Float,
    bandTop: Float,
    bandBottom: Float,
    color: Color,
) {
    val firstRow = floor(bandTop / spacing).toInt().coerceAtLeast(1)
    val lastRow = ceil(bandBottom / spacing).toInt()
    for (row in firstRow..lastRow) {
        val y = row * spacing
        if (y < bandTop - DOT_RADIUS || y > bandBottom + DOT_RADIUS) continue
        var x = spacing
        while (x < logicalWidth) {
            drawCircle(
                color = color,
                radius = DOT_RADIUS,
                center = Offset(x, y),
            )
            x += spacing
        }
    }
}

private fun DrawScope.drawA4PageBreakGuides(
    logicalWidth: Float,
    logicalHeight: Float,
    bandTop: Float,
    bandBottom: Float,
    color: Color,
) {
    val firstPage = floor(bandTop / A4_PAGE_BREAK_INTERVAL).toInt().coerceAtLeast(1)
    val lastPage = ceil(bandBottom / A4_PAGE_BREAK_INTERVAL).toInt()
    val guideColor = color.copy(alpha = A4_GUIDE_ALPHA)

    for (page in firstPage..lastPage) {
        val y = page * A4_PAGE_BREAK_INTERVAL
        if (y >= logicalHeight) break
        if (y in (bandTop - A4_GUIDE_STROKE_WIDTH)..(bandBottom + A4_GUIDE_STROKE_WIDTH)) {
            drawLine(
                color = guideColor,
                start = Offset(0f, y),
                end = Offset(logicalWidth, y),
                strokeWidth = A4_GUIDE_STROKE_WIDTH,
                pathEffect = A4_DASH_EFFECT,
            )
        }
    }
}

private fun DrawScope.drawStroke(stroke: Stroke, colors: SketchifyColors) {
    val points = stroke.points
    if (points.isEmpty()) return

    val baseColor = resolveStrokeColor(stroke, colors)
    val isHighlighter = stroke.tool == StrokeTool.HIGHLIGHTER
    val drawColor = if (isHighlighter) baseColor.copy(alpha = HIGHLIGHTER_ALPHA) else baseColor

    if (points.size == 1) {
        val point = points[0]
        val radius = StrokeGeometry.radiusForPressure(stroke.baseWidth, point.pressure)
        if (radius > 0f) {
            drawCircle(
                color = drawColor,
                radius = radius,
                center = Offset(point.x, point.y),
                blendMode = BlendMode.SrcOver,
            )
        }
        return
    }

    if (isHighlighter) {
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) {
                lineTo(points[i].x, points[i].y)
            }
        }
        val avgPressure = points.fold(0f) { acc, p -> acc + p.pressure } / points.size
        val strokeWidth = StrokeGeometry.radiusForPressure(stroke.baseWidth, avgPressure) * 2f
        if (strokeWidth > 0f) {
            drawPath(
                path = path,
                color = drawColor,
                style = ComposeStroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
                blendMode = BlendMode.SrcOver,
            )
        }
        return
    }

    for (i in 0 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        val diameter = StrokeGeometry.radiusForPressure(stroke.baseWidth, a.pressure) +
            StrokeGeometry.radiusForPressure(stroke.baseWidth, b.pressure)
        if (diameter > 0f) {
            drawLine(
                color = drawColor,
                start = Offset(a.x, a.y),
                end = Offset(b.x, b.y),
                strokeWidth = diameter,
                cap = StrokeCap.Round,
                blendMode = BlendMode.SrcOver,
            )
        }
    }
}

private fun DrawScope.drawSelectionBoxes(
    strokes: List<Stroke>,
    selectedStrokeIds: Set<StrokeId>,
    colors: SketchifyColors,
) {
    val style = ComposeStroke(
        width = SELECTION_BOX_STROKE_WIDTH,
        pathEffect = SELECTION_DASH_EFFECT,
    )
    for (stroke in strokes) {
        if (stroke.id !in selectedStrokeIds || stroke.points.isEmpty()) continue
        val bounds = StrokeGeometry.boundingBox(stroke)
        val left = bounds.left - SELECTION_BOX_PADDING
        val top = bounds.top - SELECTION_BOX_PADDING
        val width = (bounds.right - bounds.left) + SELECTION_BOX_PADDING * 2f
        val height = (bounds.bottom - bounds.top) + SELECTION_BOX_PADDING * 2f
        drawRect(
            color = colors.secondary,
            topLeft = Offset(left, top),
            size = Size(width, height),
            style = style,
        )
    }
}

private fun DrawScope.drawLassoPolygon(
    lassoPolygon: List<Pair<Float, Float>>,
    colors: SketchifyColors,
) {
    val path = Path().apply {
        moveTo(lassoPolygon[0].first, lassoPolygon[0].second)
        for (i in 1 until lassoPolygon.size) {
            lineTo(lassoPolygon[i].first, lassoPolygon[i].second)
        }
        if (lassoPolygon.size >= 3) {
            close()
        }
    }
    drawPath(
        path = path,
        color = colors.primary,
        style = ComposeStroke(
            width = LASSO_STROKE_WIDTH,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
            pathEffect = LASSO_DASH_EFFECT,
        ),
    )
}

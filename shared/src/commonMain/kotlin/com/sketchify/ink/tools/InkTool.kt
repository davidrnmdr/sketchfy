package com.sketchify.ink.tools

import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.InkColorRole
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample
import com.sketchify.ink.AUTO_GROWTH_STEP
import com.sketchify.ink.AUTO_GROWTH_THRESHOLD
import com.sketchify.ink.command.AddStroke
import com.sketchify.ink.command.InkCommand
import com.sketchify.ink.command.MoveStrokes
import com.sketchify.ink.command.RemoveStrokes
import com.sketchify.ink.command.ReplaceStrokes
import com.sketchify.ink.command.ShiftVerticalSpace
import com.sketchify.ink.geometry.RectF
import com.sketchify.ink.geometry.StrokeGeometry

enum class ActiveToolKind {
    PEN,
    HIGHLIGHTER,
    STROKE_ERASER,
    AREA_ERASER,
    LASSO,
    VERTICAL_SPACE,
}

enum class BarrelAction {
    STROKE_ERASER,
    PAN,
}

interface InkToolContext {
    val canvas: InkCanvasData
    val penColorArgb: Int
    val penColorRole: InkColorRole?
    val penBaseWidth: Float
    val highlighterColorArgb: Int
    val highlighterColorRole: InkColorRole?
    val highlighterBaseWidth: Float
    val smoothing: Float
    val eraserRadius: Float
    val selectedStrokeIds: Set<StrokeId>
    val deferPreviewPublish: Boolean get() = false

    fun nextStrokeId(): StrokeId
    fun setLiveCanvas(canvas: InkCanvasData)
    fun setActiveStroke(stroke: Stroke?)
    fun setLassoPolygon(polygon: List<Pair<Float, Float>>)
    fun setSelectedStrokeIds(ids: Set<StrokeId>)
    fun setVerticalDividerY(y: Float?)
    fun commit(command: InkCommand, baseCanvas: InkCanvasData = canvas)
}

interface InkTool {
    fun onSample(
        sample: StylusSample,
        canvasX: Float,
        canvasY: Float,
        context: InkToolContext,
    )

    fun cancel(context: InkToolContext)

    fun flushPreview(context: InkToolContext) {}
}

abstract class BaseDrawingTool(
    private val strokeTool: StrokeTool,
) : InkTool {

    private var activeStrokeId: StrokeId? = null
    private var activeColorArgb: Int = 0
    private var activeColorRole: InkColorRole? = null
    private var activeBaseWidth: Float = 0f
    private var downTimestampUs: Long = 0L
    private var previewDirty: Boolean = false
    private val points = mutableListOf<StrokePoint>()

    protected abstract fun colorFor(context: InkToolContext): Int
    protected abstract fun colorRoleFor(context: InkToolContext): InkColorRole?
    protected abstract fun widthFor(context: InkToolContext): Float

    override fun onSample(
        sample: StylusSample,
        canvasX: Float,
        canvasY: Float,
        context: InkToolContext,
    ) {
        when (sample.action) {
            StylusAction.DOWN -> {
                activeStrokeId = context.nextStrokeId()
                activeColorArgb = colorFor(context)
                activeColorRole = colorRoleFor(context)
                activeBaseWidth = widthFor(context)
                downTimestampUs = sample.timestampUs
                points.clear()
                points.add(StrokePoint(canvasX, canvasY, sample.pressure, 0))
                if (context.deferPreviewPublish) {
                    previewDirty = true
                } else {
                    previewDirty = false
                    context.setActiveStroke(buildStroke(points.toList()))
                }
            }

            StylusAction.MOVE -> {
                if (activeStrokeId == null) return
                points.add(StrokePoint(canvasX, canvasY, sample.pressure, timeOffsetMs(sample.timestampUs)))
                if (context.deferPreviewPublish) {
                    previewDirty = true
                } else {
                    previewDirty = false
                    context.setActiveStroke(buildStroke(points.toList()))
                }
            }

            StylusAction.UP -> {
                val id = activeStrokeId ?: return
                val last = points.lastOrNull()
                if (last == null || last.x != canvasX || last.y != canvasY) {
                    points.add(StrokePoint(canvasX, canvasY, sample.pressure, timeOffsetMs(sample.timestampUs)))
                }
                val smoothed = StrokeGeometry.smoothPoints(points.toList(), context.smoothing)
                val finalStroke = Stroke(
                    id = id,
                    tool = strokeTool,
                    colorArgb = activeColorArgb,
                    baseWidth = activeBaseWidth,
                    points = smoothed,
                    colorRole = activeColorRole,
                )
                val currentHeight = context.canvas.logicalHeight
                val maxY = smoothed.maxOf { it.y }
                val extendedHeight = if (maxY >= currentHeight - AUTO_GROWTH_THRESHOLD) {
                    currentHeight + AUTO_GROWTH_STEP
                } else {
                    null
                }
                reset()
                context.setActiveStroke(null)
                context.commit(
                    AddStroke(
                        stroke = finalStroke,
                        previousLogicalHeight = if (extendedHeight != null) currentHeight else null,
                        newLogicalHeight = extendedHeight,
                    ),
                )
            }

            StylusAction.CANCEL -> cancel(context)
        }
    }

    override fun cancel(context: InkToolContext) {
        if (activeStrokeId != null) {
            reset()
            context.setActiveStroke(null)
        }
    }

    override fun flushPreview(context: InkToolContext) {
        if (previewDirty && activeStrokeId != null) {
            previewDirty = false
            context.setActiveStroke(buildStroke(points.toList()))
        }
    }

    private fun buildStroke(currentPoints: List<StrokePoint>): Stroke = Stroke(
        id = requireNotNull(activeStrokeId),
        tool = strokeTool,
        colorArgb = activeColorArgb,
        baseWidth = activeBaseWidth,
        points = currentPoints,
        colorRole = activeColorRole,
    )

    private fun timeOffsetMs(timestampUs: Long): Int =
        ((timestampUs - downTimestampUs) / 1000L).coerceAtLeast(0L).toInt()

    private fun reset() {
        activeStrokeId = null
        activeColorRole = null
        previewDirty = false
        points.clear()
    }
}

class PenTool : BaseDrawingTool(StrokeTool.PEN) {
    override fun colorFor(context: InkToolContext): Int = context.penColorArgb
    override fun colorRoleFor(context: InkToolContext): InkColorRole? = context.penColorRole
    override fun widthFor(context: InkToolContext): Float = context.penBaseWidth
}

class HighlighterTool : BaseDrawingTool(StrokeTool.HIGHLIGHTER) {
    override fun colorFor(context: InkToolContext): Int = context.highlighterColorArgb
    override fun colorRoleFor(context: InkToolContext): InkColorRole? = context.highlighterColorRole
    override fun widthFor(context: InkToolContext): Float = context.highlighterBaseWidth
}

class StrokeEraserTool : InkTool {
    private var preDragCanvas: InkCanvasData? = null
    private val removedOriginals = mutableListOf<Stroke>()

    override fun onSample(
        sample: StylusSample,
        canvasX: Float,
        canvasY: Float,
        context: InkToolContext,
    ) {
        when (sample.action) {
            StylusAction.DOWN -> {
                preDragCanvas = context.canvas
                removedOriginals.clear()
                eraseAt(canvasX, canvasY, context)
            }

            StylusAction.MOVE -> {
                if (preDragCanvas != null) {
                    eraseAt(canvasX, canvasY, context)
                }
            }

            StylusAction.UP -> {
                if (preDragCanvas != null) {
                    eraseAt(canvasX, canvasY, context)
                    finishDrag(context)
                }
            }

            StylusAction.CANCEL -> cancel(context)
        }
    }

    override fun cancel(context: InkToolContext) {
        val base = preDragCanvas ?: return
        preDragCanvas = null
        removedOriginals.clear()
        context.setLiveCanvas(base)
    }

    private fun eraseAt(x: Float, y: Float, context: InkToolContext) {
        val current = context.canvas
        val hitIds = findHitStrokes(current.strokes, x, y, context.eraserRadius)
        if (hitIds.isEmpty()) return

        val hitSet = hitIds.toHashSet()
        val remaining = ArrayList<Stroke>(current.strokes.size - hitSet.size)
        for (stroke in current.strokes) {
            if (stroke.id in hitSet) {
                removedOriginals.add(stroke)
            } else {
                remaining.add(stroke)
            }
        }
        context.setLiveCanvas(current.copy(strokes = remaining))
    }

    private fun finishDrag(context: InkToolContext) {
        val base = preDragCanvas ?: return
        val removed = removedOriginals.toList()
        preDragCanvas = null
        removedOriginals.clear()
        if (removed.isNotEmpty()) {
            context.commit(RemoveStrokes(removed), baseCanvas = base)
        }
    }
}

class AreaEraserTool : InkTool {
    private var preDragCanvas: InkCanvasData? = null
    private val removedOriginals = mutableListOf<Stroke>()
    private val createdStrokes = LinkedHashMap<StrokeId, Stroke>()

    override fun onSample(
        sample: StylusSample,
        canvasX: Float,
        canvasY: Float,
        context: InkToolContext,
    ) {
        when (sample.action) {
            StylusAction.DOWN -> {
                preDragCanvas = context.canvas
                removedOriginals.clear()
                createdStrokes.clear()
                eraseAt(canvasX, canvasY, context)
            }

            StylusAction.MOVE -> {
                if (preDragCanvas != null) {
                    eraseAt(canvasX, canvasY, context)
                }
            }

            StylusAction.UP -> {
                if (preDragCanvas != null) {
                    eraseAt(canvasX, canvasY, context)
                    finishDrag(context)
                }
            }

            StylusAction.CANCEL -> cancel(context)
        }
    }

    override fun cancel(context: InkToolContext) {
        val base = preDragCanvas ?: return
        preDragCanvas = null
        removedOriginals.clear()
        createdStrokes.clear()
        context.setLiveCanvas(base)
    }

    private fun eraseAt(x: Float, y: Float, context: InkToolContext) {
        val current = context.canvas
        val diff = eraseArea(current.strokes, x, y, context.eraserRadius, context::nextStrokeId)
        if (diff.isEmpty) return

        val removedIds = HashSet<StrokeId>(diff.removed.size)
        for (removed in diff.removed) {
            removedIds.add(removed.id)
            if (createdStrokes.remove(removed.id) == null) {
                removedOriginals.add(removed)
            }
        }
        for (added in diff.added) {
            createdStrokes[added.id] = added
        }
        val updatedStrokes = current.strokes.filterNot { it.id in removedIds } + diff.added
        context.setLiveCanvas(current.copy(strokes = updatedStrokes))
    }

    private fun finishDrag(context: InkToolContext) {
        val base = preDragCanvas ?: return
        val removed = removedOriginals.toList()
        val added = createdStrokes.values.toList()
        preDragCanvas = null
        removedOriginals.clear()
        createdStrokes.clear()
        if (removed.isNotEmpty()) {
            context.commit(ReplaceStrokes(removed = removed, added = added), baseCanvas = base)
        }
    }
}

class LassoTool : InkTool {
    private enum class Mode { IDLE, DRAWING_LASSO, DRAGGING_SELECTION }

    private var mode = Mode.IDLE
    private val polygon = mutableListOf<Pair<Float, Float>>()
    private var previewDirty: Boolean = false
    private var preDragCanvas: InkCanvasData? = null
    private var draggingIds: Set<StrokeId> = emptySet()
    private var dragStartX = 0f
    private var dragStartY = 0f

    override fun onSample(
        sample: StylusSample,
        canvasX: Float,
        canvasY: Float,
        context: InkToolContext,
    ) {
        when (sample.action) {
            StylusAction.DOWN -> {
                val bounds = combinedBounds(context.canvas.strokes, context.selectedStrokeIds)
                if (bounds != null && bounds.contains(canvasX, canvasY, margin = DRAG_HIT_MARGIN)) {
                    mode = Mode.DRAGGING_SELECTION
                    preDragCanvas = context.canvas
                    draggingIds = context.selectedStrokeIds
                    dragStartX = canvasX
                    dragStartY = canvasY
                } else {
                    mode = Mode.DRAWING_LASSO
                    polygon.clear()
                    polygon.add(canvasX to canvasY)
                    context.setSelectedStrokeIds(emptySet())
                    if (context.deferPreviewPublish) {
                        previewDirty = true
                    } else {
                        previewDirty = false
                        context.setLassoPolygon(polygon.toList())
                    }
                }
            }

            StylusAction.MOVE -> when (mode) {
                Mode.DRAWING_LASSO -> {
                    polygon.add(canvasX to canvasY)
                    if (context.deferPreviewPublish) {
                        previewDirty = true
                    } else {
                        previewDirty = false
                        context.setLassoPolygon(polygon.toList())
                    }
                }

                Mode.DRAGGING_SELECTION -> {
                    val base = preDragCanvas ?: return
                    val dx = canvasX - dragStartX
                    val dy = canvasY - dragStartY
                    context.setLiveCanvas(
                        base.copy(strokes = translateStrokes(base.strokes, draggingIds, dx, dy)),
                    )
                }

                Mode.IDLE -> Unit
            }

            StylusAction.UP -> when (mode) {
                Mode.DRAWING_LASSO -> {
                    if (polygon.lastOrNull() != (canvasX to canvasY)) {
                        polygon.add(canvasX to canvasY)
                    }
                    val selected = selectStrokesInLasso(context.canvas.strokes, polygon)
                    polygon.clear()
                    previewDirty = false
                    mode = Mode.IDLE
                    context.setLassoPolygon(emptyList())
                    context.setSelectedStrokeIds(selected)
                }

                Mode.DRAGGING_SELECTION -> {
                    val base = preDragCanvas
                    val ids = draggingIds
                    val dx = canvasX - dragStartX
                    val dy = canvasY - dragStartY
                    resetDrag()
                    if (base != null) {
                        if (dx != 0f || dy != 0f) {
                            context.commit(MoveStrokes(ids, dx, dy), baseCanvas = base)
                        } else {
                            context.setLiveCanvas(base)
                        }
                    }
                }

                Mode.IDLE -> Unit
            }

            StylusAction.CANCEL -> cancel(context)
        }
    }

    override fun cancel(context: InkToolContext) {
        when (mode) {
            Mode.DRAWING_LASSO -> {
                polygon.clear()
                previewDirty = false
                mode = Mode.IDLE
                context.setLassoPolygon(emptyList())
            }

            Mode.DRAGGING_SELECTION -> {
                val base = preDragCanvas
                resetDrag()
                if (base != null) {
                    context.setLiveCanvas(base)
                }
            }

            Mode.IDLE -> Unit
        }
    }

    override fun flushPreview(context: InkToolContext) {
        if (previewDirty && mode == Mode.DRAWING_LASSO) {
            previewDirty = false
            context.setLassoPolygon(polygon.toList())
        }
    }

    private fun resetDrag() {
        mode = Mode.IDLE
        preDragCanvas = null
        draggingIds = emptySet()
    }

    private fun combinedBounds(strokes: List<Stroke>, ids: Set<StrokeId>): RectF? {
        if (ids.isEmpty()) return null
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        var found = false
        for (stroke in strokes) {
            if (stroke.id !in ids || stroke.points.isEmpty()) continue
            val box = StrokeGeometry.boundingBox(stroke)
            if (box.left < left) left = box.left
            if (box.top < top) top = box.top
            if (box.right > right) right = box.right
            if (box.bottom > bottom) bottom = box.bottom
            found = true
        }
        return if (found) RectF(left, top, right, bottom) else null
    }

    private companion object {
        const val DRAG_HIT_MARGIN = 8f
    }
}

class VerticalSpaceTool : InkTool {
    private var preDragCanvas: InkCanvasData? = null
    private var anchorDividerY: Float = 0f

    override fun onSample(
        sample: StylusSample,
        canvasX: Float,
        canvasY: Float,
        context: InkToolContext,
    ) {
        when (sample.action) {
            StylusAction.DOWN -> {
                preDragCanvas = context.canvas
                anchorDividerY = canvasY
                context.setVerticalDividerY(canvasY)
            }

            StylusAction.MOVE -> {
                val base = preDragCanvas ?: return
                val result = computeClampedVerticalShift(base, anchorDividerY, canvasY - anchorDividerY)
                context.setVerticalDividerY(anchorDividerY + result.appliedDeltaY)
                context.setLiveCanvas(
                    base.copy(
                        strokes = translateStrokes(base.strokes, result.affectedIds, 0f, result.appliedDeltaY),
                        logicalHeight = result.newLogicalHeight,
                    ),
                )
            }

            StylusAction.UP -> {
                val base = preDragCanvas ?: return
                val result = computeClampedVerticalShift(base, anchorDividerY, canvasY - anchorDividerY)
                preDragCanvas = null
                context.setVerticalDividerY(null)
                val hasEffect = (result.affectedIds.isNotEmpty() && result.appliedDeltaY != 0f) ||
                    result.newLogicalHeight != base.logicalHeight
                if (hasEffect) {
                    context.commit(
                        ShiftVerticalSpace(
                            affectedIds = result.affectedIds,
                            deltaY = result.appliedDeltaY,
                            previousLogicalHeight = base.logicalHeight,
                            newLogicalHeight = result.newLogicalHeight,
                        ),
                        baseCanvas = base,
                    )
                } else {
                    context.setLiveCanvas(base)
                }
            }

            StylusAction.CANCEL -> cancel(context)
        }
    }

    override fun cancel(context: InkToolContext) {
        val base = preDragCanvas ?: return
        preDragCanvas = null
        context.setVerticalDividerY(null)
        context.setLiveCanvas(base)
    }
}

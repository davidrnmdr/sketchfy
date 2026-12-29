package com.sketchify.ink.tools

import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.ink.geometry.RectF
import com.sketchify.ink.geometry.StrokeGeometry

const val MIN_CANVAS_HEIGHT = 400f
const val VERTICAL_SPACE_MARGIN = 8f

data class VerticalShiftResult(
    val appliedDeltaY: Float,
    val affectedIds: Set<StrokeId>,
    val newLogicalHeight: Float,
)

/**
 * Selects strokes whose points have a strict majority (> 50%) inside [polygon].
 * Returns an empty set for degenerate polygons (< 3 vertices) or empty strokes.
 */
fun selectStrokesInLasso(
    strokes: List<Stroke>,
    polygon: List<Pair<Float, Float>>,
): Set<StrokeId> {
    if (polygon.size < 3 || strokes.isEmpty()) return emptySet()

    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for ((px, py) in polygon) {
        if (px < minX) minX = px
        if (py < minY) minY = py
        if (px > maxX) maxX = px
        if (py > maxY) maxY = py
    }
    val polygonBounds = RectF(minX, minY, maxX, maxY)

    val selected = LinkedHashSet<StrokeId>()
    for (stroke in strokes) {
        val points = stroke.points
        if (points.isEmpty()) continue
        if (!StrokeGeometry.boundingBox(stroke).intersects(polygonBounds)) continue

        var insideCount = 0
        for (p in points) {
            if (StrokeGeometry.isPointInPolygon(p.x, p.y, polygon)) {
                insideCount++
            }
        }
        if (insideCount * 2 > points.size) {
            selected.add(stroke.id)
        }
    }
    return selected
}

/**
 * Translates every point of strokes in [selectedIds] by ([dx], [dy]), leaving other strokes untouched.
 */
fun translateStrokes(
    strokes: List<Stroke>,
    selectedIds: Set<StrokeId>,
    dx: Float,
    dy: Float,
): List<Stroke> {
    if (selectedIds.isEmpty() || (dx == 0f && dy == 0f) || !dx.isFinite() || !dy.isFinite()) {
        return strokes
    }

    return strokes.map { stroke ->
        if (stroke.id !in selectedIds) {
            stroke
        } else {
            stroke.copy(
                points = stroke.points.map { p -> p.copy(x = p.x + dx, y = p.y + dy) },
            )
        }
    }
}

/**
 * Computes a clamped vertical shift for strokes with `boundingBox.top >= dividerY`.
 * Upward drags (`requestedDeltaY < 0f`) clamp against stationary strokes above [dividerY]
 * plus [VERTICAL_SPACE_MARGIN] (and `>= 0f`) without pushing downward if already within margin.
 * Logical canvas height is always kept `>= MIN_CANVAS_HEIGHT` and tall enough for all strokes.
 */
fun computeClampedVerticalShift(
    canvas: InkCanvasData,
    dividerY: Float,
    requestedDeltaY: Float,
): VerticalShiftResult {
    val safeRequestedDeltaY = if (requestedDeltaY.isFinite()) requestedDeltaY else 0f

    val affectedIds = LinkedHashSet<StrokeId>()
    var hasStationary = false
    var upperBoundBottom = 0f
    var minAffectedTop = Float.POSITIVE_INFINITY
    var maxAffectedBottom = Float.NEGATIVE_INFINITY

    for (stroke in canvas.strokes) {
        if (stroke.points.isEmpty()) continue
        val box = StrokeGeometry.boundingBox(stroke)
        if (box.top >= dividerY) {
            affectedIds.add(stroke.id)
            if (box.top < minAffectedTop) minAffectedTop = box.top
            if (box.bottom > maxAffectedBottom) maxAffectedBottom = box.bottom
        } else {
            if (!hasStationary || box.bottom > upperBoundBottom) {
                upperBoundBottom = box.bottom
                hasStationary = true
            }
        }
    }

    val appliedDeltaY = when {
        safeRequestedDeltaY < 0f && affectedIds.isNotEmpty() -> {
            val minAllowedTop = maxOf(upperBoundBottom + VERTICAL_SPACE_MARGIN, 0f)
            val minAllowedDelta = (minAllowedTop - minAffectedTop).coerceAtMost(0f)
            safeRequestedDeltaY.coerceAtLeast(minAllowedDelta)
        }
        else -> safeRequestedDeltaY
    }

    val maxStrokeBottomAfterShift = when {
        hasStationary && affectedIds.isNotEmpty() -> maxOf(upperBoundBottom, maxAffectedBottom + appliedDeltaY)
        affectedIds.isNotEmpty() -> maxAffectedBottom + appliedDeltaY
        hasStationary -> upperBoundBottom
        else -> 0f
    }

    val newLogicalHeight = maxOf(
        MIN_CANVAS_HEIGHT,
        canvas.logicalHeight + appliedDeltaY,
        maxStrokeBottomAfterShift + VERTICAL_SPACE_MARGIN,
    )

    val finalAppliedDeltaY = if (affectedIds.isEmpty()) {
        newLogicalHeight - canvas.logicalHeight
    } else {
        appliedDeltaY
    }

    return VerticalShiftResult(
        appliedDeltaY = finalAppliedDeltaY,
        affectedIds = affectedIds,
        newLogicalHeight = newLogicalHeight,
    )
}

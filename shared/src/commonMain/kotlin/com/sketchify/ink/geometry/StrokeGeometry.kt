package com.sketchify.ink.geometry

import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint

data class RectF(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun intersects(other: RectF): Boolean =
        left <= other.right && right >= other.left && top <= other.bottom && bottom >= other.top

    fun contains(x: Float, y: Float, margin: Float = 0f): Boolean =
        x >= left - margin && x <= right + margin && y >= top - margin && y <= bottom + margin
}

object StrokeGeometry {

    private const val MIN_RADIUS_SCALE = 0.22f
    private const val PRESSURE_RADIUS_SPAN = 0.68f
    private const val MAX_EMA_WEIGHT = 0.75f

    /**
     * Maps pen pressure in [0, 1] to stroke radius for calibrated Zinnia MT100 pen feel:
     * diameter spans 0.44x..1.80x of [baseWidth], strictly increasing and never invisible.
     */
    fun radiusForPressure(baseWidth: Float, pressure: Float): Float {
        if (baseWidth.isNaN() || baseWidth <= 0f) return 0f
        val clamped = if (pressure.isNaN()) 0f else pressure.coerceIn(0f, 1f)
        return baseWidth * (MIN_RADIUS_SCALE + PRESSURE_RADIUS_SPAN * clamped)
    }

    /**
     * Lightweight exponential moving average smoother.
     * Returns [points] unchanged when [amount] <= 0f or [points].size <= 2.
     * Preserves exact first/last endpoints, pressures, and timestamps.
     */
    fun smoothPoints(points: List<StrokePoint>, amount: Float): List<StrokePoint> {
        if (amount.isNaN() || amount <= 0f || points.size <= 2) return points

        val weight = amount.coerceIn(0f, 1f) * MAX_EMA_WEIGHT
        val invWeight = 1f - weight

        val result = ArrayList<StrokePoint>(points.size)
        val first = points.first()
        result.add(first)

        var prevX = first.x
        var prevY = first.y
        for (i in 1 until points.lastIndex) {
            val cur = points[i]
            val sx = prevX * weight + cur.x * invWeight
            val sy = prevY * weight + cur.y * invWeight
            result.add(cur.copy(x = sx, y = sy))
            prevX = sx
            prevY = sy
        }

        result.add(points.last())
        return result
    }

    /**
     * Axis-aligned bounding box expanded by max pressure radius.
     * Returns a zero rect for empty strokes; non-zero box for single-point dots.
     */
    fun boundingBox(stroke: Stroke): RectF {
        val points = stroke.points
        if (points.isEmpty()) return RectF(0f, 0f, 0f, 0f)

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }

        val maxRadius = radiusForPressure(stroke.baseWidth, 1f)
        return RectF(
            left = minX - maxRadius,
            top = minY - maxRadius,
            right = maxX + maxRadius,
            bottom = maxY + maxRadius,
        )
    }

    /**
     * Exact Euclidean hit test against a stroke (single-point dot or polyline segments)
     * with fast bounding-box rejection.
     */
    fun hitTestStroke(stroke: Stroke, x: Float, y: Float, eraserRadius: Float): Boolean {
        val points = stroke.points
        if (points.isEmpty()) return false

        val safeEraserRadius = eraserRadius.coerceAtLeast(0f)
        if (!boundingBox(stroke).contains(x, y, margin = safeEraserRadius)) return false

        if (points.size == 1) {
            return isPointHit(points[0], stroke.baseWidth, x, y, safeEraserRadius)
        }

        for (i in 0 until points.lastIndex) {
            if (isSegmentHit(points[i], points[i + 1], stroke.baseWidth, x, y, safeEraserRadius)) {
                return true
            }
        }
        return false
    }

    /**
     * Splits [stroke] around the eraser circle at ([eraserX], [eraserY]) with [eraserRadius].
     * Returns [stroke] unchanged if unhit, empty list if fully erased, or 1..N sub-strokes
     * preserving tool, colorArgb, and baseWidth.
     */
    fun splitStrokeByEraser(
        stroke: Stroke,
        eraserX: Float,
        eraserY: Float,
        eraserRadius: Float,
        newStrokeId: () -> StrokeId = StrokeId::new,
    ): List<Stroke> {
        val points = stroke.points
        if (points.isEmpty()) return emptyList()

        val safeEraserRadius = eraserRadius.coerceAtLeast(0f)
        if (!hitTestStroke(stroke, eraserX, eraserY, safeEraserRadius)) {
            return listOf(stroke)
        }
        if (points.size == 1) return emptyList()

        val runs = mutableListOf<List<StrokePoint>>()
        var current = mutableListOf<StrokePoint>()

        for (p in points) {
            if (isPointHit(p, stroke.baseWidth, eraserX, eraserY, safeEraserRadius)) {
                if (current.isNotEmpty()) {
                    runs.add(current)
                    current = mutableListOf()
                }
            } else {
                if (current.isNotEmpty() &&
                    isSegmentHit(current.last(), p, stroke.baseWidth, eraserX, eraserY, safeEraserRadius)
                ) {
                    runs.add(current)
                    current = mutableListOf()
                }
                current.add(p)
            }
        }
        if (current.isNotEmpty()) {
            runs.add(current)
        }

        return runs.map { run ->
            stroke.copy(
                id = newStrokeId(),
                points = run,
            )
        }
    }

    /**
     * Even-odd ray-casting point-in-polygon test.
     * Safe on degenerate (< 3 vertices), horizontal edges, and self-intersecting polygons.
     */
    fun isPointInPolygon(x: Float, y: Float, polygon: List<Pair<Float, Float>>): Boolean {
        if (polygon.size < 3) return false

        var inside = false
        var j = polygon.lastIndex
        for (i in polygon.indices) {
            val (xi, yi) = polygon[i]
            val (xj, yj) = polygon[j]
            if ((yi > y) != (yj > y)) {
                val intersectX = xi + (y - yi) * (xj - xi) / (yj - yi)
                if (x < intersectX) {
                    inside = !inside
                }
            }
            j = i
        }
        return inside
    }

    private fun isPointHit(
        point: StrokePoint,
        baseWidth: Float,
        x: Float,
        y: Float,
        eraserRadius: Float,
    ): Boolean {
        val hitRadius = radiusForPressure(baseWidth, point.pressure) + eraserRadius
        return distanceSquared(x, y, point.x, point.y) <= hitRadius * hitRadius
    }

    private fun isSegmentHit(
        a: StrokePoint,
        b: StrokePoint,
        baseWidth: Float,
        x: Float,
        y: Float,
        eraserRadius: Float,
    ): Boolean {
        val segRadius = maxOf(
            radiusForPressure(baseWidth, a.pressure),
            radiusForPressure(baseWidth, b.pressure),
        ) + eraserRadius
        return pointToSegmentDistanceSquared(x, y, a.x, a.y, b.x, b.y) <= segRadius * segRadius
    }

    private fun distanceSquared(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        return dx * dx + dy * dy
    }

    private fun pointToSegmentDistanceSquared(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq == 0f) return distanceSquared(px, py, ax, ay)

        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return distanceSquared(px, py, projX, projY)
    }
}

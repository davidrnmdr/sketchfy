package com.sketchfy.ink.tools

import com.sketchfy.domain.model.Stroke
import com.sketchfy.domain.model.StrokeId
import com.sketchfy.ink.geometry.StrokeGeometry

data class AreaEraseDiff(
    val removed: List<Stroke>,
    val added: List<Stroke>,
) {
    val isEmpty: Boolean get() = removed.isEmpty() && added.isEmpty()
}

/**
 * Stroke Eraser: returns the IDs of all strokes hit by the circular eraser at ([x], [y])
 * with [radius], preserving input order. Uses a bounding-box pre-filter before exact
 * [StrokeGeometry.hitTestStroke].
 */
fun findHitStrokes(
    strokes: List<Stroke>,
    x: Float,
    y: Float,
    radius: Float,
): List<StrokeId> {
    if (strokes.isEmpty()) return emptyList()
    val safeRadius = radius.coerceAtLeast(0f)
    return strokes.mapNotNull { stroke ->
        if (stroke.points.isNotEmpty() &&
            StrokeGeometry.boundingBox(stroke).contains(x, y, margin = safeRadius) &&
            StrokeGeometry.hitTestStroke(stroke, x, y, safeRadius)
        ) {
            stroke.id
        } else {
            null
        }
    }
}

/**
 * Precision / Area Split Eraser: splits every stroke hit by the circular eraser at ([x], [y])
 * with [radius] into valid sub-strokes (each with `points.size >= 1`), returning only the
 * diff of [AreaEraseDiff.removed] original strokes and [AreaEraseDiff.added] replacement
 * sub-strokes. Unhit strokes are omitted from both lists.
 */
fun eraseArea(
    strokes: List<Stroke>,
    x: Float,
    y: Float,
    radius: Float,
    newStrokeId: () -> StrokeId = StrokeId::new,
): AreaEraseDiff {
    if (strokes.isEmpty()) return AreaEraseDiff(emptyList(), emptyList())
    val safeRadius = radius.coerceAtLeast(0f)
    val removed = mutableListOf<Stroke>()
    val added = mutableListOf<Stroke>()

    for (stroke in strokes) {
        if (stroke.points.isEmpty()) continue
        if (!StrokeGeometry.boundingBox(stroke).contains(x, y, margin = safeRadius)) continue
        if (!StrokeGeometry.hitTestStroke(stroke, x, y, safeRadius)) continue

        removed.add(stroke)
        added.addAll(
            StrokeGeometry.splitStrokeByEraser(
                stroke = stroke,
                eraserX = x,
                eraserY = y,
                eraserRadius = safeRadius,
                newStrokeId = newStrokeId,
            ),
        )
    }

    return AreaEraseDiff(removed = removed, added = added)
}

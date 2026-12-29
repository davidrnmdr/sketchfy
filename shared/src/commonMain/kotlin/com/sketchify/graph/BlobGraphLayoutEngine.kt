package com.sketchify.graph

import com.sketchify.domain.model.NoteId
import com.sketchify.ink.geometry.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

object BlobGraphLayoutEngine {

    const val LEAF_RADIUS = 28f
    const val BLOB_PADDING = 36f
    const val MAX_FLUID_AMPLITUDE = 8f
    const val SIBLING_GAP = 2f * MAX_FLUID_AMPLITUDE + 20f

    private const val GOLDEN_ANGLE = 2.3999632f
    private const val TWO_PI = (2.0 * PI).toFloat()
    private const val BASE_ANCHOR_COUNT = 16
    private const val LEAF_CONTOUR_VERTICES = 32
    private const val CHAIKIN_ROUNDS = 2
    private const val MAX_SEPARATION_ITERATIONS = 120
    private const val SEPARATION_EPS = 0.01f
    private const val MIN_DISTANCE_EPS = 1e-4f
    private const val INWARD_AMPLITUDE_RATIO = 0.4f
    private const val BASE_CONTOUR_MIN_PADDING_RATIO = 0.55f
    private const val BASE_CONTOUR_TARGET_PADDING_RATIO = 0.72f
    private const val ORGANIC_RIPPLE_AMPLITUDE = 2.5f
    private const val EDGE_CURVE_RATIO = 0.14f
    private const val EDGE_CURVE_MIN = 14f
    private const val EDGE_CURVE_SHORT_MIN_RATIO = 0.22f
    private const val EDGE_CURVE_MAX = 64f
    private const val EDGE_MIN_LENGTH = 1e-3f
    private const val RAY_PARALLEL_EPS = 1e-6f
    private const val RAY_SEGMENT_EPS = 1e-4f
    private const val NESTED_MARGIN = 4f
    private const val COINCIDENT_CENTER_THRESHOLD = 1f
    private const val COINCIDENT_NESTED_ANGLE_RAD = 0.35f
    private const val TIP_PULLBACK = 2f
    private const val TIP_PULLBACK_MAX_SPAN_RATIO = 0.25f
    private const val FAN_CLUSTER_THRESHOLD_RAD = 0.35f
    private const val FAN_STEP_RAD = 0.14f
    private const val FAN_MAX_OFFSET_RAD = 0.45f
    private const val TARGET_FAN_DAMPING = 0.5f

    private class IndexedEdgeAngle(
        val edgeIndex: Int,
        val angle: Float,
    )

    private class PackedNode(
        val treeNode: LayoutTreeNode,
        val radius: Float,
        val packingRadius: Float,
        val isContainer: Boolean,
        val localContour: List<Point2D>,
        val placedChildren: List<PlacedNode>,
    )

    private class PlacedNode(
        val node: PackedNode,
        val localX: Float,
        val localY: Float,
    )

    fun layout(roots: List<LayoutTreeNode>, edges: List<ProjectedEdge>): GraphScene {
        if (roots.isEmpty()) {
            return GraphScene(
                blobs = emptyList(),
                edges = emptyList(),
                bounds = RectF(0f, 0f, 0f, 0f),
            )
        }

        val packedRoots = roots.map(::packNode)
        val placedRoots = packSiblings(packedRoots)

        val blobs = ArrayList<LaidOutBlob>()
        for (placed in placedRoots) {
            flatten(placed, parentWorldX = 0f, parentWorldY = 0f, out = blobs)
        }

        val laidOutEdges = buildEdges(blobs, edges)
        val bounds = computeBounds(blobs)
        return GraphScene(blobs = blobs, edges = laidOutEdges, bounds = bounds)
    }

    fun deformFluidBlob(
        blob: LaidOutBlob,
        timeSec: Float,
        maxAmplitude: Float = MAX_FLUID_AMPLITUDE,
    ): List<Point2D> {
        val n = blob.contour.size
        if (n == 0) return emptyList()
        val safeAmp = sanitizeAmplitude(maxAmplitude)
        if (safeAmp == 0f) return blob.contour

        val xs = FloatArray(n)
        val ys = FloatArray(n)
        val count = deformFluidBlobInto(blob, timeSec, safeAmp, xs, ys)
        return List(count) { i -> Point2D(xs[i], ys[i]) }
    }

    fun deformFluidBlobInto(
        blob: LaidOutBlob,
        timeSec: Float,
        maxAmplitude: Float = MAX_FLUID_AMPLITUDE,
        outXs: FloatArray,
        outYs: FloatArray,
    ): Int {
        val contour = blob.contour
        val count = minOf(contour.size, outXs.size, outYs.size)
        if (count == 0) return 0

        val safeAmp = sanitizeAmplitude(maxAmplitude)
        if (safeAmp == 0f) {
            for (i in 0 until count) {
                val pt = contour[i]
                outXs[i] = pt.x
                outYs[i] = pt.y
            }
            return count
        }

        val t = if (timeSec.isFinite()) timeSec else 0f
        val seed = blob.id.value.hashCode()
        val p1 = phaseFromSeed(seed, 1)
        val p2 = phaseFromSeed(seed, 2)
        val p3 = phaseFromSeed(seed, 3)

        val minDelta = -safeAmp * INWARD_AMPLITUDE_RATIO
        val deltaSpan = safeAmp - minDelta
        val cx = blob.center.x
        val cy = blob.center.y

        for (i in 0 until count) {
            val pt = contour[i]
            val dx = pt.x - cx
            val dy = pt.y - cy
            val dist = hypot(dx, dy)
            if (!dist.isFinite() || dist < MIN_DISTANCE_EPS) {
                outXs[i] = pt.x
                outYs[i] = pt.y
            } else {
                val theta = atan2(dy, dx)
                val harmonic =
                    0.50f * sin(2f * theta + 0.9f * t + p1) +
                        0.32f * sin(3f * theta - 0.65f * t + p2) +
                        0.18f * sin(5f * theta + 1.15f * t + p3)
                val normalized = ((harmonic + 1f) * 0.5f).coerceIn(0f, 1f)
                val delta = (minDelta + normalized * deltaSpan).coerceIn(minDelta, safeAmp)
                val scale = (dist + delta).coerceAtLeast(0f) / dist
                outXs[i] = cx + dx * scale
                outYs[i] = cy + dy * scale
            }
        }
        return count
    }

    fun computeEdgeControlPoint(start: Point2D, end: Point2D): Point2D {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val dist = hypot(dx, dy)
        val midX = (start.x + end.x) * 0.5f
        val midY = (start.y + end.y) * 0.5f
        if (!dist.isFinite() || dist < EDGE_MIN_LENGTH) {
            return Point2D(midX, midY)
        }
        val nx = -dy / dist
        val ny = dx / dist
        val minCurve = minOf(EDGE_CURVE_MIN, dist * EDGE_CURVE_SHORT_MIN_RATIO)
        val curveOffset = (dist * EDGE_CURVE_RATIO).coerceIn(minCurve, EDGE_CURVE_MAX)
        return Point2D(midX + nx * curveOffset, midY + ny * curveOffset)
    }

    fun intersectRayWithClosedContour(
        origin: Point2D,
        angleRad: Float,
        xs: FloatArray,
        ys: FloatArray,
        count: Int,
        fallbackRadius: Float,
    ): Point2D {
        val safeAngle = if (angleRad.isFinite()) angleRad else 0f
        val safeFallback = if (fallbackRadius.isFinite() && fallbackRadius >= 0f) fallbackRadius else 0f
        val dirX = cos(safeAngle)
        val dirY = sin(safeAngle)
        val n = minOf(count, xs.size, ys.size)
        if (n < 3) {
            return Point2D(origin.x + dirX * safeFallback, origin.y + dirY * safeFallback)
        }

        var bestT = -1f
        for (i in 0 until n) {
            val j = (i + 1) % n
            val ax = xs[i]
            val ay = ys[i]
            val ex = xs[j] - ax
            val ey = ys[j] - ay
            val denom = dirX * ey - dirY * ex
            if (abs(denom) <= RAY_PARALLEL_EPS) continue

            val rx = ax - origin.x
            val ry = ay - origin.y
            val t = (rx * ey - ry * ex) / denom
            val u = (rx * dirY - ry * dirX) / denom
            if (t > 0f && t.isFinite() && u >= -RAY_SEGMENT_EPS && u <= 1f + RAY_SEGMENT_EPS) {
                if (t > bestT) bestT = t
            }
        }

        val resolvedT = if (bestT > 0f) bestT else safeFallback
        return Point2D(origin.x + dirX * resolvedT, origin.y + dirY * resolvedT)
    }

    fun resolveEdgeMarginAnchors(
        source: LaidOutBlob,
        target: LaidOutBlob,
        sourceXs: FloatArray,
        sourceYs: FloatArray,
        sourceCount: Int,
        targetXs: FloatArray,
        targetYs: FloatArray,
        targetCount: Int,
        fanAngleOffsetRad: Float = 0f,
    ): EdgeMarginAnchors {
        val fanOffset = if (fanAngleOffsetRad.isFinite()) fanAngleOffsetRad else 0f
        val dx = target.center.x - source.center.x
        val dy = target.center.y - source.center.y
        val dist = hypot(dx, dy)

        val start: Point2D
        val rawEnd: Point2D
        if (isNestedPair(source, target, dist)) {
            val sourceIsOuter = source.radius > target.radius
            val outer = if (sourceIsOuter) source else target
            val inner = if (sourceIsOuter) target else source
            val outerXs = if (sourceIsOuter) sourceXs else targetXs
            val outerYs = if (sourceIsOuter) sourceYs else targetYs
            val outerCount = if (sourceIsOuter) sourceCount else targetCount
            val innerXs = if (sourceIsOuter) targetXs else sourceXs
            val innerYs = if (sourceIsOuter) targetYs else sourceYs
            val innerCount = if (sourceIsOuter) targetCount else sourceCount

            val phi = nestedRayAngle(outer, inner, dist)
            val rayAngle = phi + fanOffset
            val outerRim = intersectRayWithClosedContour(
                origin = outer.center,
                angleRad = rayAngle,
                xs = outerXs,
                ys = outerYs,
                count = outerCount,
                fallbackRadius = outer.radius,
            )
            val innerRim = intersectRayWithClosedContour(
                origin = inner.center,
                angleRad = rayAngle,
                xs = innerXs,
                ys = innerYs,
                count = innerCount,
                fallbackRadius = inner.radius,
            )
            start = if (sourceIsOuter) outerRim else innerRim
            rawEnd = if (sourceIsOuter) innerRim else outerRim
        } else {
            val theta = if (dist.isFinite() && dist >= MIN_DISTANCE_EPS) atan2(dy, dx) else COINCIDENT_NESTED_ANGLE_RAD
            start = intersectRayWithClosedContour(
                origin = source.center,
                angleRad = theta + fanOffset,
                xs = sourceXs,
                ys = sourceYs,
                count = sourceCount,
                fallbackRadius = source.radius,
            )
            rawEnd = intersectRayWithClosedContour(
                origin = target.center,
                angleRad = theta + PI.toFloat() - fanOffset * TARGET_FAN_DAMPING,
                xs = targetXs,
                ys = targetYs,
                count = targetCount,
                fallbackRadius = target.radius,
            )
        }

        val end = pullBackTip(start, rawEnd)
        val control = computeEdgeControlPoint(start, end)
        return EdgeMarginAnchors(start = start, control = control, end = end)
    }

    fun computeEdgeFanOffsets(
        edges: List<LaidOutEdge>,
        blobsById: Map<NoteId, LaidOutBlob>,
    ): FloatArray {
        val offsets = FloatArray(edges.size)
        if (edges.size < 2) return offsets

        val grouped = LinkedHashMap<NoteId, MutableList<IndexedEdgeAngle>>()
        for (i in edges.indices) {
            val edge = edges[i]
            if (edge.sourceId == edge.targetId) continue
            val source = blobsById[edge.sourceId] ?: continue
            val target = blobsById[edge.targetId] ?: continue
            val angle = baseOutgoingAngle(source, target)
            grouped.getOrPut(edge.sourceId) { ArrayList() }.add(IndexedEdgeAngle(i, angle))
        }

        for (group in grouped.values) {
            if (group.size < 2) continue
            group.sortWith(compareBy<IndexedEdgeAngle> { it.angle }.thenBy { it.edgeIndex })

            val clusters = ArrayList<MutableList<IndexedEdgeAngle>>()
            var current = ArrayList<IndexedEdgeAngle>()
            current.add(group[0])
            for (k in 1 until group.size) {
                val prev = group[k - 1]
                val next = group[k]
                if (next.angle - prev.angle <= FAN_CLUSTER_THRESHOLD_RAD) {
                    current.add(next)
                } else {
                    clusters.add(current)
                    current = ArrayList()
                    current.add(next)
                }
            }
            clusters.add(current)

            // Full-circle ring already covers 2π with no gap; skip fanning to avoid ±π crossover.
            if (clusters.size == 1 && (group.first().angle + TWO_PI) - group.last().angle <= FAN_CLUSTER_THRESHOLD_RAD) {
                continue
            }

            if (clusters.size >= 2) {
                val first = clusters.first()
                val last = clusters.last()
                if (circularAngleDistance(last.last().angle, first.first().angle) <= FAN_CLUSTER_THRESHOLD_RAD) {
                    val merged = ArrayList<IndexedEdgeAngle>(last.size + first.size)
                    merged.addAll(last)
                    merged.addAll(first)
                    clusters[0] = merged
                    clusters.removeAt(clusters.lastIndex)
                }
            }

            for (cluster in clusters) {
                if (cluster.size < 2) continue
                val half = (cluster.size - 1) * 0.5f
                val step = minOf(FAN_STEP_RAD, FAN_MAX_OFFSET_RAD / half)
                for (k in cluster.indices) {
                    offsets[cluster[k].edgeIndex] = ((k - half) * step).coerceIn(-FAN_MAX_OFFSET_RAD, FAN_MAX_OFFSET_RAD)
                }
            }
        }
        return offsets
    }

    private fun isNestedPair(source: LaidOutBlob, target: LaidOutBlob, dist: Float): Boolean =
        source.radius != target.radius &&
            dist.isFinite() &&
            dist < abs(source.radius - target.radius) + NESTED_MARGIN

    private fun nestedRayAngle(outer: LaidOutBlob, inner: LaidOutBlob, dist: Float): Float =
        if (dist.isFinite() && dist >= COINCIDENT_CENTER_THRESHOLD) {
            atan2(inner.center.y - outer.center.y, inner.center.x - outer.center.x)
        } else {
            COINCIDENT_NESTED_ANGLE_RAD
        }

    private fun baseOutgoingAngle(source: LaidOutBlob, target: LaidOutBlob): Float {
        val dx = target.center.x - source.center.x
        val dy = target.center.y - source.center.y
        val dist = hypot(dx, dy)
        return if (isNestedPair(source, target, dist)) {
            val outer = if (source.radius > target.radius) source else target
            val inner = if (source.radius > target.radius) target else source
            nestedRayAngle(outer, inner, dist)
        } else if (dist.isFinite() && dist >= MIN_DISTANCE_EPS) {
            atan2(dy, dx)
        } else {
            COINCIDENT_NESTED_ANGLE_RAD
        }
    }

    private fun pullBackTip(start: Point2D, rawEnd: Point2D): Point2D {
        val spanX = start.x - rawEnd.x
        val spanY = start.y - rawEnd.y
        val span = hypot(spanX, spanY)
        if (!span.isFinite() || span < EDGE_MIN_LENGTH) return rawEnd
        val pullback = minOf(TIP_PULLBACK, span * TIP_PULLBACK_MAX_SPAN_RATIO)
        return Point2D(
            x = rawEnd.x + (spanX / span) * pullback,
            y = rawEnd.y + (spanY / span) * pullback,
        )
    }

    private fun circularAngleDistance(a: Float, b: Float): Float =
        abs(atan2(sin(a - b), cos(a - b)))

    private fun sanitizeAmplitude(maxAmplitude: Float): Float =
        if (maxAmplitude.isFinite() && maxAmplitude > 0f) {
            maxAmplitude.coerceIn(0f, MAX_FLUID_AMPLITUDE)
        } else {
            0f
        }

    private fun packNode(node: LayoutTreeNode): PackedNode {
        if (node.children.isEmpty()) {
            val packingRadius = GraphHitTester.badgeExtentRadius(
                title = node.title,
                isContainer = false,
                isCollapsed = node.isCollapsed,
                hiddenChildCount = node.hiddenChildCount,
                blobRadius = LEAF_RADIUS,
            )
            return PackedNode(
                treeNode = node,
                radius = LEAF_RADIUS,
                packingRadius = packingRadius,
                isContainer = false,
                localContour = buildLeafContour(LEAF_RADIUS),
                placedChildren = emptyList(),
            )
        }

        val packedChildren = node.children.map(::packNode)
        val placedChildren = packSiblings(packedChildren)
        val maxChildReach = placedChildren.maxOf { hypot(it.localX, it.localY) + it.node.packingRadius }
        val radius = maxChildReach + BLOB_PADDING
        val contour = buildContainerContour(
            seed = node.id.value.hashCode(),
            placedChildren = placedChildren,
            maxChildReach = maxChildReach,
            radius = radius,
        )

        return PackedNode(
            treeNode = node,
            radius = radius,
            packingRadius = radius,
            isContainer = true,
            localContour = contour,
            placedChildren = placedChildren,
        )
    }

    private fun packSiblings(items: List<PackedNode>): List<PlacedNode> {
        val count = items.size
        if (count == 0) return emptyList()
        if (count == 1) return listOf(PlacedNode(items[0], 0f, 0f))

        val xs = FloatArray(count)
        val ys = FloatArray(count)
        for (i in 1 until count) {
            val angle = i * GOLDEN_ANGLE
            val dist = (items[0].packingRadius + items[i].packingRadius + SIBLING_GAP) * 0.65f * sqrt(i.toFloat())
            xs[i] = cos(angle) * dist
            ys[i] = sin(angle) * dist
        }

        for (iter in 0 until MAX_SEPARATION_ITERATIONS) {
            var moved = false
            for (i in 0 until count) {
                for (j in i + 1 until count) {
                    val minDist = items[i].packingRadius + items[j].packingRadius + SIBLING_GAP
                    val dx = xs[j] - xs[i]
                    val dy = ys[j] - ys[i]
                    val dist = hypot(dx, dy)
                    if (dist < minDist) {
                        val nx: Float
                        val ny: Float
                        if (dist < MIN_DISTANCE_EPS) {
                            val fallbackAngle = (i + j + 1) * GOLDEN_ANGLE
                            nx = cos(fallbackAngle)
                            ny = sin(fallbackAngle)
                        } else {
                            nx = dx / dist
                            ny = dy / dist
                        }
                        val push = (minDist - dist) * 0.5f + SEPARATION_EPS
                        xs[i] -= nx * push
                        ys[i] -= ny * push
                        xs[j] += nx * push
                        ys[j] += ny * push
                        moved = true
                    }
                }
            }
            if (!moved) break
        }

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (i in 0 until count) {
            val r = items[i].packingRadius
            if (xs[i] - r < minX) minX = xs[i] - r
            if (xs[i] + r > maxX) maxX = xs[i] + r
            if (ys[i] - r < minY) minY = ys[i] - r
            if (ys[i] + r > maxY) maxY = ys[i] + r
        }
        val offsetX = (minX + maxX) * 0.5f
        val offsetY = (minY + maxY) * 0.5f

        return List(count) { i ->
            PlacedNode(items[i], xs[i] - offsetX, ys[i] - offsetY)
        }
    }

    private fun buildLeafContour(radius: Float): List<Point2D> {
        val baseRadius = (radius - MAX_FLUID_AMPLITUDE).coerceAtLeast(radius * 0.5f)
        return List(LEAF_CONTOUR_VERTICES) { i ->
            val theta = TWO_PI * i / LEAF_CONTOUR_VERTICES
            Point2D(cos(theta) * baseRadius, sin(theta) * baseRadius)
        }
    }

    private fun buildContainerContour(
        seed: Int,
        placedChildren: List<PlacedNode>,
        maxChildReach: Float,
        radius: Float,
    ): List<Point2D> {
        val minR = maxChildReach + BLOB_PADDING * BASE_CONTOUR_MIN_PADDING_RATIO
        val maxR = (radius - MAX_FLUID_AMPLITUDE).coerceAtLeast(minR)
        val p1 = phaseFromSeed(seed, 1)
        val p2 = phaseFromSeed(seed, 2)

        val anchors = List(BASE_ANCHOR_COUNT) { k ->
            val theta = TWO_PI * k / BASE_ANCHOR_COUNT
            val ux = cos(theta)
            val uy = sin(theta)
            val directionalExtent = placedChildren.maxOf { child ->
                child.localX * ux + child.localY * uy + child.node.packingRadius
            }
            val ripple = ORGANIC_RIPPLE_AMPLITUDE * (
                0.65f * sin(2f * theta + p1) + 0.35f * sin(3f * theta + p2)
            )
            val r = (directionalExtent + BLOB_PADDING * BASE_CONTOUR_TARGET_PADDING_RATIO + ripple)
                .coerceIn(minR, maxR)
            Point2D(ux * r, uy * r)
        }

        return chaikinClosed(anchors, CHAIKIN_ROUNDS).map { pt ->
            clampRadialDistance(pt, minR, maxR)
        }
    }

    private fun chaikinClosed(points: List<Point2D>, rounds: Int): List<Point2D> {
        var current = points
        repeat(rounds) {
            val next = ArrayList<Point2D>(current.size * 2)
            val n = current.size
            for (i in 0 until n) {
                val a = current[i]
                val b = current[(i + 1) % n]
                next.add(Point2D(0.75f * a.x + 0.25f * b.x, 0.75f * a.y + 0.25f * b.y))
                next.add(Point2D(0.25f * a.x + 0.75f * b.x, 0.25f * a.y + 0.75f * b.y))
            }
            current = next
        }
        return current
    }

    private fun clampRadialDistance(pt: Point2D, minR: Float, maxR: Float): Point2D {
        val dist = hypot(pt.x, pt.y)
        if (!dist.isFinite() || dist < MIN_DISTANCE_EPS) return Point2D(minR, 0f)
        val clamped = dist.coerceIn(minR, maxR)
        if (clamped == dist) return pt
        val scale = clamped / dist
        return Point2D(pt.x * scale, pt.y * scale)
    }

    private fun flatten(
        placed: PlacedNode,
        parentWorldX: Float,
        parentWorldY: Float,
        out: MutableList<LaidOutBlob>,
    ) {
        val worldX = parentWorldX + placed.localX
        val worldY = parentWorldY + placed.localY
        val packed = placed.node
        val tree = packed.treeNode

        out.add(
            LaidOutBlob(
                id = tree.id,
                title = tree.title,
                depth = tree.depth,
                center = Point2D(worldX, worldY),
                radius = packed.radius,
                isContainer = packed.isContainer,
                isCollapsed = tree.isCollapsed,
                hiddenChildCount = tree.hiddenChildCount,
                contour = packed.localContour.map { pt -> Point2D(worldX + pt.x, worldY + pt.y) },
            ),
        )

        for (child in packed.placedChildren) {
            flatten(child, parentWorldX = worldX, parentWorldY = worldY, out = out)
        }
    }

    private fun buildEdges(blobs: List<LaidOutBlob>, edges: List<ProjectedEdge>): List<LaidOutEdge> {
        if (edges.isEmpty()) return emptyList()
        val blobsById = blobs.associateBy { it.id }
        val result = ArrayList<LaidOutEdge>(edges.size)

        for (edge in edges) {
            if (edge.sourceId == edge.targetId) continue
            val source = blobsById[edge.sourceId] ?: continue
            val target = blobsById[edge.targetId] ?: continue

            result.add(
                LaidOutEdge(
                    sourceId = edge.sourceId,
                    targetId = edge.targetId,
                    start = source.center,
                    control = computeEdgeControlPoint(source.center, target.center),
                    end = target.center,
                    linkCount = edge.linkCount,
                ),
            )
        }
        return result
    }

    private fun computeBounds(blobs: List<LaidOutBlob>): RectF {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (blob in blobs) {
            val left = blob.center.x - blob.radius
            val top = blob.center.y - blob.radius
            val right = blob.center.x + blob.radius
            val bottom = blob.center.y + blob.radius
            if (left < minX) minX = left
            if (top < minY) minY = top
            if (right > maxX) maxX = right
            if (bottom > maxY) maxY = bottom
        }
        return RectF(left = minX, top = minY, right = maxX, bottom = maxY)
    }

    private fun phaseFromSeed(seed: Int, channel: Int): Float {
        val mixed = (seed * 31 + channel * 1_103_515_245) and 0x7FFF_FFFF
        return (mixed % 3600) / 3600f * TWO_PI
    }
}

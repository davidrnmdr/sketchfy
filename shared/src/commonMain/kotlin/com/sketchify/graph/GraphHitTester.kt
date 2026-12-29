package com.sketchify.graph

import com.sketchify.domain.model.NoteId
import com.sketchify.ink.geometry.RectF
import kotlin.math.hypot

data class GraphCamera(
    val panX: Float = 0f,
    val panY: Float = 0f,
    val zoom: Float = 1f,
)

sealed interface GraphHit {
    data class OpenNote(val noteId: NoteId) : GraphHit
    data class ToggleCollapse(val noteId: NoteId) : GraphHit
    data object None : GraphHit
}

object GraphHitTester {

    const val MIN_ZOOM = 0.15f
    const val MAX_ZOOM = 3.0f
    const val DEFAULT_FIT_PADDING_PX = 48f

    private const val HEADER_BADGE_HEIGHT = 24f
    private const val LEAF_TITLE_HEIGHT = 20f
    private const val LEAF_TITLE_GAP = 6f
    private const val BADGE_GAP = 6f
    private const val COLLAPSE_BADGE_WIDTH = 28f
    private const val COLLAPSE_COUNT_BADGE_WIDTH = 38f
    private const val CHAR_WIDTH = 7.5f
    private const val TITLE_HORIZONTAL_PADDING = 20f
    private const val MIN_TITLE_WIDTH = 56f
    private const val MAX_TITLE_WIDTH = 124f

    fun hasCollapseControl(blob: LaidOutBlob): Boolean = blob.isContainer || blob.isCollapsed

    fun collapseBadgeRect(blob: LaidOutBlob): RectF? {
        if (!hasCollapseControl(blob)) return null
        val titleWidth = estimateTitleWidth(blob.title)
        val collapseWidth = collapseWidthFor(blob)
        val totalWidth = titleWidth + BADGE_GAP + collapseWidth
        val groupLeft = blob.center.x - totalWidth * 0.5f
        val left = groupLeft + titleWidth + BADGE_GAP
        val rimY = blob.center.y - blob.radius
        val halfHeight = HEADER_BADGE_HEIGHT * 0.5f
        return RectF(
            left = left,
            top = rimY - halfHeight,
            right = left + collapseWidth,
            bottom = rimY + halfHeight,
        )
    }

    fun titleBadgeRect(blob: LaidOutBlob): RectF {
        val titleWidth = estimateTitleWidth(blob.title)
        if (hasCollapseControl(blob)) {
            val collapseWidth = collapseWidthFor(blob)
            val totalWidth = titleWidth + BADGE_GAP + collapseWidth
            val left = blob.center.x - totalWidth * 0.5f
            val rimY = blob.center.y - blob.radius
            val halfHeight = HEADER_BADGE_HEIGHT * 0.5f
            return RectF(
                left = left,
                top = rimY - halfHeight,
                right = left + titleWidth,
                bottom = rimY + halfHeight,
            )
        }

        val left = blob.center.x - titleWidth * 0.5f
        val top = blob.center.y + blob.radius + LEAF_TITLE_GAP
        return RectF(
            left = left,
            top = top,
            right = left + titleWidth,
            bottom = top + LEAF_TITLE_HEIGHT,
        )
    }

    fun screenToWorld(
        screenPoint: Point2D,
        camera: GraphCamera,
        viewportWidth: Float,
        viewportHeight: Float,
    ): Point2D {
        val safeZoom = sanitizeZoom(camera.zoom)
        return Point2D(
            x = (screenPoint.x - viewportWidth * 0.5f - camera.panX) / safeZoom,
            y = (screenPoint.y - viewportHeight * 0.5f - camera.panY) / safeZoom,
        )
    }

    fun worldToScreen(
        worldPoint: Point2D,
        camera: GraphCamera,
        viewportWidth: Float,
        viewportHeight: Float,
    ): Point2D {
        val safeZoom = sanitizeZoom(camera.zoom)
        return Point2D(
            x = worldPoint.x * safeZoom + camera.panX + viewportWidth * 0.5f,
            y = worldPoint.y * safeZoom + camera.panY + viewportHeight * 0.5f,
        )
    }

    fun zoomAt(
        camera: GraphCamera,
        screenAnchor: Point2D,
        viewportWidth: Float,
        viewportHeight: Float,
        zoomFactor: Float,
    ): GraphCamera {
        if (!zoomFactor.isFinite() || zoomFactor <= 0f) return camera
        val currentZoom = sanitizeZoom(camera.zoom)
        val worldAnchor = screenToWorld(screenAnchor, camera, viewportWidth, viewportHeight)
        val newZoom = (currentZoom * zoomFactor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val newPanX = screenAnchor.x - viewportWidth * 0.5f - worldAnchor.x * newZoom
        val newPanY = screenAnchor.y - viewportHeight * 0.5f - worldAnchor.y * newZoom
        if (!newPanX.isFinite() || !newPanY.isFinite()) return camera
        return GraphCamera(panX = newPanX, panY = newPanY, zoom = newZoom)
    }

    fun hitTest(scene: GraphScene, worldPoint: Point2D): GraphHit {
        if (scene.blobs.isEmpty() || !worldPoint.x.isFinite() || !worldPoint.y.isFinite()) {
            return GraphHit.None
        }

        val ordered = scene.blobs.sortedByDescending { it.depth }

        for (blob in ordered) {
            val collapseRect = collapseBadgeRect(blob)
            if (collapseRect != null && collapseRect.contains(worldPoint.x, worldPoint.y)) {
                return GraphHit.ToggleCollapse(blob.id)
            }
        }

        for (blob in ordered) {
            if (titleBadgeRect(blob).contains(worldPoint.x, worldPoint.y)) {
                return GraphHit.OpenNote(blob.id)
            }
        }

        for (blob in ordered) {
            if (!blob.isContainer && isInsideBlobCircle(worldPoint, blob)) {
                return GraphHit.OpenNote(blob.id)
            }
        }

        for (blob in ordered) {
            if (blob.isContainer && isInsideBlobCircle(worldPoint, blob)) {
                return GraphHit.OpenNote(blob.id)
            }
        }

        return GraphHit.None
    }

    fun hitTestNodeForHover(scene: GraphScene, worldPoint: Point2D): NoteId? =
        when (val hit = hitTest(scene, worldPoint)) {
            is GraphHit.OpenNote -> hit.noteId
            is GraphHit.ToggleCollapse -> hit.noteId
            GraphHit.None -> null
        }

    fun fitCamera(
        scene: GraphScene,
        viewportWidth: Float,
        viewportHeight: Float,
        paddingPx: Float = DEFAULT_FIT_PADDING_PX,
        topPaddingPx: Float = paddingPx,
    ): GraphCamera {
        val defaultCamera = GraphCamera()
        if (scene.blobs.isEmpty()) return defaultCamera
        if (!viewportWidth.isFinite() || !viewportHeight.isFinite() ||
            viewportWidth <= 0f || viewportHeight <= 0f
        ) {
            return defaultCamera
        }

        val b = scene.bounds
        if (!b.left.isFinite() || !b.top.isFinite() || !b.right.isFinite() || !b.bottom.isFinite()) {
            return defaultCamera
        }

        var minX = b.left
        var minY = b.top
        var maxX = b.right
        var maxY = b.bottom

        for (blob in scene.blobs) {
            val titleRect = titleBadgeRect(blob)
            if (titleRect.left < minX) minX = titleRect.left
            if (titleRect.top < minY) minY = titleRect.top
            if (titleRect.right > maxX) maxX = titleRect.right
            if (titleRect.bottom > maxY) maxY = titleRect.bottom

            val collapseRect = collapseBadgeRect(blob)
            if (collapseRect != null) {
                if (collapseRect.left < minX) minX = collapseRect.left
                if (collapseRect.top < minY) minY = collapseRect.top
                if (collapseRect.right > maxX) maxX = collapseRect.right
                if (collapseRect.bottom > maxY) maxY = collapseRect.bottom
            }
        }

        if (!minX.isFinite() || !minY.isFinite() || !maxX.isFinite() || !maxY.isFinite()) {
            return defaultCamera
        }

        val safePadding = if (paddingPx.isFinite() && paddingPx >= 0f) paddingPx else 0f
        val safeTopPadding = if (topPaddingPx.isFinite() && topPaddingPx >= 0f) topPaddingPx else safePadding
        val availableWidth = (viewportWidth - 2f * safePadding).coerceAtLeast(1f)
        val availableHeight = (viewportHeight - safeTopPadding - safePadding).coerceAtLeast(1f)
        val contentWidth = (maxX - minX).coerceAtLeast(1f)
        val contentHeight = (maxY - minY).coerceAtLeast(1f)

        val rawZoom = minOf(availableWidth / contentWidth, availableHeight / contentHeight)
        if (!rawZoom.isFinite()) return defaultCamera
        val zoom = rawZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

        val centerX = (minX + maxX) * 0.5f
        val centerY = (minY + maxY) * 0.5f
        val panX = -centerX * zoom
        val panY = -centerY * zoom + (safeTopPadding - safePadding) * 0.5f

        if (!panX.isFinite() || !panY.isFinite()) return defaultCamera
        return GraphCamera(panX = panX, panY = panY, zoom = zoom)
    }

    internal fun badgeExtentRadius(
        title: String,
        isContainer: Boolean,
        isCollapsed: Boolean,
        hiddenChildCount: Int,
        blobRadius: Float,
    ): Float {
        if (isContainer) return blobRadius
        val titleWidth = estimateTitleWidth(title)
        return if (isCollapsed) {
            val collapseWidth = collapseWidthFor(isCollapsed = true, hiddenChildCount = hiddenChildCount)
            val halfWidth = (titleWidth + BADGE_GAP + collapseWidth) * 0.5f
            val topReach = blobRadius + HEADER_BADGE_HEIGHT * 0.5f
            maxOf(blobRadius, hypot(halfWidth, topReach))
        } else {
            val halfWidth = titleWidth * 0.5f
            val bottomReach = blobRadius + LEAF_TITLE_GAP + LEAF_TITLE_HEIGHT
            maxOf(blobRadius, hypot(halfWidth, bottomReach))
        }
    }

    private fun estimateTitleWidth(title: String): Float {
        val charCount = title.ifBlank { "Untitled" }.trim().length.coerceAtLeast(1)
        return (charCount * CHAR_WIDTH + TITLE_HORIZONTAL_PADDING)
            .coerceIn(MIN_TITLE_WIDTH, MAX_TITLE_WIDTH)
    }

    private fun collapseWidthFor(blob: LaidOutBlob): Float =
        collapseWidthFor(isCollapsed = blob.isCollapsed, hiddenChildCount = blob.hiddenChildCount)

    private fun collapseWidthFor(isCollapsed: Boolean, hiddenChildCount: Int): Float =
        if (isCollapsed && hiddenChildCount > 0) {
            COLLAPSE_COUNT_BADGE_WIDTH
        } else {
            COLLAPSE_BADGE_WIDTH
        }

    private fun sanitizeZoom(zoom: Float): Float =
        if (zoom.isFinite() && zoom > 0f) zoom else 1f

    private fun isInsideBlobCircle(worldPoint: Point2D, blob: LaidOutBlob): Boolean {
        val dx = worldPoint.x - blob.center.x
        val dy = worldPoint.y - blob.center.y
        return dx * dx + dy * dy <= blob.radius * blob.radius
    }
}

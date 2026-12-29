package com.sketchify.graph

import com.sketchify.domain.model.NoteId
import com.sketchify.ink.geometry.RectF

enum class GraphMode {
    GLOBAL,
    LOCAL,
}

data class Point2D(
    val x: Float,
    val y: Float,
)

data class RawNoteEdge(
    val sourceId: NoteId,
    val targetId: NoteId,
)

data class ProjectedEdge(
    val sourceId: NoteId,
    val targetId: NoteId,
    val linkCount: Int,
)

data class LayoutTreeNode(
    val id: NoteId,
    val title: String,
    val depth: Int,
    val isCollapsed: Boolean,
    val hiddenChildCount: Int,
    val children: List<LayoutTreeNode>,
)

data class LaidOutBlob(
    val id: NoteId,
    val title: String,
    val depth: Int,
    val center: Point2D,
    val radius: Float,
    val isContainer: Boolean,
    val isCollapsed: Boolean,
    val hiddenChildCount: Int,
    val contour: List<Point2D>,
)

data class LaidOutEdge(
    val sourceId: NoteId,
    val targetId: NoteId,
    val start: Point2D,
    val control: Point2D,
    val end: Point2D,
    val linkCount: Int,
)

data class EdgeMarginAnchors(
    val start: Point2D,
    val control: Point2D,
    val end: Point2D,
)

data class GraphScene(
    val blobs: List<LaidOutBlob>,
    val edges: List<LaidOutEdge>,
    val bounds: RectF,
)

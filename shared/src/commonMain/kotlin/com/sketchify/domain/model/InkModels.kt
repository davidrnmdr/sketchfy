package com.sketchify.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class PaperBackground {
    BLANK,
    RULED,
    GRID,
    DOT,
}

@Serializable
enum class StrokeTool {
    PEN,
    HIGHLIGHTER,
}

@Serializable
data class InkCanvasData(
    val canvasId: CanvasId,
    val logicalWidth: Float = 1000f,
    val logicalHeight: Float = 700f,
    val background: PaperBackground = PaperBackground.GRID,
    val strokes: List<Stroke>,
    val updatedAtEpochMs: Long,
)

@Serializable
data class Stroke(
    val id: StrokeId,
    val tool: StrokeTool,
    val colorArgb: Int,
    val baseWidth: Float,
    val points: List<StrokePoint>,
    val colorRole: InkColorRole? = null,
)

@Serializable
data class StrokePoint(
    val x: Float,
    val y: Float,
    val pressure: Float,
    val timeOffsetMs: Int,
)

enum class StylusAction {
    DOWN,
    MOVE,
    UP,
    CANCEL,
}

data class StylusSample(
    val xPx: Float,
    val yPx: Float,
    val pressure: Float,
    val isBarrelPressed: Boolean,
    val isEraserTip: Boolean,
    val action: StylusAction,
    val timestampUs: Long,
)

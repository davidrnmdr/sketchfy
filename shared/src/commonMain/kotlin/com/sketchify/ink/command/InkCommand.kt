package com.sketchify.ink.command

import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.ink.tools.translateStrokes

sealed interface InkCommand {
    fun apply(canvas: InkCanvasData): InkCanvasData
    fun revert(canvas: InkCanvasData): InkCanvasData
}

data class AddStroke(
    val stroke: Stroke,
    val previousLogicalHeight: Float? = null,
    val newLogicalHeight: Float? = null,
) : InkCommand {
    override fun apply(canvas: InkCanvasData): InkCanvasData = canvas.copy(
        strokes = canvas.strokes + stroke,
        logicalHeight = newLogicalHeight ?: canvas.logicalHeight,
    )

    override fun revert(canvas: InkCanvasData): InkCanvasData = canvas.copy(
        strokes = canvas.strokes.filterNot { it.id == stroke.id },
        logicalHeight = previousLogicalHeight ?: canvas.logicalHeight,
    )
}

data class RemoveStrokes(
    val removed: List<Stroke>,
) : InkCommand {
    override fun apply(canvas: InkCanvasData): InkCanvasData {
        if (removed.isEmpty()) return canvas
        val removedIds = removed.mapTo(HashSet(removed.size)) { it.id }
        return canvas.copy(strokes = canvas.strokes.filterNot { it.id in removedIds })
    }

    override fun revert(canvas: InkCanvasData): InkCanvasData {
        if (removed.isEmpty()) return canvas
        return canvas.copy(strokes = canvas.strokes + removed)
    }
}

data class ReplaceStrokes(
    val removed: List<Stroke>,
    val added: List<Stroke>,
) : InkCommand {
    override fun apply(canvas: InkCanvasData): InkCanvasData {
        val removedIds = removed.mapTo(HashSet(removed.size)) { it.id }
        return canvas.copy(strokes = canvas.strokes.filterNot { it.id in removedIds } + added)
    }

    override fun revert(canvas: InkCanvasData): InkCanvasData {
        val addedIds = added.mapTo(HashSet(added.size)) { it.id }
        return canvas.copy(strokes = canvas.strokes.filterNot { it.id in addedIds } + removed)
    }
}

data class MoveStrokes(
    val strokeIds: Set<StrokeId>,
    val dx: Float,
    val dy: Float,
) : InkCommand {
    override fun apply(canvas: InkCanvasData): InkCanvasData =
        canvas.copy(strokes = translateStrokes(canvas.strokes, strokeIds, dx, dy))

    override fun revert(canvas: InkCanvasData): InkCanvasData =
        canvas.copy(strokes = translateStrokes(canvas.strokes, strokeIds, -dx, -dy))
}

data class ShiftVerticalSpace(
    val affectedIds: Set<StrokeId>,
    val deltaY: Float,
    val previousLogicalHeight: Float,
    val newLogicalHeight: Float,
) : InkCommand {
    override fun apply(canvas: InkCanvasData): InkCanvasData = canvas.copy(
        strokes = translateStrokes(canvas.strokes, affectedIds, 0f, deltaY),
        logicalHeight = newLogicalHeight,
    )

    override fun revert(canvas: InkCanvasData): InkCanvasData = canvas.copy(
        strokes = translateStrokes(canvas.strokes, affectedIds, 0f, -deltaY),
        logicalHeight = previousLogicalHeight,
    )
}

data class ChangeBackground(
    val previous: PaperBackground,
    val next: PaperBackground,
) : InkCommand {
    override fun apply(canvas: InkCanvasData): InkCanvasData = canvas.copy(background = next)

    override fun revert(canvas: InkCanvasData): InkCanvasData = canvas.copy(background = previous)
}

data class ExtendHeight(
    val previousLogicalHeight: Float,
    val newLogicalHeight: Float,
) : InkCommand {
    override fun apply(canvas: InkCanvasData): InkCanvasData =
        canvas.copy(logicalHeight = newLogicalHeight)

    override fun revert(canvas: InkCanvasData): InkCanvasData =
        canvas.copy(logicalHeight = previousLogicalHeight)
}

class InkHistoryStack(
    private val maxEntries: Int = 100,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive, was $maxEntries" }
    }

    private val undoStack = ArrayDeque<InkCommand>()
    private val redoStack = ArrayDeque<InkCommand>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun push(command: InkCommand) {
        undoStack.addLast(command)
        while (undoStack.size > maxEntries) {
            undoStack.removeFirst()
        }
        redoStack.clear()
    }

    fun undo(): InkCommand? {
        val command = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(command)
        return command
    }

    fun redo(): InkCommand? {
        val command = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(command)
        return command
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}

package com.sketchify.ink

import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.InkColorRole
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample
import com.sketchify.ink.command.ChangeBackground
import com.sketchify.ink.command.ExtendHeight
import com.sketchify.ink.command.InkCommand
import com.sketchify.ink.command.InkHistoryStack
import com.sketchify.ink.command.RemoveStrokes
import com.sketchify.ink.tools.ActiveToolKind
import com.sketchify.ink.tools.AreaEraserTool
import com.sketchify.ink.tools.BarrelAction
import com.sketchify.ink.tools.HighlighterTool
import com.sketchify.ink.tools.InkTool
import com.sketchify.ink.tools.InkToolContext
import com.sketchify.ink.tools.LassoTool
import com.sketchify.ink.tools.MIN_CANVAS_HEIGHT
import com.sketchify.ink.tools.PenTool
import com.sketchify.ink.tools.StrokeEraserTool
import com.sketchify.ink.tools.VerticalSpaceTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

const val DEFAULT_PEN_COLOR_ARGB: Int = 0xFFCDD6F4.toInt()
const val DEFAULT_PEN_BASE_WIDTH: Float = 2.4f
const val DEFAULT_SMOOTHING: Float = 0.0f
const val DEFAULT_HIGHLIGHTER_COLOR_ARGB: Int = 0xFFF9E2AF.toInt()
const val DEFAULT_HIGHLIGHTER_BASE_WIDTH: Float = 18f
const val DEFAULT_ERASER_RADIUS: Float = 12f
const val AUTO_GROWTH_THRESHOLD: Float = 120f
const val AUTO_GROWTH_STEP: Float = 350f

data class InkEngineState(
    val canvas: InkCanvasData,
    val activeStroke: Stroke? = null,
    val lassoPolygon: List<Pair<Float, Float>> = emptyList(),
    val selectedStrokeIds: Set<StrokeId> = emptySet(),
    val verticalDividerY: Float? = null,
    val activeTool: ActiveToolKind = ActiveToolKind.PEN,
    val penColorArgb: Int = DEFAULT_PEN_COLOR_ARGB,
    val penBaseWidth: Float = DEFAULT_PEN_BASE_WIDTH,
    val highlighterColorArgb: Int = DEFAULT_HIGHLIGHTER_COLOR_ARGB,
    val smoothing: Float = DEFAULT_SMOOTHING,
    val barrelAction: BarrelAction = BarrelAction.STROKE_ERASER,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val penColorRole: InkColorRole? = InkColorRole.TEXT,
    val highlighterColorRole: InkColorRole? = InkColorRole.WARNING,
)

class InkEngine(
    initial: InkCanvasData,
    private val onCommit: (InkCanvasData) -> Unit,
    private val onPanDelta: (Float, Float) -> Unit = { _, _ -> },
    private val clockMs: (() -> Long)? = null,
    private val newStrokeId: () -> StrokeId = StrokeId::new,
    maxHistoryEntries: Int = 100,
) {
    private val history = InkHistoryStack(maxEntries = maxHistoryEntries)
    private val _state = MutableStateFlow(InkEngineState(canvas = initial))
    val state: StateFlow<InkEngineState> = _state.asStateFlow()

    private var highlighterBaseWidth: Float = DEFAULT_HIGHLIGHTER_BASE_WIDTH
    private var eraserRadius: Float = DEFAULT_ERASER_RADIUS

    private val strokeEraserTool = StrokeEraserTool()
    private val tools: Map<ActiveToolKind, InkTool> = mapOf(
        ActiveToolKind.PEN to PenTool(),
        ActiveToolKind.HIGHLIGHTER to HighlighterTool(),
        ActiveToolKind.STROKE_ERASER to strokeEraserTool,
        ActiveToolKind.AREA_ERASER to AreaEraserTool(),
        ActiveToolKind.LASSO to LassoTool(),
        ActiveToolKind.VERTICAL_SPACE to VerticalSpaceTool(),
    )

    private var overrideTool: InkTool? = null
    private var isPanning: Boolean = false
    private var lastPanX: Float = 0f
    private var lastPanY: Float = 0f
    private var inBatch: Boolean = false

    private val toolContext = object : InkToolContext {
        override val canvas: InkCanvasData get() = _state.value.canvas
        override val penColorArgb: Int get() = _state.value.penColorArgb
        override val penColorRole: InkColorRole? get() = _state.value.penColorRole
        override val penBaseWidth: Float get() = _state.value.penBaseWidth
        override val highlighterColorArgb: Int get() = _state.value.highlighterColorArgb
        override val highlighterColorRole: InkColorRole? get() = _state.value.highlighterColorRole
        override val highlighterBaseWidth: Float get() = this@InkEngine.highlighterBaseWidth
        override val smoothing: Float get() = _state.value.smoothing
        override val eraserRadius: Float get() = this@InkEngine.eraserRadius
        override val selectedStrokeIds: Set<StrokeId> get() = _state.value.selectedStrokeIds
        override val deferPreviewPublish: Boolean get() = inBatch

        override fun nextStrokeId(): StrokeId = newStrokeId()

        override fun setLiveCanvas(canvas: InkCanvasData) {
            _state.update { it.copy(canvas = canvas) }
        }

        override fun setActiveStroke(stroke: Stroke?) {
            _state.update { it.copy(activeStroke = stroke) }
        }

        override fun setLassoPolygon(polygon: List<Pair<Float, Float>>) {
            _state.update { it.copy(lassoPolygon = polygon) }
        }

        override fun setSelectedStrokeIds(ids: Set<StrokeId>) {
            _state.update { it.copy(selectedStrokeIds = ids) }
        }

        override fun setVerticalDividerY(y: Float?) {
            _state.update { it.copy(verticalDividerY = y) }
        }

        override fun commit(command: InkCommand, baseCanvas: InkCanvasData) {
            commitCommand(command, baseCanvas)
        }
    }

    fun onStylusSamples(
        samples: List<StylusSample>,
        toCanvasCoords: (Float, Float) -> Pair<Float, Float>,
    ) {
        if (samples.isEmpty()) return
        inBatch = true
        try {
            for (sample in samples) {
                handleSample(sample, toCanvasCoords)
            }
        } finally {
            inBatch = false
            (overrideTool ?: activeToolStrategy()).flushPreview(toolContext)
        }
    }

    fun undo() {
        cancelActiveGesture()
        val command = history.undo() ?: return
        applySnapshot(command.revert(_state.value.canvas))
    }

    fun redo() {
        cancelActiveGesture()
        val command = history.redo() ?: return
        applySnapshot(command.apply(_state.value.canvas))
    }

    fun setTool(tool: ActiveToolKind) {
        cancelActiveGesture()
        if (_state.value.activeTool == tool) return
        _state.update { current ->
            current.copy(
                activeTool = tool,
                selectedStrokeIds = if (tool == ActiveToolKind.LASSO) current.selectedStrokeIds else emptySet(),
                lassoPolygon = emptyList(),
            )
        }
    }

    fun setPenColor(colorArgb: Int) {
        _state.update { it.copy(penColorArgb = colorArgb, penColorRole = null) }
    }

    fun setPenColorRole(role: InkColorRole, fallbackArgb: Int) {
        _state.update { it.copy(penColorRole = role, penColorArgb = fallbackArgb) }
    }

    fun setPenWidth(baseWidth: Float) {
        if (!baseWidth.isFinite() || baseWidth <= 0f) return
        _state.update { it.copy(penBaseWidth = baseWidth) }
    }

    fun setHighlighterColor(colorArgb: Int) {
        _state.update { it.copy(highlighterColorArgb = colorArgb, highlighterColorRole = null) }
    }

    fun setHighlighterColorRole(role: InkColorRole, fallbackArgb: Int) {
        _state.update { it.copy(highlighterColorRole = role, highlighterColorArgb = fallbackArgb) }
    }

    fun setHighlighterWidth(baseWidth: Float) {
        if (!baseWidth.isFinite() || baseWidth <= 0f) return
        highlighterBaseWidth = baseWidth
    }

    fun setEraserRadius(radius: Float) {
        if (!radius.isFinite() || radius <= 0f) return
        eraserRadius = radius
    }

    fun setSmoothing(amount: Float) {
        val clamped = if (amount.isNaN()) 0f else amount.coerceIn(0f, 1f)
        _state.update { it.copy(smoothing = clamped) }
    }

    fun setBarrelAction(action: BarrelAction) {
        _state.update { it.copy(barrelAction = action) }
    }

    fun setBackground(bg: PaperBackground) {
        cancelActiveGesture()
        val current = _state.value.canvas
        if (current.background == bg) return
        commitCommand(ChangeBackground(previous = current.background, next = bg), current)
    }

    fun addVerticalSpace(delta: Float = AUTO_GROWTH_STEP) {
        cancelActiveGesture()
        if (!delta.isFinite() || delta == 0f) return
        val current = _state.value.canvas
        val newHeight = (current.logicalHeight + delta).coerceAtLeast(MIN_CANVAS_HEIGHT)
        if (newHeight == current.logicalHeight) return
        commitCommand(
            ExtendHeight(previousLogicalHeight = current.logicalHeight, newLogicalHeight = newHeight),
            current,
        )
    }

    fun deleteSelectedStrokes() {
        cancelActiveGesture()
        val currentState = _state.value
        if (currentState.selectedStrokeIds.isEmpty()) return
        val toRemove = currentState.canvas.strokes.filter { it.id in currentState.selectedStrokeIds }
        if (toRemove.isEmpty()) {
            _state.update { it.copy(selectedStrokeIds = emptySet()) }
            return
        }
        _state.update { it.copy(selectedStrokeIds = emptySet()) }
        commitCommand(RemoveStrokes(toRemove), currentState.canvas)
    }

    fun clearSelection() {
        _state.update { it.copy(selectedStrokeIds = emptySet(), lassoPolygon = emptyList()) }
    }

    private fun handleSample(
        sample: StylusSample,
        toCanvasCoords: (Float, Float) -> Pair<Float, Float>,
    ) {
        when (sample.action) {
            StylusAction.DOWN -> {
                cancelActiveGesture()
                val current = _state.value
                val useStrokeEraserOverride = sample.isEraserTip ||
                    (sample.isBarrelPressed && current.barrelAction == BarrelAction.STROKE_ERASER)
                val usePanOverride = !sample.isEraserTip &&
                    sample.isBarrelPressed &&
                    current.barrelAction == BarrelAction.PAN

                if (usePanOverride) {
                    isPanning = true
                    overrideTool = null
                    lastPanX = sample.xPx
                    lastPanY = sample.yPx
                    return
                }

                isPanning = false
                overrideTool = if (useStrokeEraserOverride) strokeEraserTool else null
                val (cx, cy) = toCanvasCoords(sample.xPx, sample.yPx)
                (overrideTool ?: activeToolStrategy()).onSample(sample, cx, cy, toolContext)
            }

            StylusAction.MOVE -> {
                if (isPanning) {
                    val dx = sample.xPx - lastPanX
                    val dy = sample.yPx - lastPanY
                    lastPanX = sample.xPx
                    lastPanY = sample.yPx
                    if (dx != 0f || dy != 0f) {
                        onPanDelta(dx, dy)
                    }
                    return
                }
                val (cx, cy) = toCanvasCoords(sample.xPx, sample.yPx)
                (overrideTool ?: activeToolStrategy()).onSample(sample, cx, cy, toolContext)
            }

            StylusAction.UP, StylusAction.CANCEL -> {
                if (isPanning) {
                    isPanning = false
                    return
                }
                val targetTool = overrideTool ?: activeToolStrategy()
                overrideTool = null
                val (cx, cy) = toCanvasCoords(sample.xPx, sample.yPx)
                targetTool.onSample(sample, cx, cy, toolContext)
            }
        }
    }

    private fun cancelActiveGesture() {
        val target = overrideTool ?: activeToolStrategy()
        overrideTool = null
        isPanning = false
        target.cancel(toolContext)
    }

    private fun activeToolStrategy(): InkTool =
        requireNotNull(tools[_state.value.activeTool])

    private fun commitCommand(command: InkCommand, baseCanvas: InkCanvasData) {
        history.push(command)
        applySnapshot(command.apply(baseCanvas))
    }

    private fun applySnapshot(updated: InkCanvasData) {
        val stamped = if (clockMs != null) {
            updated.copy(updatedAtEpochMs = clockMs.invoke())
        } else {
            updated
        }
        val existingIds = stamped.strokes.mapTo(HashSet(stamped.strokes.size)) { it.id }
        _state.update { current ->
            current.copy(
                canvas = stamped,
                selectedStrokeIds = current.selectedStrokeIds.filterTo(LinkedHashSet()) { it in existingIds },
                canUndo = history.canUndo,
                canRedo = history.canRedo,
            )
        }
        onCommit(stamped)
    }
}

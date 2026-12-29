package com.sketchify.desktop.spike

import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample

data class StylusSpikeSnapshot(
    val completedStrokes: List<List<StrokePoint>>,
    val activeStroke: List<StrokePoint>,
    val pps: Int,
    val pressure: Float,
    val isBarrelPressed: Boolean,
    val isEraserTip: Boolean,
)

fun strokeWidthPx(
    pressure: Float,
    minWidthPx: Float = 0.8f,
    maxWidthPx: Float = 3.6f,
): Float {
    val clamped = pressure.coerceIn(0f, 1f)
    return minWidthPx + (maxWidthPx - minWidthPx) * clamped
}

/**
 * Pure state and 1-second sliding-window PPS tracker for the Milestone 0 stylus verification spike.
 */
class StylusSpikeState(
    private val clockUs: () -> Long = { System.nanoTime() / 1_000L },
) {
    private val completedStrokes = mutableListOf<List<StrokePoint>>()
    private var activeStroke = mutableListOf<StrokePoint>()
    private var strokeStartUs: Long = 0L
    private val ppsWindowUs = ArrayDeque<Long>()

    private var pressure: Float = 0f
    private var isBarrelPressed: Boolean = false
    private var isEraserTip: Boolean = false

    fun onSamples(batch: List<StylusSample>) {
        if (batch.isEmpty()) return
        val arrivalUs = clockUs()
        for (sample in batch) {
            ppsWindowUs.addLast(arrivalUs)
            applySample(sample)
        }
        pruneWindow(arrivalUs)
    }

    fun prune(nowUs: Long = clockUs()) {
        pruneWindow(nowUs)
    }

    fun clear() {
        completedStrokes.clear()
        activeStroke = mutableListOf()
        strokeStartUs = 0L
        ppsWindowUs.clear()
        pressure = 0f
        isBarrelPressed = false
        isEraserTip = false
    }

    fun snapshot(): StylusSpikeSnapshot = StylusSpikeSnapshot(
        completedStrokes = completedStrokes.toList(),
        activeStroke = activeStroke.toList(),
        pps = ppsWindowUs.size,
        pressure = pressure,
        isBarrelPressed = isBarrelPressed,
        isEraserTip = isEraserTip,
    )

    private fun applySample(sample: StylusSample) {
        val clampedPressure = sample.pressure.coerceIn(0f, 1f)
        isBarrelPressed = sample.isBarrelPressed
        isEraserTip = sample.isEraserTip

        when (sample.action) {
            StylusAction.DOWN -> {
                commitActiveStrokeIfNotEmpty()
                strokeStartUs = sample.timestampUs
                activeStroke = mutableListOf(toStrokePoint(sample, clampedPressure, timeOffsetMs = 0))
                pressure = clampedPressure
            }

            StylusAction.MOVE -> {
                if (activeStroke.isEmpty()) {
                    strokeStartUs = sample.timestampUs
                    activeStroke.add(toStrokePoint(sample, clampedPressure, timeOffsetMs = 0))
                } else {
                    activeStroke.add(toStrokePoint(sample, clampedPressure, relativeTimeOffsetMs(sample.timestampUs)))
                }
                pressure = clampedPressure
            }

            StylusAction.UP -> {
                if (activeStroke.isNotEmpty()) {
                    val last = activeStroke.last()
                    val isSinglePointTap = activeStroke.size == 1 && last.x == sample.xPx && last.y == sample.yPx
                    if (!isSinglePointTap) {
                        activeStroke.add(toStrokePoint(sample, clampedPressure, relativeTimeOffsetMs(sample.timestampUs)))
                    }
                    commitActiveStrokeIfNotEmpty()
                }
                pressure = 0f
            }

            StylusAction.CANCEL -> {
                activeStroke = mutableListOf()
                strokeStartUs = 0L
                pressure = 0f
            }
        }
    }

    private fun commitActiveStrokeIfNotEmpty() {
        if (activeStroke.isNotEmpty()) {
            completedStrokes.add(activeStroke.toList())
            activeStroke = mutableListOf()
            strokeStartUs = 0L
        }
    }

    private fun toStrokePoint(sample: StylusSample, clampedPressure: Float, timeOffsetMs: Int): StrokePoint =
        StrokePoint(
            x = sample.xPx,
            y = sample.yPx,
            pressure = clampedPressure,
            timeOffsetMs = timeOffsetMs,
        )

    private fun relativeTimeOffsetMs(timestampUs: Long): Int =
        ((timestampUs - strokeStartUs) / MICROSECONDS_PER_MILLISECOND).toInt().coerceAtLeast(0)

    private fun pruneWindow(nowUs: Long) {
        val cutoffUs = nowUs - PPS_WINDOW_US
        while (ppsWindowUs.isNotEmpty() && ppsWindowUs.first() < cutoffUs) {
            ppsWindowUs.removeFirst()
        }
    }

    companion object {
        private const val PPS_WINDOW_US: Long = 1_000_000L
        private const val MICROSECONDS_PER_MILLISECOND: Long = 1_000L
    }
}

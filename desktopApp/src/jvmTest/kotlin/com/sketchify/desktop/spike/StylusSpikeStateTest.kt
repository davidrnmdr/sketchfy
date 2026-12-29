package com.sketchify.desktop.spike

import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StylusSpikeStateTest {

    @Test
    fun ppsTracksOneSecondSlidingWindowAndDecaysAfterIdle() {
        var nowUs = 1_000_000L
        val state = StylusSpikeState(clockUs = { nowUs })

        state.onSamples(listOf(sample(10f, 20f, 0.5f, StylusAction.DOWN, timestampUs = 1_000_000L)))
        assertEquals(1, state.snapshot().pps)

        nowUs = 1_200_000L
        state.onSamples(listOf(sample(15f, 25f, 0.5f, StylusAction.MOVE, timestampUs = 1_200_000L)))
        assertEquals(2, state.snapshot().pps)

        nowUs = 1_900_000L
        state.onSamples(listOf(sample(20f, 30f, 0.5f, StylusAction.MOVE, timestampUs = 1_900_000L)))
        assertEquals(3, state.snapshot().pps)

        // Advance past 1s from the first sample (1_000_000L) and feed a 2-packet coalesced batch.
        nowUs = 2_100_000L
        state.onSamples(
            listOf(
                sample(25f, 35f, 0.6f, StylusAction.MOVE, timestampUs = 2_095_000L),
                sample(30f, 40f, 0.7f, StylusAction.MOVE, timestampUs = 2_100_000L),
            ),
        )
        assertEquals(4, state.snapshot().pps)

        // After > 1s of inactivity, pruning decays PPS to 0.
        nowUs = 3_200_000L
        state.prune()
        assertEquals(0, state.snapshot().pps)
    }

    @Test
    fun downMoveUpAccumulatesActiveAndCompletedStrokesWithRelativeTimeOffsets() {
        var nowUs = 10_000L
        val state = StylusSpikeState(clockUs = { nowUs })

        state.onSamples(listOf(sample(100f, 200f, 0.25f, StylusAction.DOWN, timestampUs = 10_000L)))
        val afterDown = state.snapshot()
        assertEquals(1, afterDown.activeStroke.size)
        assertEquals(0, afterDown.activeStroke[0].timeOffsetMs)
        assertTrue(afterDown.completedStrokes.isEmpty())

        nowUs = 15_000L
        state.onSamples(listOf(sample(110f, 210f, 0.5f, StylusAction.MOVE, timestampUs = 15_000L)))
        val afterMove = state.snapshot()
        assertEquals(2, afterMove.activeStroke.size)
        assertEquals(5, afterMove.activeStroke[1].timeOffsetMs)

        nowUs = 22_000L
        state.onSamples(listOf(sample(120f, 220f, 0.0f, StylusAction.UP, timestampUs = 22_000L)))
        val afterUp = state.snapshot()
        assertTrue(afterUp.activeStroke.isEmpty())
        assertEquals(1, afterUp.completedStrokes.size)
        val stroke = afterUp.completedStrokes.single()
        assertEquals(3, stroke.size)
        assertEquals(listOf(0, 5, 12), stroke.map { it.timeOffsetMs })
        assertEquals(0f, afterUp.pressure)
    }

    @Test
    fun singlePointDotAndWidthMappingAreHandledCleanly() {
        val state = StylusSpikeState(clockUs = { 50_000L })

        // Single DOWN (e.g. pen resting on paper before moving) creates a 1-point active stroke.
        state.onSamples(listOf(sample(50f, 60f, 0.8f, StylusAction.DOWN, timestampUs = 50_000L)))
        val whileDown = state.snapshot()
        assertEquals(1, whileDown.activeStroke.size)
        assertEquals(50f, whileDown.activeStroke.single().x)
        assertEquals(60f, whileDown.activeStroke.single().y)

        // Immediate UP at same coordinates commits a dot stroke without dropping the tap.
        state.onSamples(listOf(sample(50f, 60f, 0.0f, StylusAction.UP, timestampUs = 52_000L)))
        val afterTap = state.snapshot()
        assertTrue(afterTap.activeStroke.isEmpty())
        assertEquals(1, afterTap.completedStrokes.size)
        assertEquals(1, afterTap.completedStrokes.single().size)
        assertEquals(0.8f, afterTap.completedStrokes.single().single().pressure)

        assertEquals(0.8f, strokeWidthPx(0f))
        assertEquals(3.6f, strokeWidthPx(1f))
        assertEquals(0.8f, strokeWidthPx(-0.5f))
        assertEquals(3.6f, strokeWidthPx(2.0f))
    }

    @Test
    fun cancelDiscardsInProgressStrokeWithoutAffectingCompletedStrokes() {
        var nowUs = 1_000L
        val state = StylusSpikeState(clockUs = { nowUs })

        state.onSamples(
            listOf(
                sample(10f, 10f, 0.5f, StylusAction.DOWN, timestampUs = 1_000L),
                sample(20f, 20f, 0.5f, StylusAction.UP, timestampUs = 2_000L),
            ),
        )
        assertEquals(1, state.snapshot().completedStrokes.size)

        nowUs = 5_000L
        state.onSamples(
            listOf(
                sample(30f, 30f, 0.7f, StylusAction.DOWN, timestampUs = 5_000L),
                sample(40f, 40f, 0.7f, StylusAction.MOVE, timestampUs = 6_000L),
                sample(40f, 40f, 0.0f, StylusAction.CANCEL, timestampUs = 7_000L),
            ),
        )
        val snap = state.snapshot()
        assertTrue(snap.activeStroke.isEmpty())
        assertEquals(1, snap.completedStrokes.size)
        assertEquals(0f, snap.pressure)
    }

    @Test
    fun hudTelemetryUpdatesPressureBarrelAndEraserFlags() {
        val state = StylusSpikeState(clockUs = { 100_000L })

        state.onSamples(
            listOf(
                sample(
                    x = 12f,
                    y = 34f,
                    pressure = 0.625f,
                    action = StylusAction.DOWN,
                    isBarrelPressed = true,
                    isEraserTip = false,
                    timestampUs = 100_000L,
                ),
            ),
        )
        val first = state.snapshot()
        assertEquals(0.625f, first.pressure)
        assertTrue(first.isBarrelPressed)
        assertFalse(first.isEraserTip)

        state.onSamples(
            listOf(
                sample(
                    x = 16f,
                    y = 38f,
                    pressure = 0.9f,
                    action = StylusAction.MOVE,
                    isBarrelPressed = false,
                    isEraserTip = true,
                    timestampUs = 105_000L,
                ),
            ),
        )
        val second = state.snapshot()
        assertEquals(0.9f, second.pressure)
        assertFalse(second.isBarrelPressed)
        assertTrue(second.isEraserTip)

        state.onSamples(
            listOf(
                sample(
                    x = 16f,
                    y = 38f,
                    pressure = 0.4f,
                    action = StylusAction.UP,
                    isBarrelPressed = false,
                    isEraserTip = false,
                    timestampUs = 110_000L,
                ),
            ),
        )
        val lifted = state.snapshot()
        assertEquals(0f, lifted.pressure)
        assertFalse(lifted.isBarrelPressed)
        assertFalse(lifted.isEraserTip)
    }

    @Test
    fun clearResetsStrokesTelemetryAndPps() {
        val state = StylusSpikeState(clockUs = { 100_000L })

        state.onSamples(
            listOf(
                sample(10f, 20f, 0.75f, StylusAction.DOWN, isBarrelPressed = true, isEraserTip = true, timestampUs = 100_000L),
                sample(30f, 40f, 0.8f, StylusAction.UP, isBarrelPressed = true, isEraserTip = true, timestampUs = 105_000L),
                sample(50f, 60f, 0.6f, StylusAction.DOWN, isBarrelPressed = true, isEraserTip = false, timestampUs = 110_000L),
            ),
        )
        assertTrue(state.snapshot().pps > 0)
        assertEquals(1, state.snapshot().completedStrokes.size)
        assertEquals(1, state.snapshot().activeStroke.size)

        state.clear()
        val cleared = state.snapshot()
        assertTrue(cleared.completedStrokes.isEmpty())
        assertTrue(cleared.activeStroke.isEmpty())
        assertEquals(0, cleared.pps)
        assertEquals(0f, cleared.pressure)
        assertFalse(cleared.isBarrelPressed)
        assertFalse(cleared.isEraserTip)
    }

    private fun sample(
        x: Float,
        y: Float,
        pressure: Float,
        action: StylusAction,
        isBarrelPressed: Boolean = false,
        isEraserTip: Boolean = false,
        timestampUs: Long = 0L,
    ): StylusSample = StylusSample(
        xPx = x,
        yPx = y,
        pressure = pressure,
        isBarrelPressed = isBarrelPressed,
        isEraserTip = isEraserTip,
        action = action,
        timestampUs = timestampUs,
    )
}

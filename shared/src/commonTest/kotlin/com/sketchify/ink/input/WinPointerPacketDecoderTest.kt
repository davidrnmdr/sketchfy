package com.sketchify.ink.input

import com.sketchify.domain.model.StylusAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WinPointerPacketDecoderTest {

    @Test
    fun emptyHistoryReturnsEmptyList() {
        val result = WinPointerPacketDecoder.decodeHistory(
            newestFirst = emptyList(),
            action = StylusAction.MOVE,
            originX = 100f,
            originY = 200f,
        )
        assertEquals(emptyList(), result)
    }

    @Test
    fun reversesNewestFirstHistoryToOldestFirstAndTranslatesCoordinatesByOrigin() {
        val newestFirst = listOf(
            RawWinPenPacket(
                xScreenPx = 140f,
                yScreenPx = 280f,
                pressureRaw = 800,
                hasPressure = true,
                penFlags = 0,
                timestampUs = 4_000L,
            ),
            RawWinPenPacket(
                xScreenPx = 130f,
                yScreenPx = 260f,
                pressureRaw = 600,
                hasPressure = true,
                penFlags = 0,
                timestampUs = 3_000L,
            ),
            RawWinPenPacket(
                xScreenPx = 120f,
                yScreenPx = 240f,
                pressureRaw = 400,
                hasPressure = true,
                penFlags = 0,
                timestampUs = 2_000L,
            ),
            RawWinPenPacket(
                xScreenPx = 110f,
                yScreenPx = 220f,
                pressureRaw = 200,
                hasPressure = true,
                penFlags = 0,
                timestampUs = 1_000L,
            ),
        )

        val decoded = WinPointerPacketDecoder.decodeHistory(
            newestFirst = newestFirst,
            action = StylusAction.MOVE,
            originX = 100f,
            originY = 200f,
        )

        assertEquals(listOf(1_000L, 2_000L, 3_000L, 4_000L), decoded.map { it.timestampUs })
        assertEquals(listOf(10f, 20f, 30f, 40f), decoded.map { it.xPx })
        assertEquals(listOf(20f, 40f, 60f, 80f), decoded.map { it.yPx })
        assertTrue(decoded.all { it.action == StylusAction.MOVE })
    }

    @Test
    fun clampsPressureAndFallsBackWhenPressureMaskIsAbsent() {
        val packets = listOf(
            packet(pressureRaw = 999, hasPressure = false, timestampUs = 6_000L),
            packet(pressureRaw = 0, hasPressure = false, timestampUs = 5_000L),
            packet(pressureRaw = 2000, hasPressure = true, timestampUs = 4_000L),
            packet(pressureRaw = 1024, hasPressure = true, timestampUs = 3_000L),
            packet(pressureRaw = 512, hasPressure = true, timestampUs = 2_000L),
            packet(pressureRaw = 0, hasPressure = true, timestampUs = 1_000L),
            packet(pressureRaw = -100, hasPressure = true, timestampUs = 500L),
        )

        val decoded = WinPointerPacketDecoder.decodeHistory(
            newestFirst = packets,
            action = StylusAction.MOVE,
            originX = 0f,
            originY = 0f,
        )

        assertEquals(
            listOf(0.0f, 0.0f, 0.5f, 1.0f, 1.0f, 0.5f, 0.5f),
            decoded.map { it.pressure },
        )
        assertTrue(decoded.all { it.action == StylusAction.MOVE })
    }

    @Test
    fun decodesBarrelAndEraserPenFlags() {
        val packets = listOf(
            packet(penFlags = WinPointerPacketDecoder.PEN_FLAG_BARREL or WinPointerPacketDecoder.PEN_FLAG_ERASER, timestampUs = 4_000L),
            packet(penFlags = WinPointerPacketDecoder.PEN_FLAG_ERASER, timestampUs = 3_000L),
            packet(penFlags = WinPointerPacketDecoder.PEN_FLAG_BARREL, timestampUs = 2_000L),
            packet(penFlags = 0, timestampUs = 1_000L),
        )

        val decoded = WinPointerPacketDecoder.decodeHistory(
            newestFirst = packets,
            action = StylusAction.UP,
            originX = 0f,
            originY = 0f,
        )

        assertFalse(decoded[0].isBarrelPressed)
        assertFalse(decoded[0].isEraserTip)

        assertTrue(decoded[1].isBarrelPressed)
        assertFalse(decoded[1].isEraserTip)

        assertFalse(decoded[2].isBarrelPressed)
        assertTrue(decoded[2].isEraserTip)

        assertTrue(decoded[3].isBarrelPressed)
        assertTrue(decoded[3].isEraserTip)
    }

    @Test
    fun preservesCancelAction() {
        val decoded = WinPointerPacketDecoder.decodeHistory(
            newestFirst = listOf(packet(timestampUs = 1_000L)),
            action = StylusAction.CANCEL,
            originX = 5f,
            originY = 10f,
        )

        assertEquals(1, decoded.size)
        assertEquals(StylusAction.CANCEL, decoded.single().action)
        assertEquals(-5f, decoded.single().xPx)
        assertEquals(-10f, decoded.single().yPx)
    }

    @Test
    fun mapsMultiPacketDownToDownFollowedByMoves() {
        val newestFirst = listOf(
            packet(timestampUs = 3_000L),
            packet(timestampUs = 2_000L),
            packet(timestampUs = 1_000L),
        )

        val decoded = WinPointerPacketDecoder.decodeHistory(
            newestFirst = newestFirst,
            action = StylusAction.DOWN,
            originX = 0f,
            originY = 0f,
        )

        assertEquals(listOf(1_000L, 2_000L, 3_000L), decoded.map { it.timestampUs })
        assertEquals(listOf(StylusAction.DOWN, StylusAction.MOVE, StylusAction.MOVE), decoded.map { it.action })
    }

    @Test
    fun mapsMultiPacketUpToMovesFollowedByUp() {
        val newestFirst = listOf(
            packet(timestampUs = 3_000L),
            packet(timestampUs = 2_000L),
            packet(timestampUs = 1_000L),
        )

        val decoded = WinPointerPacketDecoder.decodeHistory(
            newestFirst = newestFirst,
            action = StylusAction.UP,
            originX = 0f,
            originY = 0f,
        )

        assertEquals(listOf(1_000L, 2_000L, 3_000L), decoded.map { it.timestampUs })
        assertEquals(listOf(StylusAction.MOVE, StylusAction.MOVE, StylusAction.UP), decoded.map { it.action })
    }

    @Test
    fun mapsMultiPacketCancelToMovesFollowedByCancel() {
        val newestFirst = listOf(
            packet(timestampUs = 2_000L),
            packet(timestampUs = 1_000L),
        )

        val decoded = WinPointerPacketDecoder.decodeHistory(
            newestFirst = newestFirst,
            action = StylusAction.CANCEL,
            originX = 0f,
            originY = 0f,
        )

        assertEquals(listOf(1_000L, 2_000L), decoded.map { it.timestampUs })
        assertEquals(listOf(StylusAction.MOVE, StylusAction.CANCEL), decoded.map { it.action })
    }

    private fun packet(
        xScreenPx: Float = 0f,
        yScreenPx: Float = 0f,
        pressureRaw: Int = 512,
        hasPressure: Boolean = true,
        penFlags: Int = 0,
        timestampUs: Long = 1_000L,
    ) = RawWinPenPacket(
        xScreenPx = xScreenPx,
        yScreenPx = yScreenPx,
        pressureRaw = pressureRaw,
        hasPressure = hasPressure,
        penFlags = penFlags,
        timestampUs = timestampUs,
    )
}

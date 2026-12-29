package com.sketchify.ink.input

import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample

data class RawWinPenPacket(
    val xScreenPx: Float,
    val yScreenPx: Float,
    val pressureRaw: Int,
    val hasPressure: Boolean,
    val penFlags: Int,
    val timestampUs: Long,
)

object WinPointerPacketDecoder {
    const val PEN_FLAG_BARREL: Int = 0x1
    const val PEN_FLAG_ERASER: Int = 0x4

    private const val MAX_WIN32_PRESSURE: Float = 1024f
    private const val DEFAULT_PRESSURE: Float = 0.5f

    /**
     * Decodes a Win32 `GetPointerPenInfoHistory` batch (delivered newest-first) into
     * chronologically ordered (oldest-first) [StylusSample] instances translated into
     * client/canvas space relative to ([originX], [originY]).
     */
    fun decodeHistory(
        newestFirst: List<RawWinPenPacket>,
        action: StylusAction,
        originX: Float,
        originY: Float,
    ): List<StylusSample> {
        if (newestFirst.isEmpty()) return emptyList()

        val lastIndex = newestFirst.lastIndex
        val result = ArrayList<StylusSample>(newestFirst.size)
        for (idx in 0..lastIndex) {
            val packet = newestFirst[lastIndex - idx]
            val normalizedPressure = if (packet.hasPressure) {
                (packet.pressureRaw / MAX_WIN32_PRESSURE).coerceIn(0f, 1f)
            } else {
                DEFAULT_PRESSURE
            }
            val sampleAction = when (action) {
                StylusAction.DOWN -> if (idx == 0) StylusAction.DOWN else StylusAction.MOVE
                StylusAction.UP -> if (idx == lastIndex) StylusAction.UP else StylusAction.MOVE
                StylusAction.MOVE -> StylusAction.MOVE
                StylusAction.CANCEL -> if (idx == lastIndex) StylusAction.CANCEL else StylusAction.MOVE
            }
            result.add(
                StylusSample(
                    xPx = packet.xScreenPx - originX,
                    yPx = packet.yScreenPx - originY,
                    pressure = normalizedPressure,
                    isBarrelPressed = (packet.penFlags and PEN_FLAG_BARREL) != 0,
                    isEraserTip = (packet.penFlags and PEN_FLAG_ERASER) != 0,
                    action = sampleAction,
                    timestampUs = packet.timestampUs,
                ),
            )
        }
        return result
    }
}

package com.sketchfy.desktop.stylus

import com.sketchfy.ink.input.WinPointerPacketDecoder
import java.lang.foreign.Arena
import java.lang.foreign.MemoryLayout.PathElement.groupElement
import java.lang.foreign.ValueLayout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Win32PointerLayoutsTest {

    @Test
    fun pointLayoutMatchesWin32X64Abi() {
        assertEquals(8L, Win32PointerLayouts.POINT_LAYOUT.byteSize())
        assertEquals(0L, Win32PointerLayouts.POINT_LAYOUT.byteOffset(groupElement("x")))
        assertEquals(4L, Win32PointerLayouts.POINT_LAYOUT.byteOffset(groupElement("y")))
    }

    @Test
    fun pointerInfoLayoutMatchesWin32X64Abi() {
        val layout = Win32PointerLayouts.POINTER_INFO_LAYOUT
        assertEquals(96L, layout.byteSize())
        assertEquals(0L, layout.byteOffset(groupElement("pointerType")))
        assertEquals(4L, layout.byteOffset(groupElement("pointerId")))
        assertEquals(8L, layout.byteOffset(groupElement("frameId")))
        assertEquals(12L, layout.byteOffset(groupElement("pointerFlags")))
        assertEquals(16L, layout.byteOffset(groupElement("sourceDevice")))
        assertEquals(24L, layout.byteOffset(groupElement("hwndTarget")))
        assertEquals(32L, layout.byteOffset(groupElement("ptPixelLocation")))
        assertEquals(32L, layout.byteOffset(groupElement("ptPixelLocation"), groupElement("x")))
        assertEquals(36L, layout.byteOffset(groupElement("ptPixelLocation"), groupElement("y")))
        assertEquals(40L, layout.byteOffset(groupElement("ptHimetricLocation")))
        assertEquals(48L, layout.byteOffset(groupElement("ptPixelLocationRaw")))
        assertEquals(56L, layout.byteOffset(groupElement("ptHimetricLocationRaw")))
        assertEquals(64L, layout.byteOffset(groupElement("dwTime")))
        assertEquals(68L, layout.byteOffset(groupElement("historyCount")))
        assertEquals(72L, layout.byteOffset(groupElement("InputData")))
        assertEquals(76L, layout.byteOffset(groupElement("dwKeyStates")))
        assertEquals(80L, layout.byteOffset(groupElement("PerformanceCount")))
        assertEquals(88L, layout.byteOffset(groupElement("ButtonChangeType")))
    }

    @Test
    fun pointerPenInfoLayoutMatchesWin32X64Abi() {
        val layout = Win32PointerLayouts.POINTER_PEN_INFO_LAYOUT
        assertEquals(120L, layout.byteSize())
        assertEquals(0L, layout.byteOffset(groupElement("pointerInfo")))
        assertEquals(32L, layout.byteOffset(groupElement("pointerInfo"), groupElement("ptPixelLocation"), groupElement("x")))
        assertEquals(36L, layout.byteOffset(groupElement("pointerInfo"), groupElement("ptPixelLocation"), groupElement("y")))
        assertEquals(64L, layout.byteOffset(groupElement("pointerInfo"), groupElement("dwTime")))
        assertEquals(80L, layout.byteOffset(groupElement("pointerInfo"), groupElement("PerformanceCount")))
        assertEquals(96L, layout.byteOffset(groupElement("penFlags")))
        assertEquals(100L, layout.byteOffset(groupElement("penMask")))
        assertEquals(104L, layout.byteOffset(groupElement("pressure")))
        assertEquals(108L, layout.byteOffset(groupElement("rotation")))
        assertEquals(112L, layout.byteOffset(groupElement("tiltX")))
        assertEquals(116L, layout.byteOffset(groupElement("tiltY")))
    }

    @Test
    fun readsRawPenPacketsFromNativePointerPenInfoArray() {
        val qpcFrequencyHz = 10_000_000L // 10 MHz standard Windows QPC
        Arena.ofConfined().use { arena ->
            val buffer = arena.allocate(Win32PointerLayouts.POINTER_PEN_INFO_LAYOUT, 2L)

            // Entry 0 (offset 0): has pressure, barrel flag, uses PerformanceCount (large value testing overflow safety)
            val base0 = 0L
            buffer.set(ValueLayout.JAVA_INT, base0 + 32L, 640)
            buffer.set(ValueLayout.JAVA_INT, base0 + 36L, 480)
            buffer.set(ValueLayout.JAVA_INT, base0 + 64L, 1234)
            buffer.set(ValueLayout.JAVA_LONG, base0 + 80L, 100_000_000_000_050L) // 10_000_000s + 5us
            buffer.set(ValueLayout.JAVA_INT, base0 + 96L, WinPointerPacketDecoder.PEN_FLAG_BARREL)
            buffer.set(ValueLayout.JAVA_INT, base0 + 100L, Win32PointerLayouts.PEN_MASK_PRESSURE)
            buffer.set(ValueLayout.JAVA_INT, base0 + 104L, 768)

            // Entry 1 (offset 120): missing pressure mask, eraser flag, PerformanceCount == 0 falls back to dwTime
            val base1 = 120L
            buffer.set(ValueLayout.JAVA_INT, base1 + 32L, 635)
            buffer.set(ValueLayout.JAVA_INT, base1 + 36L, 475)
            buffer.set(ValueLayout.JAVA_INT, base1 + 64L, 42)
            buffer.set(ValueLayout.JAVA_LONG, base1 + 80L, 0L)
            buffer.set(ValueLayout.JAVA_INT, base1 + 96L, WinPointerPacketDecoder.PEN_FLAG_ERASER)
            buffer.set(ValueLayout.JAVA_INT, base1 + 100L, 0)
            buffer.set(ValueLayout.JAVA_INT, base1 + 104L, 999)

            val packet0 = Win32PointerLayouts.readPenPacket(buffer, index = 0, qpcFrequencyHz = qpcFrequencyHz)
            assertEquals(640f, packet0.xScreenPx)
            assertEquals(480f, packet0.yScreenPx)
            assertEquals(768, packet0.pressureRaw)
            assertTrue(packet0.hasPressure)
            assertEquals(WinPointerPacketDecoder.PEN_FLAG_BARREL, packet0.penFlags)
            assertEquals(10_000_000_000_005L, packet0.timestampUs)

            val packet1 = Win32PointerLayouts.readPenPacket(buffer, index = 1, qpcFrequencyHz = qpcFrequencyHz)
            assertEquals(635f, packet1.xScreenPx)
            assertEquals(475f, packet1.yScreenPx)
            assertEquals(999, packet1.pressureRaw)
            assertFalse(packet1.hasPressure)
            assertEquals(WinPointerPacketDecoder.PEN_FLAG_ERASER, packet1.penFlags)
            assertEquals(42_000L, packet1.timestampUs)
        }
    }

    @Test
    fun bindsWin32FfmDowncallsAndUpcallsOnWindows() {
        val isWindows = System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)
        if (!isWindows) return

        val expectedPid = ProcessHandle.current().pid().toInt()
        assertEquals(expectedPid, Win32PointerNative.getCurrentProcessId())
        assertTrue(Win32PointerNative.queryPerformanceFrequency() > 0L)

        var visited = 0
        Win32PointerNative.enumTopLevelWindows {
            visited++
            false // stop after first window
        }
        assertTrue(visited >= 1, "Expected EnumWindows upcall stub to visit at least one top-level window")

        val bridge = Win32PointerBridge()
        bridge.detach() // idempotent when not attached
    }
}

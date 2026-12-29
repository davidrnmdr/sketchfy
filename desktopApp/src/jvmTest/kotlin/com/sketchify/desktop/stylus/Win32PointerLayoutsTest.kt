package com.sketchify.desktop.stylus

import com.sketchify.ink.input.WinPointerPacketDecoder
import java.awt.Canvas
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.lang.foreign.Arena
import java.lang.foreign.MemoryLayout.PathElement.groupElement
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import javax.swing.JFrame
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Win32PointerLayoutsTest {

    @Test
    fun pointRectAndCwpStructLayoutsMatchWin32X64Abi() {
        assertEquals(8L, Win32PointerLayouts.POINT_LAYOUT.byteSize())
        assertEquals(0L, Win32PointerLayouts.POINT_LAYOUT.byteOffset(groupElement("x")))
        assertEquals(4L, Win32PointerLayouts.POINT_LAYOUT.byteOffset(groupElement("y")))

        assertEquals(16L, Win32PointerLayouts.RECT_LAYOUT.byteSize())
        assertEquals(0L, Win32PointerLayouts.RECT_LAYOUT.byteOffset(groupElement("left")))
        assertEquals(4L, Win32PointerLayouts.RECT_LAYOUT.byteOffset(groupElement("top")))
        assertEquals(8L, Win32PointerLayouts.RECT_LAYOUT.byteOffset(groupElement("right")))
        assertEquals(12L, Win32PointerLayouts.RECT_LAYOUT.byteOffset(groupElement("bottom")))

        assertEquals(32L, Win32PointerLayouts.CWPSTRUCT_LAYOUT.byteSize())
        assertEquals(0L, Win32PointerLayouts.CWPSTRUCT_LAYOUT.byteOffset(groupElement("lParam")))
        assertEquals(8L, Win32PointerLayouts.CWPSTRUCT_LAYOUT.byteOffset(groupElement("wParam")))
        assertEquals(16L, Win32PointerLayouts.CWPSTRUCT_LAYOUT.byteOffset(groupElement("message")))
        assertEquals(24L, Win32PointerLayouts.CWPSTRUCT_LAYOUT.byteOffset(groupElement("hwnd")))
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
        assertEquals(68L, layout.byteOffset(groupElement("pointerInfo"), groupElement("historyCount")))
        assertEquals(80L, layout.byteOffset(groupElement("pointerInfo"), groupElement("PerformanceCount")))
        assertEquals(96L, layout.byteOffset(groupElement("penFlags")))
        assertEquals(100L, layout.byteOffset(groupElement("penMask")))
        assertEquals(104L, layout.byteOffset(groupElement("pressure")))
        assertEquals(108L, layout.byteOffset(groupElement("rotation")))
        assertEquals(112L, layout.byteOffset(groupElement("tiltX")))
        assertEquals(116L, layout.byteOffset(groupElement("tiltY")))
    }

    @Test
    fun readsRawPenPacketsAndHistoryCountFromNativePointerPenInfoArray() {
        val qpcFrequencyHz = 10_000_000L // 10 MHz standard Windows QPC
        Arena.ofConfined().use { arena ->
            val buffer = arena.allocate(Win32PointerLayouts.POINTER_PEN_INFO_LAYOUT, 2L)

            val base0 = 0L
            buffer.set(ValueLayout.JAVA_INT, base0 + 32L, 640)
            buffer.set(ValueLayout.JAVA_INT, base0 + 36L, 480)
            buffer.set(ValueLayout.JAVA_INT, base0 + 64L, 1234)
            buffer.set(ValueLayout.JAVA_INT, base0 + 68L, 12)
            buffer.set(ValueLayout.JAVA_LONG, base0 + 80L, 100_000_000_000_050L) // 10_000_000s + 5us
            buffer.set(ValueLayout.JAVA_INT, base0 + 96L, WinPointerPacketDecoder.PEN_FLAG_BARREL)
            buffer.set(ValueLayout.JAVA_INT, base0 + 100L, Win32PointerLayouts.PEN_MASK_PRESSURE)
            buffer.set(ValueLayout.JAVA_INT, base0 + 104L, 768)

            val base1 = 120L
            buffer.set(ValueLayout.JAVA_INT, base1 + 32L, 635)
            buffer.set(ValueLayout.JAVA_INT, base1 + 36L, 475)
            buffer.set(ValueLayout.JAVA_INT, base1 + 64L, 42)
            buffer.set(ValueLayout.JAVA_INT, base1 + 68L, 12)
            buffer.set(ValueLayout.JAVA_LONG, base1 + 80L, 0L)
            buffer.set(ValueLayout.JAVA_INT, base1 + 96L, WinPointerPacketDecoder.PEN_FLAG_ERASER)
            buffer.set(ValueLayout.JAVA_INT, base1 + 100L, 0)
            buffer.set(ValueLayout.JAVA_INT, base1 + 104L, 999)

            assertEquals(12, Win32PointerLayouts.readHistoryCount(buffer, 0))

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
    fun penHistoryFetcherGrowsOnInsufficientBufferAndTrueWithTruncation() {
        // 1. Fits in initial buffer: single query, no growth
        var growCalls = 0
        val countFit = PenHistoryFetcher.fetchWithGrowth(
            initialCapacity = 64,
            maxCapacity = 4096,
            query = { PenHistoryFetcher.QueryResult(succeeded = true, entriesCount = 8, headerHistoryCount = 8) },
            growTo = { growCalls++; it },
        )
        assertEquals(8, countFit)
        assertEquals(0, growCalls)

        // 2. FALSE with required > capacity -> grows and retries
        var grownCapacity = 0
        val countAfterFalse = PenHistoryFetcher.fetchWithGrowth(
            initialCapacity = 64,
            maxCapacity = 4096,
            query = { cap ->
                if (cap < 96) {
                    PenHistoryFetcher.QueryResult(succeeded = false, entriesCount = 96, headerHistoryCount = 0)
                } else {
                    PenHistoryFetcher.QueryResult(succeeded = true, entriesCount = 96, headerHistoryCount = 96)
                }
            },
            growTo = { grownCapacity = it; it },
        )
        assertEquals(96, countAfterFalse)
        assertEquals(128, grownCapacity)

        // 3. TRUE with entriesCount > capacity (truncation) -> grows and retries
        grownCapacity = 0
        val countAfterTrueEntriesTruncation = PenHistoryFetcher.fetchWithGrowth(
            initialCapacity = 64,
            maxCapacity = 4096,
            query = { cap ->
                if (cap < 150) {
                    PenHistoryFetcher.QueryResult(succeeded = true, entriesCount = 150, headerHistoryCount = 150)
                } else {
                    PenHistoryFetcher.QueryResult(succeeded = true, entriesCount = 150, headerHistoryCount = 150)
                }
            },
            growTo = { grownCapacity = it; it },
        )
        assertEquals(150, countAfterTrueEntriesTruncation)
        assertEquals(150, grownCapacity)

        // 4. TRUE with entriesCount == capacity but POINTER_INFO.historyCount > capacity -> grows and retries
        grownCapacity = 0
        val countAfterHeaderTruncation = PenHistoryFetcher.fetchWithGrowth(
            initialCapacity = 64,
            maxCapacity = 4096,
            query = { cap ->
                if (cap < 80) {
                    PenHistoryFetcher.QueryResult(succeeded = true, entriesCount = cap, headerHistoryCount = 80)
                } else {
                    PenHistoryFetcher.QueryResult(succeeded = true, entriesCount = 80, headerHistoryCount = 80)
                }
            },
            growTo = { grownCapacity = it; it },
        )
        assertEquals(80, countAfterHeaderTruncation)
        assertEquals(128, grownCapacity)

        // 5. Caps at maxCapacity without unbounded growth
        grownCapacity = 0
        val capped = PenHistoryFetcher.fetchWithGrowth(
            initialCapacity = 64,
            maxCapacity = 256,
            query = { cap ->
                PenHistoryFetcher.QueryResult(succeeded = true, entriesCount = 10_000, headerHistoryCount = 10_000)
            },
            growTo = { grownCapacity = it; it },
        )
        assertEquals(256, grownCapacity)
        assertEquals(256, capped)
    }

    @Test
    fun windowSelectionFiltersHiddenNonAwtClassesAndPrefersLargestVisibleSunAwtCanvas() {
        val toolkitHwnd = MemorySegment.ofAddress(0x1001L)
        val imeHwnd = MemorySegment.ofAddress(0x1002L)
        val hiddenFrameHwnd = MemorySegment.ofAddress(0x2001L)
        val visibleFrameHwnd = MemorySegment.ofAddress(0x2002L)

        // Hidden SunAwtToolkit and MSCTFIME UI windows must never be selected
        val onlySystemHidden = listOf(
            WindowCandidate(toolkitHwnd, "SunAwtToolkit", "", isVisible = false, areaPx = 0L),
            WindowCandidate(imeHwnd, "MSCTFIME UI", "MSCTFIME UI", isVisible = false, areaPx = 0L),
        )
        assertNull(
            Win32WindowSelection.selectTopLevelWindow(
                candidates = onlySystemHidden,
                expectedClassName = Win32PointerLayouts.CLASS_SUN_AWT_FRAME,
                expectedTitle = "Sketchify",
            ),
        )

        // Prefer visible SunAwtFrame matching title over hidden SunAwtFrame with same title
        val mixedTopLevels = onlySystemHidden + listOf(
            WindowCandidate(hiddenFrameHwnd, Win32PointerLayouts.CLASS_SUN_AWT_FRAME, "Sketchify", isVisible = false, areaPx = 1000L),
            WindowCandidate(visibleFrameHwnd, Win32PointerLayouts.CLASS_SUN_AWT_FRAME, "Sketchify", isVisible = true, areaPx = 1000L),
        )
        assertEquals(
            visibleFrameHwnd,
            Win32WindowSelection.selectTopLevelWindow(
                candidates = mixedTopLevels,
                expectedClassName = Win32PointerLayouts.CLASS_SUN_AWT_FRAME,
                expectedTitle = "Sketchify",
            ),
        )

        // Child canvas selection: ignore non-canvas children and prefer largest visible SunAwtCanvas
        val nonCanvasChild = MemorySegment.ofAddress(0x3001L)
        val smallVisibleCanvas = MemorySegment.ofAddress(0x3002L)
        val largeVisibleCanvas = MemorySegment.ofAddress(0x3003L)
        val hugeHiddenCanvas = MemorySegment.ofAddress(0x3004L)

        val bestVisibleCanvas = Win32WindowSelection.selectBestCanvasChild(
            listOf(
                WindowCandidate(nonCanvasChild, "Button", "", isVisible = true, areaPx = 999_999L),
                WindowCandidate(smallVisibleCanvas, Win32PointerLayouts.CLASS_SUN_AWT_CANVAS, "", isVisible = true, areaPx = 40_000L),
                WindowCandidate(largeVisibleCanvas, Win32PointerLayouts.CLASS_SUN_AWT_CANVAS, "", isVisible = true, areaPx = 800_000L),
                WindowCandidate(hugeHiddenCanvas, Win32PointerLayouts.CLASS_SUN_AWT_CANVAS, "", isVisible = false, areaPx = 2_000_000L),
            ),
        )
        assertEquals(largeVisibleCanvas, bestVisibleCanvas)

        // Falls back to largest invisible SunAwtCanvas when none visible yet (e.g., packed before setVisible)
        assertEquals(
            hugeHiddenCanvas,
            Win32WindowSelection.selectBestCanvasChild(
                listOf(
                    WindowCandidate(nonCanvasChild, "Static", "", isVisible = true, areaPx = 100L),
                    WindowCandidate(hugeHiddenCanvas, Win32PointerLayouts.CLASS_SUN_AWT_CANVAS, "", isVisible = false, areaPx = 2_000_000L),
                ),
            ),
        )

        // Returns null when no SunAwtCanvas child exists (caller falls back to top-level HWND)
        assertNull(
            Win32WindowSelection.selectBestCanvasChild(
                listOf(WindowCandidate(nonCanvasChild, "Edit", "", isVisible = true, areaPx = 500L)),
            ),
        )
    }

    @Test
    fun bindsWin32FfmDowncallsUpcallsAndLiveJFrameCanvasSubclassLifecycleOnWindows() {
        val isWindows = System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)
        if (!isWindows) return

        Win32PointerNative.ensureInitialized()

        val expectedPid = ProcessHandle.current().pid().toInt()
        assertEquals(expectedPid, Win32PointerNative.getCurrentProcessId())
        assertTrue(Win32PointerNative.getCurrentThreadId() != 0)
        assertTrue(Win32PointerNative.queryPerformanceFrequency() > 0L)

        var visited = 0
        Win32PointerNative.enumTopLevelWindows {
            visited++
            false
        }
        assertTrue(visited >= 1, "Expected EnumWindows upcall stub to visit at least one top-level window")

        val bridge = Win32PointerBridge()
        bridge.detach() // idempotent when not attached

        if (GraphicsEnvironment.isHeadless()) return

        // Non-displayable JFrame must fail fast via require(window.isDisplayable)
        val undisplayableFrame = JFrame("Sketchify-Undisplayable-${System.nanoTime()}")
        assertFailsWith<IllegalArgumentException> {
            bridge.attach(undisplayableFrame)
        }

        // Live JFrame + heavyweight Canvas (SunAwtCanvas) exercising cross-thread attach/detach and WM_NCDESTROY
        val uniqueTitle = "Sketchify-TestCanvas-${System.nanoTime()}"
        lateinit var frame: JFrame
        SwingUtilities.invokeAndWait {
            frame = JFrame(uniqueTitle).apply {
                val canvas = Canvas().apply { preferredSize = Dimension(320, 240) }
                contentPane.add(canvas)
                pack() // Creates native SunAwtFrame + SunAwtCanvas HWNDs on AWT-Windows without showing
            }
        }

        try {
            val resolvedHwnd = bridge.resolveTargetHwnd(frame)
            assertEquals(Win32PointerLayouts.CLASS_SUN_AWT_CANVAS, Win32PointerNative.getClassName(resolvedHwnd))

            // Cross-thread attach (test thread -> AWT-Windows via WH_CALLWNDPROC + SendMessageW)
            bridge.attach(frame)
            assertEquals(1, Win32SubclassRouter.activeSessions.size)
            assertTrue(Win32SubclassRouter.pendingAttaches.isEmpty())

            // Cross-thread detach (test thread -> AWT-Windows via SendMessageW(wmSketchifyDetach))
            bridge.detach()
            assertTrue(Win32SubclassRouter.activeSessions.isEmpty())

            // Re-attach and verify WM_NCDESTROY auto-cleanup when native window is disposed
            bridge.attach(frame)
            assertEquals(1, Win32SubclassRouter.activeSessions.size)
            SwingUtilities.invokeAndWait { frame.dispose() }
            assertTrue(Win32SubclassRouter.activeSessions.isEmpty())
            bridge.detach() // Idempotent after WM_NCDESTROY
            assertTrue(Win32SubclassRouter.activeSessions.isEmpty())
        } finally {
            SwingUtilities.invokeAndWait {
                if (frame.isDisplayable) frame.dispose()
            }
        }
    }
}

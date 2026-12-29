package com.sketchify.desktop.stylus

import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample
import com.sketchify.ink.input.RawWinPenPacket
import com.sketchify.ink.input.StylusInputSource
import com.sketchify.ink.input.WinPointerPacketDecoder
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.awt.Dialog
import java.awt.Frame
import java.awt.Window
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemoryLayout.PathElement.groupElement
import java.lang.foreign.MemorySegment
import java.lang.foreign.StructLayout
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * Exact Windows x64 ABI struct layouts and Win32 constants for `winuser.h` WM_POINTER APIs.
 */
internal object Win32PointerLayouts {
    const val WM_NCDESTROY: Int = 0x0082
    const val WM_POINTERUPDATE: Int = 0x0245
    const val WM_POINTERDOWN: Int = 0x0246
    const val WM_POINTERUP: Int = 0x0247
    const val WM_POINTERCAPTURECHANGED: Int = 0x024C

    const val WH_CALLWNDPROC: Int = 4

    const val PT_PEN: Int = 3
    const val POINTER_MESSAGE_FLAG_INCONTACT: Int = 0x00000004
    const val PEN_MASK_PRESSURE: Int = 0x00000001

    const val CLASS_SUN_AWT_FRAME: String = "SunAwtFrame"
    const val CLASS_SUN_AWT_DIALOG: String = "SunAwtDialog"
    const val CLASS_SUN_AWT_WINDOW: String = "SunAwtWindow"
    const val CLASS_SUN_AWT_CANVAS: String = "SunAwtCanvas"

    val AWT_TOP_LEVEL_CLASSES: Set<String> = setOf(
        CLASS_SUN_AWT_FRAME,
        CLASS_SUN_AWT_DIALOG,
        CLASS_SUN_AWT_WINDOW,
    )

    private const val MICROSECONDS_PER_SECOND: Long = 1_000_000L
    private const val MICROSECONDS_PER_MILLISECOND: Long = 1_000L

    val POINT_LAYOUT: StructLayout = MemoryLayout.structLayout(
        ValueLayout.JAVA_INT.withName("x"),
        ValueLayout.JAVA_INT.withName("y"),
    )

    val RECT_LAYOUT: StructLayout = MemoryLayout.structLayout(
        ValueLayout.JAVA_INT.withName("left"),
        ValueLayout.JAVA_INT.withName("top"),
        ValueLayout.JAVA_INT.withName("right"),
        ValueLayout.JAVA_INT.withName("bottom"),
    )

    val CWPSTRUCT_LAYOUT: StructLayout = MemoryLayout.structLayout(
        ValueLayout.JAVA_LONG.withName("lParam"),
        ValueLayout.JAVA_LONG.withName("wParam"),
        ValueLayout.JAVA_INT.withName("message"),
        MemoryLayout.paddingLayout(4),
        ValueLayout.ADDRESS.withName("hwnd"),
    )

    val POINTER_INFO_LAYOUT: StructLayout = MemoryLayout.structLayout(
        ValueLayout.JAVA_INT.withName("pointerType"),
        ValueLayout.JAVA_INT.withName("pointerId"),
        ValueLayout.JAVA_INT.withName("frameId"),
        ValueLayout.JAVA_INT.withName("pointerFlags"),
        ValueLayout.ADDRESS.withName("sourceDevice"),
        ValueLayout.ADDRESS.withName("hwndTarget"),
        POINT_LAYOUT.withName("ptPixelLocation"),
        POINT_LAYOUT.withName("ptHimetricLocation"),
        POINT_LAYOUT.withName("ptPixelLocationRaw"),
        POINT_LAYOUT.withName("ptHimetricLocationRaw"),
        ValueLayout.JAVA_INT.withName("dwTime"),
        ValueLayout.JAVA_INT.withName("historyCount"),
        ValueLayout.JAVA_INT.withName("InputData"),
        ValueLayout.JAVA_INT.withName("dwKeyStates"),
        ValueLayout.JAVA_LONG.withName("PerformanceCount"),
        ValueLayout.JAVA_INT.withName("ButtonChangeType"),
        MemoryLayout.paddingLayout(4),
    )

    val POINTER_PEN_INFO_LAYOUT: StructLayout = MemoryLayout.structLayout(
        POINTER_INFO_LAYOUT.withName("pointerInfo"),
        ValueLayout.JAVA_INT.withName("penFlags"),
        ValueLayout.JAVA_INT.withName("penMask"),
        ValueLayout.JAVA_INT.withName("pressure"),
        ValueLayout.JAVA_INT.withName("rotation"),
        ValueLayout.JAVA_INT.withName("tiltX"),
        ValueLayout.JAVA_INT.withName("tiltY"),
    )

    val POINTER_PEN_INFO_STRIDE: Long = POINTER_PEN_INFO_LAYOUT.byteSize()

    val POINT_X_OFFSET: Long = POINT_LAYOUT.byteOffset(groupElement("x"))
    val POINT_Y_OFFSET: Long = POINT_LAYOUT.byteOffset(groupElement("y"))

    val RECT_LEFT_OFFSET: Long = RECT_LAYOUT.byteOffset(groupElement("left"))
    val RECT_TOP_OFFSET: Long = RECT_LAYOUT.byteOffset(groupElement("top"))
    val RECT_RIGHT_OFFSET: Long = RECT_LAYOUT.byteOffset(groupElement("right"))
    val RECT_BOTTOM_OFFSET: Long = RECT_LAYOUT.byteOffset(groupElement("bottom"))

    val CWP_WPARAM_OFFSET: Long = CWPSTRUCT_LAYOUT.byteOffset(groupElement("wParam"))
    val CWP_MESSAGE_OFFSET: Long = CWPSTRUCT_LAYOUT.byteOffset(groupElement("message"))
    val CWP_HWND_OFFSET: Long = CWPSTRUCT_LAYOUT.byteOffset(groupElement("hwnd"))

    private val PIXEL_X_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(
        groupElement("pointerInfo"),
        groupElement("ptPixelLocation"),
        groupElement("x"),
    )
    private val PIXEL_Y_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(
        groupElement("pointerInfo"),
        groupElement("ptPixelLocation"),
        groupElement("y"),
    )
    private val DW_TIME_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(
        groupElement("pointerInfo"),
        groupElement("dwTime"),
    )
    private val HISTORY_COUNT_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(
        groupElement("pointerInfo"),
        groupElement("historyCount"),
    )
    private val PERF_COUNT_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(
        groupElement("pointerInfo"),
        groupElement("PerformanceCount"),
    )
    private val PEN_FLAGS_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(groupElement("penFlags"))
    private val PEN_MASK_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(groupElement("penMask"))
    private val PRESSURE_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(groupElement("pressure"))

    fun readHistoryCount(buffer: MemorySegment, index: Int = 0): Int {
        val base = index.toLong() * POINTER_PEN_INFO_STRIDE
        return buffer.get(ValueLayout.JAVA_INT, base + HISTORY_COUNT_OFFSET)
    }

    fun readPenPacket(
        buffer: MemorySegment,
        index: Int,
        qpcFrequencyHz: Long,
    ): RawWinPenPacket {
        val base = index.toLong() * POINTER_PEN_INFO_STRIDE
        val xPx = buffer.get(ValueLayout.JAVA_INT, base + PIXEL_X_OFFSET).toFloat()
        val yPx = buffer.get(ValueLayout.JAVA_INT, base + PIXEL_Y_OFFSET).toFloat()
        val dwTime = buffer.get(ValueLayout.JAVA_INT, base + DW_TIME_OFFSET)
        val perfCount = buffer.get(ValueLayout.JAVA_LONG, base + PERF_COUNT_OFFSET)
        val penFlags = buffer.get(ValueLayout.JAVA_INT, base + PEN_FLAGS_OFFSET)
        val penMask = buffer.get(ValueLayout.JAVA_INT, base + PEN_MASK_OFFSET)
        val pressure = buffer.get(ValueLayout.JAVA_INT, base + PRESSURE_OFFSET)

        val timestampUs = if (perfCount > 0L && qpcFrequencyHz > 0L) {
            val seconds = perfCount / qpcFrequencyHz
            val remainder = perfCount % qpcFrequencyHz
            seconds * MICROSECONDS_PER_SECOND + (remainder * MICROSECONDS_PER_SECOND) / qpcFrequencyHz
        } else {
            Integer.toUnsignedLong(dwTime) * MICROSECONDS_PER_MILLISECOND
        }

        return RawWinPenPacket(
            xScreenPx = xPx,
            yScreenPx = yPx,
            pressureRaw = pressure,
            hasPressure = (penMask and PEN_MASK_PRESSURE) != 0,
            penFlags = penFlags,
            timestampUs = timestampUs,
        )
    }
}

internal data class WindowCandidate(
    val hwnd: MemorySegment,
    val className: String,
    val title: String,
    val isVisible: Boolean,
    val areaPx: Long,
)

internal object Win32WindowSelection {
    fun expectedTopLevelClass(window: Window): String = when (window) {
        is Frame -> Win32PointerLayouts.CLASS_SUN_AWT_FRAME
        is Dialog -> Win32PointerLayouts.CLASS_SUN_AWT_DIALOG
        else -> Win32PointerLayouts.CLASS_SUN_AWT_WINDOW
    }

    fun selectTopLevelWindow(
        candidates: List<WindowCandidate>,
        expectedClassName: String,
        expectedTitle: String?,
        foregroundHwnd: MemorySegment = MemorySegment.NULL,
        activeHwnd: MemorySegment = MemorySegment.NULL,
    ): MemorySegment? {
        val classMatches = candidates.filter { it.className == expectedClassName }
        if (classMatches.isEmpty()) return null

        val visibleMatches = classMatches.filter { it.isVisible }

        if (!expectedTitle.isNullOrEmpty()) {
            visibleMatches.firstOrNull { it.title == expectedTitle }?.let { return it.hwnd }
            classMatches.firstOrNull { it.title == expectedTitle }?.let { return it.hwnd }
        }

        if (visibleMatches.size == 1) {
            return visibleMatches.single().hwnd
        }

        if (foregroundHwnd != MemorySegment.NULL && foregroundHwnd.address() != 0L) {
            classMatches.firstOrNull { it.hwnd.address() == foregroundHwnd.address() }?.let { return it.hwnd }
        }

        if (activeHwnd != MemorySegment.NULL && activeHwnd.address() != 0L) {
            classMatches.firstOrNull { it.hwnd.address() == activeHwnd.address() }?.let { return it.hwnd }
        }

        visibleMatches.maxByOrNull { it.areaPx }?.let { return it.hwnd }
        return classMatches.maxByOrNull { it.areaPx }?.hwnd
    }

    fun selectBestCanvasChild(children: List<WindowCandidate>): MemorySegment? {
        val canvases = children.filter { it.className == Win32PointerLayouts.CLASS_SUN_AWT_CANVAS }
        if (canvases.isEmpty()) return null
        val visibleCanvases = canvases.filter { it.isVisible }
        val pool = visibleCanvases.ifEmpty { canvases }
        return pool.maxByOrNull { it.areaPx }?.hwnd
    }
}

/**
 * Pure, testable buffer-growth policy for `GetPointerPenInfoHistory`.
 * Handles both `FALSE`-with-insufficient-buffer and `TRUE`-with-truncation (via either
 * returned `*entriesCount > capacity` or `POINTER_INFO.historyCount > capacity`).
 */
internal object PenHistoryFetcher {
    data class QueryResult(
        val succeeded: Boolean,
        val entriesCount: Int,
        val headerHistoryCount: Int,
    )

    fun fetchWithGrowth(
        initialCapacity: Int,
        maxCapacity: Int,
        query: (capacity: Int) -> QueryResult,
        growTo: (newCapacity: Int) -> Int,
    ): Int {
        var capacity = initialCapacity
        val first = query(capacity)
        val required = computeRequiredCapacity(first, capacity)

        if (required > capacity && capacity < maxCapacity) {
            val targetCapacity = maxOf(required, capacity * 2).coerceAtMost(maxCapacity)
            capacity = growTo(targetCapacity)
            val retry = query(capacity)
            return if (retry.succeeded) retry.entriesCount.coerceIn(0, capacity) else 0
        }

        return if (first.succeeded) first.entriesCount.coerceIn(0, capacity) else 0
    }

    private fun computeRequiredCapacity(result: QueryResult, capacity: Int): Int {
        if (!result.succeeded) {
            return if (result.entriesCount > capacity) result.entriesCount else 0
        }
        return maxOf(result.entriesCount, result.headerHistoryCount)
    }
}

/**
 * Process-lifetime Java 25 FFM bindings for `user32.dll`, `comctl32.dll`, and `kernel32.dll`.
 *
 * All downcall [MethodHandle]s and both permanent upcall stubs (`subclassProc` and `callWndProc`)
 * are allocated in [Arena.global] and eagerly initialized via [ensureInitialized] before any
 * Win32 hook or subclass is installed.
 */
internal object Win32PointerNative {
    private val linker: Linker = Linker.nativeLinker()
    private val globalArena: Arena = Arena.global()

    private val user32: SymbolLookup by lazy { SymbolLookup.libraryLookup("user32.dll", globalArena) }
    private val comctl32: SymbolLookup by lazy { SymbolLookup.libraryLookup("comctl32.dll", globalArena) }
    private val kernel32: SymbolLookup by lazy { SymbolLookup.libraryLookup("kernel32.dll", globalArena) }

    private val SUBCLASS_PROC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG, // LRESULT
        ValueLayout.ADDRESS,   // HWND
        ValueLayout.JAVA_INT,  // UINT uMsg
        ValueLayout.JAVA_LONG, // WPARAM
        ValueLayout.JAVA_LONG, // LPARAM
        ValueLayout.JAVA_LONG, // UINT_PTR uIdSubclass
        ValueLayout.JAVA_LONG, // DWORD_PTR dwRefData
    )

    private val CALL_WND_PROC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,                                               // LRESULT
        ValueLayout.JAVA_INT,                                                // int nCode
        ValueLayout.JAVA_LONG,                                               // WPARAM
        ValueLayout.ADDRESS.withTargetLayout(Win32PointerLayouts.CWPSTRUCT_LAYOUT), // LPARAM -> CWPSTRUCT*
    )

    private val ENUM_WINDOWS_PROC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,  // BOOL
        ValueLayout.ADDRESS,   // HWND
        ValueLayout.JAVA_LONG, // LPARAM
    )

    private val getCurrentProcessIdHandle: MethodHandle by lazy {
        downcall(kernel32, "GetCurrentProcessId", FunctionDescriptor.of(ValueLayout.JAVA_INT))
    }
    private val getCurrentThreadIdHandle: MethodHandle by lazy {
        downcall(kernel32, "GetCurrentThreadId", FunctionDescriptor.of(ValueLayout.JAVA_INT))
    }
    private val queryPerformanceFrequencyHandle: MethodHandle by lazy {
        downcall(
            kernel32,
            "QueryPerformanceFrequency",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
        )
    }
    private val findWindowWHandle: MethodHandle by lazy {
        downcall(
            user32,
            "FindWindowW",
            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
        )
    }
    private val enumWindowsHandle: MethodHandle by lazy {
        downcall(
            user32,
            "EnumWindows",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG),
        )
    }
    private val enumChildWindowsHandle: MethodHandle by lazy {
        downcall(
            user32,
            "EnumChildWindows",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG),
        )
    }
    private val getWindowThreadProcessIdHandle: MethodHandle by lazy {
        downcall(
            user32,
            "GetWindowThreadProcessId",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
        )
    }
    private val getWindowTextWHandle: MethodHandle by lazy {
        downcall(
            user32,
            "GetWindowTextW",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
        )
    }
    private val getClassNameWHandle: MethodHandle by lazy {
        downcall(
            user32,
            "GetClassNameW",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
        )
    }
    private val getWindowRectHandle: MethodHandle by lazy {
        downcall(
            user32,
            "GetWindowRect",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
        )
    }
    private val isWindowHandle: MethodHandle by lazy {
        downcall(user32, "IsWindow", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
    }
    private val isWindowVisibleHandle: MethodHandle by lazy {
        downcall(user32, "IsWindowVisible", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
    }
    private val getActiveWindowHandle: MethodHandle by lazy {
        downcall(user32, "GetActiveWindow", FunctionDescriptor.of(ValueLayout.ADDRESS))
    }
    private val getForegroundWindowHandle: MethodHandle by lazy {
        downcall(user32, "GetForegroundWindow", FunctionDescriptor.of(ValueLayout.ADDRESS))
    }
    private val registerWindowMessageWHandle: MethodHandle by lazy {
        downcall(user32, "RegisterWindowMessageW", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
    }
    private val sendMessageWHandle: MethodHandle by lazy {
        downcall(
            user32,
            "SendMessageW",
            FunctionDescriptor.of(
                ValueLayout.JAVA_LONG,
                ValueLayout.ADDRESS,
                ValueLayout.JAVA_INT,
                ValueLayout.JAVA_LONG,
                ValueLayout.JAVA_LONG,
            ),
        )
    }
    private val setWindowsHookExWHandle: MethodHandle by lazy {
        downcall(
            user32,
            "SetWindowsHookExW",
            FunctionDescriptor.of(
                ValueLayout.ADDRESS,
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS,
                ValueLayout.ADDRESS,
                ValueLayout.JAVA_INT,
            ),
        )
    }
    private val unhookWindowsHookExHandle: MethodHandle by lazy {
        downcall(user32, "UnhookWindowsHookEx", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
    }
    private val callNextHookExHandle: MethodHandle by lazy {
        downcall(
            user32,
            "CallNextHookEx",
            FunctionDescriptor.of(
                ValueLayout.JAVA_LONG,
                ValueLayout.ADDRESS,
                ValueLayout.JAVA_INT,
                ValueLayout.JAVA_LONG,
                ValueLayout.ADDRESS,
            ),
        )
    }
    private val getPointerTypeHandle: MethodHandle by lazy {
        downcall(
            user32,
            "GetPointerType",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
        )
    }
    private val getPointerPenInfoHistoryHandle: MethodHandle by lazy {
        downcall(
            user32,
            "GetPointerPenInfoHistory",
            FunctionDescriptor.of(
                ValueLayout.JAVA_INT,
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS,
                ValueLayout.ADDRESS,
            ),
        )
    }
    private val screenToClientHandle: MethodHandle by lazy {
        downcall(
            user32,
            "ScreenToClient",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
        )
    }
    private val setWindowSubclassHandle: MethodHandle by lazy {
        downcall(
            comctl32,
            "SetWindowSubclass",
            FunctionDescriptor.of(
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS,
                ValueLayout.ADDRESS,
                ValueLayout.JAVA_LONG,
                ValueLayout.JAVA_LONG,
            ),
        )
    }
    private val removeWindowSubclassHandle: MethodHandle by lazy {
        downcall(
            comctl32,
            "RemoveWindowSubclass",
            FunctionDescriptor.of(
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS,
                ValueLayout.ADDRESS,
                ValueLayout.JAVA_LONG,
            ),
        )
    }
    private val defSubclassProcHandle: MethodHandle by lazy {
        downcall(
            comctl32,
            "DefSubclassProc",
            FunctionDescriptor.of(
                ValueLayout.JAVA_LONG,
                ValueLayout.ADDRESS,
                ValueLayout.JAVA_INT,
                ValueLayout.JAVA_LONG,
                ValueLayout.JAVA_LONG,
            ),
        )
    }

    val wmSketchifyAttach: Int by lazy { registerWindowMessage("SketchifyAttachSubclass") }
    val wmSketchifyDetach: Int by lazy { registerWindowMessage("SketchifyDetachSubclass") }

    val globalSubclassStub: MemorySegment by lazy {
        val handle = MethodHandles.lookup().findVirtual(
            Win32SubclassRouter::class.java,
            "dispatchSubclassProc",
            MethodType.methodType(
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
            ),
        ).bindTo(Win32SubclassRouter)
        linker.upcallStub(handle, SUBCLASS_PROC_DESCRIPTOR, globalArena)
    }

    val globalAttachHookStub: MemorySegment by lazy {
        val handle = MethodHandles.lookup().findVirtual(
            Win32SubclassRouter::class.java,
            "dispatchCallWndProc",
            MethodType.methodType(
                Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
            ),
        ).bindTo(Win32SubclassRouter)
        linker.upcallStub(handle, CALL_WND_PROC_DESCRIPTOR, globalArena)
    }

    /**
     * Eagerly resolves every downcall handle, custom Win32 message ID, and permanent upcall stub
     * on the caller thread so no lazy initialization ever runs inside a native FFM upcall.
     */
    fun ensureInitialized() {
        getCurrentProcessIdHandle
        getCurrentThreadIdHandle
        queryPerformanceFrequencyHandle
        findWindowWHandle
        enumWindowsHandle
        enumChildWindowsHandle
        getWindowThreadProcessIdHandle
        getWindowTextWHandle
        getClassNameWHandle
        getWindowRectHandle
        isWindowHandle
        isWindowVisibleHandle
        getActiveWindowHandle
        getForegroundWindowHandle
        registerWindowMessageWHandle
        sendMessageWHandle
        setWindowsHookExWHandle
        unhookWindowsHookExHandle
        callNextHookExHandle
        getPointerTypeHandle
        getPointerPenInfoHistoryHandle
        screenToClientHandle
        setWindowSubclassHandle
        removeWindowSubclassHandle
        defSubclassProcHandle
        check(wmSketchifyAttach != 0) { "RegisterWindowMessageW failed for SketchifyAttachSubclass" }
        check(wmSketchifyDetach != 0) { "RegisterWindowMessageW failed for SketchifyDetachSubclass" }
        globalSubclassStub
        globalAttachHookStub
    }

    private fun downcall(lookup: SymbolLookup, name: String, descriptor: FunctionDescriptor): MethodHandle {
        val symbol = lookup.find(name).orElseThrow { UnsatisfiedLinkError("Missing Win32 symbol: $name") }
        return linker.downcallHandle(symbol, descriptor)
    }

    fun getCurrentProcessId(): Int = getCurrentProcessIdHandle.invoke() as Int

    fun getCurrentThreadId(): Int = getCurrentThreadIdHandle.invoke() as Int

    fun queryPerformanceFrequency(): Long = Arena.ofConfined().use { arena ->
        val freqSegment = arena.allocate(ValueLayout.JAVA_LONG)
        val ok = queryPerformanceFrequencyHandle.invoke(freqSegment) as Int
        if (ok != 0) freqSegment.get(ValueLayout.JAVA_LONG, 0L) else 0L
    }

    fun findWindow(className: String?, title: String): MemorySegment = Arena.ofConfined().use { arena ->
        val classSeg = if (className != null) arena.allocateFrom(className, StandardCharsets.UTF_16LE) else MemorySegment.NULL
        val titleSeg = arena.allocateFrom(title, StandardCharsets.UTF_16LE)
        findWindowWHandle.invoke(classSeg, titleSeg) as MemorySegment
    }

    fun getWindowThreadAndProcessId(hwnd: MemorySegment): Pair<Int, Int> {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return 0 to 0
        return Arena.ofConfined().use { arena ->
            val pidSegment = arena.allocate(ValueLayout.JAVA_INT)
            val threadId = getWindowThreadProcessIdHandle.invoke(hwnd, pidSegment) as Int
            threadId to pidSegment.get(ValueLayout.JAVA_INT, 0L)
        }
    }

    fun getWindowText(hwnd: MemorySegment): String {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return ""
        return Arena.ofConfined().use { arena ->
            val maxChars = 512
            val buffer = arena.allocate(ValueLayout.JAVA_CHAR, maxChars.toLong())
            val length = getWindowTextWHandle.invoke(hwnd, buffer, maxChars) as Int
            readUtf16Chars(buffer, length)
        }
    }

    fun getClassName(hwnd: MemorySegment): String {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return ""
        return Arena.ofConfined().use { arena ->
            val maxChars = 256
            val buffer = arena.allocate(ValueLayout.JAVA_CHAR, maxChars.toLong())
            val length = getClassNameWHandle.invoke(hwnd, buffer, maxChars) as Int
            readUtf16Chars(buffer, length)
        }
    }

    fun getWindowAreaPx(hwnd: MemorySegment): Long {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return 0L
        return Arena.ofConfined().use { arena ->
            val rect = arena.allocate(Win32PointerLayouts.RECT_LAYOUT)
            val ok = getWindowRectHandle.invoke(hwnd, rect) as Int
            if (ok == 0) return 0L
            val width = (rect.get(ValueLayout.JAVA_INT, Win32PointerLayouts.RECT_RIGHT_OFFSET) -
                rect.get(ValueLayout.JAVA_INT, Win32PointerLayouts.RECT_LEFT_OFFSET)).coerceAtLeast(0)
            val height = (rect.get(ValueLayout.JAVA_INT, Win32PointerLayouts.RECT_BOTTOM_OFFSET) -
                rect.get(ValueLayout.JAVA_INT, Win32PointerLayouts.RECT_TOP_OFFSET)).coerceAtLeast(0)
            width.toLong() * height.toLong()
        }
    }

    fun isWindow(hwnd: MemorySegment): Boolean {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return false
        return (isWindowHandle.invoke(hwnd) as Int) != 0
    }

    fun isWindowVisible(hwnd: MemorySegment): Boolean {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return false
        return (isWindowVisibleHandle.invoke(hwnd) as Int) != 0
    }

    fun getActiveWindow(): MemorySegment = getActiveWindowHandle.invoke() as MemorySegment

    fun getForegroundWindow(): MemorySegment = getForegroundWindowHandle.invoke() as MemorySegment

    fun enumTopLevelWindows(visitor: (MemorySegment) -> Boolean) {
        runEnumCallback(visitor) { stub -> enumWindowsHandle.invoke(stub, 0L) }
    }

    fun enumChildWindows(parentHwnd: MemorySegment, visitor: (MemorySegment) -> Boolean) {
        if (parentHwnd == MemorySegment.NULL || parentHwnd.address() == 0L) return
        runEnumCallback(visitor) { stub -> enumChildWindowsHandle.invoke(parentHwnd, stub, 0L) }
    }

    fun registerWindowMessage(name: String): Int = Arena.ofConfined().use { arena ->
        val nameSeg = arena.allocateFrom(name, StandardCharsets.UTF_16LE)
        registerWindowMessageWHandle.invoke(nameSeg) as Int
    }

    fun sendMessage(hwnd: MemorySegment, msg: Int, wParam: Long, lParam: Long): Long =
        sendMessageWHandle.invoke(hwnd, msg, wParam, lParam) as Long

    fun setCallWndProcHook(threadId: Int): MemorySegment =
        setWindowsHookExWHandle.invoke(
            Win32PointerLayouts.WH_CALLWNDPROC,
            globalAttachHookStub,
            MemorySegment.NULL,
            threadId,
        ) as MemorySegment

    fun unhookWindowsHookEx(hookHandle: MemorySegment): Boolean {
        if (hookHandle == MemorySegment.NULL || hookHandle.address() == 0L) return false
        return (unhookWindowsHookExHandle.invoke(hookHandle) as Int) != 0
    }

    fun callNextHookEx(nCode: Int, wParam: Long, lParam: MemorySegment): Long =
        callNextHookExHandle.invoke(MemorySegment.NULL, nCode, wParam, lParam) as Long

    fun setWindowSubclass(hwnd: MemorySegment, procStub: MemorySegment, subclassId: Long, refData: Long): Boolean =
        (setWindowSubclassHandle.invoke(hwnd, procStub, subclassId, refData) as Int) != 0

    fun removeWindowSubclass(hwnd: MemorySegment, procStub: MemorySegment, subclassId: Long): Boolean =
        (removeWindowSubclassHandle.invoke(hwnd, procStub, subclassId) as Int) != 0

    fun defSubclassProc(hwnd: MemorySegment, msg: Int, wParam: Long, lParam: Long): Long =
        defSubclassProcHandle.invoke(hwnd, msg, wParam, lParam) as Long

    fun getPointerType(pointerId: Int, outPointerType: MemorySegment): Boolean =
        (getPointerTypeHandle.invoke(pointerId, outPointerType) as Int) != 0

    fun getPointerPenInfoHistory(pointerId: Int, inOutCount: MemorySegment, buffer: MemorySegment): Boolean =
        (getPointerPenInfoHistoryHandle.invoke(pointerId, inOutCount, buffer) as Int) != 0

    fun screenToClient(hwnd: MemorySegment, pointSegment: MemorySegment): Boolean =
        (screenToClientHandle.invoke(hwnd, pointSegment) as Int) != 0

    private fun readUtf16Chars(buffer: MemorySegment, length: Int): String {
        if (length <= 0) return ""
        val chars = CharArray(length) { i -> buffer.get(ValueLayout.JAVA_CHAR, i.toLong() * 2L) }
        return String(chars)
    }

    private inline fun runEnumCallback(
        noinline visitor: (MemorySegment) -> Boolean,
        invokeEnum: (MemorySegment) -> Unit,
    ) {
        val receiver = EnumWindowsCallback(visitor)
        val callbackMethod = MethodHandles.lookup().findVirtual(
            EnumWindowsCallback::class.java,
            "onWindow",
            MethodType.methodType(Int::class.javaPrimitiveType, MemorySegment::class.java, Long::class.javaPrimitiveType),
        ).bindTo(receiver)

        Arena.ofConfined().use { arena ->
            val stub = linker.upcallStub(callbackMethod, ENUM_WINDOWS_PROC_DESCRIPTOR, arena)
            invokeEnum(stub)
        }
    }

    private class EnumWindowsCallback(
        private val visitor: (MemorySegment) -> Boolean,
    ) {
        @Suppress("unused", "UNUSED_PARAMETER")
        fun onWindow(hwnd: MemorySegment, lParam: Long): Int = try {
            if (visitor(hwnd)) 1 else 0
        } catch (_: Throwable) {
            0
        }
    }
}

/**
 * Permanent upcall dispatch table backing [Win32PointerNative.globalSubclassStub] and
 * [Win32PointerNative.globalAttachHookStub]. Because both upcall stubs live in [Arena.global],
 * native trampoline code is never freed while `AWT-Windows` is executing or unwinding.
 */
internal object Win32SubclassRouter {
    internal class PendingAttach(
        val sessionId: Long,
        val hwnd: MemorySegment,
        val attached: AtomicBoolean = AtomicBoolean(false),
    )

    internal val activeSessions = ConcurrentHashMap<Long, SubclassSession>()
    internal val pendingAttaches = ConcurrentHashMap<Long, PendingAttach>()

    @Suppress("unused", "UNUSED_PARAMETER")
    fun dispatchSubclassProc(
        hwnd: MemorySegment,
        msg: Int,
        wParam: Long,
        lParam: Long,
        subclassId: Long,
        refData: Long,
    ): Long = try {
        val session = activeSessions[refData]
        if (session == null) {
            Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
        } else {
            session.onWindowMessage(hwnd, msg, wParam, lParam)
        }
    } catch (_: Throwable) {
        safeDefSubclassProc(hwnd, msg, wParam, lParam)
    }

    @Suppress("unused")
    fun dispatchCallWndProc(nCode: Int, wParam: Long, lParam: MemorySegment): Long = try {
        if (nCode >= 0 && lParam != MemorySegment.NULL && lParam.address() != 0L) {
            val msg = lParam.get(ValueLayout.JAVA_INT, Win32PointerLayouts.CWP_MESSAGE_OFFSET)
            if (msg == Win32PointerNative.wmSketchifyAttach) {
                val sessionId = lParam.get(ValueLayout.JAVA_LONG, Win32PointerLayouts.CWP_WPARAM_OFFSET)
                val hwnd = lParam.get(ValueLayout.ADDRESS, Win32PointerLayouts.CWP_HWND_OFFSET)
                val pending = pendingAttaches.remove(sessionId)
                if (pending != null && pending.hwnd.address() == hwnd.address()) {
                    val installed = Win32PointerNative.setWindowSubclass(
                        hwnd = hwnd,
                        procStub = Win32PointerNative.globalSubclassStub,
                        subclassId = sessionId,
                        refData = sessionId,
                    )
                    pending.attached.set(installed)
                }
            }
        }
        Win32PointerNative.callNextHookEx(nCode, wParam, lParam)
    } catch (_: Throwable) {
        try {
            Win32PointerNative.callNextHookEx(nCode, wParam, lParam)
        } catch (_: Throwable) {
            0L
        }
    }

    private fun safeDefSubclassProc(hwnd: MemorySegment, msg: Int, wParam: Long, lParam: Long): Long = try {
        Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
    } catch (_: Throwable) {
        0L
    }
}

internal class SubclassSession(
    val sessionId: Long,
    val hwnd: MemorySegment,
    val ownerThreadId: Int,
    private val qpcFrequencyHz: Long,
    private val consumePredicate: (Float, Float) -> Boolean,
    private val emitSamples: (List<StylusSample>) -> Unit,
) {
    val detaching = AtomicBoolean(false)
    val subclassRemoved = AtomicBoolean(false)
    private val buffersClosed = AtomicBoolean(false)
    private val bufferLock = ReentrantReadWriteLock()

    private var scratchArena: Arena? = Arena.ofShared()
    private var pointerTypeSegment: MemorySegment = scratchArena!!.allocate(ValueLayout.JAVA_INT)
    private var entriesCountSegment: MemorySegment = scratchArena!!.allocate(ValueLayout.JAVA_INT)
    private var originPointSegment: MemorySegment = scratchArena!!.allocate(Win32PointerLayouts.POINT_LAYOUT)

    private var historyBufferArena: Arena? = Arena.ofShared()
    private var historyBuffer: MemorySegment = historyBufferArena!!.allocate(
        Win32PointerLayouts.POINTER_PEN_INFO_LAYOUT,
        INITIAL_HISTORY_CAPACITY.toLong(),
    )
    private var historyBufferCapacity: Int = INITIAL_HISTORY_CAPACITY

    // Accessed exclusively on the HWND's owning Win32 thread while holding bufferLock.readLock().
    private val packetScratch = ArrayList<RawWinPenPacket>(INITIAL_HISTORY_CAPACITY)
    private var activeConsumedPointerId: Int = NO_POINTER_ID
    private var lastClientX: Float = 0f
    private var lastClientY: Float = 0f

    fun onWindowMessage(hwnd: MemorySegment, msg: Int, wParam: Long, lParam: Long): Long {
        if (msg == Win32PointerNative.wmSketchifyDetach && wParam == sessionId) {
            detaching.set(true)
            Win32SubclassRouter.activeSessions.remove(sessionId)
            val removed = if (subclassRemoved.compareAndSet(false, true)) {
                Win32PointerNative.removeWindowSubclass(hwnd, Win32PointerNative.globalSubclassStub, sessionId)
            } else {
                true
            }
            return if (removed) 1L else 0L
        }

        if (msg == Win32PointerLayouts.WM_NCDESTROY) {
            detaching.set(true)
            Win32SubclassRouter.activeSessions.remove(sessionId)
            if (subclassRemoved.compareAndSet(false, true)) {
                Win32PointerNative.removeWindowSubclass(hwnd, Win32PointerNative.globalSubclassStub, sessionId)
            }
            tryCloseBuffersNonBlocking()
            return Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
        }

        val action = mapMessageToAction(msg) ?: return Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)

        val readLock = bufferLock.readLock()
        if (!readLock.tryLock()) {
            return Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
        }
        try {
            if (detaching.get() || buffersClosed.get()) {
                return Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
            }
            val consumed = handlePointerMessage(hwnd, action, wParam)
            return if (consumed) 0L else Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
        } finally {
            readLock.unlock()
        }
    }

    fun closeBuffersBlocking() {
        val writeLock = bufferLock.writeLock()
        writeLock.lock()
        try {
            closeBuffersLocked()
        } finally {
            writeLock.unlock()
        }
    }

    private fun tryCloseBuffersNonBlocking() {
        val writeLock = bufferLock.writeLock()
        if (!writeLock.tryLock()) return
        try {
            closeBuffersLocked()
        } finally {
            writeLock.unlock()
        }
    }

    private fun closeBuffersLocked() {
        if (!buffersClosed.compareAndSet(false, true)) return
        historyBufferArena?.close()
        historyBufferArena = null
        historyBuffer = MemorySegment.NULL
        historyBufferCapacity = 0

        scratchArena?.close()
        scratchArena = null
        pointerTypeSegment = MemorySegment.NULL
        entriesCountSegment = MemorySegment.NULL
        originPointSegment = MemorySegment.NULL
        activeConsumedPointerId = NO_POINTER_ID
    }

    private fun handlePointerMessage(hwnd: MemorySegment, action: StylusAction, wParam: Long): Boolean {
        val pointerId = (wParam and 0xFFFFL).toInt()

        if (action == StylusAction.MOVE) {
            val messageFlags = ((wParam ushr 16) and 0xFFFFL).toInt()
            if ((messageFlags and Win32PointerLayouts.POINTER_MESSAGE_FLAG_INCONTACT) == 0) {
                return false
            }
        }

        if (action == StylusAction.CANCEL) {
            return handlePointerCancel(hwnd, pointerId)
        }

        if (action == StylusAction.UP) {
            return handlePointerUp(hwnd, pointerId)
        }

        if (!isPenPointer(pointerId)) return false

        val decoded = decodePointerHistory(hwnd, pointerId, action)
        if (decoded.isEmpty()) return false

        return when (action) {
            StylusAction.DOWN -> {
                val first = decoded.first()
                if (!safeConsumePredicate(first.xPx, first.yPx)) {
                    false
                } else {
                    activeConsumedPointerId = pointerId
                    val latest = decoded.last()
                    lastClientX = latest.xPx
                    lastClientY = latest.yPx
                    emitSamples(decoded)
                    true
                }
            }

            StylusAction.MOVE -> {
                if (activeConsumedPointerId != pointerId) return false
                val latest = decoded.last()
                lastClientX = latest.xPx
                lastClientY = latest.yPx
                emitSamples(decoded)
                true
            }

            StylusAction.UP, StylusAction.CANCEL -> false
        }
    }

    private fun handlePointerUp(hwnd: MemorySegment, pointerId: Int): Boolean {
        if (activeConsumedPointerId != pointerId) return false
        activeConsumedPointerId = NO_POINTER_ID

        val decoded = if (isPenPointer(pointerId)) {
            decodePointerHistory(hwnd, pointerId, StylusAction.UP)
        } else {
            emptyList()
        }

        if (decoded.isNotEmpty()) {
            val latest = decoded.last()
            lastClientX = latest.xPx
            lastClientY = latest.yPx
            emitSamples(decoded)
        } else {
            emitSamples(listOf(syntheticTerminalSample(StylusAction.UP)))
        }

        return true
    }

    private fun handlePointerCancel(hwnd: MemorySegment, pointerId: Int): Boolean {
        if (activeConsumedPointerId != pointerId) return false
        activeConsumedPointerId = NO_POINTER_ID

        val decoded = if (isPenPointer(pointerId)) {
            decodePointerHistory(hwnd, pointerId, StylusAction.CANCEL)
        } else {
            emptyList()
        }

        if (decoded.isNotEmpty()) {
            emitSamples(decoded)
        } else {
            emitSamples(listOf(syntheticTerminalSample(StylusAction.CANCEL)))
        }

        return false
    }

    private fun syntheticTerminalSample(action: StylusAction): StylusSample = StylusSample(
        xPx = lastClientX,
        yPx = lastClientY,
        pressure = 0f,
        isBarrelPressed = false,
        isEraserTip = false,
        action = action,
        timestampUs = System.nanoTime() / 1_000L,
    )

    private fun isPenPointer(pointerId: Int): Boolean {
        if (!Win32PointerNative.getPointerType(pointerId, pointerTypeSegment)) return false
        return pointerTypeSegment.get(ValueLayout.JAVA_INT, 0L) == Win32PointerLayouts.PT_PEN
    }

    private fun decodePointerHistory(
        hwnd: MemorySegment,
        pointerId: Int,
        action: StylusAction,
    ): List<StylusSample> {
        val count = fetchPenHistoryIntoReusableBuffer(pointerId)
        if (count <= 0) return emptyList()

        originPointSegment.set(ValueLayout.JAVA_INT, Win32PointerLayouts.POINT_X_OFFSET, 0)
        originPointSegment.set(ValueLayout.JAVA_INT, Win32PointerLayouts.POINT_Y_OFFSET, 0)
        val hasOrigin = Win32PointerNative.screenToClient(hwnd, originPointSegment)
        val originX = if (hasOrigin) {
            -originPointSegment.get(ValueLayout.JAVA_INT, Win32PointerLayouts.POINT_X_OFFSET).toFloat()
        } else {
            0f
        }
        val originY = if (hasOrigin) {
            -originPointSegment.get(ValueLayout.JAVA_INT, Win32PointerLayouts.POINT_Y_OFFSET).toFloat()
        } else {
            0f
        }

        packetScratch.clear()
        for (i in 0 until count) {
            packetScratch.add(Win32PointerLayouts.readPenPacket(historyBuffer, i, qpcFrequencyHz))
        }
        return WinPointerPacketDecoder.decodeHistory(packetScratch, action, originX, originY)
    }

    private fun fetchPenHistoryIntoReusableBuffer(pointerId: Int): Int =
        PenHistoryFetcher.fetchWithGrowth(
            initialCapacity = historyBufferCapacity,
            maxCapacity = MAX_HISTORY_CAPACITY,
            query = { capacity ->
                entriesCountSegment.set(ValueLayout.JAVA_INT, 0L, capacity)
                val ok = Win32PointerNative.getPointerPenInfoHistory(pointerId, entriesCountSegment, historyBuffer)
                val count = entriesCountSegment.get(ValueLayout.JAVA_INT, 0L)
                val headerHistory = if (ok && count > 0) Win32PointerLayouts.readHistoryCount(historyBuffer, 0) else 0
                PenHistoryFetcher.QueryResult(
                    succeeded = ok,
                    entriesCount = count,
                    headerHistoryCount = headerHistory,
                )
            },
            growTo = { newCapacity ->
                val replacementArena = Arena.ofShared()
                val replacementBuffer = replacementArena.allocate(
                    Win32PointerLayouts.POINTER_PEN_INFO_LAYOUT,
                    newCapacity.toLong(),
                )
                historyBufferArena?.close()
                historyBufferArena = replacementArena
                historyBuffer = replacementBuffer
                historyBufferCapacity = newCapacity
                newCapacity
            },
        )

    private fun safeConsumePredicate(clientXPx: Float, clientYPx: Float): Boolean = try {
        consumePredicate(clientXPx, clientYPx)
    } catch (_: Throwable) {
        false
    }

    private fun mapMessageToAction(msg: Int): StylusAction? = when (msg) {
        Win32PointerLayouts.WM_POINTERDOWN -> StylusAction.DOWN
        Win32PointerLayouts.WM_POINTERUPDATE -> StylusAction.MOVE
        Win32PointerLayouts.WM_POINTERUP -> StylusAction.UP
        Win32PointerLayouts.WM_POINTERCAPTURECHANGED -> StylusAction.CANCEL
        else -> null
    }

    companion object {
        private const val INITIAL_HISTORY_CAPACITY: Int = 64
        private const val MAX_HISTORY_CAPACITY: Int = 4096
        private const val NO_POINTER_ID: Int = -1
    }
}

/**
 * Windows `WM_POINTER` stylus input bridge implemented via Java 25 FFM (`java.lang.foreign`)
 * with zero external native libraries and zero reflective JDK `--add-opens`.
 *
 * All `SetWindowSubclass` / `RemoveWindowSubclass` operations execute on the target `HWND`'s
 * owning Win32 thread (typically `AWT-Windows`), and the permanent upcall trampoline lives in
 * [Arena.global] so detaching never frees native code underneath an in-flight callback.
 *
 * @param consumePredicate Runs synchronously on the Win32 `AWT-Windows` thread while holding
 *   `bufferLock.readLock()`. Must remain strictly lock-free (never acquiring Swing/Compose locks).
 */
class Win32PointerBridge(
    private val consumePredicate: (clientXPx: Float, clientYPx: Float) -> Boolean = { _, _ -> true },
) : StylusInputSource {

    private val _samples = MutableSharedFlow<List<StylusSample>>(
        replay = 0,
        extraBufferCapacity = SAMPLE_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val samples: SharedFlow<List<StylusSample>> = _samples.asSharedFlow()

    private val lifecycleLock = Any()
    private var currentSession: SubclassSession? = null

    fun attach(window: Window) {
        if (!isWindowsOs()) return
        require(window.isDisplayable) {
            "Window must be displayable (native peer created) before attaching Win32PointerBridge."
        }

        synchronized(lifecycleLock) {
            if (currentSession != null) {
                detachInternal()
            }

            Win32PointerNative.ensureInitialized()

            val targetHwnd = resolveTargetHwnd(window)
            val (ownerThreadId, ownerPid) = Win32PointerNative.getWindowThreadAndProcessId(targetHwnd)
            check(ownerThreadId != 0 && ownerPid == Win32PointerNative.getCurrentProcessId()) {
                "Resolved HWND 0x${targetHwnd.address().toString(16)} is not owned by the current process."
            }

            val sessionId = nextSubclassId.getAndIncrement()
            val qpcFrequencyHz = Win32PointerNative.queryPerformanceFrequency()
            val session = SubclassSession(
                sessionId = sessionId,
                hwnd = targetHwnd,
                ownerThreadId = ownerThreadId,
                qpcFrequencyHz = qpcFrequencyHz,
                consumePredicate = consumePredicate,
                emitSamples = { batch -> _samples.tryEmit(batch) },
            )

            Win32SubclassRouter.activeSessions[sessionId] = session
            val installed = try {
                installSubclassOnOwningThread(targetHwnd, ownerThreadId, sessionId)
            } catch (t: Throwable) {
                Win32SubclassRouter.activeSessions.remove(sessionId)
                session.closeBuffersBlocking()
                throw t
            }

            if (!installed) {
                Win32SubclassRouter.activeSessions.remove(sessionId)
                session.closeBuffersBlocking()
                error("Win32 SetWindowSubclass failed for HWND 0x${targetHwnd.address().toString(16)}")
            }

            currentSession = session
        }
    }

    fun detach() {
        synchronized(lifecycleLock) {
            detachInternal()
        }
    }

    private fun detachInternal() {
        val session = currentSession ?: return
        currentSession = null
        session.detaching.set(true)

        if (!session.subclassRemoved.get() && Win32PointerNative.isWindow(session.hwnd)) {
            val currentThreadId = Win32PointerNative.getCurrentThreadId()
            if (currentThreadId == session.ownerThreadId) {
                Win32SubclassRouter.activeSessions.remove(session.sessionId)
                if (session.subclassRemoved.compareAndSet(false, true)) {
                    Win32PointerNative.removeWindowSubclass(
                        session.hwnd,
                        Win32PointerNative.globalSubclassStub,
                        session.sessionId,
                    )
                }
            } else {
                // Synchronous SendMessageW executes RemoveWindowSubclass inside subclassProc on AWT-Windows.
                Win32PointerNative.sendMessage(
                    hwnd = session.hwnd,
                    msg = Win32PointerNative.wmSketchifyDetach,
                    wParam = session.sessionId,
                    lParam = 0L,
                )
            }
        }

        Win32SubclassRouter.activeSessions.remove(session.sessionId)
        session.closeBuffersBlocking()
    }

    private fun installSubclassOnOwningThread(
        targetHwnd: MemorySegment,
        ownerThreadId: Int,
        sessionId: Long,
    ): Boolean {
        val currentThreadId = Win32PointerNative.getCurrentThreadId()
        if (currentThreadId == ownerThreadId) {
            return Win32PointerNative.setWindowSubclass(
                hwnd = targetHwnd,
                procStub = Win32PointerNative.globalSubclassStub,
                subclassId = sessionId,
                refData = sessionId,
            )
        }

        val pending = Win32SubclassRouter.PendingAttach(sessionId = sessionId, hwnd = targetHwnd)
        Win32SubclassRouter.pendingAttaches[sessionId] = pending
        val hook = Win32PointerNative.setCallWndProcHook(ownerThreadId)
        if (hook == MemorySegment.NULL || hook.address() == 0L) {
            Win32SubclassRouter.pendingAttaches.remove(sessionId)
            return false
        }

        try {
            Win32PointerNative.sendMessage(
                hwnd = targetHwnd,
                msg = Win32PointerNative.wmSketchifyAttach,
                wParam = sessionId,
                lParam = 0L,
            )
            return pending.attached.get()
        } finally {
            Win32PointerNative.unhookWindowsHookEx(hook)
            Win32SubclassRouter.pendingAttaches.remove(sessionId)
        }
    }

    /**
     * Resolves the top-level AWT `HWND` and prefers its heavyweight `SunAwtCanvas` child
     * (used by Compose Desktop's Skiko `SkiaLayer`), falling back to the top-level `HWND`.
     */
    internal fun resolveTargetHwnd(window: Window): MemorySegment {
        val topHwnd = resolveTopLevelHwnd(window)
        val childCandidates = mutableListOf<WindowCandidate>()
        Win32PointerNative.enumChildWindows(topHwnd) { childHwnd ->
            val className = Win32PointerNative.getClassName(childHwnd)
            if (className == Win32PointerLayouts.CLASS_SUN_AWT_CANVAS) {
                childCandidates.add(
                    WindowCandidate(
                        hwnd = childHwnd,
                        className = className,
                        title = "",
                        isVisible = Win32PointerNative.isWindowVisible(childHwnd),
                        areaPx = Win32PointerNative.getWindowAreaPx(childHwnd),
                    ),
                )
            }
            true
        }
        return Win32WindowSelection.selectBestCanvasChild(childCandidates) ?: topHwnd
    }

    private fun resolveTopLevelHwnd(window: Window): MemorySegment {
        val currentPid = Win32PointerNative.getCurrentProcessId()
        val expectedClass = Win32WindowSelection.expectedTopLevelClass(window)
        val title = extractWindowTitle(window)

        if (!title.isNullOrEmpty()) {
            val directMatch = Win32PointerNative.findWindow(expectedClass, title)
            if (isOwnedByProcessWithClass(directMatch, currentPid, expectedClass)) {
                return directMatch
            }
        }

        val candidates = mutableListOf<WindowCandidate>()
        Win32PointerNative.enumTopLevelWindows { hwnd ->
            val (_, pid) = Win32PointerNative.getWindowThreadAndProcessId(hwnd)
            if (pid == currentPid) {
                val className = Win32PointerNative.getClassName(hwnd)
                if (className in Win32PointerLayouts.AWT_TOP_LEVEL_CLASSES) {
                    candidates.add(
                        WindowCandidate(
                            hwnd = hwnd,
                            className = className,
                            title = Win32PointerNative.getWindowText(hwnd),
                            isVisible = Win32PointerNative.isWindowVisible(hwnd),
                            areaPx = Win32PointerNative.getWindowAreaPx(hwnd),
                        ),
                    )
                }
            }
            true
        }

        val foreground = Win32PointerNative.getForegroundWindow()
        val active = Win32PointerNative.getActiveWindow()
        return Win32WindowSelection.selectTopLevelWindow(
            candidates = candidates,
            expectedClassName = expectedClass,
            expectedTitle = title,
            foregroundHwnd = foreground,
            activeHwnd = active,
        ) ?: error("Could not resolve native Win32 $expectedClass HWND for window '${title ?: window.name}'.")
    }

    private fun isOwnedByProcessWithClass(
        hwnd: MemorySegment,
        expectedPid: Int,
        expectedClass: String,
    ): Boolean {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return false
        val (_, pid) = Win32PointerNative.getWindowThreadAndProcessId(hwnd)
        if (pid != expectedPid) return false
        return Win32PointerNative.getClassName(hwnd) == expectedClass
    }

    private fun extractWindowTitle(window: Window): String? = when (window) {
        is Frame -> window.title
        is Dialog -> window.title
        else -> null
    }

    private fun isWindowsOs(): Boolean =
        System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)

    companion object {
        private const val SAMPLE_BUFFER_CAPACITY: Int = 256
        private val nextSubclassId = AtomicLong(1L)
    }
}

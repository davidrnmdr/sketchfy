package com.sketchfy.desktop.stylus

import com.sketchfy.domain.model.StylusAction
import com.sketchfy.domain.model.StylusSample
import com.sketchfy.ink.input.RawWinPenPacket
import com.sketchfy.ink.input.StylusInputSource
import com.sketchfy.ink.input.WinPointerPacketDecoder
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * Exact Windows x64 ABI struct layouts and constants for `winuser.h` WM_POINTER APIs.
 */
internal object Win32PointerLayouts {
    const val WM_NCDESTROY: Int = 0x0082
    const val WM_POINTERUPDATE: Int = 0x0245
    const val WM_POINTERDOWN: Int = 0x0246
    const val WM_POINTERUP: Int = 0x0247
    const val WM_POINTERCAPTURECHANGED: Int = 0x024C

    const val PT_PEN: Int = 3
    const val POINTER_MESSAGE_FLAG_INCONTACT: Int = 0x00000004
    const val PEN_MASK_PRESSURE: Int = 0x00000001

    private const val MICROSECONDS_PER_SECOND: Long = 1_000_000L
    private const val MICROSECONDS_PER_MILLISECOND: Long = 1_000L

    val POINT_LAYOUT: StructLayout = MemoryLayout.structLayout(
        ValueLayout.JAVA_INT.withName("x"),
        ValueLayout.JAVA_INT.withName("y"),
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
    private val PERF_COUNT_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(
        groupElement("pointerInfo"),
        groupElement("PerformanceCount"),
    )
    private val PEN_FLAGS_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(groupElement("penFlags"))
    private val PEN_MASK_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(groupElement("penMask"))
    private val PRESSURE_OFFSET: Long = POINTER_PEN_INFO_LAYOUT.byteOffset(groupElement("pressure"))

    val POINT_X_OFFSET: Long = POINT_LAYOUT.byteOffset(groupElement("x"))
    val POINT_Y_OFFSET: Long = POINT_LAYOUT.byteOffset(groupElement("y"))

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

/**
 * Lazily bound Java 25 FFM downcalls for `user32.dll`, `comctl32.dll`, and `kernel32.dll`.
 */
internal object Win32PointerNative {
    private val linker: Linker = Linker.nativeLinker()
    private val globalArena: Arena = Arena.global()

    private val user32: SymbolLookup by lazy { SymbolLookup.libraryLookup("user32.dll", globalArena) }
    private val comctl32: SymbolLookup by lazy { SymbolLookup.libraryLookup("comctl32.dll", globalArena) }
    private val kernel32: SymbolLookup by lazy { SymbolLookup.libraryLookup("kernel32.dll", globalArena) }

    val SUBCLASS_PROC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG, // LRESULT
        ValueLayout.ADDRESS,   // HWND
        ValueLayout.JAVA_INT,  // UINT uMsg
        ValueLayout.JAVA_LONG, // WPARAM
        ValueLayout.JAVA_LONG, // LPARAM
        ValueLayout.JAVA_LONG, // UINT_PTR uIdSubclass
        ValueLayout.JAVA_LONG, // DWORD_PTR dwRefData
    )

    private val ENUM_WINDOWS_PROC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,  // BOOL
        ValueLayout.ADDRESS,   // HWND
        ValueLayout.JAVA_LONG, // LPARAM
    )

    private val getCurrentProcessIdHandle: MethodHandle by lazy {
        downcall(kernel32, "GetCurrentProcessId", FunctionDescriptor.of(ValueLayout.JAVA_INT))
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
    private val isWindowVisibleHandle: MethodHandle by lazy {
        downcall(
            user32,
            "IsWindowVisible",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
        )
    }
    private val getActiveWindowHandle: MethodHandle by lazy {
        downcall(user32, "GetActiveWindow", FunctionDescriptor.of(ValueLayout.ADDRESS))
    }
    private val getForegroundWindowHandle: MethodHandle by lazy {
        downcall(user32, "GetForegroundWindow", FunctionDescriptor.of(ValueLayout.ADDRESS))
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

    private fun downcall(lookup: SymbolLookup, name: String, descriptor: FunctionDescriptor): MethodHandle {
        val symbol = lookup.find(name).orElseThrow { UnsatisfiedLinkError("Missing Win32 symbol: $name") }
        return linker.downcallHandle(symbol, descriptor)
    }

    fun createSubclassUpcallStub(target: MethodHandle, arena: Arena): MemorySegment =
        linker.upcallStub(target, SUBCLASS_PROC_DESCRIPTOR, arena)

    fun getCurrentProcessId(): Int = getCurrentProcessIdHandle.invoke() as Int

    fun queryPerformanceFrequency(): Long = Arena.ofConfined().use { arena ->
        val freqSegment = arena.allocate(ValueLayout.JAVA_LONG)
        val ok = queryPerformanceFrequencyHandle.invoke(freqSegment) as Int
        if (ok != 0) freqSegment.get(ValueLayout.JAVA_LONG, 0L) else 0L
    }

    fun findWindowByTitle(title: String): MemorySegment = Arena.ofConfined().use { arena ->
        val titleSegment = arena.allocateFrom(title, StandardCharsets.UTF_16LE)
        findWindowWHandle.invoke(MemorySegment.NULL, titleSegment) as MemorySegment
    }

    fun getWindowProcessId(hwnd: MemorySegment): Int {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return 0
        return Arena.ofConfined().use { arena ->
            val pidSegment = arena.allocate(ValueLayout.JAVA_INT)
            getWindowThreadProcessIdHandle.invoke(hwnd, pidSegment)
            pidSegment.get(ValueLayout.JAVA_INT, 0L)
        }
    }

    fun getWindowText(hwnd: MemorySegment): String {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return ""
        return Arena.ofConfined().use { arena ->
            val maxChars = 512
            val buffer = arena.allocate(ValueLayout.JAVA_CHAR, maxChars.toLong())
            val length = getWindowTextWHandle.invoke(hwnd, buffer, maxChars) as Int
            if (length <= 0) return ""
            val chars = CharArray(length) { i -> buffer.get(ValueLayout.JAVA_CHAR, i.toLong() * 2L) }
            String(chars)
        }
    }

    fun isWindowVisible(hwnd: MemorySegment): Boolean {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return false
        return (isWindowVisibleHandle.invoke(hwnd) as Int) != 0
    }

    fun getActiveWindow(): MemorySegment = getActiveWindowHandle.invoke() as MemorySegment

    fun getForegroundWindow(): MemorySegment = getForegroundWindowHandle.invoke() as MemorySegment

    fun enumTopLevelWindows(visitor: (MemorySegment) -> Boolean) {
        val receiver = EnumWindowsCallback(visitor)
        val callbackMethod = MethodHandles.lookup().findVirtual(
            EnumWindowsCallback::class.java,
            "onWindow",
            MethodType.methodType(Int::class.javaPrimitiveType, MemorySegment::class.java, Long::class.javaPrimitiveType),
        ).bindTo(receiver)

        Arena.ofConfined().use { arena ->
            val stub = linker.upcallStub(callbackMethod, ENUM_WINDOWS_PROC_DESCRIPTOR, arena)
            enumWindowsHandle.invoke(stub, 0L)
        }
    }

    fun setWindowSubclass(hwnd: MemorySegment, procStub: MemorySegment, subclassId: Long): Boolean =
        (setWindowSubclassHandle.invoke(hwnd, procStub, subclassId, 0L) as Int) != 0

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
 * Windows `WM_POINTER` stylus input bridge implemented via Java 25 FFM (`java.lang.foreign`)
 * with zero external native libraries and zero reflective JDK `--add-opens`.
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
    private val callbackLock = ReentrantReadWriteLock()
    private val detached = AtomicBoolean(true)

    @Volatile
    private var attachedHwnd: MemorySegment = MemorySegment.NULL
    @Volatile
    private var attachedSubclassId: Long = 0L
    @Volatile
    private var subclassStub: MemorySegment = MemorySegment.NULL
    private val subclassRemoved = AtomicBoolean(true)

    private var sessionArena: Arena? = null
    private var pointerTypeSegment: MemorySegment = MemorySegment.NULL
    private var entriesCountSegment: MemorySegment = MemorySegment.NULL
    private var originPointSegment: MemorySegment = MemorySegment.NULL

    private var historyBufferArena: Arena? = null
    private var historyBuffer: MemorySegment = MemorySegment.NULL
    private var historyBufferCapacity: Int = 0
    private var qpcFrequencyHz: Long = 0L

    // Accessed only on the Win32 message-pump thread inside subclassProc while holding callbackLock.readLock().
    private val packetScratch = ArrayList<RawWinPenPacket>(INITIAL_HISTORY_CAPACITY)
    private var activeConsumedPointerId: Int = NO_POINTER_ID
    private var lastClientX: Float = 0f
    private var lastClientY: Float = 0f

    fun attach(window: Window) {
        if (!isWindowsOs()) return

        synchronized(lifecycleLock) {
            if (!detached.get() || sessionArena != null || historyBufferArena != null) {
                detachInternal()
            }

            val hwnd = resolveHwnd(window)
            val newSessionArena = Arena.ofShared()
            val newHistoryArena = Arena.ofShared()
            val subclassId = nextSubclassId.getAndIncrement()

            try {
                val procHandle = MethodHandles.lookup().findVirtual(
                    Win32PointerBridge::class.java,
                    "subclassProc",
                    MethodType.methodType(
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Int::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                    ),
                ).bindTo(this)

                val stub = Win32PointerNative.createSubclassUpcallStub(procHandle, newSessionArena)
                val typeSeg = newSessionArena.allocate(ValueLayout.JAVA_INT)
                val countSeg = newSessionArena.allocate(ValueLayout.JAVA_INT)
                val originSeg = newSessionArena.allocate(Win32PointerLayouts.POINT_LAYOUT)
                val histBuf = newHistoryArena.allocate(
                    Win32PointerLayouts.POINTER_PEN_INFO_LAYOUT,
                    INITIAL_HISTORY_CAPACITY.toLong(),
                )

                qpcFrequencyHz = Win32PointerNative.queryPerformanceFrequency()
                attachedHwnd = hwnd
                attachedSubclassId = subclassId
                subclassStub = stub
                sessionArena = newSessionArena
                pointerTypeSegment = typeSeg
                entriesCountSegment = countSeg
                originPointSegment = originSeg
                historyBufferArena = newHistoryArena
                historyBuffer = histBuf
                historyBufferCapacity = INITIAL_HISTORY_CAPACITY
                activeConsumedPointerId = NO_POINTER_ID
                subclassRemoved.set(false)
                detached.set(false)

                if (!Win32PointerNative.setWindowSubclass(hwnd, stub, subclassId)) {
                    detached.set(true)
                    subclassRemoved.set(true)
                    error("Win32 SetWindowSubclass failed for HWND 0x${hwnd.address().toString(16)}")
                }
            } catch (t: Throwable) {
                detached.set(true)
                subclassRemoved.set(true)
                attachedHwnd = MemorySegment.NULL
                subclassStub = MemorySegment.NULL
                historyBufferArena = null
                sessionArena = null
                newHistoryArena.close()
                newSessionArena.close()
                throw t
            }
        }
    }

    fun detach() {
        synchronized(lifecycleLock) {
            detachInternal()
        }
    }

    private fun detachInternal() {
        detached.set(true)

        val hwnd = attachedHwnd
        val stub = subclassStub
        val subclassId = attachedSubclassId
        if (subclassRemoved.compareAndSet(false, true) && hwnd != MemorySegment.NULL && stub != MemorySegment.NULL) {
            Win32PointerNative.removeWindowSubclass(hwnd, stub, subclassId)
        }

        if (sessionArena == null && historyBufferArena == null) return

        // Wait for any in-flight Win32 callback to exit before releasing native memory.
        val writeLock = callbackLock.writeLock()
        writeLock.lock()
        try {
            historyBufferArena?.close()
            historyBufferArena = null
            historyBuffer = MemorySegment.NULL
            historyBufferCapacity = 0

            sessionArena?.close()
            sessionArena = null
            pointerTypeSegment = MemorySegment.NULL
            entriesCountSegment = MemorySegment.NULL
            originPointSegment = MemorySegment.NULL
            attachedHwnd = MemorySegment.NULL
            subclassStub = MemorySegment.NULL
            attachedSubclassId = 0L
            activeConsumedPointerId = NO_POINTER_ID
        } finally {
            writeLock.unlock()
        }
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private fun subclassProc(
        hwnd: MemorySegment,
        msg: Int,
        wParam: Long,
        lParam: Long,
        subclassId: Long,
        refData: Long,
    ): Long {
        if (msg == Win32PointerLayouts.WM_NCDESTROY) {
            detached.set(true)
            val stub = subclassStub
            if (subclassRemoved.compareAndSet(false, true) && stub != MemorySegment.NULL) {
                Win32PointerNative.removeWindowSubclass(hwnd, stub, subclassId)
            }
            return Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
        }

        val action = mapMessageToAction(msg) ?: return Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)

        val readLock = callbackLock.readLock()
        if (!readLock.tryLock()) {
            return Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
        }
        try {
            if (detached.get()) {
                return Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
            }
            val consumed = handlePointerMessage(hwnd, action, wParam)
            return if (consumed) 0L else Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
        } catch (_: Throwable) {
            // Never let a Java exception escape an FFM upcall stub.
            return Win32PointerNative.defSubclassProc(hwnd, msg, wParam, lParam)
        } finally {
            readLock.unlock()
        }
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
                    _samples.tryEmit(decoded)
                    true
                }
            }

            StylusAction.MOVE -> {
                if (activeConsumedPointerId != pointerId) return false
                val latest = decoded.last()
                lastClientX = latest.xPx
                lastClientY = latest.yPx
                _samples.tryEmit(decoded)
                true
            }

            StylusAction.UP -> {
                if (activeConsumedPointerId != pointerId) return false
                activeConsumedPointerId = NO_POINTER_ID
                val latest = decoded.last()
                lastClientX = latest.xPx
                lastClientY = latest.yPx
                _samples.tryEmit(decoded)
                true
            }

            StylusAction.CANCEL -> false
        }
    }

    private fun handlePointerCancel(hwnd: MemorySegment, pointerId: Int): Boolean {
        val wasConsuming = activeConsumedPointerId == pointerId
        if (wasConsuming) {
            activeConsumedPointerId = NO_POINTER_ID
        }

        val decoded = if (isPenPointer(pointerId)) {
            decodePointerHistory(hwnd, pointerId, StylusAction.CANCEL)
        } else {
            emptyList()
        }

        if (decoded.isNotEmpty() && wasConsuming) {
            _samples.tryEmit(decoded)
        } else if (wasConsuming) {
            _samples.tryEmit(
                listOf(
                    StylusSample(
                        xPx = lastClientX,
                        yPx = lastClientY,
                        pressure = 0f,
                        isBarrelPressed = false,
                        isEraserTip = false,
                        action = StylusAction.CANCEL,
                        timestampUs = System.nanoTime() / 1_000L,
                    ),
                ),
            )
        }

        // Always forward WM_POINTERCAPTURECHANGED to DefSubclassProc so window capture state remains consistent.
        return false
    }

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

    private fun fetchPenHistoryIntoReusableBuffer(pointerId: Int): Int {
        entriesCountSegment.set(ValueLayout.JAVA_INT, 0L, historyBufferCapacity)
        if (Win32PointerNative.getPointerPenInfoHistory(pointerId, entriesCountSegment, historyBuffer)) {
            return entriesCountSegment.get(ValueLayout.JAVA_INT, 0L).coerceIn(0, historyBufferCapacity)
        }

        val requiredCount = entriesCountSegment.get(ValueLayout.JAVA_INT, 0L)
        if (requiredCount <= historyBufferCapacity || requiredCount > MAX_HISTORY_CAPACITY) {
            return 0
        }

        val grownCapacity = maxOf(requiredCount, historyBufferCapacity * 2).coerceAtMost(MAX_HISTORY_CAPACITY)
        val replacementArena = Arena.ofShared()
        val replacementBuffer = replacementArena.allocate(
            Win32PointerLayouts.POINTER_PEN_INFO_LAYOUT,
            grownCapacity.toLong(),
        )
        historyBufferArena?.close()
        historyBufferArena = replacementArena
        historyBuffer = replacementBuffer
        historyBufferCapacity = grownCapacity

        entriesCountSegment.set(ValueLayout.JAVA_INT, 0L, historyBufferCapacity)
        if (!Win32PointerNative.getPointerPenInfoHistory(pointerId, entriesCountSegment, historyBuffer)) {
            return 0
        }
        return entriesCountSegment.get(ValueLayout.JAVA_INT, 0L).coerceIn(0, historyBufferCapacity)
    }

    private fun safeConsumePredicate(clientXPx: Float, clientYPx: Float): Boolean = try {
        consumePredicate(clientXPx, clientYPx)
    } catch (_: Throwable) {
        false
    }

    private fun resolveHwnd(window: Window): MemorySegment {
        val currentPid = Win32PointerNative.getCurrentProcessId()
        val title = extractWindowTitle(window)

        if (!title.isNullOrEmpty()) {
            val directMatch = Win32PointerNative.findWindowByTitle(title)
            if (isOwnedByProcess(directMatch, currentPid)) {
                return directMatch
            }
        }

        val ownedVisible = mutableListOf<MemorySegment>()
        val ownedAll = mutableListOf<MemorySegment>()
        Win32PointerNative.enumTopLevelWindows { hwnd ->
            if (isOwnedByProcess(hwnd, currentPid)) {
                ownedAll.add(hwnd)
                if (Win32PointerNative.isWindowVisible(hwnd)) {
                    ownedVisible.add(hwnd)
                }
            }
            true
        }

        if (!title.isNullOrEmpty()) {
            ownedVisible.firstOrNull { Win32PointerNative.getWindowText(it) == title }?.let { return it }
            ownedAll.firstOrNull { Win32PointerNative.getWindowText(it) == title }?.let { return it }
        }

        if (ownedVisible.size == 1) {
            return ownedVisible.single()
        }

        val foreground = Win32PointerNative.getForegroundWindow()
        if (isOwnedByProcess(foreground, currentPid)) {
            return foreground
        }

        val active = Win32PointerNative.getActiveWindow()
        if (isOwnedByProcess(active, currentPid)) {
            return active
        }

        ownedVisible.firstOrNull()?.let { return it }
        ownedAll.firstOrNull()?.let { return it }

        error("Could not resolve native Win32 HWND for window '${title ?: window.name}'.")
    }

    private fun isOwnedByProcess(hwnd: MemorySegment, expectedPid: Int): Boolean {
        if (hwnd == MemorySegment.NULL || hwnd.address() == 0L) return false
        return Win32PointerNative.getWindowProcessId(hwnd) == expectedPid
    }

    private fun extractWindowTitle(window: Window): String? = when (window) {
        is Frame -> window.title
        is Dialog -> window.title
        else -> null
    }

    private fun mapMessageToAction(msg: Int): StylusAction? = when (msg) {
        Win32PointerLayouts.WM_POINTERDOWN -> StylusAction.DOWN
        Win32PointerLayouts.WM_POINTERUPDATE -> StylusAction.MOVE
        Win32PointerLayouts.WM_POINTERUP -> StylusAction.UP
        Win32PointerLayouts.WM_POINTERCAPTURECHANGED -> StylusAction.CANCEL
        else -> null
    }

    private fun isWindowsOs(): Boolean =
        System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)

    companion object {
        private const val INITIAL_HISTORY_CAPACITY: Int = 64
        private const val MAX_HISTORY_CAPACITY: Int = 4096
        private const val SAMPLE_BUFFER_CAPACITY: Int = 256
        private const val NO_POINTER_ID: Int = -1
        private val nextSubclassId = AtomicLong(1L)
    }
}

package com.sketchify.ink.ui

import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.StylusAction
import com.sketchify.domain.model.StylusSample
import kotlin.concurrent.Volatile

enum class SurfaceLayer {
    INLINE,
    FOCUS,
}

/**
 * Window-relative pixel bounds and coordinate transform for a mounted ink draw surface.
 *
 * [leftPx]/[topPx]/[rightPx]/[bottomPx] represent the visible clipped hit-test rectangle in
 * window client pixels, while [originXPx]/[originYPx] represent the unclipped top-left origin
 * of logical `(0, 0)` (which may be negative when an inline canvas is scrolled partially off-screen).
 */
data class SurfaceViewport(
    val leftPx: Float,
    val topPx: Float,
    val rightPx: Float,
    val bottomPx: Float,
    val scale: Float,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val originXPx: Float = leftPx,
    val originYPx: Float = topPx,
) {
    fun contains(clientXPx: Float, clientYPx: Float): Boolean =
        rightPx > leftPx &&
            bottomPx > topPx &&
            clientXPx >= leftPx &&
            clientXPx <= rightPx &&
            clientYPx >= topPx &&
            clientYPx <= bottomPx

    fun toCanvasCoords(clientXPx: Float, clientYPx: Float): Pair<Float, Float> {
        val safeScale = if (scale.isFinite() && scale > 0f) scale else 1f
        val canvasX = (clientXPx - originXPx - panX) / safeScale
        val canvasY = (clientYPx - originYPx - panY) / safeScale
        return canvasX to canvasY
    }
}

data class ResolvedSurface(
    val canvasId: CanvasId,
    val layer: SurfaceLayer,
    val viewport: SurfaceViewport,
)

/**
 * Lock-free registry of visible Ink Canvas draw surfaces used by `Win32PointerBridge`
 * and stylus sample collectors.
 *
 * [shouldConsumePointer] and [hitTestSurface] read a single `@Volatile` immutable snapshot
 * without acquiring any lock, so they are safe to call synchronously from `AWT-Windows`
 * while holding `Win32PointerBridge`'s `bufferLock.readLock()`.
 */
class InkSurfaceRegistry {
    private data class Snapshot(
        val inlineSurfaces: Map<CanvasId, SurfaceViewport> = emptyMap(),
        val focusSurfaces: Map<CanvasId, SurfaceViewport> = emptyMap(),
        val focusedCanvasId: CanvasId? = null,
        val isBlockedByModal: Boolean = false,
    )

    @Volatile
    private var snapshot: Snapshot = Snapshot()
    private val writeLock = PlatformLock()

    val focusedCanvasId: CanvasId?
        get() = snapshot.focusedCanvasId

    val isBlockedByModal: Boolean
        get() = snapshot.isBlockedByModal

    fun registerSurface(
        canvasId: CanvasId,
        viewport: SurfaceViewport,
        layer: SurfaceLayer = SurfaceLayer.INLINE,
    ) = writeLock.withLock {
        val current = snapshot
        snapshot = when (layer) {
            SurfaceLayer.INLINE -> current.copy(
                inlineSurfaces = current.inlineSurfaces + (canvasId to viewport),
            )
            SurfaceLayer.FOCUS -> current.copy(
                focusSurfaces = current.focusSurfaces + (canvasId to viewport),
            )
        }
    }

    fun unregisterSurface(
        canvasId: CanvasId,
        layer: SurfaceLayer = SurfaceLayer.INLINE,
    ) = writeLock.withLock {
        val current = snapshot
        snapshot = when (layer) {
            SurfaceLayer.INLINE -> if (canvasId in current.inlineSurfaces) {
                current.copy(inlineSurfaces = current.inlineSurfaces - canvasId)
            } else {
                current
            }
            SurfaceLayer.FOCUS -> if (canvasId in current.focusSurfaces) {
                current.copy(focusSurfaces = current.focusSurfaces - canvasId)
            } else {
                current
            }
        }
    }

    fun setFocusedCanvas(canvasId: CanvasId?) = writeLock.withLock {
        val current = snapshot
        if (current.focusedCanvasId == canvasId) return@withLock
        snapshot = current.copy(focusedCanvasId = canvasId)
    }

    fun setBlockedByModal(blocked: Boolean) = writeLock.withLock {
        val current = snapshot
        if (current.isBlockedByModal == blocked) return@withLock
        snapshot = current.copy(isBlockedByModal = blocked)
    }

    fun viewportFor(canvasId: CanvasId, layer: SurfaceLayer): SurfaceViewport? {
        val snap = snapshot
        return when (layer) {
            SurfaceLayer.INLINE -> snap.inlineSurfaces[canvasId]
            SurfaceLayer.FOCUS -> snap.focusSurfaces[canvasId]
        }
    }

    /**
     * Strictly lock-free hit check executed on `AWT-Windows`.
     */
    fun shouldConsumePointer(clientXPx: Float, clientYPx: Float): Boolean {
        val snap = snapshot
        if (snap.isBlockedByModal) return false
        val focusedId = snap.focusedCanvasId
        if (focusedId != null) {
            val focusViewport = snap.focusSurfaces[focusedId] ?: return false
            return focusViewport.contains(clientXPx, clientYPx)
        }
        for (viewport in snap.inlineSurfaces.values) {
            if (viewport.contains(clientXPx, clientYPx)) return true
        }
        return false
    }

    /**
     * Strictly lock-free surface lookup honoring modal blocking and Focus-overlay precedence.
     */
    fun hitTestSurface(clientXPx: Float, clientYPx: Float): ResolvedSurface? {
        val snap = snapshot
        if (snap.isBlockedByModal) return null
        val focusedId = snap.focusedCanvasId
        if (focusedId != null) {
            val focusViewport = snap.focusSurfaces[focusedId] ?: return null
            return if (focusViewport.contains(clientXPx, clientYPx)) {
                ResolvedSurface(focusedId, SurfaceLayer.FOCUS, focusViewport)
            } else {
                null
            }
        }
        for ((canvasId, viewport) in snap.inlineSurfaces) {
            if (viewport.contains(clientXPx, clientYPx)) {
                return ResolvedSurface(canvasId, SurfaceLayer.INLINE, viewport)
            }
        }
        return null
    }
}

/**
 * Per-surface gesture latch that locks incoming stylus streams to the owning surface on
 * [StylusAction.DOWN] and keeps delivering [StylusAction.MOVE]/[StylusAction.UP]/[StylusAction.CANCEL]
 * until the gesture terminates, ensuring strokes never jump between canvases mid-drag.
 */
class SurfaceGestureLatch(
    val canvasId: CanvasId,
    val layer: SurfaceLayer,
) {
    var isLatched: Boolean = false
        private set

    fun filterForSurface(
        samples: List<StylusSample>,
        registry: InkSurfaceRegistry?,
        fallbackViewport: SurfaceViewport?,
    ): List<StylusSample> {
        if (samples.isEmpty()) return emptyList()
        var accepted: MutableList<StylusSample>? = null

        for (sample in samples) {
            when (sample.action) {
                StylusAction.DOWN -> {
                    val wasLatched = isLatched
                    val matches = if (registry != null) {
                        val hit = registry.hitTestSurface(sample.xPx, sample.yPx)
                        hit != null && hit.canvasId == canvasId && hit.layer == layer
                    } else {
                        fallbackViewport?.contains(sample.xPx, sample.yPx) == true
                    }
                    if (wasLatched) {
                        if (accepted == null) accepted = ArrayList(samples.size + 1)
                        accepted.add(sample.copy(action = StylusAction.CANCEL))
                    }
                    isLatched = matches
                    if (matches) {
                        if (accepted == null) accepted = ArrayList(samples.size)
                        accepted.add(sample)
                    }
                }

                StylusAction.MOVE -> {
                    if (isLatched) {
                        if (accepted == null) accepted = ArrayList(samples.size)
                        accepted.add(sample)
                    }
                }

                StylusAction.UP, StylusAction.CANCEL -> {
                    if (isLatched) {
                        if (accepted == null) accepted = ArrayList(samples.size)
                        accepted.add(sample)
                        isLatched = false
                    }
                }
            }
        }

        return accepted ?: emptyList()
    }

    fun reset() {
        isLatched = false
    }
}

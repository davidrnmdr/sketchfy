package com.sketchify.ink.ui

import com.sketchify.data.InkCanvasStore
import com.sketchify.domain.model.InkCanvasData
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Asynchronous coalescing writer for [InkCanvasStore.save].
 * Rapid commits conflate so only the latest [InkCanvasData] snapshot hits disk,
 * exceptions are caught and forwarded to [onSaveError], and [flushPending]/[close]
 * write any unpersisted snapshot synchronously so closing a note or overlay never drops a stroke.
 */
class CoalescedCanvasSaver(
    private val store: InkCanvasStore,
    private val onSaveError: (String) -> Unit = {},
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val stateLock = PlatformLock()
    private val ioLock = PlatformLock()
    private val channel = Channel<InkCanvasData>(Channel.CONFLATED)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var latestPending: InkCanvasData? = null
    private var closed: Boolean = false

    init {
        scope.launch {
            for (_ignored in channel) {
                drainPending()
            }
        }
    }

    fun enqueue(canvas: InkCanvasData) {
        val accepted = stateLock.withLock {
            if (closed) return@withLock false
            latestPending = canvas
            true
        }
        if (accepted) {
            channel.trySend(canvas)
        }
    }

    fun flushPending() {
        ioLock.withLock {
            val snapshot = stateLock.withLock {
                val pending = latestPending
                latestPending = null
                pending
            }
            if (snapshot != null) {
                writeSafely(snapshot)
            }
        }
    }

    fun close() {
        channel.close()
        scope.cancel()
        ioLock.withLock {
            val snapshot = stateLock.withLock {
                closed = true
                val pending = latestPending
                latestPending = null
                pending
            }
            if (snapshot != null) {
                writeSafely(snapshot)
            }
        }
    }

    private fun drainPending() {
        ioLock.withLock {
            val snapshot = stateLock.withLock {
                if (closed) return@withLock null
                val pending = latestPending
                latestPending = null
                pending
            }
            if (snapshot != null) {
                writeSafely(snapshot)
            }
        }
    }

    private fun writeSafely(canvas: InkCanvasData) {
        try {
            store.save(canvas)
        } catch (e: Exception) {
            onSaveError(e.message ?: e::class.simpleName ?: "Failed to save ink canvas")
        }
    }
}

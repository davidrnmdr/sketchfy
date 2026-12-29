package com.sketchify.ink.ui

internal expect fun <T> platformSynchronized(lock: Any, block: () -> T): T

internal class PlatformLock {
    fun <T> withLock(block: () -> T): T = platformSynchronized(this, block)
}

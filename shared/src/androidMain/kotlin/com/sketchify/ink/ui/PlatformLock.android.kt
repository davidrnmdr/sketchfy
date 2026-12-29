package com.sketchify.ink.ui

internal actual fun <T> platformSynchronized(lock: Any, block: () -> T): T =
    synchronized(lock, block)

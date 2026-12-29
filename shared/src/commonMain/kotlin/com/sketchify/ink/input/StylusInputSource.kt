package com.sketchify.ink.input

import com.sketchify.domain.model.StylusSample
import kotlinx.coroutines.flow.SharedFlow

/**
 * Platform-agnostic Adapter boundary for high-frequency stylus sample streams.
 */
interface StylusInputSource {
    val samples: SharedFlow<List<StylusSample>>
}

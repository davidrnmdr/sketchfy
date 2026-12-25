package com.sketchfy.ink.input

import com.sketchfy.domain.model.StylusSample
import kotlinx.coroutines.flow.SharedFlow

/**
 * Platform-agnostic Adapter boundary for high-frequency stylus sample streams.
 */
interface StylusInputSource {
    val samples: SharedFlow<List<StylusSample>>
}

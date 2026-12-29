package com.sketchify.domain.model

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
private fun nextUuid(): String = Uuid.random().toString()

@Serializable
@JvmInline
value class NoteId(val value: String) {
    companion object {
        fun new(): NoteId = NoteId(nextUuid())
    }
}

@Serializable
@JvmInline
value class BlockId(val value: String) {
    companion object {
        fun new(): BlockId = BlockId(nextUuid())
    }
}

@Serializable
@JvmInline
value class CanvasId(val value: String) {
    companion object {
        fun new(): CanvasId = CanvasId(nextUuid())
    }
}

@Serializable
@JvmInline
value class ImageId(val value: String) {
    companion object {
        fun new(): ImageId = ImageId(nextUuid())
    }
}

@Serializable
@JvmInline
value class StrokeId(val value: String) {
    companion object {
        fun new(): StrokeId = StrokeId(nextUuid())
    }
}

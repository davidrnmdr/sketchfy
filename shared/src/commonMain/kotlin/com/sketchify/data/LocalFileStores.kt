package com.sketchify.data

import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.ImageId
import com.sketchify.domain.model.InkCanvasData

interface InkCanvasStore {
    fun load(canvasId: CanvasId): InkCanvasData?
    fun save(canvas: InkCanvasData, markDirty: Boolean = true)
    fun delete(canvasId: CanvasId)
}

interface ImageAssetStore {
    fun save(imageId: ImageId, ext: String, bytes: ByteArray): String
    fun save(imageId: ImageId, ext: String, bytes: ByteArray, markDirty: Boolean): String =
        save(imageId, ext, bytes)
    fun loadBytes(imageId: ImageId, ext: String): ByteArray?
}

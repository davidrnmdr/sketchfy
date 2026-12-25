package com.sketchfy.data

import com.sketchfy.domain.model.CanvasId
import com.sketchfy.domain.model.ImageId
import com.sketchfy.domain.model.InkCanvasData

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

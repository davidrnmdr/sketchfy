package com.sketchify.data

import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.ImageId
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmLocalFileStoresTest {
    @Test
    fun inkCanvasStoreAtomicSaveLoadOverwriteAndDelete() {
        val vaultDir = Files.createTempDirectory("sketchify-ink-test")
        try {
            val dirtyIds = mutableListOf<CanvasId>()
            val store = JvmInkCanvasStore(vaultDir = vaultDir, onDirty = { dirtyIds.add(it) })
            val canvasId = CanvasId("canvas-1")

            assertNull(store.load(canvasId))

            val initial = InkCanvasData(
                canvasId = canvasId,
                logicalWidth = 1200f,
                logicalHeight = 800f,
                background = PaperBackground.DOT,
                strokes = listOf(
                    Stroke(
                        id = StrokeId("s-1"),
                        tool = StrokeTool.PEN,
                        colorArgb = 0xFF112233.toInt(),
                        baseWidth = 2.5f,
                        points = listOf(StrokePoint(10f, 20f, 0.7f, 0)),
                    ),
                ),
                updatedAtEpochMs = 1_000L,
            )

            store.save(initial, markDirty = true)
            assertEquals(initial, store.load(canvasId))
            assertEquals(listOf(canvasId), dirtyIds)

            val updated = initial.copy(background = PaperBackground.RULED, updatedAtEpochMs = 2_000L)
            store.save(updated, markDirty = false)
            assertEquals(updated, store.load(canvasId))
            assertEquals(1, dirtyIds.size)

            val inkFile = vaultDir.resolve("ink").resolve("canvas-1.json")
            assertTrue(Files.exists(inkFile))

            store.delete(canvasId)
            assertNull(store.load(canvasId))
            assertTrue(Files.notExists(inkFile))
        } finally {
            vaultDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun imageAssetStoreAtomicSaveLoadAndPathTraversalGuard() {
        val vaultDir = Files.createTempDirectory("sketchify-img-test")
        try {
            val store = JvmImageAssetStore(vaultDir = vaultDir)
            val imageId = ImageId("img-42")
            val payload = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)

            assertNull(store.loadBytes(imageId, "png"))

            val relativePath = store.save(imageId, ".png", payload)
            assertEquals("images/img-42.png", relativePath)
            assertContentEquals(payload, store.loadBytes(imageId, "png"))
            assertContentEquals(payload, store.loadBytes(imageId, ".png"))

            assertFailsWith<IllegalArgumentException> {
                store.save(ImageId("../escape"), "png", payload)
            }
            for (badId in listOf("foo:bar", "C:evil", "bad\u0000name", "ctrl\u0007char", "trailing.", "a\\b", "a/b")) {
                assertFailsWith<IllegalArgumentException>("Expected rejection for imageId='$badId'") {
                    store.save(ImageId(badId), "png", payload)
                }
            }

            val inkStore = JvmInkCanvasStore(vaultDir = vaultDir)
            for (badId in listOf("../escape", "foo:bar", "C:evil", "bad\u0000name", "ctrl\u0007char", "trailing.")) {
                assertFailsWith<IllegalArgumentException>("Expected rejection for canvasId='$badId'") {
                    inkStore.load(CanvasId(badId))
                }
            }
        } finally {
            vaultDir.toFile().deleteRecursively()
        }
    }
}

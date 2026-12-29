package com.sketchify.ui.editor

import com.sketchify.data.ImageAssetStore
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.ImageId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageImportServiceTest {

    private class FakeImageAssetStore : ImageAssetStore {
        data class SavedEntry(val imageId: ImageId, val ext: String, val bytes: ByteArray)

        val saved = mutableListOf<SavedEntry>()

        override fun save(imageId: ImageId, ext: String, bytes: ByteArray): String {
            saved += SavedEntry(imageId, ext, bytes.copyOf())
            return "images/${imageId.value}.$ext"
        }

        override fun loadBytes(imageId: ImageId, ext: String): ByteArray? =
            saved.lastOrNull { it.imageId == imageId && it.ext == ext }?.bytes
    }

    private fun validPngBytes(extraLen: Int = 4): ByteArray =
        byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47,
            0x0D, 0x0A, 0x1A, 0x0A,
        ) + ByteArray(extraLen) { 0x01 }

    private fun validJpegBytes(extraLen: Int = 4): ByteArray =
        byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(),
        ) + ByteArray(extraLen) { 0xE0.toByte() }

    private fun validWebpBytes(extraLen: Int = 4): ByteArray =
        byteArrayOf(
            0x52, 0x49, 0x46, 0x46, // RIFF
            0x10, 0x00, 0x00, 0x00, // chunk size
            0x57, 0x45, 0x42, 0x50, // WEBP
        ) + ByteArray(extraLen) { 0x20 }

    @Test
    fun rejectsEmptyBytesWithoutWritingToStore() {
        val store = FakeImageAssetStore()
        val service = ImageImportService(store)

        val result = service.importImage(ByteArray(0), "image/png", 100, 100)

        assertTrue(result.isFailure)
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun rejectsPayloadOver15MbWithoutWritingToStore() {
        val store = FakeImageAssetStore()
        val service = ImageImportService(store)
        val oversized = validPngBytes(extraLen = 15 * 1024 * 1024 - 8 + 1)

        val result = service.importImage(oversized, "image/png", 1920, 1080)

        assertTrue(result.isFailure)
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun rejectsUnsupportedMimeTypesWithoutWritingToStore() {
        val store = FakeImageAssetStore()
        val service = ImageImportService(store)
        val bytes = validPngBytes()

        for (mime in listOf("text/plain", "image/gif", "image/svg+xml", "", "application/octet-stream")) {
            val result = service.importImage(bytes, mime, 100, 100)
            assertTrue(result.isFailure, "Expected failure for MIME '$mime'")
        }
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun rejectsNonPositiveDimensionsWithoutWritingToStore() {
        val store = FakeImageAssetStore()
        val service = ImageImportService(store)
        val bytes = validPngBytes()

        val badDims = listOf(0 to 100, 100 to 0, -1 to 100, 100 to -5, 0 to 0)
        for ((w, h) in badDims) {
            val result = service.importImage(bytes, "image/png", w, h)
            assertTrue(result.isFailure, "Expected failure for dims ${w}x$h")
        }
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun rejectsMismatchedOrTruncatedMagicBytesWithoutWritingToStore() {
        val store = FakeImageAssetStore()
        val service = ImageImportService(store)

        // PNG MIME with JPEG bytes or truncated header
        assertTrue(service.importImage(validJpegBytes(), "image/png", 64, 64).isFailure)
        assertTrue(service.importImage(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47), "image/png", 64, 64).isFailure)

        // JPEG MIME with PNG bytes or truncated header
        assertTrue(service.importImage(validPngBytes(), "image/jpeg", 64, 64).isFailure)
        assertTrue(service.importImage(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), "image/jpeg", 64, 64).isFailure)

        // WEBP MIME with PNG bytes, RIFF+WAVE, or truncated header
        assertTrue(service.importImage(validPngBytes(), "image/webp", 64, 64).isFailure)
        val riffWave = byteArrayOf(
            0x52, 0x49, 0x46, 0x46,
            0x10, 0x00, 0x00, 0x00,
            0x57, 0x41, 0x56, 0x45, // WAVE instead of WEBP
        )
        assertTrue(service.importImage(riffWave, "image/webp", 64, 64).isFailure)
        assertTrue(service.importImage(byteArrayOf(0x52, 0x49, 0x46, 0x46), "image/webp", 64, 64).isFailure)

        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun importsValidPngAndSavesToStore() {
        val store = FakeImageAssetStore()
        val service = ImageImportService(
            store = store,
            clock = { 123456L },
            newBlockId = { BlockId("blk-1") },
            newImageId = { ImageId("img-1") },
        )
        val bytes = validPngBytes()

        val result = service.importImage(bytes, " IMAGE/PNG ", 800, 600)

        assertTrue(result.isSuccess)
        val block = result.getOrThrow()
        assertEquals(BlockId("blk-1"), block.id)
        assertEquals(123456L, block.updatedAtEpochMs)
        assertEquals(ImageId("img-1"), block.imageId)
        assertEquals("image/png", block.mimeType)
        assertEquals(800, block.widthPx)
        assertEquals(600, block.heightPx)
        assertNull(block.caption)

        assertEquals(1, store.saved.size)
        assertEquals(ImageId("img-1"), store.saved.single().imageId)
        assertEquals("png", store.saved.single().ext)
        assertContentEquals(bytes, store.loadBytes(ImageId("img-1"), "png"))
    }

    @Test
    fun importsValidJpegAndWebpRoundTrip() {
        val store = FakeImageAssetStore()
        var seq = 0
        val service = ImageImportService(
            store = store,
            clock = { 999L },
            newBlockId = { BlockId("b-${++seq}") },
            newImageId = { ImageId("i-$seq") },
        )

        val jpegBytes = validJpegBytes()
        val jpegResult = service.importImage(jpegBytes, "image/jpeg", 640, 480)
        assertTrue(jpegResult.isSuccess)
        val jpegBlock = jpegResult.getOrThrow()
        assertEquals("image/jpeg", jpegBlock.mimeType)
        assertContentEquals(jpegBytes, store.loadBytes(jpegBlock.imageId, "jpg"))

        val webpBytes = validWebpBytes()
        val webpResult = service.importImage(webpBytes, "image/webp", 320, 240)
        assertTrue(webpResult.isSuccess)
        val webpBlock = webpResult.getOrThrow()
        assertEquals("image/webp", webpBlock.mimeType)
        assertContentEquals(webpBytes, store.loadBytes(webpBlock.imageId, "webp"))
    }
}

package com.sketchify.ui.editor

import com.sketchify.data.ImageAssetStore
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.ImageBlock
import com.sketchify.domain.model.ImageId
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

const val MAX_IMAGE_IMPORT_BYTES: Int = 15 * 1024 * 1024

data class ImportedImagePayload(
    val bytes: ByteArray,
    val mimeType: String,
    val widthPx: Int,
    val heightPx: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImportedImagePayload) return false
        return bytes.contentEquals(other.bytes) &&
            mimeType == other.mimeType &&
            widthPx == other.widthPx &&
            heightPx == other.heightPx
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + widthPx
        result = 31 * result + heightPx
        return result
    }
}

fun interface PlatformImagePicker {
    fun pickImage(onResult: (ImportedImagePayload?) -> Unit)
}

fun imageExtensionForMime(mimeType: String): String? = when (mimeType.trim().lowercase()) {
    "image/png" -> "png"
    "image/jpeg" -> "jpg"
    "image/webp" -> "webp"
    else -> null
}

@OptIn(ExperimentalTime::class)
class ImageImportService(
    private val store: ImageAssetStore,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val newBlockId: () -> BlockId = BlockId::new,
    private val newImageId: () -> ImageId = ImageId::new,
) {
    fun importImage(
        bytes: ByteArray,
        mimeType: String,
        width: Int,
        height: Int,
    ): Result<ImageBlock> {
        if (bytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Image payload is empty"))
        }
        if (bytes.size > MAX_IMAGE_IMPORT_BYTES) {
            return Result.failure(
                IllegalArgumentException(
                    "Image size ${bytes.size} bytes exceeds maximum $MAX_IMAGE_IMPORT_BYTES bytes",
                ),
            )
        }
        if (width <= 0 || height <= 0) {
            return Result.failure(
                IllegalArgumentException("Image dimensions must be positive (got ${width}x$height)"),
            )
        }

        val normalizedMime = mimeType.trim().lowercase()
        val ext = imageExtensionForMime(normalizedMime)
            ?: return Result.failure(IllegalArgumentException("Unsupported image MIME type: $mimeType"))

        if (!matchesMagicBytes(bytes, normalizedMime)) {
            return Result.failure(
                IllegalArgumentException("Image bytes do not match declared MIME type $normalizedMime"),
            )
        }

        val imageId = newImageId()
        return runCatching {
            store.save(imageId = imageId, ext = ext, bytes = bytes)
            ImageBlock(
                id = newBlockId(),
                updatedAtEpochMs = clock(),
                imageId = imageId,
                mimeType = normalizedMime,
                widthPx = width,
                heightPx = height,
                caption = null,
            )
        }
    }

    private fun matchesMagicBytes(bytes: ByteArray, normalizedMime: String): Boolean = when (normalizedMime) {
        "image/png" -> hasPrefix(bytes, PNG_MAGIC)
        "image/jpeg" -> hasPrefix(bytes, JPEG_MAGIC)
        "image/webp" -> bytes.size >= 12 &&
            hasPrefix(bytes, RIFF_MAGIC) &&
            hasSliceAt(bytes, 8, WEBP_MAGIC)
        else -> false
    }

    private fun hasPrefix(bytes: ByteArray, prefix: ByteArray): Boolean =
        bytes.size >= prefix.size && hasSliceAt(bytes, 0, prefix)

    private fun hasSliceAt(bytes: ByteArray, offset: Int, expected: ByteArray): Boolean {
        if (bytes.size < offset + expected.size) return false
        for (i in expected.indices) {
            if (bytes[offset + i] != expected[i]) return false
        }
        return true
    }

    companion object {
        private val PNG_MAGIC = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47,
            0x0D, 0x0A, 0x1A, 0x0A,
        )
        private val JPEG_MAGIC = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(),
        )
        private val RIFF_MAGIC = byteArrayOf(0x52, 0x49, 0x46, 0x46)
        private val WEBP_MAGIC = byteArrayOf(0x57, 0x45, 0x42, 0x50)
    }
}

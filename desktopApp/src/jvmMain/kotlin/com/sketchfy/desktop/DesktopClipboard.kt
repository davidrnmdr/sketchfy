package com.sketchfy.desktop

import com.sketchfy.ui.editor.MAX_IMAGE_IMPORT_BYTES
import com.sketchfy.ui.editor.decodeImageBitmap
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilenameFilter
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

data class ClipboardImagePayload(
    val bytes: ByteArray,
    val mimeType: String,
    val widthPx: Int,
    val heightPx: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ClipboardImagePayload) return false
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

object DesktopClipboard {
    private val supportedExtensions = mapOf(
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "webp" to "image/webp",
    )

    fun readImageFromSystemClipboard(): ClipboardImagePayload? {
        val transferable = runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.getContents(null)
        }.getOrNull() ?: return null

        if (transferable.isDataFlavorSupported(DataFlavor.imageFlavor)) {
            val awtImage = runCatching {
                transferable.getTransferData(DataFlavor.imageFlavor) as? Image
            }.getOrNull()
            val buffered = awtImage?.let(::toBufferedImage)
            if (buffered != null) {
                return runCatching { encodeImageToPngPayload(buffered) }.getOrNull()
            }
        }

        if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            val files = runCatching {
                (transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>)
                    ?.filterIsInstance<File>()
            }.getOrNull().orEmpty()
            val singleFile = files.singleOrNull() ?: return null
            return readImageFile(singleFile.toPath())
        }

        return null
    }

    fun encodeImageToPngPayload(image: BufferedImage): ClipboardImagePayload {
        require(image.width > 0 && image.height > 0) {
            "Image dimensions must be positive (got ${image.width}x${image.height})"
        }
        val output = ByteArrayOutputStream()
        val encoded = ImageIO.write(image, "png", output)
        check(encoded) { "No PNG ImageIO writer available" }
        return ClipboardImagePayload(
            bytes = output.toByteArray(),
            mimeType = "image/png",
            widthPx = image.width,
            heightPx = image.height,
        )
    }

    fun readImageFile(path: Path): ClipboardImagePayload? {
        if (!Files.isRegularFile(path)) return null
        val fileSize = runCatching { Files.size(path) }.getOrNull() ?: return null
        if (fileSize <= 0L || fileSize > MAX_IMAGE_IMPORT_BYTES.toLong()) return null

        val extension = path.fileName?.toString()?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()
            ?: return null
        val mimeType = supportedExtensions[extension] ?: return null

        val bytes = runCatching { Files.readAllBytes(path) }.getOrNull() ?: return null
        val (width, height) = readDimensions(bytes) ?: return null
        if (width <= 0 || height <= 0) return null

        return ClipboardImagePayload(
            bytes = bytes,
            mimeType = mimeType,
            widthPx = width,
            heightPx = height,
        )
    }

    fun pickImageFile(parentFrame: Frame? = null): ClipboardImagePayload? {
        val dialog = FileDialog(parentFrame, "Insert Image", FileDialog.LOAD).apply {
            filenameFilter = FilenameFilter { _, name ->
                val ext = name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
                ext in supportedExtensions
            }
            file = "*.png;*.jpg;*.jpeg;*.webp"
            isVisible = true
        }
        val directory = dialog.directory ?: return null
        val fileName = dialog.file ?: return null
        return readImageFile(Path.of(directory, fileName))
    }

    private fun readDimensions(bytes: ByteArray): Pair<Int, Int>? {
        val buffered = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull()
        if (buffered != null && buffered.width > 0 && buffered.height > 0) {
            return buffered.width to buffered.height
        }
        val decoded = runCatching { decodeImageBitmap(bytes) }.getOrNull()
        if (decoded != null && decoded.width > 0 && decoded.height > 0) {
            return decoded.width to decoded.height
        }
        return null
    }

    private fun toBufferedImage(image: Image): BufferedImage? {
        if (image is BufferedImage) {
            return image.takeIf { it.width > 0 && it.height > 0 }
        }
        val width = image.getWidth(null)
        val height = image.getHeight(null)
        if (width <= 0 || height <= 0) return null

        val buffered = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val graphics = buffered.createGraphics()
        try {
            graphics.drawImage(image, 0, 0, null)
        } finally {
            graphics.dispose()
        }
        return buffered
    }
}

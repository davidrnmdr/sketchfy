package com.sketchify.desktop

import com.sketchify.ui.editor.MAX_IMAGE_IMPORT_BYTES
import com.sketchify.ui.editor.decodeImageBitmap
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilenameFilter
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.JFileChooser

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

sealed interface ImagePickResult {
    data object Cancelled : ImagePickResult
    data class Selected(val payload: ClipboardImagePayload) : ImagePickResult
    data class Invalid(val reason: String) : ImagePickResult
}

object DesktopClipboard {
    private val supportedExtensions = mapOf(
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "webp" to "image/webp",
    )

    fun copyTextToSystemClipboard(text: String): Boolean = runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }.isSuccess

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

    fun readImageFileResult(path: Path): ImagePickResult {
        if (!Files.isRegularFile(path)) {
            return ImagePickResult.Invalid("Selected path is not a readable file")
        }
        val fileSize = runCatching { Files.size(path) }.getOrNull()
            ?: return ImagePickResult.Invalid("Could not read selected file size")
        if (fileSize <= 0L) {
            return ImagePickResult.Invalid("Selected image file is empty")
        }
        if (fileSize > MAX_IMAGE_IMPORT_BYTES.toLong()) {
            val maxMb = MAX_IMAGE_IMPORT_BYTES / (1024 * 1024)
            return ImagePickResult.Invalid("Image exceeds maximum size of $maxMb MB")
        }

        val extension = path.fileName?.toString()?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()
            .orEmpty()
        val mimeType = supportedExtensions[extension]
            ?: return ImagePickResult.Invalid("Unsupported image format (use PNG, JPEG, or WebP)")

        val bytes = runCatching { Files.readAllBytes(path) }.getOrNull()
            ?: return ImagePickResult.Invalid("Could not read selected image file")
        val (width, height) = readDimensions(bytes)
            ?: return ImagePickResult.Invalid("Could not decode image dimensions")
        if (width <= 0 || height <= 0) {
            return ImagePickResult.Invalid("Invalid image dimensions (${width}x${height})")
        }

        return ImagePickResult.Selected(
            ClipboardImagePayload(
                bytes = bytes,
                mimeType = mimeType,
                widthPx = width,
                heightPx = height,
            ),
        )
    }

    fun readImageFile(path: Path): ClipboardImagePayload? =
        (readImageFileResult(path) as? ImagePickResult.Selected)?.payload

    fun pickImageFile(parentFrame: Frame? = null): ImagePickResult {
        val dialog = FileDialog(parentFrame, "Insert Image", FileDialog.LOAD)
        return try {
            dialog.filenameFilter = FilenameFilter { _, name ->
                val ext = name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
                ext in supportedExtensions
            }
            dialog.file = "*.png;*.jpg;*.jpeg;*.webp"
            dialog.isVisible = true
            val directory = dialog.directory ?: return ImagePickResult.Cancelled
            val fileName = dialog.file ?: return ImagePickResult.Cancelled
            readImageFileResult(Path.of(directory, fileName))
        } finally {
            dialog.dispose()
        }
    }

    fun pickExportDirectory(parentFrame: Frame? = null): String? {
        val chooser = JFileChooser().apply {
            dialogTitle = "Export Sketchify Vault"
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
            approveButtonText = "Export Here"
        }
        val result = chooser.showSaveDialog(parentFrame)
        return if (result == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile?.absolutePath
        } else {
            null
        }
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

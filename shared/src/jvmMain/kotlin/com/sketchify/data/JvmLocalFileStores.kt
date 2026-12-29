package com.sketchify.data

import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.ImageId
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.SketchifyJson
import kotlinx.serialization.encodeToString
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

class JvmInkCanvasStore(
    private val vaultDir: Path,
    private val onDirty: ((CanvasId) -> Unit)? = null,
) : InkCanvasStore {
    private val inkDir: Path = vaultDir.resolve("ink")

    override fun load(canvasId: CanvasId): InkCanvasData? {
        val target = resolveInkPath(canvasId)
        if (Files.notExists(target)) return null
        val json = Files.readString(target, StandardCharsets.UTF_8)
        return SketchifyJson.decodeFromString<InkCanvasData>(json)
    }

    override fun save(canvas: InkCanvasData, markDirty: Boolean) {
        val target = resolveInkPath(canvas.canvasId)
        val payload = SketchifyJson.encodeToString(canvas).toByteArray(StandardCharsets.UTF_8)
        atomicWriteBytes(target, payload)
        if (markDirty) {
            onDirty?.invoke(canvas.canvasId)
        }
    }

    override fun delete(canvasId: CanvasId) {
        Files.deleteIfExists(resolveInkPath(canvasId))
    }

    private fun resolveInkPath(canvasId: CanvasId): Path {
        validateSegment(canvasId.value, "canvasId")
        return resolveContainedPath(inkDir, "${canvasId.value}.json")
    }
}

class JvmImageAssetStore(
    private val vaultDir: Path,
    private val onDirty: ((ImageId, String) -> Unit)? = null,
) : ImageAssetStore {
    private val imagesDir: Path = vaultDir.resolve("images")

    override fun save(imageId: ImageId, ext: String, bytes: ByteArray): String =
        save(imageId, ext, bytes, markDirty = true)

    override fun save(imageId: ImageId, ext: String, bytes: ByteArray, markDirty: Boolean): String {
        val cleanExt = normalizeExtension(ext)
        val target = resolveImagePath(imageId, cleanExt)
        atomicWriteBytes(target, bytes)
        if (markDirty) {
            onDirty?.invoke(imageId, cleanExt)
        }
        return "images/${imageId.value}.$cleanExt"
    }

    override fun loadBytes(imageId: ImageId, ext: String): ByteArray? {
        val cleanExt = normalizeExtension(ext)
        val target = resolveImagePath(imageId, cleanExt)
        if (Files.notExists(target)) return null
        return Files.readAllBytes(target)
    }

    private fun resolveImagePath(imageId: ImageId, cleanExt: String): Path {
        validateSegment(imageId.value, "imageId")
        return resolveContainedPath(imagesDir, "${imageId.value}.$cleanExt")
    }

    private fun normalizeExtension(ext: String): String {
        val cleaned = ext.trim().removePrefix(".").lowercase()
        require(cleaned.isNotEmpty() && cleaned.all { it in 'a'..'z' || it in '0'..'9' }) {
            "Invalid image extension: $ext"
        }
        return cleaned
    }
}

private val SAFE_SEGMENT_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

private fun validateSegment(value: String, label: String) {
    require(
        value.isNotEmpty() &&
            value != "." &&
            value != ".." &&
            !value.contains("..") &&
            !value.endsWith('.') &&
            SAFE_SEGMENT_REGEX.matches(value),
    ) {
        "Invalid $label: $value"
    }
}

private fun resolveContainedPath(dir: Path, fileName: String): Path {
    val normalizedDir = dir.toAbsolutePath().normalize()
    val resolved = normalizedDir.resolve(fileName).normalize()
    require(resolved.startsWith(normalizedDir) && resolved != normalizedDir) {
        "Resolved path escapes target directory: $fileName"
    }
    return resolved
}

private fun atomicWriteBytes(target: Path, bytes: ByteArray) {
    val parent = target.parent
    Files.createDirectories(parent)
    val tempFile = Files.createTempFile(parent, target.fileName.toString(), ".tmp")
    try {
        Files.write(tempFile, bytes)
        try {
            Files.move(
                tempFile,
                target,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING)
        }
    } catch (e: Throwable) {
        Files.deleteIfExists(tempFile)
        throw e
    }
}

package com.sketchify.export

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

actual fun createExportFileWriter(outputDir: String): ExportFileWriter =
    AndroidExportFileWriter(Paths.get(outputDir))

internal class AndroidExportFileWriter(outputDir: Path) : ExportFileWriter {
    private val rootDir: Path = outputDir.toAbsolutePath().normalize()

    init {
        Files.createDirectories(rootDir)
    }

    override fun writeText(relativePath: String, content: String) {
        writeBytes(relativePath, content.toByteArray(StandardCharsets.UTF_8))
    }

    override fun writeBytes(relativePath: String, bytes: ByteArray) {
        val target = resolveContained(relativePath)
        Files.createDirectories(target.parent)
        Files.write(target, bytes)
    }

    private fun resolveContained(relativePath: String): Path {
        val segments = relativePath.split('/')
        require(
            segments.isNotEmpty() && segments.all { segment ->
                segment.isNotEmpty() &&
                    segment != "." &&
                    segment != ".." &&
                    !segment.contains('\\') &&
                    !segment.contains(':')
            },
        ) {
            "Invalid export relative path: $relativePath"
        }
        var current = rootDir
        for (segment in segments) {
            current = current.resolve(segment)
        }
        val normalized = current.normalize()
        require(normalized.startsWith(rootDir) && normalized != rootDir) {
            "Export path escapes output directory: $relativePath"
        }
        return normalized
    }
}

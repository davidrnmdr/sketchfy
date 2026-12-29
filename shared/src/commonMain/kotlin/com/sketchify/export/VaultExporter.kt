package com.sketchify.export

import com.sketchify.data.ImageAssetStore
import com.sketchify.data.InkCanvasStore
import com.sketchify.data.NoteRepository
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.CodeBlock
import com.sketchify.domain.model.HeadingBlock
import com.sketchify.domain.model.ImageBlock
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeTool
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import com.sketchify.domain.model.ThemeJsonCodec
import com.sketchify.domain.model.ThemePalette
import com.sketchify.ink.geometry.StrokeGeometry
import com.sketchify.ink.render.HIGHLIGHTER_ALPHA
import com.sketchify.ink.render.orderStrokesForDarkPaper
import com.sketchify.ui.editor.imageExtensionForMime
import kotlin.math.abs
import kotlin.math.roundToLong

private const val RULED_SPACING = 36f
private const val GRID_SPACING = 32f
private const val DOT_SPACING = 32f
private const val DOT_RADIUS = 1.25f
private const val MAX_FILENAME_LENGTH = 100
private const val NOTE_LINK_PREFIX = "[[note:"
private const val WIDTH_EPSILON = 0.05f

private val WINDOWS_RESERVED_NAMES = setOf(
    "CON", "PRN", "AUX", "NUL",
    "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
    "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
)

private val RESERVED_ROOT_ASSET_DIRS = setOf("ink", "images")

data class ExportSummary(
    val notesExported: Int,
    val canvasesExported: Int,
    val imagesExported: Int,
)

interface ExportFileWriter {
    fun writeText(relativePath: String, content: String)
    fun writeBytes(relativePath: String, bytes: ByteArray)
}

expect fun createExportFileWriter(outputDir: String): ExportFileWriter

class VaultExporter(
    private val repo: NoteRepository,
    private val inkStore: InkCanvasStore,
    private val imageStore: ImageAssetStore,
    private val writerFactory: (String) -> ExportFileWriter = ::createExportFileWriter,
) {
    fun exportToDirectory(
        outputDir: String,
        themePalette: ThemePalette = BuiltInThemes.CatppuccinMocha.palette,
    ): ExportSummary =
        exportTo(writerFactory(outputDir), themePalette)

    fun exportTo(
        writer: ExportFileWriter,
        themePalette: ThemePalette = BuiltInThemes.CatppuccinMocha.palette,
    ): ExportSummary {
        val activeNotes = repo.listActiveNotes().filter { it.deletedAtEpochMs == null }
        val activeById = activeNotes.associateBy { it.id }

        val childrenByParent = mutableMapOf<NoteId?, MutableList<Note>>()
        for (note in activeNotes) {
            val effectiveParent = note.parentNoteId?.takeIf { it in activeById }
            childrenByParent.getOrPut(effectiveParent) { mutableListOf() }.add(note)
        }
        for (siblings in childrenByParent.values) {
            siblings.sortWith(compareBy<Note>({ it.sortOrder }, { it.title }, { it.id.value }))
        }

        val state = ExportRunState(
            writer = writer,
            activeById = activeById,
            childrenByParent = childrenByParent,
            themePalette = themePalette,
        )
        exportSiblings(state = state, parentId = null, dirPrefix = "", depth = 0)

        return ExportSummary(
            notesExported = state.notesExported,
            canvasesExported = state.exportedCanvasIds.size,
            imagesExported = state.exportedImageKeys.size,
        )
    }

    private fun exportSiblings(
        state: ExportRunState,
        parentId: NoteId?,
        dirPrefix: String,
        depth: Int,
    ) {
        val siblings = state.childrenByParent[parentId] ?: return
        val usedNamesLower = mutableSetOf<String>()

        for (note in siblings) {
            if (!state.visitedNotes.add(note.id)) continue
            val hasChildren = !state.childrenByParent[note.id].isNullOrEmpty()
            val baseName = allocateUniqueBaseName(
                sanitized = sanitizeFileName(note.title),
                usedNamesLower = usedNamesLower,
                avoidAssetDirNames = depth == 0 && hasChildren,
            )
            val markdown = renderNoteMarkdown(note = note, depth = depth, state = state)
            state.writer.writeText("$dirPrefix$baseName.md", markdown)
            state.notesExported += 1

            if (hasChildren) {
                exportSiblings(
                    state = state,
                    parentId = note.id,
                    dirPrefix = "$dirPrefix$baseName/",
                    depth = depth + 1,
                )
            }
        }
    }

    private fun renderNoteMarkdown(
        note: Note,
        depth: Int,
        state: ExportRunState,
    ): String {
        val assetPrefix = "../".repeat(depth)
        val sections = mutableListOf<String>()
        sections.add("# ${note.title}")

        var numberedIndex = 0
        for (block in note.blocks) {
            if (block !is TextBlock || block.style != TextStyle.NUMBERED) {
                numberedIndex = 0
            }
            when (block) {
                is HeadingBlock -> {
                    val hashes = "#".repeat(block.level.coerceIn(1, 6))
                    sections.add("$hashes ${rewriteInternalLinks(block.text, state.activeById)}")
                }
                is TextBlock -> {
                    val rewritten = rewriteInternalLinks(block.text, state.activeById)
                    val formatted = when (block.style) {
                        TextStyle.PARAGRAPH -> rewritten
                        TextStyle.BULLET -> "- $rewritten"
                        TextStyle.NUMBERED -> {
                            numberedIndex += 1
                            "$numberedIndex. $rewritten"
                        }
                        TextStyle.CHECKLIST -> {
                            if (rewritten.startsWith("- [")) rewritten else "- [ ] $rewritten"
                        }
                        TextStyle.QUOTE -> rewritten.lines().joinToString("\n") { line -> "> $line" }
                    }
                    sections.add(formatted)
                }
                is CodeBlock -> {
                    sections.add(formatCodeBlock(block))
                }
                is InkCanvasBlock -> {
                    exportInkCanvasIfNeeded(block, state)
                    sections.add("![](${assetPrefix}ink/${block.canvasId.value}.svg)")
                }
                is ImageBlock -> {
                    val ext = imageExtensionForMime(block.mimeType) ?: "png"
                    val exported = exportImageIfPresent(block, ext, state)
                    if (exported) {
                        val caption = block.caption
                            ?.let { rewriteInternalLinks(it, state.activeById) }
                            .orEmpty()
                        sections.add("![$caption](${assetPrefix}images/${block.imageId.value}.$ext)")
                    }
                }
            }
        }

        return sections.joinToString("\n\n") + "\n"
    }

    private fun exportInkCanvasIfNeeded(block: InkCanvasBlock, state: ExportRunState) {
        if (!state.exportedCanvasIds.add(block.canvasId)) return
        val canvas = inkStore.load(block.canvasId) ?: InkCanvasData(
            canvasId = block.canvasId,
            logicalWidth = block.logicalWidth,
            logicalHeight = block.logicalHeight,
            background = block.background,
            strokes = emptyList(),
            updatedAtEpochMs = block.updatedAtEpochMs,
        )
        val svg = renderInkCanvasSvg(canvas, state.themePalette)
        state.writer.writeText("ink/${block.canvasId.value}.svg", svg)
    }

    private fun exportImageIfPresent(
        block: ImageBlock,
        ext: String,
        state: ExportRunState,
    ): Boolean {
        val key = "${block.imageId.value}.$ext"
        if (key in state.exportedImageKeys) return true
        val bytes = imageStore.loadBytes(block.imageId, ext) ?: return false
        state.writer.writeBytes("images/$key", bytes)
        state.exportedImageKeys.add(key)
        return true
    }

    private class ExportRunState(
        val writer: ExportFileWriter,
        val activeById: Map<NoteId, Note>,
        val childrenByParent: Map<NoteId?, List<Note>>,
        val themePalette: ThemePalette,
    ) {
        val visitedNotes = mutableSetOf<NoteId>()
        val exportedCanvasIds = mutableSetOf<CanvasId>()
        val exportedImageKeys = mutableSetOf<String>()
        var notesExported: Int = 0
    }
}

internal fun sanitizeFileName(raw: String): String {
    val replaced = buildString(raw.length) {
        for (ch in raw) {
            if (ch < ' ' || ch in "<>:\"/\\|?*") {
                append('_')
            } else {
                append(ch)
            }
        }
    }
    val trimmed = replaced.trim().trimEnd('.', ' ').take(MAX_FILENAME_LENGTH).trimEnd('.', ' ')
    if (trimmed.isEmpty()) return "Untitled"

    val stem = trimmed.substringBefore('.').uppercase()
    return if (stem in WINDOWS_RESERVED_NAMES) "_$trimmed" else trimmed
}

private fun allocateUniqueBaseName(
    sanitized: String,
    usedNamesLower: MutableSet<String>,
    avoidAssetDirNames: Boolean,
): String {
    var candidate = sanitized
    var suffix = 2
    while (
        candidate.lowercase() in usedNamesLower ||
        (avoidAssetDirNames && candidate.lowercase() in RESERVED_ROOT_ASSET_DIRS)
    ) {
        candidate = "$sanitized-$suffix"
        suffix += 1
    }
    usedNamesLower.add(candidate.lowercase())
    return candidate
}

private fun formatCodeBlock(block: CodeBlock): String {
    var maxBackticks = 0
    var run = 0
    for (ch in block.code) {
        if (ch == '`') {
            run += 1
            if (run > maxBackticks) maxBackticks = run
        } else {
            run = 0
        }
    }
    val fence = "`".repeat(maxOf(3, maxBackticks + 1))
    val lang = block.language.trim()
    return "$fence$lang\n${block.code}\n$fence"
}

internal fun rewriteInternalLinks(raw: String, activeById: Map<NoteId, Note>): String {
    if (!raw.contains(NOTE_LINK_PREFIX)) return raw
    val out = StringBuilder(raw.length)
    var i = 0
    val n = raw.length

    while (i < n) {
        when {
            raw[i] == '\\' && i + 1 < n && raw[i + 1] == '$' -> {
                out.append("\\$")
                i += 2
            }
            raw.startsWith("$$", i) -> {
                val close = findUnescapedDelimiter(raw, "$$", i + 2)
                if (close > i + 2) {
                    out.append(raw, i, close + 2)
                    i = close + 2
                } else {
                    out.append("$$")
                    i += 2
                }
            }
            raw[i] == '$' -> {
                val close = findUnescapedDelimiter(raw, "$", i + 1)
                if (close > i + 1) {
                    out.append(raw, i, close + 1)
                    i = close + 1
                } else {
                    out.append('$')
                    i += 1
                }
            }
            raw[i] == '`' -> {
                val close = raw.indexOf('`', i + 1)
                if (close > i + 1) {
                    out.append(raw, i, close + 1)
                    i = close + 1
                } else {
                    out.append('`')
                    i += 1
                }
            }
            raw.startsWith(NOTE_LINK_PREFIX, i) -> {
                val close = findLinkClose(raw, i + NOTE_LINK_PREFIX.length)
                if (close != -1) {
                    val body = raw.substring(i + NOTE_LINK_PREFIX.length, close)
                    val resolved = resolveLinkToken(body, activeById)
                    if (resolved != null) {
                        out.append(resolved)
                        i = close + 2
                        continue
                    }
                }
                out.append('[')
                i += 1
            }
            else -> {
                out.append(raw[i])
                i += 1
            }
        }
    }
    return out.toString()
}

private fun findUnescapedDelimiter(raw: String, delimiter: String, startIndex: Int): Int {
    var j = startIndex
    val n = raw.length
    while (j < n) {
        if (raw[j] == '\\' && j + 1 < n && (raw[j + 1] == '$' || raw[j + 1] == '\\')) {
            j += 2
        } else if (raw.startsWith(delimiter, j)) {
            return j
        } else {
            j += 1
        }
    }
    return -1
}

private fun findLinkClose(raw: String, startIndex: Int): Int {
    var j = startIndex
    val n = raw.length
    while (j < n) {
        when {
            raw.startsWith("]]", j) -> return j
            raw.startsWith("[[", j) || raw[j] == '\n' -> return -1
            else -> j += 1
        }
    }
    return -1
}

private fun resolveLinkToken(body: String, activeById: Map<NoteId, Note>): String? {
    val pipeIdx = body.indexOf('|')
    val targetPart: String
    val displayOverride: String?
    if (pipeIdx != -1) {
        targetPart = body.substring(0, pipeIdx)
        val label = body.substring(pipeIdx + 1)
        if (label.isEmpty()) return null
        displayOverride = label
    } else {
        targetPart = body
        displayOverride = null
    }

    val hashIdx = targetPart.indexOf('#')
    val noteIdStr: String
    val sectionIdStr: String?
    if (hashIdx != -1) {
        noteIdStr = targetPart.substring(0, hashIdx)
        sectionIdStr = targetPart.substring(hashIdx + 1)
        if (sectionIdStr.isEmpty() || sectionIdStr.contains('#') || sectionIdStr.any(Char::isWhitespace)) {
            return null
        }
    } else {
        noteIdStr = targetPart
        sectionIdStr = null
    }
    if (noteIdStr.isEmpty() || noteIdStr.any(Char::isWhitespace)) return null

    val targetNote = activeById[NoteId(noteIdStr)]
    val resolvedTarget = when {
        targetNote == null -> "Missing Note"
        sectionIdStr == null -> targetNote.title
        else -> {
            val sectionId = BlockId(sectionIdStr)
            val heading = targetNote.blocks
                .filterIsInstance<HeadingBlock>()
                .firstOrNull { it.id == sectionId }
            if (heading != null) "${targetNote.title}#${heading.text}" else targetNote.title
        }
    }
    return if (displayOverride != null) {
        "[[$resolvedTarget|$displayOverride]]"
    } else {
        "[[$resolvedTarget]]"
    }
}

internal fun renderInkCanvasSvg(
    canvas: InkCanvasData,
    palette: ThemePalette = BuiltInThemes.CatppuccinMocha.palette,
): String {
    val width = canvas.logicalWidth.takeIf { it.isFinite() && it > 0f } ?: 1f
    val height = canvas.logicalHeight.takeIf { it.isFinite() && it > 0f } ?: 1f
    val wStr = formatSvgNumber(width)
    val hStr = formatSvgNumber(height)
    val paperHex = ThemeJsonCodec.formatHexRgb(palette.panel)
    val patternHex = ThemeJsonCodec.formatHexRgb(palette.surface0)

    val sb = StringBuilder(2048)
    sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"")
        .append(wStr)
        .append("\" height=\"")
        .append(hStr)
        .append("\" viewBox=\"0 0 ")
        .append(wStr)
        .append(' ')
        .append(hStr)
        .append("\">\n")

    sb.append("  <rect width=\"100%\" height=\"100%\" fill=\"")
        .append(paperHex)
        .append("\"/>\n")

    appendPaperPatternSvg(sb, canvas.background, width, height, patternHex)

    val orderedStrokes = orderStrokesForDarkPaper(canvas.strokes)
    for (stroke in orderedStrokes) {
        appendStrokeSvg(sb, stroke, palette)
    }

    sb.append("</svg>\n")
    return sb.toString()
}

private fun appendPaperPatternSvg(
    sb: StringBuilder,
    background: PaperBackground,
    width: Float,
    height: Float,
    patternHex: String,
) {
    when (background) {
        PaperBackground.BLANK -> Unit
        PaperBackground.RULED -> {
            appendHorizontalLinesSvg(sb, RULED_SPACING, width, height, patternHex)
        }
        PaperBackground.GRID -> {
            appendHorizontalLinesSvg(sb, GRID_SPACING, width, height, patternHex)
            var x = GRID_SPACING
            while (x < width) {
                val xStr = formatSvgNumber(x)
                sb.append("  <line x1=\"").append(xStr)
                    .append("\" y1=\"0\" x2=\"").append(xStr)
                    .append("\" y2=\"").append(formatSvgNumber(height))
                    .append("\" stroke=\"").append(patternHex)
                    .append("\" stroke-width=\"1\"/>\n")
                x += GRID_SPACING
            }
        }
        PaperBackground.DOT -> {
            val rStr = formatSvgNumber(DOT_RADIUS)
            var y = DOT_SPACING
            while (y < height) {
                val yStr = formatSvgNumber(y)
                var x = DOT_SPACING
                while (x < width) {
                    sb.append("  <circle cx=\"").append(formatSvgNumber(x))
                        .append("\" cy=\"").append(yStr)
                        .append("\" r=\"").append(rStr)
                        .append("\" fill=\"").append(patternHex)
                        .append("\"/>\n")
                    x += DOT_SPACING
                }
                y += DOT_SPACING
            }
        }
    }
}

private fun appendHorizontalLinesSvg(
    sb: StringBuilder,
    spacing: Float,
    width: Float,
    height: Float,
    patternHex: String,
) {
    val wStr = formatSvgNumber(width)
    var y = spacing
    while (y < height) {
        val yStr = formatSvgNumber(y)
        sb.append("  <line x1=\"0\" y1=\"").append(yStr)
            .append("\" x2=\"").append(wStr)
            .append("\" y2=\"").append(yStr)
            .append("\" stroke=\"").append(patternHex)
            .append("\" stroke-width=\"1\"/>\n")
        y += spacing
    }
}

private fun appendStrokeSvg(
    sb: StringBuilder,
    stroke: Stroke,
    palette: ThemePalette,
) {
    val points = stroke.points
    if (points.isEmpty()) return

    val resolvedArgb = stroke.colorRole?.let(palette::argbFor) ?: stroke.colorArgb
    val hexColor = ThemeJsonCodec.formatHexRgb(resolvedArgb)
    val isHighlighter = stroke.tool == StrokeTool.HIGHLIGHTER
    val opacityAttr = when {
        isHighlighter -> " opacity=\"${formatSvgNumber(HIGHLIGHTER_ALPHA)}\""
        else -> {
            val alpha = (resolvedArgb ushr 24) and 0xFF
            if (alpha < 0xFF) " opacity=\"${formatSvgNumber(alpha / 255f)}\"" else ""
        }
    }

    if (points.size == 1) {
        val p = points[0]
        val diameter = StrokeGeometry.radiusForPressure(stroke.baseWidth, p.pressure) * 2f
        if (diameter <= 0f) return
        val xStr = formatSvgNumber(p.x)
        val yStr = formatSvgNumber(p.y)
        sb.append("  <path d=\"M ").append(xStr).append(' ').append(yStr)
            .append(" L ").append(xStr).append(' ').append(yStr)
            .append("\" fill=\"none\" stroke=\"").append(hexColor)
            .append("\" stroke-width=\"").append(formatSvgNumber(diameter))
            .append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"")
            .append(opacityAttr)
            .append("/>\n")
        return
    }

    if (isHighlighter) {
        val avgPressure = points.fold(0f) { acc, p -> acc + p.pressure } / points.size
        val strokeWidth = StrokeGeometry.radiusForPressure(stroke.baseWidth, avgPressure) * 2f
        if (strokeWidth <= 0f) return
        appendPolylinePath(sb, points, hexColor, strokeWidth, opacityAttr)
        return
    }

    val firstDiameter = StrokeGeometry.radiusForPressure(stroke.baseWidth, points[0].pressure) +
        StrokeGeometry.radiusForPressure(stroke.baseWidth, points[1].pressure)
    var uniformWidth = true
    for (i in 1 until points.lastIndex) {
        val segDiameter = StrokeGeometry.radiusForPressure(stroke.baseWidth, points[i].pressure) +
            StrokeGeometry.radiusForPressure(stroke.baseWidth, points[i + 1].pressure)
        if (abs(segDiameter - firstDiameter) > WIDTH_EPSILON) {
            uniformWidth = false
            break
        }
    }

    if (uniformWidth) {
        if (firstDiameter <= 0f) return
        appendPolylinePath(sb, points, hexColor, firstDiameter, opacityAttr)
        return
    }

    for (i in 0 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        val diameter = StrokeGeometry.radiusForPressure(stroke.baseWidth, a.pressure) +
            StrokeGeometry.radiusForPressure(stroke.baseWidth, b.pressure)
        if (diameter <= 0f) continue
        sb.append("  <path d=\"M ")
            .append(formatSvgNumber(a.x)).append(' ').append(formatSvgNumber(a.y))
            .append(" L ")
            .append(formatSvgNumber(b.x)).append(' ').append(formatSvgNumber(b.y))
            .append("\" fill=\"none\" stroke=\"").append(hexColor)
            .append("\" stroke-width=\"").append(formatSvgNumber(diameter))
            .append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"")
            .append(opacityAttr)
            .append("/>\n")
    }
}

private fun appendPolylinePath(
    sb: StringBuilder,
    points: List<com.sketchify.domain.model.StrokePoint>,
    hexColor: String,
    strokeWidth: Float,
    opacityAttr: String,
) {
    sb.append("  <path d=\"M ")
        .append(formatSvgNumber(points[0].x)).append(' ').append(formatSvgNumber(points[0].y))
    for (i in 1 until points.size) {
        sb.append(" L ")
            .append(formatSvgNumber(points[i].x)).append(' ').append(formatSvgNumber(points[i].y))
    }
    sb.append("\" fill=\"none\" stroke=\"").append(hexColor)
        .append("\" stroke-width=\"").append(formatSvgNumber(strokeWidth))
        .append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"")
        .append(opacityAttr)
        .append("/>\n")
}

internal fun formatSvgNumber(value: Float): String {
    if (!value.isFinite()) return "0"
    val scaled = (value.toDouble() * 100.0).roundToLong()
    if (scaled == 0L) return "0"
    val negative = scaled < 0L
    val absScaled = if (negative) -scaled else scaled
    val intPart = absScaled / 100L
    val fracPart = (absScaled % 100L).toInt()
    val sign = if (negative) "-" else ""
    return when {
        fracPart == 0 -> "$sign$intPart"
        fracPart % 10 == 0 -> "$sign$intPart.${fracPart / 10}"
        else -> "$sign$intPart.${fracPart.toString().padStart(2, '0')}"
    }
}

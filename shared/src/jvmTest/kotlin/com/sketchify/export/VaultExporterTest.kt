package com.sketchify.export

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sketchify.data.JvmImageAssetStore
import com.sketchify.data.JvmInkCanvasStore
import com.sketchify.data.NoteRepository
import com.sketchify.db.SketchifyDatabase
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CanvasId
import com.sketchify.domain.model.CodeBlock
import com.sketchify.domain.model.HeadingBlock
import com.sketchify.domain.model.ImageBlock
import com.sketchify.domain.model.ImageId
import com.sketchify.domain.model.InkCanvasBlock
import com.sketchify.domain.model.InkCanvasData
import com.sketchify.domain.model.InkColorRole
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.PaperBackground
import com.sketchify.domain.model.Stroke
import com.sketchify.domain.model.StrokeId
import com.sketchify.domain.model.StrokePoint
import com.sketchify.domain.model.StrokeTool
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VaultExporterTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var db: SketchifyDatabase
    private lateinit var repo: NoteRepository
    private lateinit var vaultDir: Path
    private lateinit var outputDir: Path
    private lateinit var inkStore: JvmInkCanvasStore
    private lateinit var imageStore: JvmImageAssetStore
    private lateinit var exporter: VaultExporter

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        SketchifyDatabase.Schema.create(driver)
        db = SketchifyDatabase(driver)
        repo = NoteRepository(db = db, clock = { 1_000L })
        vaultDir = Files.createTempDirectory("sketchify-vault-test")
        outputDir = Files.createTempDirectory("sketchify-export-test")
        inkStore = JvmInkCanvasStore(vaultDir)
        imageStore = JvmImageAssetStore(vaultDir)
        exporter = VaultExporter(
            repo = repo,
            inkStore = inkStore,
            imageStore = imageStore,
        )
    }

    @AfterTest
    fun tearDown() {
        driver.close()
        deleteRecursively(vaultDir)
        deleteRecursively(outputDir)
    }

    @Test
    fun exportsNestedTreeWithLatexCodeLinksDarkPaperSvgAndImagesExcludingTrash() {
        val targetNoteId = NoteId("note-target")
        val targetSectionId = BlockId("sec-eigen")
        val rootNoteId = NoteId("note-root")
        val childNoteId = NoteId("note-child")
        val trashedNoteId = NoteId("note-trashed")
        val canvasId = CanvasId("canvas-dark-1")
        val imageId = ImageId("img-diagram-1")

        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        imageStore.save(imageId, "png", pngBytes)

        // Pen stroke is stored BEFORE highlighter stroke to verify dark-paper ordering puts Highlighter first.
        inkStore.save(
            InkCanvasData(
                canvasId = canvasId,
                logicalWidth = 800f,
                logicalHeight = 600f,
                background = PaperBackground.GRID,
                strokes = listOf(
                    Stroke(
                        id = StrokeId("pen-1"),
                        tool = StrokeTool.PEN,
                        colorArgb = 0xFFCDD6F4.toInt(),
                        baseWidth = 4f,
                        points = listOf(
                            StrokePoint(10f, 20f, 0.4f, 0),
                            StrokePoint(50f, 60f, 0.9f, 16),
                        ),
                    ),
                    Stroke(
                        id = StrokeId("hl-1"),
                        tool = StrokeTool.HIGHLIGHTER,
                        colorArgb = 0xFFF9E2AF.toInt(),
                        baseWidth = 14f,
                        points = listOf(
                            StrokePoint(15f, 25f, 0.5f, 0),
                            StrokePoint(95f, 25f, 0.5f, 20),
                        ),
                    ),
                ),
                updatedAtEpochMs = 1_000L,
            ),
        )

        repo.saveNote(
            Note(
                id = targetNoteId,
                parentNoteId = null,
                title = "Spectral Theory",
                sortOrder = 0.0,
                blocks = listOf(
                    HeadingBlock(
                        id = targetSectionId,
                        level = 2,
                        updatedAtEpochMs = 1_000L,
                        text = "Eigenvalues",
                    ),
                    TextBlock(
                        id = BlockId("t-target"),
                        style = TextStyle.PARAGRAPH,
                        updatedAtEpochMs = 1_000L,
                        text = "Every symmetric matrix is orthogonally diagonalizable.",
                    ),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        repo.saveNote(
            Note(
                id = rootNoteId,
                parentNoteId = null,
                title = "Linear Algebra",
                sortOrder = 1.0,
                blocks = listOf(
                    TextBlock(
                        id = BlockId("t-root-1"),
                        style = TextStyle.PARAGRAPH,
                        updatedAtEpochMs = 1_000L,
                        text = "Inline \$A v = \\lambda v\$ and link to [[note:note-target#sec-eigen]].",
                    ),
                    TextBlock(
                        id = BlockId("t-root-2"),
                        style = TextStyle.PARAGRAPH,
                        updatedAtEpochMs = 1_000L,
                        text = "\$\$\\int_0^1 x^2\\,dx = \\frac{1}{3}\$\$",
                    ),
                    CodeBlock(
                        id = BlockId("c-root"),
                        updatedAtEpochMs = 1_000L,
                        language = "kotlin",
                        code = "fun trace(m: List<List<Double>>) = m.indices.sumOf { m[it][it] }",
                    ),
                    InkCanvasBlock(
                        id = BlockId("ink-root"),
                        updatedAtEpochMs = 1_000L,
                        canvasId = canvasId,
                        logicalWidth = 800f,
                        logicalHeight = 600f,
                        background = PaperBackground.GRID,
                    ),
                    ImageBlock(
                        id = BlockId("img-root"),
                        updatedAtEpochMs = 1_000L,
                        imageId = imageId,
                        mimeType = "image/png",
                        widthPx = 320,
                        heightPx = 200,
                        caption = "See [[note:note-target]] diagram",
                    ),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        repo.saveNote(
            Note(
                id = childNoteId,
                parentNoteId = rootNoteId,
                title = "Gram-Schmidt",
                sortOrder = 0.0,
                blocks = listOf(
                    TextBlock(
                        id = BlockId("t-child"),
                        style = TextStyle.BULLET,
                        updatedAtEpochMs = 1_000L,
                        text = "Ref [[note:note-trashed]] and [[note:note-missing]].",
                    ),
                    InkCanvasBlock(
                        id = BlockId("ink-child"),
                        updatedAtEpochMs = 1_000L,
                        canvasId = canvasId,
                        logicalWidth = 800f,
                        logicalHeight = 600f,
                    ),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        repo.saveNote(
            Note(
                id = trashedNoteId,
                parentNoteId = null,
                title = "Secret Trashed Note",
                sortOrder = 2.0,
                blocks = listOf(
                    TextBlock(
                        id = BlockId("t-trash"),
                        style = TextStyle.PARAGRAPH,
                        updatedAtEpochMs = 1_000L,
                        text = "Should never be exported.",
                    ),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
                deletedAtEpochMs = 2_000L,
            ),
        )

        val summary = exporter.exportToDirectory(outputDir.toString())

        assertEquals(ExportSummary(notesExported = 3, canvasesExported = 1, imagesExported = 1), summary)

        val rootMdFile = outputDir.resolve("Linear Algebra.md")
        val childMdFile = outputDir.resolve("Linear Algebra").resolve("Gram-Schmidt.md")
        val targetMdFile = outputDir.resolve("Spectral Theory.md")
        val trashedMdFile = outputDir.resolve("Secret Trashed Note.md")
        val svgFile = outputDir.resolve("ink").resolve("${canvasId.value}.svg")
        val imageFile = outputDir.resolve("images").resolve("${imageId.value}.png")

        assertTrue(Files.isRegularFile(rootMdFile), "Expected root markdown file")
        assertTrue(Files.isRegularFile(childMdFile), "Expected nested child markdown file")
        assertTrue(Files.isRegularFile(targetMdFile), "Expected target markdown file")
        assertFalse(Files.exists(trashedMdFile), "Trashed note must not be exported")
        assertTrue(Files.isRegularFile(svgFile), "Expected SVG file")
        assertTrue(Files.isRegularFile(imageFile), "Expected image file")

        val rootMd = Files.readString(rootMdFile, StandardCharsets.UTF_8)
        assertTrue(rootMd.contains("Inline \$A v = \\lambda v\$"), "Inline LaTeX must be preserved verbatim")
        assertTrue(rootMd.contains("\$\$\\int_0^1 x^2\\,dx = \\frac{1}{3}\$\$"), "Display LaTeX must be preserved verbatim")
        assertTrue(rootMd.contains("[[Spectral Theory#Eigenvalues]]"), "Section link must resolve to Title#Heading")
        assertTrue(rootMd.contains("```kotlin\nfun trace(m: List<List<Double>>) = m.indices.sumOf { m[it][it] }\n```"))
        assertTrue(rootMd.contains("![](ink/${canvasId.value}.svg)"), "Root ink embed path")
        assertTrue(
            rootMd.contains("![See [[Spectral Theory]] diagram](images/${imageId.value}.png)"),
            "Image embed with resolved caption link",
        )

        val childMd = Files.readString(childMdFile, StandardCharsets.UTF_8)
        assertTrue(childMd.contains("- Ref [[Missing Note]] and [[Missing Note]]."), "Broken/trashed links stay readable")
        assertTrue(childMd.contains("![](../ink/${canvasId.value}.svg)"), "Nested note ink embed uses relative ../ prefix")

        val svg = Files.readString(svgFile, StandardCharsets.UTF_8)
        assertTrue(svg.startsWith("<svg xmlns=\"http://www.w3.org/2000/svg\""))
        assertTrue(svg.contains("viewBox=\"0 0 800 600\""))
        assertTrue(svg.contains("fill=\"#181825\""), "SVG must use Catppuccin Mocha Mantle dark paper background")
        val highlighterIndex = svg.indexOf("stroke=\"#f9e2af\"")
        val penIndex = svg.indexOf("stroke=\"#cdd6f4\"")
        assertTrue(highlighterIndex > 0, "Highlighter path must be present")
        assertTrue(penIndex > 0, "Pen path must be present")
        assertTrue(highlighterIndex < penIndex, "Highlighters must be rendered BEFORE Pens on dark paper")
        assertTrue(svg.contains("opacity=\"0.32\""), "Highlighter must use 0.32 opacity")

        assertContentEquals(pngBytes, Files.readAllBytes(imageFile))
    }

    @Test
    fun sanitizesWindowsFilenamesResolvesSiblingCollisionsAndSkipsMissingImagesGracefully() {
        val reservedNames = listOf("CON", "A:B*C?D<E>F|G.", "notes", "Notes")
        reservedNames.forEachIndexed { idx, title ->
            repo.saveNote(
                Note(
                    id = NoteId("n-$idx"),
                    parentNoteId = null,
                    title = title,
                    sortOrder = idx.toDouble(),
                    blocks = listOf(
                        ImageBlock(
                            id = BlockId("missing-img-$idx"),
                            updatedAtEpochMs = 1_000L,
                            imageId = ImageId("does-not-exist-$idx"),
                            mimeType = "image/png",
                            widthPx = 100,
                            heightPx = 100,
                            caption = "Missing",
                        ),
                    ),
                    createdAtEpochMs = 1_000L,
                    updatedAtEpochMs = 1_000L,
                ),
            )
        }

        val summary = exporter.exportToDirectory(outputDir.toString())

        assertEquals(ExportSummary(notesExported = 4, canvasesExported = 0, imagesExported = 0), summary)
        assertTrue(Files.isRegularFile(outputDir.resolve("_CON.md")), "Windows reserved name CON must be escaped")
        assertTrue(Files.isRegularFile(outputDir.resolve("A_B_C_D_E_F_G.md")), "Forbidden chars and trailing dot sanitized")
        val exportedMdFiles = Files.list(outputDir).use { stream ->
            stream.filter { it.toString().endsWith(".md") }.count()
        }
        assertEquals(4L, exportedMdFiles, "Case-insensitive sibling collisions must produce distinct files")
    }

    @Test
    fun rendersSinglePointDotAndVariablePressurePenStrokesInSvg() {
        val canvasId = CanvasId("canvas-pressure-1")
        inkStore.save(
            InkCanvasData(
                canvasId = canvasId,
                logicalWidth = 400f,
                logicalHeight = 300f,
                background = PaperBackground.BLANK,
                strokes = listOf(
                    Stroke(
                        id = StrokeId("dot-1"),
                        tool = StrokeTool.PEN,
                        colorArgb = 0xFFCBA6F7.toInt(),
                        baseWidth = 6f,
                        points = listOf(StrokePoint(42f, 84f, 0.5f, 0)),
                    ),
                    Stroke(
                        id = StrokeId("var-1"),
                        tool = StrokeTool.PEN,
                        colorArgb = 0xFF89B4FA.toInt(),
                        baseWidth = 5f,
                        points = listOf(
                            StrokePoint(10f, 10f, 0.1f, 0),
                            StrokePoint(30f, 10f, 0.5f, 10),
                            StrokePoint(60f, 10f, 1.0f, 20),
                        ),
                    ),
                ),
                updatedAtEpochMs = 1_000L,
            ),
        )
        repo.saveNote(
            Note(
                id = NoteId("n-ink"),
                parentNoteId = null,
                title = "Ink Geometry",
                sortOrder = 0.0,
                blocks = listOf(
                    InkCanvasBlock(
                        id = BlockId("b-ink"),
                        updatedAtEpochMs = 1_000L,
                        canvasId = canvasId,
                        logicalWidth = 400f,
                        logicalHeight = 300f,
                        background = PaperBackground.BLANK,
                    ),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        val summary = exporter.exportToDirectory(outputDir.toString())

        assertEquals(ExportSummary(notesExported = 1, canvasesExported = 1, imagesExported = 0), summary)
        val svg = Files.readString(outputDir.resolve("ink").resolve("${canvasId.value}.svg"), StandardCharsets.UTF_8)
        assertTrue(svg.contains("d=\"M 42 84 L 42 84\""), "Single-point dot stroke must render as round-capped path")
        assertTrue(svg.contains("stroke=\"#cba6f7\""), "Dot stroke color must be formatted as hex")
        assertTrue(svg.contains("d=\"M 10 10 L 30 10\""), "First variable-pressure segment must be present")
        assertTrue(svg.contains("d=\"M 30 10 L 60 10\""), "Second variable-pressure segment must be present")
        assertTrue(svg.contains("stroke-width=\"4.24\"") || svg.contains("stroke-width=\"4.25\""), "Light-to-mid pressure width")
        assertTrue(svg.contains("stroke-width=\"7.3\""), "Mid-to-heavy pressure width")
    }

    @Test
    fun jvmExportFileWriterRejectsWindowsPathSeparatorsAndColons() {
        val writer = JvmExportFileWriter(outputDir)
        assertFailsWith<IllegalArgumentException> {
            writer.writeText("nested\\..\\escape.md", "nope")
        }
        assertFailsWith<IllegalArgumentException> {
            writer.writeText("C:drive.md", "nope")
        }
        assertFailsWith<IllegalArgumentException> {
            writer.writeBytes("ink/bad:name.svg", byteArrayOf(1, 2, 3))
        }
    }

    @Test
    fun exportsSvgUsingProvidedThemePaletteForPaperGridRoleBoundAndLegacyStrokes() {
        val canvasId = CanvasId("canvas-light-1")
        inkStore.save(
            InkCanvasData(
                canvasId = canvasId,
                logicalWidth = 400f,
                logicalHeight = 300f,
                background = PaperBackground.GRID,
                strokes = listOf(
                    Stroke(
                        id = StrokeId("role-text"),
                        tool = StrokeTool.PEN,
                        colorArgb = 0xFFCDD6F4.toInt(),
                        baseWidth = 2.4f,
                        points = listOf(
                            StrokePoint(10f, 10f, 0.5f, 0),
                            StrokePoint(80f, 10f, 0.5f, 10),
                        ),
                        colorRole = InkColorRole.TEXT,
                    ),
                    Stroke(
                        id = StrokeId("legacy-raw"),
                        tool = StrokeTool.PEN,
                        colorArgb = 0xFF112233.toInt(),
                        baseWidth = 2.4f,
                        points = listOf(
                            StrokePoint(10f, 40f, 0.5f, 0),
                            StrokePoint(80f, 40f, 0.5f, 10),
                        ),
                        colorRole = null,
                    ),
                ),
                updatedAtEpochMs = 1_000L,
            ),
        )
        repo.saveNote(
            Note(
                id = NoteId("n-light"),
                parentNoteId = null,
                title = "Light Canvas",
                sortOrder = 0.0,
                blocks = listOf(
                    InkCanvasBlock(
                        id = BlockId("b-light"),
                        updatedAtEpochMs = 1_000L,
                        canvasId = canvasId,
                        logicalWidth = 400f,
                        logicalHeight = 300f,
                        background = PaperBackground.GRID,
                    ),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        val summary = exporter.exportToDirectory(
            outputDir = outputDir.toString(),
            themePalette = BuiltInThemes.DefaultLight.palette,
        )

        assertEquals(ExportSummary(notesExported = 1, canvasesExported = 1, imagesExported = 0), summary)
        val svg = Files.readString(outputDir.resolve("ink").resolve("${canvasId.value}.svg"), StandardCharsets.UTF_8)
        assertTrue(svg.contains("fill=\"#f6f7fa\""), "Expected Default Light panel paper fill")
        assertTrue(svg.contains("stroke=\"#ebeef4\""), "Expected Default Light surface0 grid stroke")
        assertTrue(svg.contains("stroke=\"#1b1f2a\""), "Expected role-bound TEXT stroke in Default Light")
        assertTrue(svg.contains("stroke=\"#112233\""), "Expected legacy stroke raw ARGB preserved")
    }

    private fun deleteRecursively(root: Path) {
        if (Files.notExists(root)) return
        Files.walk(root).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }
}

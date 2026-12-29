package com.sketchify.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sketchify.db.SketchifyDatabase
import com.sketchify.domain.model.BlockId
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.CodeBlock
import com.sketchify.domain.model.HeadingBlock
import com.sketchify.domain.model.Note
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.TextBlock
import com.sketchify.domain.model.TextStyle
import com.sketchify.domain.model.ThemeId
import com.sketchify.sync.DriveSyncEngine
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoteRepositoryTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var db: SketchifyDatabase
    private lateinit var repository: NoteRepository
    private var nowMs: Long = 1_000L

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        SketchifyDatabase.Schema.create(driver)
        db = SketchifyDatabase(driver)
        nowMs = 1_000L
        repository = NoteRepository(db = db, clock = { nowMs })
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun saveNoteIndexesTitleHeadingsTextCodeAndExtractsLinks() {
        val targetId = NoteId("note-target")
        val targetSectionId = BlockId("sec-target")
        val sourceId = NoteId("note-source")

        val targetNote = Note(
            id = targetId,
            parentNoteId = null,
            title = "Spectral Theory",
            sortOrder = 0.0,
            blocks = listOf(
                HeadingBlock(id = targetSectionId, level = 1, updatedAtEpochMs = 1_000L, text = "Orthogonal Diagonalization"),
            ),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )
        val sourceNote = Note(
            id = sourceId,
            parentNoteId = null,
            title = "Matrix Notes",
            sortOrder = 1.0,
            blocks = listOf(
                HeadingBlock(id = BlockId("h-1"), level = 2, updatedAtEpochMs = 1_000L, text = "Gram-Schmidt Process"),
                TextBlock(
                    id = BlockId("t-1"),
                    style = TextStyle.PARAGRAPH,
                    updatedAtEpochMs = 1_000L,
                    text = "See [[note:note-target#sec-target]] for details on orthonormal bases.",
                ),
                CodeBlock(
                    id = BlockId("c-1"),
                    updatedAtEpochMs = 1_000L,
                    language = "kotlin",
                    code = "fun qrFactorize(matrix: Matrix) = decompose(matrix)",
                ),
            ),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )

        repository.saveNote(targetNote)
        repository.saveNote(sourceNote)

        assertEquals(sourceNote, repository.getNote(sourceId))
        assertTrue(repository.search("Matrix").any { it.noteId == sourceId })
        assertTrue(repository.search("Gram").any { it.noteId == sourceId && it.sectionId == BlockId("h-1") })
        assertTrue(repository.search("orthonormal").any { it.noteId == sourceId })
        assertTrue(repository.search("qrFactorize").any { it.noteId == sourceId })

        val backlinks = repository.getBacklinks(targetId)
        assertEquals(1, backlinks.size)
        assertEquals(sourceId, backlinks.single().sourceNoteId)
        assertEquals("Matrix Notes", backlinks.single().sourceTitle)
        assertEquals(targetSectionId, backlinks.single().targetSectionId)

        assertEquals(listOf(sourceId to targetId), repository.listActiveLinkEdges())
    }

    @Test
    fun listActiveLinkEdgesPreservesDuplicatePairsAcrossMultipleSectionLinks() {
        val noteA = NoteId("note-a")
        val noteB = NoteId("note-b")

        repository.saveNote(
            Note(
                id = noteB,
                parentNoteId = null,
                title = "Target",
                sortOrder = 0.0,
                blocks = listOf(
                    HeadingBlock(id = BlockId("s1"), level = 1, updatedAtEpochMs = 1_000L, text = "Section 1"),
                    HeadingBlock(id = BlockId("s2"), level = 1, updatedAtEpochMs = 1_000L, text = "Section 2"),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )
        repository.saveNote(
            Note(
                id = noteA,
                parentNoteId = null,
                title = "Source",
                sortOrder = 1.0,
                blocks = listOf(
                    TextBlock(
                        id = BlockId("t-1"),
                        style = TextStyle.PARAGRAPH,
                        updatedAtEpochMs = 1_000L,
                        text = "Compare [[note:note-b#s1]] with [[note:note-b#s2]].",
                    ),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        assertEquals(listOf(noteA to noteB, noteA to noteB), repository.listActiveLinkEdges())
    }

    @Test
    fun subtreeSoftDeleteHidesFromActiveAndSearchAndRestoreRestoresHierarchy() {
        val mathId = NoteId("math")
        val laId = NoteId("linear-algebra")
        val eigenId = NoteId("eigenvalues")

        repository.saveNote(
            Note(
                id = mathId,
                parentNoteId = null,
                title = "Math",
                sortOrder = 0.0,
                blocks = emptyList(),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )
        repository.saveNote(
            Note(
                id = laId,
                parentNoteId = mathId,
                title = "Linear Algebra",
                sortOrder = 0.0,
                blocks = emptyList(),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )
        repository.saveNote(
            Note(
                id = eigenId,
                parentNoteId = laId,
                title = "Eigenvalues",
                sortOrder = 0.0,
                blocks = listOf(
                    TextBlock(
                        id = BlockId("e-1"),
                        style = TextStyle.PARAGRAPH,
                        updatedAtEpochMs = 1_000L,
                        text = "Characteristic polynomial of Eigenvalues",
                    ),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        nowMs = 2_000L
        repository.softDeleteSubtree(mathId)

        assertTrue(repository.listActiveNotes().isEmpty())
        assertEquals(3, repository.listTrashedNotes().size)
        assertTrue(repository.search("Eigenvalues").isEmpty())

        nowMs = 3_000L
        repository.restoreSubtree(mathId)

        val activeById = repository.listActiveNotes().associateBy { it.id }
        assertEquals(3, activeById.size)
        assertTrue(repository.listTrashedNotes().isEmpty())
        assertNull(activeById.getValue(mathId).parentNoteId)
        assertEquals(mathId, activeById.getValue(laId).parentNoteId)
        assertEquals(laId, activeById.getValue(eigenId).parentNoteId)
        assertTrue(repository.search("Eigenvalues").any { it.noteId == eigenId })
    }

    @Test
    fun renameResilientSectionLinksReflectRenamesAndHandleMissingTargetsGracefully() {
        val noteAId = NoteId("note-a")
        val noteBId = NoteId("note-b")
        val sectionB1 = BlockId("b-1")

        val noteB = Note(
            id = noteBId,
            parentNoteId = null,
            title = "Linear Algebra",
            sortOrder = 0.0,
            blocks = listOf(
                HeadingBlock(id = sectionB1, level = 1, updatedAtEpochMs = 1_000L, text = "Spectral Theorem"),
            ),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )
        val noteA = Note(
            id = noteAId,
            parentNoteId = null,
            title = "Study Guide",
            sortOrder = 1.0,
            blocks = listOf(
                TextBlock(
                    id = BlockId("a-1"),
                    style = TextStyle.PARAGRAPH,
                    updatedAtEpochMs = 1_000L,
                    text = "Review [[note:note-b#b-1]] before exam.",
                ),
            ),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )

        repository.saveNote(noteB)
        repository.saveNote(noteA)

        val initial = repository.resolveLinkLabel(noteBId, sectionB1)
        assertEquals(ResolvedLink("Linear Algebra › Spectral Theorem", isResolved = true), initial)

        val renamedB = noteB.copy(
            title = "Linear Algebra 2",
            blocks = listOf(
                HeadingBlock(id = sectionB1, level = 1, updatedAtEpochMs = 2_000L, text = "Real Spectral Theorem"),
            ),
            updatedAtEpochMs = 2_000L,
        )
        repository.saveNote(renamedB)

        val afterRename = repository.resolveLinkLabel(noteBId, sectionB1)
        assertEquals(ResolvedLink("Linear Algebra 2 › Real Spectral Theorem", isResolved = true), afterRename)

        val missingSection = repository.resolveLinkLabel(noteBId, BlockId("non-existent-section"))
        assertFalse(missingSection.isResolved)

        repository.purgeNote(noteBId)

        val afterPurge = repository.resolveLinkLabel(noteBId, sectionB1)
        assertFalse(afterPurge.isResolved)
        assertNull(repository.getNote(noteBId))
    }

    @Test
    fun fts5SanitizationHandlesMathAndPunctuationQueriesWithoutException() {
        val noteId = NoteId("eigen-note")
        repository.saveNote(
            Note(
                id = noteId,
                parentNoteId = null,
                title = "Eigenvalues",
                sortOrder = 0.0,
                blocks = listOf(
                    TextBlock(
                        id = BlockId("b-1"),
                        style = TextStyle.PARAGRAPH,
                        updatedAtEpochMs = 1_000L,
                        text = "Eigenvalue equation for matrix A with x^2",
                    ),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )

        val hits = repository.search("\"Eigen* - (A) \$x^2\$\"")
        assertNotNull(hits)
        assertTrue(hits.any { it.noteId == noteId })

        assertTrue(repository.search("\"\"\" --- *** ((())) \$\$\$").isEmpty())
        assertTrue(repository.search("   ").isEmpty())
        assertTrue(repository.search("NOT OR AND NEAR").isEmpty())
    }

    @Test
    fun reparentNoteRejectsSelfAndDescendantCycles() {
        val mathId = NoteId("math")
        val laId = NoteId("linear-algebra")
        val eigenId = NoteId("eigenvalues")

        repository.saveNote(Note(mathId, null, "Math", 0.0, emptyList(), 1_000L, 1_000L))
        repository.saveNote(Note(laId, mathId, "Linear Algebra", 0.0, emptyList(), 1_000L, 1_000L))
        repository.saveNote(Note(eigenId, laId, "Eigenvalues", 0.0, emptyList(), 1_000L, 1_000L))

        assertTrue(repository.reparentNote(mathId, mathId, 0.0).isFailure)
        assertTrue(repository.reparentNote(mathId, eigenId, 0.0).isFailure)
        assertTrue(repository.reparentNote(mathId, laId, 0.0).isFailure)

        val validReparent = repository.reparentNote(eigenId, mathId, 5.0)
        assertTrue(validReparent.isSuccess)
        val updated = repository.getNote(eigenId)
        assertNotNull(updated)
        assertEquals(mathId, updated.parentNoteId)
        assertEquals(5.0, updated.sortOrder)
    }

    @Test
    fun restoreChildWhileParentRemainsTrashedPromotesChildToRoot() {
        val parentId = NoteId("parent")
        val childId = NoteId("child")
        val grandChildId = NoteId("grandchild")

        repository.saveNote(Note(parentId, null, "Parent", 0.0, emptyList(), 1_000L, 1_000L))
        repository.saveNote(Note(childId, parentId, "Child", 1.0, emptyList(), 1_000L, 1_000L))
        repository.saveNote(Note(grandChildId, childId, "Grandchild", 2.0, emptyList(), 1_000L, 1_000L))

        nowMs = 2_000L
        repository.softDeleteSubtree(parentId)

        nowMs = 3_000L
        repository.restoreSubtree(childId)

        val activeById = repository.listActiveNotes().associateBy { it.id }
        assertEquals(setOf(childId, grandChildId), activeById.keys)
        assertNull(activeById.getValue(childId).parentNoteId)
        assertEquals(childId, activeById.getValue(grandChildId).parentNoteId)
        assertEquals(listOf(parentId), repository.listTrashedNotes().map { it.id })
    }

    @Test
    fun purgeNoteLeavesNoDanglingParentReferences() {
        val trashedParentId = NoteId("trashed-parent")
        val trashedChildId = NoteId("trashed-child")
        val activeParentId = NoteId("active-parent")
        val activeChildId = NoteId("active-child")

        repository.saveNote(Note(trashedParentId, null, "Trashed Parent", 0.0, emptyList(), 1_000L, 1_000L))
        repository.saveNote(Note(trashedChildId, trashedParentId, "Trashed Child", 1.0, emptyList(), 1_000L, 1_000L))
        repository.softDeleteSubtree(trashedParentId)

        repository.purgeNote(trashedParentId)
        assertNull(repository.getNote(trashedParentId))
        assertNull(repository.getNote(trashedChildId))

        repository.saveNote(Note(activeParentId, null, "Active Parent", 0.0, emptyList(), 1_000L, 1_000L))
        repository.saveNote(Note(activeChildId, activeParentId, "Active Child", 1.0, emptyList(), 1_000L, 1_000L))

        repository.purgeNote(activeParentId)
        assertNull(repository.getNote(activeParentId))
        val survivingChild = repository.getNote(activeChildId)
        assertNotNull(survivingChild)
        assertNull(survivingChild.parentNoteId)
    }

    @Test
    fun reparentNoteRejectsTrashedSourceOrTrashedParent() {
        val activeId = NoteId("active")
        val trashedId = NoteId("trashed")

        repository.saveNote(Note(activeId, null, "Active", 0.0, emptyList(), 1_000L, 1_000L))
        repository.saveNote(Note(trashedId, null, "Trashed", 1.0, emptyList(), 1_000L, 1_000L))
        repository.softDeleteSubtree(trashedId)

        assertTrue(repository.reparentNote(activeId, trashedId, 0.0).isFailure)
        assertTrue(repository.reparentNote(trashedId, activeId, 0.0).isFailure)
        assertTrue(repository.reparentNote(trashedId, null, 0.0).isFailure)
    }

    @Test
    fun desktopDriverFactoryPersistsNotesAcrossReopen() {
        val tempDir = Files.createTempDirectory("sketchify-db-test")
        try {
            val dbPath = tempDir.resolve("vault").resolve("sketchify.db")
            val noteId = NoteId("persisted-note")
            val note = Note(
                id = noteId,
                parentNoteId = null,
                title = "Persisted",
                sortOrder = 0.0,
                blocks = listOf(
                    TextBlock(BlockId("b-1"), TextStyle.PARAGRAPH, 1_000L, "Saved to disk"),
                ),
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            )

            DesktopDriverFactory.createDriver(dbPath).use { firstDriver ->
                val repo = NoteRepository(SketchifyDatabase(firstDriver)) { 1_000L }
                repo.saveNote(note)
            }

            DesktopDriverFactory.createDriver(dbPath).use { secondDriver ->
                val repo = NoteRepository(SketchifyDatabase(secondDriver)) { 2_000L }
                assertEquals(note, repo.getNote(noteId))
                assertTrue(repo.search("Saved").any { it.noteId == noteId })
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun freshDatabaseDefaultsActiveThemeToCatppuccinAndListsBuiltInsInOrder() {
        assertEquals(ThemeId.CATPPUCCIN_MOCHA, repository.getActiveThemeId())
        assertEquals(BuiltInThemes.CatppuccinMocha, repository.resolveActiveTheme())
        assertEquals(
            listOf(ThemeId.CATPPUCCIN_MOCHA, ThemeId.DEFAULT_DARK, ThemeId.DEFAULT_LIGHT),
            repository.listAllAvailableThemes().map { it.id },
        )
        assertTrue(repository.listActiveCustomThemes().isEmpty())
    }

    @Test
    fun saveCustomThemePersistsMarksDirtyForcesNonBuiltInAndValidatesInputs() {
        val customId = ThemeId("theme-nord")
        val palette = BuiltInThemes.DefaultDark.palette.copy(primary = 0xFF88C0D0L.toInt())
        val theme = SketchifyThemeDefinition(
            id = customId,
            name = "Nordic",
            isDark = true,
            palette = palette,
            isBuiltIn = true,
            updatedAtEpochMs = 1_500L,
            deletedAtEpochMs = null,
        )

        nowMs = 1_500L
        repository.saveCustomTheme(theme)

        val loaded = assertNotNull(repository.getCustomTheme(customId))
        assertEquals(theme.copy(isBuiltIn = false), loaded)
        assertEquals(
            listOf(SyncDirtyEntry(DriveSyncEngine.ENTITY_TYPE_THEME, customId.value, 1_500L)),
            repository.listDirtyEntries(),
        )

        for (builtIn in BuiltInThemes.all) {
            assertFailsWith<IllegalArgumentException> {
                repository.saveCustomTheme(builtIn.copy(name = "Hijacked"))
            }
        }
        assertFailsWith<IllegalArgumentException> {
            repository.saveCustomTheme(theme.copy(id = ThemeId("theme-blank"), name = "   "))
        }
    }

    @Test
    fun listAllAvailableThemesSortsActiveCustomThemesCaseInsensitivelyThenById() {
        val basePalette = BuiltInThemes.DefaultLight.palette
        repository.saveCustomTheme(SketchifyThemeDefinition(ThemeId("id-z"), "zephyr", false, basePalette, updatedAtEpochMs = 100L))
        repository.saveCustomTheme(SketchifyThemeDefinition(ThemeId("id-b"), "Amber", false, basePalette, updatedAtEpochMs = 100L))
        repository.saveCustomTheme(SketchifyThemeDefinition(ThemeId("id-a"), "amber", false, basePalette, updatedAtEpochMs = 100L))
        repository.saveCustomTheme(
            SketchifyThemeDefinition(
                id = ThemeId("id-deleted"),
                name = "Aardvark",
                isDark = false,
                palette = basePalette,
                updatedAtEpochMs = 100L,
                deletedAtEpochMs = 200L,
            ),
        )

        assertEquals(
            listOf("catppuccin-mocha", "default-dark", "default-light", "id-a", "id-b", "id-z"),
            repository.listAllAvailableThemes().map { it.id.value },
        )
    }

    @Test
    fun softDeleteCustomThemeHidesItRejectsBuiltInsAndFallsBackActiveTheme() {
        val customId = ThemeId("theme-solar")
        val theme = SketchifyThemeDefinition(
            id = customId,
            name = "Solarized",
            isDark = false,
            palette = BuiltInThemes.DefaultLight.palette,
            updatedAtEpochMs = 1_000L,
        )
        repository.saveCustomTheme(theme, markDirty = false)
        repository.setActiveThemeId(customId)
        assertEquals(theme, repository.resolveActiveTheme())

        assertTrue(repository.softDeleteCustomTheme(ThemeId.CATPPUCCIN_MOCHA).isFailure)
        assertTrue(repository.softDeleteCustomTheme(ThemeId.DEFAULT_DARK).isFailure)
        assertTrue(repository.softDeleteCustomTheme(ThemeId.DEFAULT_LIGHT).isFailure)
        assertTrue(repository.softDeleteCustomTheme(ThemeId("does-not-exist")).isFailure)

        nowMs = 2_500L
        assertTrue(repository.softDeleteCustomTheme(customId).isSuccess)
        assertTrue(repository.listActiveCustomThemes().isEmpty())

        val tombstone = assertNotNull(repository.getCustomTheme(customId))
        assertEquals(2_500L, tombstone.deletedAtEpochMs)
        assertEquals(2_500L, tombstone.updatedAtEpochMs)
        assertEquals(
            listOf(SyncDirtyEntry(DriveSyncEngine.ENTITY_TYPE_THEME, customId.value, 2_500L)),
            repository.listDirtyEntries(),
        )
        assertEquals(BuiltInThemes.CatppuccinMocha, repository.resolveActiveTheme())
    }

    @Test
    fun setActiveThemeIdPersistsLocallyAcrossRepositoryInstancesWithoutMarkingDirty() {
        val tempDir = Files.createTempDirectory("sketchify-active-theme-test")
        try {
            val dbPath = tempDir.resolve("sketchify.db")
            DesktopDriverFactory.createDriver(dbPath).use { firstDriver ->
                val repo = NoteRepository(SketchifyDatabase(firstDriver)) { 1_000L }
                repo.setActiveThemeId(ThemeId.DEFAULT_LIGHT)
                assertTrue(repo.listDirtyEntries().isEmpty())
            }
            DesktopDriverFactory.createDriver(dbPath).use { secondDriver ->
                val repo = NoteRepository(SketchifyDatabase(secondDriver)) { 2_000L }
                assertEquals(ThemeId.DEFAULT_LIGHT, repo.getActiveThemeId())
                assertEquals(BuiltInThemes.DefaultLight, repo.resolveActiveTheme())
                assertTrue(repo.listDirtyEntries().isEmpty())
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}

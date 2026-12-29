package com.sketchify.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sketchify.db.SketchifyDatabase
import com.sketchify.domain.model.BuiltInThemes
import com.sketchify.domain.model.NoteId
import com.sketchify.domain.model.SketchifyThemeDefinition
import com.sketchify.domain.model.ThemeId
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DesktopDriverFactoryTest {

    @Test
    fun createDriverInitializesSchemaVersionTransactionallyAndReopensIdempotently() {
        val tempDir = Files.createTempDirectory("sketchify-driver-factory-test")
        try {
            val dbPath = tempDir.resolve("sketchify.db")

            DesktopDriverFactory.createDriver(dbPath).use { firstDriver ->
                assertEquals(SketchifyDatabase.Schema.version, readUserVersion(firstDriver))
            }

            DesktopDriverFactory.createDriver(dbPath).use { secondDriver ->
                assertEquals(SketchifyDatabase.Schema.version, readUserVersion(secondDriver))
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun createDriverMigratesV1DatabaseToV2PreservingNotesAndSyncState() {
        val tempDir = Files.createTempDirectory("sketchify-migration-v1-v2-test")
        try {
            val dbPath = tempDir.resolve("sketchify.db")

            JdbcSqliteDriver("jdbc:sqlite:${dbPath.toAbsolutePath()}").use { v1Driver ->
                v1Driver.execute(
                    null,
                    """
                    CREATE TABLE notes (
                        id TEXT NOT NULL PRIMARY KEY,
                        parent_note_id TEXT,
                        title TEXT NOT NULL,
                        sort_order REAL NOT NULL,
                        blocks_json TEXT NOT NULL,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL,
                        deleted_at INTEGER
                    );
                    """.trimIndent(),
                    0,
                )
                v1Driver.execute(null, "CREATE INDEX idx_notes_parent ON notes(parent_note_id);", 0)
                v1Driver.execute(null, "CREATE INDEX idx_notes_deleted ON notes(deleted_at);", 0)
                v1Driver.execute(
                    null,
                    """
                    CREATE TABLE note_links (
                        source_note_id TEXT NOT NULL,
                        target_note_id TEXT NOT NULL,
                        target_section_id TEXT,
                        snippet TEXT NOT NULL,
                        FOREIGN KEY (source_note_id) REFERENCES notes(id) ON DELETE CASCADE
                    );
                    """.trimIndent(),
                    0,
                )
                v1Driver.execute(null, "CREATE INDEX idx_note_links_source ON note_links(source_note_id);", 0)
                v1Driver.execute(null, "CREATE INDEX idx_note_links_target ON note_links(target_note_id);", 0)
                v1Driver.execute(
                    null,
                    """
                    CREATE VIRTUAL TABLE notes_fts USING fts5(
                        note_id UNINDEXED,
                        section_id UNINDEXED,
                        title,
                        body
                    );
                    """.trimIndent(),
                    0,
                )
                v1Driver.execute(
                    null,
                    """
                    CREATE TABLE sync_dirty (
                        entity_type TEXT NOT NULL,
                        entity_id TEXT NOT NULL,
                        updated_at INTEGER NOT NULL,
                        PRIMARY KEY (entity_type, entity_id)
                    );
                    """.trimIndent(),
                    0,
                )
                v1Driver.execute(
                    null,
                    """
                    CREATE TABLE sync_state (
                        key TEXT NOT NULL PRIMARY KEY,
                        value TEXT NOT NULL
                    );
                    """.trimIndent(),
                    0,
                )
                v1Driver.execute(
                    null,
                    """
                    INSERT INTO notes(id, parent_note_id, title, sort_order, blocks_json, created_at, updated_at, deleted_at)
                    VALUES ('note-v1', NULL, 'Legacy Note', 1.0, '[]', 1000, 1000, NULL);
                    """.trimIndent(),
                    0,
                )
                v1Driver.execute(
                    null,
                    "INSERT INTO sync_state(key, value) VALUES ('drive.startPageToken', 'tok-42');",
                    0,
                )
                v1Driver.execute(null, "PRAGMA user_version = 1;", 0)
            }

            DesktopDriverFactory.createDriver(dbPath).use { migratedDriver ->
                assertEquals(2L, readUserVersion(migratedDriver))
                val repo = NoteRepository(SketchifyDatabase(migratedDriver)) { 2_000L }

                val preservedNote = assertNotNull(repo.getNote(NoteId("note-v1")))
                assertEquals("Legacy Note", preservedNote.title)
                assertEquals("tok-42", repo.getSyncState("drive.startPageToken"))

                val customTheme = SketchifyThemeDefinition(
                    id = ThemeId("custom-migrated"),
                    name = "Migrated Theme",
                    isDark = true,
                    palette = BuiltInThemes.CatppuccinMocha.palette,
                    updatedAtEpochMs = 2_000L,
                )
                repo.saveCustomTheme(customTheme)
                assertEquals(listOf(customTheme), repo.listActiveCustomThemes())
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    private fun readUserVersion(driver: SqlDriver): Long = driver.executeQuery(
        identifier = null,
        sql = "PRAGMA user_version;",
        mapper = { cursor ->
            val v = if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L
            QueryResult.Value(v)
        },
        parameters = 0,
    ).value
}

package com.sketchfy.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.sketchfy.db.SketchfyDatabase
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopDriverFactoryTest {

    @Test
    fun createDriverInitializesSchemaVersionTransactionallyAndReopensIdempotently() {
        val tempDir = Files.createTempDirectory("sketchfy-driver-factory-test")
        try {
            val dbPath = tempDir.resolve("sketchfy.db")

            DesktopDriverFactory.createDriver(dbPath).use { firstDriver ->
                assertEquals(SketchfyDatabase.Schema.version, readUserVersion(firstDriver))
            }

            DesktopDriverFactory.createDriver(dbPath).use { secondDriver ->
                assertEquals(SketchfyDatabase.Schema.version, readUserVersion(secondDriver))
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

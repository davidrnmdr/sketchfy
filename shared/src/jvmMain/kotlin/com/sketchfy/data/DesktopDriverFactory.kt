package com.sketchfy.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sketchfy.db.SketchfyDatabase
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

object DesktopDriverFactory {
    fun createDriver(dbPath: Path): SqlDriver {
        dbPath.parent?.let(Files::createDirectories)
        val properties = Properties().apply {
            put("foreign_keys", "true")
            put("journal_mode", "WAL")
        }
        val driver = JdbcSqliteDriver(
            url = "jdbc:sqlite:${dbPath.toAbsolutePath()}",
            properties = properties,
        )
        initializeSchemaIfNeeded(driver)
        return driver
    }

    fun createDatabase(dbPath: Path): SketchfyDatabase =
        SketchfyDatabase(createDriver(dbPath))

    private fun initializeSchemaIfNeeded(driver: SqlDriver) {
        val version = driver.executeQuery(
            identifier = null,
            sql = "PRAGMA user_version;",
            mapper = { cursor ->
                val v = if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L
                QueryResult.Value(v)
            },
            parameters = 0,
        ).value

        if (version == 0L) {
            SketchfyDatabase(driver).transaction {
                SketchfyDatabase.Schema.create(driver)
                driver.execute(null, "PRAGMA user_version = ${SketchfyDatabase.Schema.version};", 0)
            }
        } else if (version < SketchfyDatabase.Schema.version) {
            SketchfyDatabase(driver).transaction {
                SketchfyDatabase.Schema.migrate(driver, version, SketchfyDatabase.Schema.version)
                driver.execute(null, "PRAGMA user_version = ${SketchfyDatabase.Schema.version};", 0)
            }
        }
    }
}

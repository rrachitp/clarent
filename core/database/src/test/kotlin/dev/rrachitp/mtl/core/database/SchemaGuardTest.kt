package dev.rrachitp.mtl.core.database

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * M03.db.schema-guard: a schema change can't be merged half done. The exported JSON for every version from 1 to
 * [MtlDatabase.VERSION] must be committed, the current one must describe the entities in code (Room regenerates it
 * on every build, so a stale or edited file shows up as a git diff in CI), and [Migrations.ALL] must cover each step.
 */
class SchemaGuardTest {
    private val dir = File("schemas/${MtlDatabase::class.qualifiedName}")

    @Test
    fun everyVersionHasAnExportedSchema() {
        val versions = dir.listFiles().orEmpty().mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }.sorted()
        assertThat(versions).isEqualTo((1..MtlDatabase.VERSION).toList())
    }

    @Test
    fun currentSchemaFileMatchesTheEntities() {
        val json = File(dir, "${MtlDatabase.VERSION}.json").readText()
        assertThat(json).contains("\"version\": ${MtlDatabase.VERSION}")
        for (table in listOf("series", "series_settings", "chapters", "pages", "jobs", "page_work")) assertThat(json).contains("\"tableName\": \"$table\"")
    }

    @Test
    fun migrationsCoverEveryStep() {
        val steps = Migrations.ALL.map { it.startVersion to it.endVersion }
        assertThat(steps).isEqualTo((1 until MtlDatabase.VERSION).map { it to it + 1 })
    }
}

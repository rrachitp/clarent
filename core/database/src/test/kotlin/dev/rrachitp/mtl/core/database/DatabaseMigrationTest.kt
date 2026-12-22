package dev.rrachitp.mtl.core.database

import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * M03.db.migrations: every exported schema version can be created, migrated step by step to the current version and
 * validated, and the result opens with Room and keeps its rows. Each schema
 * change adds its step here (ADR 0007).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DatabaseMigrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val file: File get() = context.getDatabasePath("migration-test.db")

    @get:Rule
    val helper =
        androidx.room3.testing.MigrationTestHelper(
            instrumentation = InstrumentationRegistry.getInstrumentation(),
            file = InstrumentationRegistry.getInstrumentation().targetContext.getDatabasePath("migration-test.db"),
            driver = AndroidSQLiteDriver(),
            databaseClass = MtlDatabase::class,
        )

    @Test
    fun oldestSchemaMigratesToCurrentAndKeepsRows() = runBlocking {
        val oldest = 1
        helper.createDatabase(oldest).apply {
            execSQL(
                "INSERT INTO series (id, sourceDir, seriesDir, documentId, sourceName, lang, title, dirModified, chapterCount, translatedCount, " +
                    "rejectedCount, pageCount, latestChapterModified, coverChapterId, translatedDir, firstSeen, lastScanned) " +
                    "VALUES (7, 'MangaDex (JA)', 'Kept', 'doc', 'MangaDex', 'ja', 'Kept', 1, 0, 0, 0, 0, 0, NULL, NULL, 1, 1)",
            )
            close()
        }
        // A row from a real v2 database, to see that the new columns get their defaults.
        helper.runMigrationsAndValidate(2, Migrations.ALL.toList()).apply {
            execSQL("INSERT INTO chapters (id, seriesId, entryName, kind, documentId, size, lastModified, title, number, pageCount, translated) VALUES (3, 7, 'old', 'CBZ', 'd', 1, 1, 'old', 1.0, 0, 0)")
            execSQL("INSERT INTO series_settings VALUES ('S', 'Old', 'LEFT_TO_RIGHT')")
            close()
        }
        for (version in (oldest + 2)..MtlDatabase.VERSION) {
            helper.runMigrationsAndValidate(version, Migrations.ALL.toList()).close()
        }
        val db =
            Room
                .databaseBuilder<MtlDatabase>(context, file.absolutePath)
                .setDriver(AndroidSQLiteDriver())
                .addMigrations(*Migrations.ALL)
                .build()
        try {
            val series = db.library().observeSeries(7).first()
            assertThat(series?.title).isEqualTo("Kept")
            // v2 (M06): the reading order of a series kept from v1 can be set, and set again.
            assertThat(db.library().observeSettings().first().single()).isEqualTo(SeriesSettingsEntity("S", "Old", "LEFT_TO_RIGHT"))
            db.library().saveSettings(SeriesSettingsEntity("MangaDex (JA)", "Kept", "LEFT_TO_RIGHT"))
            db.library().saveSettings(SeriesSettingsEntity("MangaDex (JA)", "Kept", "RIGHT_TO_LEFT"))
            assertThat(db.library().observeSettings().first().single { it.seriesDir == "Kept" }.readingChoice).isEqualTo("RIGHT_TO_LEFT")
            // v3 (M11): the queue.
            assertThat(db.library().allSettings().first { it.seriesDir == "Kept" }.autoTranslate).isEqualTo("DEFAULT")
            val chapter = db.library().insertChapter(LibraryDaoTest.chapter(7, "c1", 1.0))
            db.jobs().insert(LibraryDaoTest.job(chapter))
            db.jobs().savePage(PageWorkEntity(chapter, 0, read = "{}"))
            assertThat(db.library().chapter(3)?.firstSeen).isEqualTo(0)
            assertThat(db.jobs().queued().single().chapterId).isEqualTo(chapter)
        } finally {
            db.close()
        }
    }
}

package dev.rrachitp.mtl.core.database

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers

/**
 * The library database (series, chapters, pages, jobs). Schema changes: bump [VERSION], add a migration to
 * [Migrations.ALL] (or an AutoMigration), keep the new exported schema in `core/database/schemas/` and extend
 * DatabaseMigrationTest. SchemaGuardTest fails if any of this is missing (ADR 0007).
 */
@Database(entities = [SeriesEntity::class, SeriesSettingsEntity::class, ChapterEntity::class, PageEntity::class, JobEntity::class], version = MtlDatabase.VERSION, exportSchema = true)
abstract class MtlDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao

    abstract fun jobs(): JobDao

    companion object {
        const val VERSION = 2
        const val FILE_NAME = "library.db"

        fun build(
            context: Context,
            name: String? = FILE_NAME,
        ): MtlDatabase {
            val builder =
                if (name == null) {
                    Room.inMemoryDatabaseBuilder<MtlDatabase>(context)
                } else {
                    // A plain file name: Room resolves it in the databases folder when it opens the file (on the IO dispatcher),
                    // so building the database never touches the disk on the main thread (StrictMode).
                    Room.databaseBuilder<MtlDatabase>(context, name)
                }
            return builder
                .setDriver(AndroidSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(*Migrations.ALL)
                .build()
        }
    }
}

/** Hand-written migrations, oldest first. Each one moves the schema up by exactly one version. */
object Migrations {
    /** M06: the per-series reading order. */
    private val V1_TO_V2 =
        object : Migration(1, 2) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `series_settings` (`sourceDir` TEXT NOT NULL, `seriesDir` TEXT NOT NULL, " +
                        "`readingChoice` TEXT NOT NULL, PRIMARY KEY(`sourceDir`, `seriesDir`))",
                )
            }
        }

    val ALL: Array<Migration> = arrayOf(V1_TO_V2)
}

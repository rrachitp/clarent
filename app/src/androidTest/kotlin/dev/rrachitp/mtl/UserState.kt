package dev.rrachitp.mtl

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.ui.AppEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * The user's folder choice and library while a test uses a folder of its own. Both are kept in files, not in memory: a test may kill
 * the app (M11), and a checker run may be stopped in the middle. Whoever comes next puts them back.
 */
object UserState {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val entry get() = EntryPointAccessors.fromApplication(context.applicationContext, AppEntryPoint::class.java)
    private val dir get() = File(context.filesDir, "checker-user")
    private val library get() = File(dir, "library.db")
    private val folder get() = File(dir, "folder.txt")

    /** Parents before children, because of the foreign keys. */
    private val TABLES = listOf("series", "series_settings", "chapters", "pages", "jobs", "page_work")

    private fun database(): SQLiteDatabase {
        // Creates the file and its tables if the app has never run.
        runBlocking { entry.database().library().chapterCount() }
        return SQLiteDatabase.openDatabase(context.getDatabasePath(MtlDatabase.FILE_NAME).path, null, SQLiteDatabase.OPEN_READWRITE)
    }

    fun save() {
        check(!folder.exists()) { "an earlier test did not put the user's library back" }
        dir.deleteRecursively()
        dir.mkdirs()
        database().use { it.execSQL("VACUUM INTO '${library.path}'") }
        val f = runBlocking { entry.librarySettings().folder.first() }
        // Written last: only a complete copy counts.
        folder.writeText("${f.onboardingDone}\n${f.treeUri.orEmpty()}")
    }

    /** Does nothing if nothing was kept aside. */
    fun restore() {
        if (!folder.exists()) return
        val (onboarded, uri) = folder.readText().split('\n')
        runBlocking { entry.librarySettings().updateFolder { it.copy(onboardingDone = onboarded.toBoolean(), treeUri = uri.ifEmpty { null }) } }
        database().use { db ->
            db.rawQuery("PRAGMA busy_timeout = 10000", null).use { it.moveToFirst() }
            db.execSQL("ATTACH DATABASE '${library.path}' AS kept")
            db.beginTransaction()
            try {
                for (t in TABLES.reversed()) db.execSQL("DELETE FROM main.$t")
                for (t in TABLES) db.execSQL("INSERT INTO main.$t SELECT * FROM kept.$t")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        dir.deleteRecursively()
        // Tells the app's own connection and screens, and catches up with what changed in the folder meanwhile.
        runBlocking { entry.library().scanNow() }
    }
}

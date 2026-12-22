package dev.rrachitp.mtl

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.database.JobEntity
import dev.rrachitp.mtl.core.database.PageWorkEntity
import dev.rrachitp.mtl.core.fixtures.InpaintFixtures
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.LibraryChapter
import dev.rrachitp.mtl.core.model.QueueJob
import dev.rrachitp.mtl.pipeline.PageRecord
import dev.rrachitp.mtl.ui.AppEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One chapter made of the text removal fixture pages, for the queue's device tests (M11). */
object QueueFixture {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)
    val EMULATOR = Build.HARDWARE in setOf("ranchu", "goldfish")

    /** Emulators have no fast processor: a few pages show that it works there. */
    val PAGES = if (EMULATOR) 6 else 20
    val root: File get() = File(inst.targetContext.filesDir, "checker-fixture/Queue")
    val uri: String get() = root.toURI().toString()
    val translated: File get() = File(root, "local/Queue Test [EN]")

    fun create(): File {
        root.deleteRecursively()
        File(root, "local").mkdirs()
        writeChapter(1, PAGES)
        return root
    }

    private val webps = HashMap<String, ByteArray>()

    private fun webp(file: String) = webps.getOrPut(file) {
        val bitmap = InpaintFixtures.stream(file).use { BitmapFactory.decodeStream(it) }
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, it) }.toByteArray().also { bitmap.recycle() }
    }

    fun writeChapter(
        number: Int,
        pages: Int,
    ) {
        val series = File(root, "downloads/Checker (JA)/Queue Test").apply { mkdirs() }
        val source = InpaintFixtures.pages
        ZipOutputStream(File(series, "Chapter $number.cbz").outputStream().buffered()).use { zip ->
            zip.setLevel(0)
            repeat(pages) { i ->
                val p = source[i % source.size]
                // Every second round as WebP, which many sources use: Android decodes parts of those differently (M11.fix.webp-region).
                val webp = i / source.size % 2 == 1
                zip.putNextEntry(ZipEntry("%03d.%s".format(i + 1, if (webp) "webp" else p.file.substringAfterLast('.'))))
                if (webp) zip.write(webp(p.file)) else InpaintFixtures.stream(p.file).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun chapter(): LibraryChapter = runBlocking {
        entry.library().scanNow()
        val series = entry.library().series.first { it.isNotEmpty() }.single()
        entry.library().chapters(series.id).first().first { it.title == "Chapter 1" || it.number == 1.0 }
    }

    /** As if the chapter had been read and translated and then cancelled: only the pictures are missing, so no language model is needed. */
    fun seedTranslation(chapter: LibraryChapter) = runBlocking {
        val db = entry.database().jobs()
        val version = entry.chapterSource().facts(chapter.id).version
        val hint = entry.chapterSource().facts(chapter.id).reading.name
        db.insert(JobEntity(chapterId = chapter.id, state = JobState.DISMISSED.name, origin = "USER", source = version, createdAt = 1, updatedAt = 1))
        repeat(PAGES) { i ->
            val p = EnglishPage.all[i % EnglishPage.all.size]
            db.savePage(PageWorkEntity(chapter.id, i, PageRecord.of(p.text, p.bubbles, hint).toJson(), PageRecord.json(p.english)))
        }
    }

    fun job(): QueueJob? = runBlocking { entry.queue().jobs.first().firstOrNull { it.chapterTitle == "Chapter 1" } }

    /** As the user does it: Library, the series, long press, Translate. */
    fun ComposeTestRule.translateOnScreen(
        chapter: LibraryChapter,
        /** Without the button, as on a phone where the app may not show notifications yet. */
        withoutButton: Boolean = false,
    ) {
        waitForTag("nav_library")
        onNodeWithTag("nav_library").performClick()
        waitForTag("library_item_${chapter.seriesId}", 20_000)
        onNodeWithTag("library_item_${chapter.seriesId}").performClick()
        waitForTag("series_list")
        val tag = "chapter_${chapter.id}"
        waitUntil(10_000) { runCatching { onNodeWithTag("series_list").performScrollToNode(hasTestTag(tag)) }.isSuccess }
        onNodeWithTag(tag).performTouchInput { longClick() }
        waitForTag("series_translate")
        // The button would ask for notifications in a dialog of the system's; that answer belongs to the user.
        if (EMULATOR && Build.VERSION.SDK_INT >= 33) inst.uiAutomation.grantRuntimePermission(inst.targetContext.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val asks = Build.VERSION.SDK_INT >= 33 && inst.targetContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (asks || withoutButton) {
            runBlocking { assertThat(entry.queue().translate(listOf(chapter.id))).isNull() }
            onNodeWithTag("series_clear_selection").performClick()
        } else {
            onNodeWithTag("series_translate").performClick()
        }
        waitUntil(10_000) { job() != null }
    }

    /**
     * From the series to the Queue tab. While chapters are selected the bar has a cross and no back arrow, and Translate ends the
     * selection only after the job is saved: so first wait for that (M11.fix.queue-test-back).
     */
    fun ComposeTestRule.openQueue() {
        waitUntil(10_000) { onAllNodes(hasTestTag("series_clear_selection")).fetchSemanticsNodes().isEmpty() }
        // On a phone the tabs are hidden on the series' page.
        if (onAllNodes(hasTestTag("nav_queue")).fetchSemanticsNodes().isEmpty()) onNodeWithTag("top_bar_back").performClick()
        waitForTag("nav_queue", 10_000)
        onNodeWithTag("nav_queue").performClick()
        waitForTag("screen_queue", 10_000)
    }

    /** The job's log lines: how much was there at the start, and the time of each pass at the end. */
    fun logLine(pattern: Regex): MatchResult? = (inst.targetContext.applicationContext as MtlApplication).appLogging.ringBuffer.snapshot().mapNotNull { pattern.find(it.message) }.lastOrNull()

    val STARTED = Regex("chapter with (\\d+) pages: (\\d+) read, (\\d+) translated, (\\d+) finished before")
    val DONE = Regex("chapter done: read (\\d+) ms, translate (\\d+) ms, finish (\\d+) ms, save (\\d+) ms, (\\d+) page")
}

package dev.rrachitp.mtl

import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfo
import dev.rrachitp.mtl.core.storage.export.ChapterExport
import dev.rrachitp.mtl.core.storage.export.ChapterWriter
import dev.rrachitp.mtl.core.storage.export.ExportOutcome
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.tree.SafDocTree
import dev.rrachitp.mtl.pipeline.FinishOutcome
import dev.rrachitp.mtl.ui.AppEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/**
 * M10 with the user's real Mihon folder: one small test series is written into `local/`, looked for in Mihon itself, and removed
 * again. The checker runs the three steps one by one and looks into the folder over adb between them. Skipped until the folder is
 * picked in the app; nothing but the test series is ever written or deleted.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class MihonExportDeviceTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = inst.targetContext
    private val entry get() = EntryPointAccessors.fromApplication(context.applicationContext, AppEntryPoint::class.java)

    /** Also a sign for people who see it: it is safe to delete. */
    private val series get() = "__${context.getString(R.string.app_name).lowercase()}_test__ [EN]"

    private fun folder(): String {
        val uri = runBlocking { DeviceTestSupport.librarySettings().folder.first() }.treeUri
        assumeTrue("no Mihon folder picked in the app yet", uri != null && uri.startsWith("content://") && DeviceTestSupport.folders().hasAccess(uri))
        return uri!!
    }

    /** M10.device.mihon-write. */
    @Test
    fun aWritesTheTestSeries() {
        val uri = folder()
        assertWithMessage("the app may read the Mihon folder but not write to it: pick it again in the app").that(DeviceTestSupport.folders().canWrite(uri)).isTrue()
        val work = File(context.cacheDir, "checker-mihon").apply { mkdirs() }
        val pages = EnglishPage.all.take(3)

        fun export(count: Int) = runBlocking {
            val info = ComicInfo(title = "Chapter 1", series = series, number = "1", translator = "Checker", languageIso = "en")
            ChapterWriter(DeviceTestSupport.folders().local(uri)).export(ChapterExport(series, "Checker_Chapter 1", info, ComicInfo(series = series, summary = "Test pages. Safe to delete.", languageIso = "en"), { out -> EnglishPage.all[0].copyTo(work).inputStream().use { it.copyTo(out) } })) {
                for (p in pages.take(count)) check(entry.pageFinisher().finish(p.copyTo(work), p.bubbles, p.text, p.english, this, LetteringSettings(), TextRemovalQuality.FAST) is FinishOutcome.Done)
            }
        }
        try {
            // A leftover of an interrupted run.
            DeviceTestSupport.folders().local(uri).existing(series)?.deleteAll()
            val t0 = System.nanoTime()
            val first = export(2)
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertWithMessage("$first").that(first).isInstanceOf(ExportOutcome.Done::class.java)
            val second = export(3)
            assertWithMessage("$second").that(second).isInstanceOf(ExportOutcome.Done::class.java)
            assertThat((second as ExportOutcome.Done).replaced).isTrue()

            // Read back through the folder the user picked.
            val tree = SafDocTree(context.contentResolver, Uri.parse(uri))
            val local = tree.children(tree.root).first { it.name == "local" }
            val files = tree.children(tree.children(local).single { it.name == series })
            assertThat(files.map { it.name }).containsAtLeast("Checker_Chapter 1.cbz", "ComicInfo.xml", "cover.jpg")
            assertThat(files.map { it.name }.filter { it.endsWith(".tmp") || it.contains("(") }).isEmpty()
            ChapterArchive.openCbz(tree, files.first { it.name.endsWith(".cbz") }).use { a ->
                assertThat(a.pages).hasSize(3)
                a.pages.forEach { a.probe(it) }
                assertThat(a.comicInfo!!.series).isEqualTo(series)
            }
            DeviceTestSupport.saveCheckerJson("M10-mihon.json", """{"treeDocId":"${DocumentsContract.getTreeDocumentId(Uri.parse(uri)).replace("\\", "\\\\").replace("\"", "\\\"")}","series":"$series","file":"${second.fileName}","pages":${second.pages},"ms":$ms}""")
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * M10.device.mihon-shows: opens Mihon, Browse, Local source, and looks for the series. Skipped (and the checker asks the user
     * to look) if Mihon can't be found or its screens can't be followed, for example in another language.
     */
    @Test
    fun bMihonShowsTheTestSeries() {
        folder()
        val device = UiDevice.getInstance(inst)
        val installed = device.executeShellCommand("pm list packages").lines().map { it.removePrefix("package:").trim() }
        val mihon = PACKAGES.firstNotNullOfOrNull { p -> installed.firstOrNull { it == p || it.startsWith("$p.") } }.orEmpty()
        assumeTrue("Mihon was not found on the phone", mihon.isNotEmpty())
        try {
            // Not stopped first: Mihon may be downloading. Whatever screen it was on, Back leads to its tabs.
            device.executeShellCommand("monkey -p $mihon -c android.intent.category.LAUNCHER 1")
            assumeTrue("Mihon did not open", device.wait(Until.hasObject(By.pkg(mihon).depth(0)), WAIT_MS))
            var browse = device.wait(Until.findObject(By.pkg(mihon).text("Browse")), WAIT_MS)
            repeat(4) {
                if (browse != null || !device.hasObject(By.pkg(mihon).depth(0))) return@repeat
                device.pressBack()
                browse = device.wait(Until.findObject(By.pkg(mihon).text("Browse")), 2_000)
            }
            assumeTrue("no Browse tab found in Mihon (another language, or a lock?)", browse != null)
            browse!!.click()
            var source = device.wait(Until.findObject(By.pkg(mihon).text("Local source")), WAIT_MS)
            repeat(6) {
                if (source != null) return@repeat
                device.findObject(By.pkg(mihon).scrollable(true))?.scroll(Direction.DOWN, 0.8f)
                source = device.wait(Until.findObject(By.pkg(mihon).text("Local source")), 1_000)
            }
            assumeTrue("no Local source found in Mihon's Browse tab", source != null)
            source!!.click()
            // Sorted by name, and "__" sorts first.
            val shown = device.wait(Until.hasObject(By.pkg(mihon).text(series)), WAIT_MS) == true
            device.waitForIdle()
            device.takeScreenshot(File(context.getExternalFilesDir(null), "checker").apply { mkdirs() }.resolve("M10-mihon-local.png"))
            assumeTrue("the series was not seen on Mihon's Local source screen", shown)
        } finally {
            device.pressHome()
        }
    }

    /** M10.device.mihon-clean. */
    @Test
    fun cRemovesTheTestSeries() {
        val folder = DeviceTestSupport.folders().local(folder())
        folder.existing(series)?.deleteAll()
        assertThat(folder.existing(series)).isNull()
    }

    private companion object {
        const val WAIT_MS = 10_000L

        /** Mihon, then apps that share its folder layout. */
        val PACKAGES = listOf("app.mihon", "eu.kanade.tachiyomi", "app.komikku", "xyz.jmir.tachiyomi")
    }
}

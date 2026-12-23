package dev.rrachitp.mtl

import android.os.Debug
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.DeviceTestSupport.keepScreenOn
import dev.rrachitp.mtl.DeviceTestSupport.openCategory
import dev.rrachitp.mtl.DeviceTestSupport.openSettings
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.fixtures.InpaintFixtures
import dev.rrachitp.mtl.core.model.LetteringFont
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.core.model.TranslationRoute
import dev.rrachitp.mtl.core.storage.export.ExportOutcome
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.ml.typeset.LetteringStatus
import dev.rrachitp.mtl.pipeline.FinishOutcome
import dev.rrachitp.mtl.ui.AppEntryPoint
import dev.rrachitp.mtl.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/**
 * M10 on the phone, through the app's own services: finished pages (speed, and pictures for the evidence zip), a 60-page chapter
 * from the library to `local/` with its memory, the settings, and the whole path with the on-device model. The library is a
 * fixture folder in the app's own storage; the user's real folder is [MihonExportDeviceTest]'s business.
 */
@RunWith(AndroidJUnit4::class)
class TypesetDeviceTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)

    private val root by lazy { File(inst.targetContext.filesDir, "checker-fixture/Export").apply { deleteRecursively() }.also(::createLibrary) }

    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true) { root.toURI().toString() }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var dir: File

    /** One chapter of [PAGES] pages: the fixture pages again and again. */
    private fun createLibrary(root: File) {
        val series = File(root, "downloads/Checker (JA)/Long Chapter").apply { mkdirs() }
        File(root, "local").mkdirs()
        val pages = InpaintFixtures.pages
        ZipOutputStream(File(series, "Chapter 1.cbz").outputStream().buffered()).use { zip ->
            zip.setLevel(0)
            repeat(PAGES) { i ->
                val p = pages[i % pages.size]
                zip.putNextEntry(ZipEntry("%03d.%s".format(i + 1, p.file.substringAfterLast('.'))))
                InpaintFixtures.stream(p.file).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    @Before
    fun setUp() {
        compose.keepScreenOn()
        dir = File(inst.targetContext.cacheDir, "checker-typeset").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
        root.deleteRecursively()
    }

    private fun f(v: Double) = "%.1f".format(Locale.ROOT, v)

    private fun settledPssMb(): Double {
        repeat(3) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            Thread.sleep(300)
        }
        return Debug.getPss() / 1024.0
    }

    /** M10.device.pages. */
    @Test
    fun fixturePagesAreFinished() {
        val pages = EnglishPage.all
        var texts = 0
        var divided = 0
        val remove = ArrayList<Long>()
        val letter = ArrayList<Long>()
        val write = ArrayList<Long>()
        val pictures = File(inst.targetContext.getExternalFilesDir(null), "checker").apply { mkdirs() }
        // The first page also loads fonts and code.
        for ((i, p) in (pages.take(1) + pages).withIndex()) {
            var part = 0
            val sink =
                PageSink { ext, w ->
                    File(pictures, "M10-page-${p.name.substringBeforeLast('.')}${if (part++ == 0) "" else "-$part"}.$ext").outputStream().buffered().use(w)
                }
            val r = runBlocking { entry.pageFinisher().finish(p.copyTo(dir), p.bubbles, p.text, p.english, sink, LetteringSettings(), TextRemovalQuality.FAST) }
            assertWithMessage("$r").that(r).isInstanceOf(FinishOutcome.Done::class.java)
            if (i == 0) continue
            val done = (r as FinishOutcome.Done).page
            texts += done.lettering.items.size
            divided += done.lettering.count(LetteringStatus.DIVIDED)
            // M11.fix.whole-words: whole words may be a little below the comfortable size, as in the JVM tests (Lettering.isReadable).
            val smallest = 0.0123f * p.text.width
            for (item in done.lettering.items) {
                val whole = item.lines.none { it.text.endsWith("-") }
                val readable = item.status == LetteringStatus.FITS || item.status == LetteringStatus.DIVIDED || (item.status == LetteringStatus.SMALL && item.size >= smallest && whole)
                assertWithMessage("${p.name}: ${item.lines.map { it.text }} ${item.status} ${item.size} px").that(readable).isTrue()
            }
            remove += done.removeMs
            letter += done.letterMs
            write += done.composeMs
        }
        DeviceTestSupport.saveCheckerJson(
            "M10-pages.json",
            """{"pages":${pages.size},"texts":$texts,"divided":$divided,"removeMs":${remove.sum() / pages.size},"letterMs":${letter.sum() / pages.size},"writeMs":${write.sum() / pages.size}}""",
        )
        assertThat(texts).isEqualTo(pages.sumOf { it.english.size })
    }

    /** M10.device.chapter-60. */
    @Test
    fun aSixtyPageChapterStaysWithinTheMemoryBudget() {
        val library = entry.library()
        runBlocking { library.scanNow() }
        val series = runBlocking { library.series.first { it.isNotEmpty() }.single() }
        val chapter = runBlocking { library.chapters(series.id).first().single() }
        assertThat(chapter.pageCount).isEqualTo(PAGES)

        val start = settledPssMb()
        val peak = AtomicLong()
        val sampling = AtomicBoolean(true)
        val sampler =
            thread(name = "pss") {
                while (sampling.get()) {
                    peak.accumulateAndGet(Debug.getPss(), ::maxOf)
                    Thread.sleep(50)
                }
            }
        val t0 = System.nanoTime()
        val outcome =
            try {
                runBlocking {
                    entry.chapterExporter().export(chapter.id) { original ->
                        for (page in original.pages) {
                            val p = EnglishPage.all[page.index % EnglishPage.all.size]
                            val file = File(dir, "page")
                            original.open(page).use { i -> file.outputStream().use { i.copyTo(it) } }
                            val r = entry.pageFinisher().finish(file, p.bubbles, p.text, p.english, this, LetteringSettings(), TextRemovalQuality.FAST)
                            check(r is FinishOutcome.Done) { "page ${page.index + 1}: $r" }
                            if (page.index % 10 == 9) ModelProvision.progress("page ${page.index + 1} of $PAGES")
                        }
                    }
                }
            } finally {
                sampling.set(false)
                sampler.join(2_000)
            }
        val ms = (System.nanoTime() - t0) / 1_000_000
        val after = settledPssMb()
        assertWithMessage("$outcome").that(outcome).isInstanceOf(ExportOutcome.Done::class.java)
        val done = outcome as ExportOutcome.Done
        val growth = peak.get() / 1024.0 - start
        DeviceTestSupport.saveCheckerJson(
            "M10-chapter.json",
            """{"pages":$PAGES,"pictures":${done.pages},"mb":${f(done.bytes / 1048576.0)},"ms":$ms,"startMb":${f(start)},"peakMb":${f(peak.get() / 1024.0)},"growthMb":${f(growth)},"afterMb":${f(after)}}""",
        )
        // The library noticed, and the original was not touched.
        assertThat(runBlocking { library.chapters(series.id).first().single() }.translated).isTrue()
        val files = File(root, "local/Long Chapter [EN]").list()!!.toList()
        assertThat(files).containsAtLeast("Chapter 1.cbz", "ComicInfo.xml", "cover.jpg")
        assertThat(files.filter { it.endsWith(".tmp") }).isEmpty()
        assertWithMessage("memory while writing $PAGES pages").that(growth).isLessThan(MAX_GROWTH_MB)
    }

    /** M10.device.settings: font and sound effects chosen on the screen and saved. */
    @Test
    fun letteringIsChosenAndSaved() {
        val settings = entry.pipelineSettings()
        val saved = runBlocking { settings.lettering.first() }
        try {
            runBlocking { settings.updateLettering { LetteringSettings() } }
            compose.openSettings()
            compose.openCategory("pipeline")
            compose.waitForTag("pipeline_list")
            compose.saveScreenshot("M10-fonts")
            for (tag in listOf("font_balsamiq", "sound_effects_translate")) {
                compose.onNodeWithTag("pipeline_list").performScrollToNode(hasTestTag(tag))
                compose.onNodeWithTag(tag).performClick()
            }
            compose.waitUntil(5_000) { runBlocking { settings.lettering.first() } == LetteringSettings(font = LetteringFont.BALSAMIQ, soundEffects = SoundEffectMode.TRANSLATE) }
            compose.saveScreenshot("M10-sound-effects")
        } finally {
            runBlocking { settings.updateLettering { saved } }
        }
    }

    /** M10.device.overlay: found, read, translated on the phone, removed and set, all with the real models. */
    @Test
    fun overlaySetsTheEnglishOnTheSamplePage() {
        assumeTrue("no on-device translation model", runBlocking { entry.onDeviceModel().inUse() } != null)
        listOf("comic-detector-v4s", "ppocr-v6s-manga").forEach { ModelProvision.ensure(it) }
        val settings = entry.translationSettings()
        val route = runBlocking { settings.route.first() }
        val removal = runBlocking { entry.pipelineSettings().textRemoval.first() }
        val lettering = runBlocking { entry.pipelineSettings().lettering.first() }
        try {
            // Costs nothing and sends nothing.
            runBlocking {
                settings.setRoute(TranslationRoute.DEVICE_ONLY)
                entry.pipelineSettings().setTextRemoval(TextRemovalQuality.FAST)
                entry.pipelineSettings().updateLettering { LetteringSettings() }
            }
            compose.openSettings()
            compose.openCategory("advanced")
            compose.onNodeWithTag("advanced_overlay").performClick()
            compose.waitForTag("screen_detection_overlay")
            compose.onNodeWithTag("overlay_sample_manga").performClick()
            waitFor("overlay_result")
            step("overlay_reading", "overlay_read", "overlay_reading_result")
            step("overlay_lettering", "overlay_letter", "overlay_lettering_result")
            compose.saveScreenshot("M10-overlay-result")
            compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag("overlay_page"))
            compose.saveScreenshot("M10-overlay-english")
        } finally {
            runBlocking {
                settings.setRoute(route)
                entry.pipelineSettings().setTextRemoval(removal)
                entry.pipelineSettings().updateLettering { lettering }
            }
        }
    }

    private fun step(
        block: String,
        button: String,
        result: String,
    ) {
        compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag(block))
        compose.onNodeWithTag(button).performClick()
        waitFor(result)
    }

    private fun waitFor(tag: String) = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    companion object {
        private val EMULATOR = android.os.Build.HARDWARE in setOf("ranchu", "goldfish")

        /** Emulators have no fast processor: a few pages show that it works there. */
        private val PAGES = if (EMULATOR) 6 else 60
        private const val TIMEOUT_MS = 180_000L

        /** A page picture (at most 96 MB), its working copies and garbage. */
        private const val MAX_GROWTH_MB = 350.0

        @JvmStatic
        @AfterClass
        fun removeTestModels() = ModelProvision.removeInstalledByTest()
    }
}

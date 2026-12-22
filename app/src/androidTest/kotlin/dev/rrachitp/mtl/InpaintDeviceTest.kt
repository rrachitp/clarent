package dev.rrachitp.mtl

import android.os.Debug
import androidx.compose.ui.test.assertIsSelected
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
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.inpaint.CleanPage
import dev.rrachitp.mtl.ml.inpaint.FillMethod
import dev.rrachitp.mtl.ml.inpaint.InpaintMetrics
import dev.rrachitp.mtl.ml.inpaint.InpaintOutcome
import dev.rrachitp.mtl.ml.inpaint.LamaInpainter
import dev.rrachitp.mtl.ml.inpaint.WithoutModel
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.ocr.TextLine
import dev.rrachitp.mtl.ml.runtime.session.AcceleratorPreference
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ui.AppEntryPoint
import dev.rrachitp.mtl.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/**
 * M09 text removal on the phone, through the app's own service: speed, memory and quality of both settings on the fixture
 * pages (compared with the same pages drawn without text), the model on XNNPACK against the CPU, the setting, and the
 * whole path (detect, read, remove) on the overlay. Emulators do one page: they have no fast processor.
 */
@RunWith(AndroidJUnit4::class)
// "bestSetting…" first: its memory is only comparable if nothing else has loaded a model in this process (M11.fix.inpaint-order).
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class InpaintDeviceTest {
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)
    private lateinit var dir: File
    private val pages = if (EMULATOR) InpaintFixtures.pages.take(1) else InpaintFixtures.pages

    @Before
    fun setUp() {
        compose.keepScreenOn()
        dir = File(inst.targetContext.cacheDir, "checker-inpaint").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun file(name: String): File = File(dir, name).also { f -> if (!f.exists()) InpaintFixtures.stream(name).use { input -> f.outputStream().use { input.copyTo(it) } } }

    private fun blocks(p: InpaintFixtures.Page) = p.objects.mapIndexed { i, o ->
        fun box(b: List<Float>) = Box(b[0], b[1], b[2], b[3])
        TextBlock(i, i, null, TextKind.DIALOGUE, box(o.box), o.vertical, o.lineBoxes.map { TextLine(box(it), "", 1f) }, 1f)
    }

    private fun clean(
        p: InpaintFixtures.Page,
        quality: TextRemovalQuality,
    ): InpaintOutcome.Done = BitmapPageSource.open(file(p.file)).use { src ->
        val r = runBlocking { entry.inpaint().clean(src, blocks(p), quality) }
        assertWithMessage("$r").that(r).isInstanceOf(InpaintOutcome.Done::class.java)
        r as InpaintOutcome.Done
    }

    /** Score of the plain texts and of the texts on artwork. */
    private fun score(
        p: InpaintFixtures.Page,
        cleaned: CleanPage,
    ): Pair<InpaintMetrics.Score, InpaintMetrics.Score> {
        var plain = InpaintMetrics.Score()
        var artwork = InpaintMetrics.Score()
        BitmapPageSource.open(file(p.file)).use { page ->
            BitmapPageSource.open(file(p.clean)).use { truth ->
                p.objects.forEachIndexed { i, o ->
                    val x = max(0, o.box[0].toInt() - InpaintMetrics.MARGIN)
                    val y = max(0, o.box[1].toInt() - InpaintMetrics.MARGIN)
                    val r = PixelRect(x, y, min(p.width, o.box[2].toInt() + InpaintMetrics.MARGIN) - x, min(p.height, o.box[3].toInt() + InpaintMetrics.MARGIN) - y)
                    val before = page.decode(r, 1)
                    val after = page.decode(r, 1).also { cleaned.applyTo(it, r) }
                    val s = InpaintMetrics.score(before.argb, truth.decode(r, 1).argb, after.argb, r.width)
                    if (cleaned.stats.methods[i] == FillMethod.FLAT) plain += s else artwork += s
                }
            }
        }
        return plain to artwork
    }

    private fun f(v: Double) = "%.1f".format(Locale.ROOT, v)

    private fun json(s: InpaintMetrics.Score) = """{"texts":${s.texts},"leftPct":${f(s.leftPct)},"error":${f(s.error)},"damagePct":${f(s.damagePct)}}"""

    private fun settledPssMb(): Double {
        repeat(3) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            Thread.sleep(300)
        }
        return Debug.getPss() / 1024.0
    }

    /** M09.device.fast: speed and quality without a model. */
    @Test
    fun fastSettingOnTheFixturePages() {
        clean(pages.first(), TextRemovalQuality.FAST)
        var plain = InpaintMetrics.Score()
        var artwork = InpaintMetrics.Score()
        val flatMs = ArrayList<Long>()
        val artworkMs = ArrayList<Long>()
        for (p in pages) {
            val r = clean(p, TextRemovalQuality.FAST)
            assertThat(r.modelId).isNull()
            flatMs += r.page.stats.flatMs
            artworkMs += r.page.stats.artworkMs
            val (a, b) = score(p, r.page)
            plain += a
            artwork += b
        }
        DeviceTestSupport.saveCheckerJson("M09-fast.json", """{"pages":${pages.size},"plainMsPerPage":${flatMs.sum() / pages.size},"artworkMsPerPage":${artworkMs.sum() / pages.size},"plain":${json(plain)},"artwork":${json(artwork)}}""")
        assertWithMessage("plain ground: lettering left").that(plain.leftPct).isAtMost(MAX_PLAIN_LEFT)
        assertWithMessage("plain ground: average error").that(plain.error).isAtMost(MAX_PLAIN_ERROR)
        assertWithMessage("artwork: lettering left").that(artwork.leftPct).isAtMost(MAX_LEFT)
    }

    /** M09.device.best and M09.device.memory: speed, quality and memory with the model. */
    @Test
    fun bestSettingOnTheFixturePages() {
        val source = ModelProvision.ensure(MODEL)
        DeviceTestSupport.saveCheckerJson("M09-model.json", source.json())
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
        try {
            var plain = InpaintMetrics.Score()
            var artwork = InpaintMetrics.Score()
            var windows = 0
            var artworkMs = 0L
            var totalMs = 0L
            var ranOn = ""
            val loads = ArrayList<Long>()
            for (p in pages) {
                ModelProvision.progress("removing text from ${p.file}")
                val r = clean(p, TextRemovalQuality.BEST)
                // Emulators have little memory; without the model there is nothing to measure here.
                if (EMULATOR) assumeTrue("no memory for the model on this emulator: ${r.withoutModel}", r.withoutModel !is WithoutModel.NoMemory)
                assertWithMessage("${p.file}: why no model").that(r.withoutModel).isNull()
                val (a, b) = score(p, r.page)
                plain += a
                artwork += b
                windows += r.page.stats.windows
                artworkMs += r.page.stats.artworkMs
                totalMs += r.page.stats.totalMs + r.loadMs
                r.accelerator?.let { ranOn = it.name }
                loads += r.loadMs
            }
            sampling.set(false)
            sampler.join(2_000)
            val after = settledPssMb()
            DeviceTestSupport.saveCheckerJson(
                "M09-best.json",
                """{"pages":${pages.size},"modelId":"$MODEL","accelerator":"$ranOn","windows":$windows,"msPerWindow":${artworkMs / max(1, windows)},"artworkMsPerPage":${artworkMs / pages.size},"totalMsPerPage":${totalMs / pages.size},"loadMs":${loads.max()},"startMb":${f(start)},"peakMb":${f(peak.get() / 1024.0)},"afterMb":${f(after)},"plain":${json(plain)},"artwork":${json(artwork)}}""",
            )
            assertThat(windows).isGreaterThan(0)
            assertThat(entry.modelRuntime().openSessions.value).isEmpty()
            assertWithMessage("plain ground: lettering left").that(plain.leftPct).isAtMost(MAX_PLAIN_LEFT)
            assertWithMessage("artwork: lettering left").that(artwork.leftPct).isAtMost(MAX_LEFT)
            assertWithMessage("artwork: average error").that(artwork.error).isAtMost(MAX_ERROR)
        } finally {
            sampling.set(false)
        }
    }

    /** M09.device.accelerator: the same window on XNNPACK and on the plain CPU provider, so the model list can name the faster one. */
    @Test
    fun theModelOnXnnpackAndOnTheCpu() {
        assumeTrue("speed is measured on a phone", !EMULATOR)
        ModelProvision.ensure(MODEL)
        val spec = runBlocking { entry.modelCatalog().find(MODEL) }!!.copy(fasterOnCpu = false)
        val installed = entry.modelStore().installed(MODEL)!!
        val argb = BitmapPageSource.open(file("ja-tone.png")).use { it.decode(PixelRect(40, 900, 512, 512), 1).argb }
        val hole = BooleanArray(argb.size) { it / 512 in 200..260 && it % 512 in 150..350 }
        val ms = LinkedHashMap<String, Long>()
        val results = ArrayList<IntArray>()
        for (preference in AcceleratorPreference.entries) {
            val opened = entry.modelRuntime().open(spec, installed, preference)
            assertWithMessage("$opened").that(opened).isInstanceOf(OpenResult.Opened::class.java)
            (opened as OpenResult.Opened).session.use { s ->
                val lama = LamaInpainter { s.run(mapOf(s.inputNames.single() to it)).getValue(s.outputNames.single()) }
                lama.paint(argb, hole)
                val times =
                    (1..3).map {
                        val t0 = System.nanoTime()
                        results += lama.paint(argb, hole)
                        (System.nanoTime() - t0) / 1_000_000
                    }
                ms[s.accelerator.name] = times.sorted()[1]
            }
        }
        DeviceTestSupport.saveCheckerJson("M09-accelerators.json", ms.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" })
        val a = results.first()
        val b = results.last()
        val difference = a.indices.filter { hole[it] }.map { kotlin.math.abs((a[it] and 0xFF) - (b[it] and 0xFF)) }.average()
        assertWithMessage("both paint the same picture").that(difference).isLessThan(4.0)
    }

    /** M09.device.setting: chosen on the screen and saved. */
    @Test
    fun theQualityIsChosenAndSaved() {
        val settings = entry.pipelineSettings()
        val saved = runBlocking { settings.textRemoval.first() }
        try {
            runBlocking { settings.setTextRemoval(TextRemovalQuality.BEST) }
            compose.openSettings()
            compose.openCategory("pipeline")
            // Below the lettering options since M10, and the list only composes visible rows (M10.fix.setting-scroll).
            compose.waitForTag("pipeline_list")
            compose.onNodeWithTag("pipeline_list").performScrollToNode(hasTestTag("text_removal_fast"))
            compose.onNodeWithTag("text_removal_fast").performClick()
            compose.waitUntil(5_000) { runBlocking { settings.textRemoval.first() } == TextRemovalQuality.FAST }
            compose.waitForIdle()
            compose.onNodeWithTag("text_removal_fast").assertIsSelected()
            compose.saveScreenshot("M09-pipeline")
        } finally {
            runBlocking { settings.setTextRemoval(saved) }
        }
    }

    /** M09.device.overlay: detect, read and remove the text of the sample page, all with the real models. */
    @Test
    fun overlayRemovesTheTextOfTheSamplePage() {
        listOf("comic-detector-v4s", "ppocr-v6s-manga", MODEL).forEach { ModelProvision.ensure(it) }
        compose.openSettings()
        compose.openCategory("advanced")
        compose.onNodeWithTag("advanced_overlay").performClick()
        compose.waitForTag("screen_detection_overlay")
        compose.onNodeWithTag("overlay_sample_manga").performClick()
        waitFor("overlay_result")
        compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag("overlay_reading"))
        compose.onNodeWithTag("overlay_read").performClick()
        waitFor("overlay_reading_result")
        compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag("overlay_clean"))
        compose.onNodeWithTag("overlay_clean").performClick()
        waitFor("overlay_cleaning_result")
        compose.saveScreenshot("M09-overlay-result")
        compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag("overlay_page"))
        compose.saveScreenshot("M09-overlay-cleaned")
    }

    private fun waitFor(tag: String) = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    companion object {
        private const val MODEL = "lama-manga"
        private const val TIMEOUT_MS = 120_000L

        /** Percent of the lettering, and average difference (of 255); CI and the held-out pages stay well below. */
        private const val MAX_PLAIN_LEFT = 0.5
        private const val MAX_PLAIN_ERROR = 2.5
        private const val MAX_LEFT = 6.0
        private const val MAX_ERROR = 18.0
        private val EMULATOR = android.os.Build.HARDWARE in setOf("ranchu", "goldfish")

        @JvmStatic
        @AfterClass
        fun removeTestModels() = ModelProvision.removeInstalledByTest()
    }
}

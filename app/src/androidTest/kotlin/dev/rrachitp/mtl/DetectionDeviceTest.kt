package dev.rrachitp.mtl

import android.os.Debug
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.DeviceTestSupport.openCategory
import dev.rrachitp.mtl.DeviceTestSupport.openSettings
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.fixtures.DetectionFixtures
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DetectOutcome
import dev.rrachitp.mtl.ml.detect.DetectionMetrics
import dev.rrachitp.mtl.ml.detect.RegionClass
import dev.rrachitp.mtl.ml.detect.TilePlanner
import dev.rrachitp.mtl.ml.runtime.ModelPrefs
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloader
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

/**
 * M05 detection on the phone (real ONNX Runtime, BitmapRegionDecoder, the app's DetectionService):
 * precision/recall on the fixture set, the 1080 x 20000 strip without running out of memory, and the debug overlay.
 *
 * The detector comes from, in order: an install that is already there; the test APK's assets (CI emulators build it
 * with -Pmtl.testModelDir); a real download through the app (only with `-e mtlNetwork true`, which the phone checker
 * passes). Without any of these the tests are skipped. A model the test installed is removed again afterwards.
 */
@RunWith(AndroidJUnit4::class)
class DetectionDeviceTest {
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = File(inst.targetContext.cacheDir, "checker-detect").apply {
            deleteRecursively()
            mkdirs()
        }
        if (ensureDetector()) installedByTest = true
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** Returns true if this call installed the model (removed again after the last test). Skips if no source exists. */
    private fun ensureDetector(): Boolean = runBlocking {
        val spec = requireNotNull(entry.modelCatalog().find(MODEL_ID)) { "manifest has no $MODEL_ID" }
        if (entry.modelStore().isCurrent(spec)) {
            DeviceTestSupport.saveCheckerJson("M05-model.json", """{"source":"installed","bytes":${spec.sizeBytes}}""")
            return@runBlocking false
        }
        val assetName = spec.url.substringAfterLast('/')
        val fromAssets =
            runCatching { inst.context.assets.open(assetName) }.getOrNull()?.use { input ->
                val tmp = File(dir, "detector.onnx")
                tmp.outputStream().use { input.copyTo(it) }
                assertThat(ModelDownloader.sha256(tmp)).isEqualTo(spec.sha256)
                entry.modelStore().install(spec, tmp)
            }
        if (fromAssets != null) {
            DeviceTestSupport.saveCheckerJson("M05-model.json", """{"source":"test-assets","bytes":${spec.sizeBytes}}""")
            return@runBlocking true
        }
        assumeTrue(
            "no detector: install it in Settings > Storage, or run with -e mtlNetwork true (the phone checker does)",
            InstrumentationRegistry.getArguments().getString("mtlNetwork") == "true",
        )
        val settings = entry.modelSettings()
        val saved: ModelPrefs = settings.prefs.first()
        try {
            settings.update { it.copy(wifiOnly = false) }
            val t0 = System.nanoTime()
            entry.models().download(MODEL_ID)
            val deadline = System.currentTimeMillis() + DOWNLOAD_TIMEOUT_MS
            while (!entry.modelStore().isCurrent(spec)) {
                check(System.currentTimeMillis() < deadline) { "detector download did not finish in ${DOWNLOAD_TIMEOUT_MS / 1000} s" }
                Thread.sleep(500)
            }
            val ms = (System.nanoTime() - t0) / 1_000_000
            val sha = ModelDownloader.sha256(entry.modelStore().installed(MODEL_ID)!!.file)
            assertThat(sha).isEqualTo(spec.sha256)
            DeviceTestSupport.saveCheckerJson("M05-model.json", """{"source":"download","bytes":${spec.sizeBytes},"downloadMs":$ms,"host":"${java.net.URI(spec.url).host}"}""")
        } finally {
            settings.update { saved }
        }
        true
    }

    private fun fixtureFile(name: String): File = File(dir, name).also { f -> DetectionFixtures.stream(name).use { input -> f.outputStream().use { input.copyTo(it) } } }

    private fun truths(page: DetectionFixtures.Page) = page.objects.map { o ->
        DetectionMetrics.Truth(RegionClass.entries[DetectionFixtures.CLASSES.indexOf(o.cls)], Box(o.box[0], o.box[1], o.box[2], o.box[3]))
    }

    private fun json(r: DetectionMetrics.Report): String = (
        RegionClass.entries.map { c ->
            val k = r.byClass.getValue(c)
            "\"${c.name.lowercase()}\":{\"precision\":%.4f,\"recall\":%.4f,\"tp\":%d,\"fp\":%d,\"fn\":%d}".format(k.precision, k.recall, k.truePositives, k.falsePositives, k.falseNegatives)
        } + "\"all\":{\"precision\":%.4f,\"recall\":%.4f}".format(r.all.precision, r.all.recall)
        ).joinToString(",", "{", "}")

    /** M05.device.metrics: the fixture set through the app's own detection path on this phone. */
    @Test
    fun fixturePagesMeetPrecisionAndRecall() {
        var total = DetectionMetrics.Report.EMPTY
        val ms = mutableListOf<Long>()
        var ranOn = ""
        for (page in DetectionFixtures.pages) {
            val outcome = BitmapPageSource.open(fixtureFile(page.file)).use { src -> runBlocking { entry.detection().detect(src) } }
            assertThat(outcome).isInstanceOf(DetectOutcome.Done::class.java)
            val done = outcome as DetectOutcome.Done
            ranOn = done.accelerator.name
            ms += done.detection.stats.totalMs
            total += DetectionMetrics.evaluate(truths(page), done.detection.asRaw())
        }
        val median = ms.sorted()[ms.size / 2]
        DeviceTestSupport.saveCheckerJson(
            "M05-detect.json",
            """{"pages":${DetectionFixtures.pages.size},"modelId":"$MODEL_ID","accelerator":"$ranOn","medianMsPerPage":$median,"maxMsPerPage":${ms.max()},"metrics":${json(total)}}""",
        )
        assertThat(total.byClass.getValue(RegionClass.BUBBLE).recall).isAtLeast(0.95)
        assertThat(total.byClass.getValue(RegionClass.TEXT_IN_BUBBLE).recall).isAtLeast(0.9)
        assertThat(total.all.precision).isAtLeast(0.9)
        assertThat(total.all.recall).isAtLeast(0.9)
    }

    /**
     * M05.device.tall-strip (ROADMAP M05 AC): a 1080 x 20000 strip goes through without running out of memory. Only one
     * tile (1080 x 1512) is decoded at a time; the process's PSS is sampled after every tile.
     */
    @Test
    fun aTallStripProcessesWithoutRunningOutOfMemory() {
        val page = DetectionFixtures.tallStrip
        val file = fixtureFile(page.file)
        Runtime.getRuntime().gc()
        val before = DeviceMemInfo.read()
        var peakPssKb = Debug.getPss()
        var peakJava = 0L
        val outcome =
            BitmapPageSource.open(file).use { src ->
                assertThat(src.width to src.height).isEqualTo(1080 to 20000)
                runBlocking {
                    entry.detection().detect(src) {
                        peakPssKb = maxOf(peakPssKb, Debug.getPss())
                        val rt = Runtime.getRuntime()
                        peakJava = maxOf(peakJava, rt.totalMemory() - rt.freeMemory())
                    }
                }
            }
        val after = DeviceMemInfo.read()
        assertThat(outcome).isInstanceOf(DetectOutcome.Done::class.java)
        val d = (outcome as DetectOutcome.Done).detection
        val report = DetectionMetrics.evaluate(truths(page), d.asRaw())
        val peakPssMb = peakPssKb / 1024.0
        DeviceTestSupport.saveCheckerJson(
            "M05-tallstrip.json",
            """{"width":${d.width},"height":${d.height},"tiles":${d.stats.tiles},"totalMs":${d.stats.totalMs},"inferMs":${d.stats.inferMs},"decodeMs":${d.stats.decodeMs},"peakTileMb":${"%.1f".format(d.stats.peakTileBytes / MB)},"pssBeforeMb":${"%.1f".format(before.pssMb)},"peakPssMb":${"%.1f".format(peakPssMb)},"pssAfterMb":${"%.1f".format(after.pssMb)},"peakJavaHeapMb":${"%.1f".format(peakJava / MB)},"bubbles":${d.bubbles.size},"accelerator":"${outcome.accelerator}","metrics":${json(report)}}""",
        )
        assertThat(d.stats.tiles).isEqualTo(TilePlanner.plan(1080, 20000).tiles.size)
        assertThat(d.stats.peakTileBytes).isAtMost(4L * 1080 * 1512)
        assertThat(report.byClass.getValue(RegionClass.BUBBLE).recall).isAtLeast(0.9)
        // The whole strip as one bitmap would be 86 MB; tiling keeps the growth to the model plus one tile.
        assertThat(peakPssMb - before.pssMb).isLessThan(MAX_PSS_GROWTH_MB)
        assertThat(entry.modelRuntime().openSessions.value).isEmpty()
    }

    /** M05.device.overlay: Settings > Advanced > Detection overlay on the sample manga page shows boxes. */
    @Test
    fun overlayShowsBoxesOnTheSamplePage() {
        compose.openSettings()
        compose.openCategory("advanced")
        compose.onNodeWithTag("advanced_overlay").performClick()
        compose.waitForTag("screen_detection_overlay")
        compose.onNodeWithTag("overlay_sample_manga").performClick()
        compose.waitUntil(OVERLAY_TIMEOUT_MS) { compose.onAllNodes(hasTestTag("overlay_result")).fetchSemanticsNodes().isNotEmpty() }
        // Check the result line first: scrolling down to the page lets the lazy list drop it (seen on API 36).
        compose.onNodeWithTag("overlay_result").assert(hasText("bubbles", substring = true))
        compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag("overlay_page"))
        compose.onNodeWithTag("overlay_page").assertExists()
        compose.saveScreenshot("M05-overlay")
    }

    companion object {
        /** The model was installed by this class (so it is removed after the last test; the user's own install stays). */
        private var installedByTest = false

        @JvmStatic
        @AfterClass
        fun removeTestModel() {
            if (!installedByTest) return
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            runBlocking { EntryPointAccessors.fromApplication(ctx, AppEntryPoint::class.java).models().delete(MODEL_ID) }
            installedByTest = false
        }

        private const val MODEL_ID = "comic-detector-v4s"
        private const val MB = 1024.0 * 1024
        private const val DOWNLOAD_TIMEOUT_MS = 180_000L
        private const val OVERLAY_TIMEOUT_MS = 60_000L

        // Model (~256 MB budgeted, ~210 MB measured on desktop) plus one tile and its buffers.
        private const val MAX_PSS_GROWTH_MB = 500.0
    }
}

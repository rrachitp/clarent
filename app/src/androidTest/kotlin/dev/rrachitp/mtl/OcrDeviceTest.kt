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
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.DeviceTestSupport.openCategory
import dev.rrachitp.mtl.DeviceTestSupport.openSettings
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.fixtures.OcrFixtures
import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DetectOutcome
import dev.rrachitp.mtl.ml.ocr.OcrMetrics
import dev.rrachitp.mtl.ml.ocr.OcrOutcome
import dev.rrachitp.mtl.ml.ocr.PageText
import dev.rrachitp.mtl.ml.ocr.ReadingHints
import dev.rrachitp.mtl.ui.AppEntryPoint
import dev.rrachitp.mtl.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/**
 * M06 text recognition on the phone, through the app's own services (detector, then recogniser, one model loaded at a
 * time): character error rate per language, language, direction and reading order on the OCR fixture set, the
 * per-series override, and the overlay. Models come from [ModelProvision].
 */
@RunWith(AndroidJUnit4::class)
class OcrDeviceTest {
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = File(inst.targetContext.cacheDir, "checker-ocr").apply {
            deleteRecursively()
            mkdirs()
        }
        ModelProvision.ensure(DETECTOR)
        val source = ModelProvision.ensure(OCR)
        // Later tests of this class find the model installed; keep the first answer, which says how it got here.
        if (firstSource == null) firstSource = source
        DeviceTestSupport.saveCheckerJson("M06-model.json", firstSource!!.json())
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun page(name: String): File = File(dir, name).also { f -> OcrFixtures.stream(name).use { input -> f.outputStream().use { input.copyTo(it) } } }

    private fun read(
        file: File,
        hints: ReadingHints = ReadingHints(),
    ): OcrOutcome.Done = BitmapPageSource.open(file).use { src ->
        runBlocking {
            val detected = entry.detection().detect(src)
            assertThat(detected).isInstanceOf(DetectOutcome.Done::class.java)
            val r = entry.ocr().read(src, (detected as DetectOutcome.Done).detection, hints)
            assertWithMessage("$r").that(r).isInstanceOf(OcrOutcome.Done::class.java)
            r as OcrOutcome.Done
        }
    }

    /** M06.device.cer: error rate per language, and every page's language, direction and reading order. */
    @Test
    fun fixturePagesAreReadInOrder() {
        val byLang = sortedMapOf<String, OcrMetrics.Cer>()
        val wrong = ArrayList<String>()
        val ms = ArrayList<Long>()
        val loads = ArrayList<Long>()
        var pairs = 0 to 0
        var ranOn = ""
        val pssBefore = Debug.getPss()
        var peakPss = pssBefore
        for (page in OcrFixtures.pages) {
            val done = read(page(page.file))
            peakPss = maxOf(peakPss, Debug.getPss())
            ranOn = done.accelerator.name
            ms += done.page.stats.totalMs
            loads += done.loadMs
            if (done.page.language != LANGUAGES.getValue(page.lang)) wrong += "${page.file}: ${done.page.language}"
            val direction = if (page.layout == "strip") {
                ReadingDirection.TOP_TO_BOTTOM
            } else if (page.rtl) {
                ReadingDirection.RIGHT_TO_LEFT
            } else {
                ReadingDirection.LEFT_TO_RIGHT
            }
            if (done.page.direction != direction) wrong += "${page.file}: ${done.page.direction}"
            val (cer, order) = score(page, done.page)
            byLang.merge(page.lang, cer, OcrMetrics.Cer::plus)
            val (ok, all) = OcrMetrics.orderedPairs(order)
            pairs = pairs.first + ok to pairs.second + all
        }
        val all = byLang.values.reduce(OcrMetrics.Cer::plus)
        val rates = (byLang + ("all" to all)).entries.joinToString(",") { (k, c) -> "\"$k\":{\"cer\":%.4f,\"errors\":%d,\"characters\":%d,\"exact\":%d,\"blocks\":%d}".format(Locale.ROOT, c.rate, c.errors, c.length, c.exact, c.blocks) }
        DeviceTestSupport.saveCheckerJson(
            "M06-ocr.json",
            """{"pages":${OcrFixtures.pages.size},"modelId":"$OCR","accelerator":"$ranOn","medianMsPerPage":${ms.sorted()[ms.size / 2]},"maxMsPerPage":${ms.max()},"loadMs":${loads.sorted()[loads.size / 2]},"pairsInOrder":${pairs.first},"pairs":${pairs.second},"wrongPages":${wrong.size},"pssBeforeMb":${"%.1f".format(Locale.ROOT, pssBefore / 1024.0)},"peakPssMb":${"%.1f".format(Locale.ROOT, peakPss / 1024.0)},"rates":{$rates}}""",
        )
        assertWithMessage("language and direction").that(wrong).isEmpty()
        for ((lang, c) in byLang) assertWithMessage("CER of $lang: $c").that(c.rate).isAtMost(MAX_CER)
        assertWithMessage("bubble pairs in reading order").that(pairs.first).isAtLeast((pairs.second * MIN_ORDER).toInt())
        assertThat(entry.modelRuntime().openSessions.value).isEmpty()
    }

    private fun score(
        page: OcrFixtures.Page,
        text: PageText,
    ): Pair<OcrMetrics.Cer, List<Int>> {
        val used = HashSet<Int>()
        val order = sortedMapOf<Int, Int>()
        var cer = OcrMetrics.Cer()
        for (o in page.dialogue) {
            val box = Box(o.box[0], o.box[1], o.box[2], o.box[3])
            val block = text.blocks.filter { it.order !in used && box.fractionInside(it.box) >= 0.5f }.maxByOrNull { box.fractionInside(it.box) }
            cer += OcrMetrics.cer(o.text, block?.text.orEmpty())
            if (block != null) {
                used += block.order
                order[block.order] = o.order
            }
        }
        return cer to order.values.toList()
    }

    /** M06.device.override: the same page read left to right starts at the other side. */
    @Test
    fun theSeriesOverrideReversesTheOrder() {
        val file = page("ja-a.png")
        val auto = read(file).page
        val ltr = read(file, ReadingHints(ReadingChoice.LEFT_TO_RIGHT)).page
        assertThat(auto.direction).isEqualTo(ReadingDirection.RIGHT_TO_LEFT)
        assertThat(ltr.direction).isEqualTo(ReadingDirection.LEFT_TO_RIGHT)
        assertThat(ltr.blocks.map { it.regionId }).containsExactlyElementsIn(auto.blocks.map { it.regionId })
        assertThat(ltr.blocks.first().box.centerX).isLessThan(auto.blocks.first().box.centerX)
    }

    /** M06.device.overlay: Detection overlay > Read the text, on the sample manga page. */
    @Test
    fun overlayReadsTheSamplePage() {
        compose.openSettings()
        compose.openCategory("advanced")
        compose.onNodeWithTag("advanced_overlay").performClick()
        compose.waitForTag("screen_detection_overlay")
        compose.onNodeWithTag("overlay_sample_manga").performClick()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag("overlay_result")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag("overlay_reading"))
        compose.onNodeWithTag("overlay_read").performClick()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag("overlay_reading_result")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("overlay_reading_result").assert(hasText("Japanese", substring = true)).assert(hasText("right to left", substring = true))
        compose.saveScreenshot("M06-overlay-read")
    }

    companion object {
        private var firstSource: ModelProvision.Source? = null

        @JvmStatic
        @AfterClass
        fun removeTestModels() = ModelProvision.removeInstalledByTest()

        private val LANGUAGES = mapOf("ja" to TextLanguage.JAPANESE, "zh-Hans" to TextLanguage.CHINESE_SIMPLIFIED, "zh-Hant" to TextLanguage.CHINESE_TRADITIONAL)
        private const val DETECTOR = "comic-detector-v4s"
        private const val OCR = "ppocr-v6s-manga"
        private const val TIMEOUT_MS = 60_000L
        private const val MAX_CER = 0.05
        private const val MIN_ORDER = 0.98
    }
}

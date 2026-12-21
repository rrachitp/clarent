package dev.rrachitp.mtl.ml.detect

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.DetectionFixtures
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.EngineSession
import dev.rrachitp.mtl.ml.runtime.session.OrtInferenceEngine
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO

/**
 * The real detector on the fixture set (ROADMAP M05 AC "detection metrics recorded"), on the JVM with ONNX Runtime's
 * CPU provider. The model file comes from -Pmtl.detectorModel / MTL_DETECTOR_MODEL (CI downloads and caches it). Without
 * it the test is skipped, except where MTL_REQUIRE_DETECTOR=1 (CI), where it fails. Results go to
 * build/reports/detection/accuracy.json and into the test log.
 */
class DetectorAccuracyTest {
    companion object {
        const val SHA256 = "5fe9e4f576e49d4e7e8b0e029d6d3cdc252abd4694113e1cae120e62c931ea79"
        private var engine: OrtInferenceEngine? = null
        private var session: EngineSession? = null
        private val results = linkedMapOf<String, String>()

        private fun modelFile(): File? {
            val path = System.getProperty("mtl.detectorModel")
            val file = path?.let(::File)?.takeIf { it.isFile }
            if (file == null && System.getProperty("mtl.requireDetector") == "1") {
                throw AssertionError("MTL_REQUIRE_DETECTOR=1 but no detector model at '$path'")
            }
            return file
        }

        @BeforeClass
        @JvmStatic
        fun load() {
            val file = modelFile() ?: return
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            assertThat(sha).isEqualTo(SHA256)
            engine = OrtInferenceEngine().also { session = it.open(file, Accelerator.CPU, 2) }
        }

        @AfterClass
        @JvmStatic
        fun report() {
            session?.close()
            val dir = System.getProperty("mtl.reportDir")?.let(::File) ?: return
            if (results.isEmpty()) return
            dir.mkdirs()
            File(dir, "accuracy.json").writeText(results.entries.joinToString(",\n", "{\n", "\n}\n") { (k, v) -> "  \"$k\": $v" })
        }
    }

    /** ImageIO page; regions are copied out (and subsampled) like BitmapRegionDecoder would. */
    private class ImagePage(
        private val image: BufferedImage,
    ) : PageSource {
        override val width = image.width
        override val height = image.height

        override fun decode(
            rect: PixelRect,
            sampleSize: Int,
        ): Pixels {
            val w = (rect.width + sampleSize - 1) / sampleSize
            val h = (rect.height + sampleSize - 1) / sampleSize
            val out = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) out[y * w + x] = image.getRGB(rect.x + x * sampleSize, rect.y + y * sampleSize)
            return Pixels(w, h, out)
        }
    }

    /** Adapts the raw engine session to the detector (the app goes through ModelRuntime/ModelSession instead). */
    private class EngineDetector(
        private val s: EngineSession,
    ) : DetectorModel {
        override val inputSize = 640

        override fun detect(pixels: Pixels): List<RawDetection> {
            val out =
                s.run(
                    mapOf(
                        RtDetrDetector.IMAGES to Tensor.Floats(longArrayOf(1, 3, 640, 640), Preprocess.toModelInput(pixels, 640)),
                        RtDetrDetector.SIZES to Tensor.Longs(longArrayOf(1, 2), longArrayOf(pixels.width.toLong(), pixels.height.toLong())),
                    ),
                )
            return RtDetrDetector.decode(
                (out.getValue(RtDetrDetector.LABELS) as Tensor.Longs).data,
                (out.getValue(RtDetrDetector.BOXES) as Tensor.Floats).data,
                (out.getValue(RtDetrDetector.SCORES) as Tensor.Floats).data,
            )
        }
    }

    private fun truths(page: DetectionFixtures.Page) = page.objects.map { o ->
        DetectionMetrics.Truth(RegionClass.entries[DetectionFixtures.CLASSES.indexOf(o.cls)], Box(o.box[0], o.box[1], o.box[2], o.box[3]))
    }

    private fun run(page: DetectionFixtures.Page): Pair<PageDetection, DetectionMetrics.Report> {
        val image = DetectionFixtures.stream(page.file).use { ImageIO.read(it) }
        val detection = runBlocking { TextDetector().detect(ImagePage(image), EngineDetector(session!!)) }
        return detection to DetectionMetrics.evaluate(truths(page), detection.asRaw())
    }

    private fun json(r: DetectionMetrics.Report): String {
        val classes =
            RegionClass.entries.map { c ->
                val k = r.byClass.getValue(c)
                "\"${c.name.lowercase()}\": {\"precision\": %.4f, \"recall\": %.4f, \"tp\": %d, \"fp\": %d, \"fn\": %d}".format(k.precision, k.recall, k.truePositives, k.falsePositives, k.falseNegatives)
            }
        val all = "\"all\": {\"precision\": %.4f, \"recall\": %.4f}".format(r.all.precision, r.all.recall)
        return (classes + all).joinToString(", ", "{", "}")
    }

    @Test
    fun fixturePagesMeetPrecisionAndRecall() {
        assumeTrue("no detector model (set MTL_DETECTOR_MODEL)", session != null)
        var total = DetectionMetrics.Report.EMPTY
        var ms = 0L
        for (page in DetectionFixtures.pages) {
            val (d, r) = run(page)
            println("${page.file}: ${r.summary()} [${d.stats.tiles} tiles, ${d.stats.totalMs} ms]")
            total += r
            ms += d.stats.totalMs
        }
        println("ALL ${DetectionFixtures.pages.size} pages: ${total.summary()}")
        results["fixtures"] = json(total)
        results["fixturesMsPerPage"] = (ms / DetectionFixtures.pages.size).toString()
        // Thresholds sit a little under the measured values (ADR 0009) so a real regression fails, not noise.
        assertThat(total.byClass.getValue(RegionClass.BUBBLE).recall).isAtLeast(0.95)
        assertThat(total.byClass.getValue(RegionClass.BUBBLE).precision).isAtLeast(0.95)
        assertThat(total.byClass.getValue(RegionClass.TEXT_IN_BUBBLE).recall).isAtLeast(0.9)
        assertThat(total.all.precision).isAtLeast(0.9)
        assertThat(total.all.recall).isAtLeast(0.9)
    }

    @Test
    fun theTallStripIsTiledAndStillFound() {
        assumeTrue("no detector model (set MTL_DETECTOR_MODEL)", session != null)
        val page = DetectionFixtures.tallStrip
        val (d, r) = run(page)
        println("${page.file}: ${r.summary()} [${d.stats.tiles} tiles, ${d.stats.totalMs} ms, peak tile ${d.stats.peakTileBytes / 1024} KB]")
        results["tallStrip"] = json(r)
        results["tallStripTiles"] = d.stats.tiles.toString()
        results["tallStripPeakTileBytes"] = d.stats.peakTileBytes.toString()
        assertThat(d.stats.tiles).isEqualTo(TilePlanner.plan(1080, 20000).tiles.size)
        assertThat(d.stats.peakTileBytes).isAtMost(4L * 1080 * 1512)
        assertThat(r.byClass.getValue(RegionClass.BUBBLE).recall).isAtLeast(0.9)
        assertThat(r.all.precision).isAtLeast(0.9)
    }
}

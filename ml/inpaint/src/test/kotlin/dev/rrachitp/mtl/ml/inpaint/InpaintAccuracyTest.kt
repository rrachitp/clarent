package dev.rrachitp.mtl.ml.inpaint

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.fixtures.InpaintFixtures
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DetectorModel
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.detect.Preprocess
import dev.rrachitp.mtl.ml.detect.RawDetection
import dev.rrachitp.mtl.ml.detect.RtDetrDetector
import dev.rrachitp.mtl.ml.detect.TextDetector
import dev.rrachitp.mtl.ml.ocr.CtcRecognizer
import dev.rrachitp.mtl.ml.ocr.PageReader
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.EngineSession
import dev.rrachitp.mtl.ml.runtime.session.OrtInferenceEngine
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min

/**
 * Text removal on the M09 fixture set, compared with the same pages drawn without text (ROADMAP M09), on the JVM. "Fast"
 * always runs; "Best" needs the model file and is skipped without it, except where MTL_REQUIRE_INPAINT=1 (CI). Numbers
 * and before/after pictures go to build/reports/inpaint.
 */
class InpaintAccuracyTest {
    private val report = System.getProperty("mtl.reportDir")?.let { File(it).apply { mkdirs() } }

    private class Result(
        val flat: InpaintMetrics.Score,
        val artwork: InpaintMetrics.Score,
        val flatMs: List<Long>,
        val artworkMs: List<Long>,
        val windows: Int,
        val log: String,
    )

    private fun run(
        name: String,
        painter: Inpainter?,
    ): Result {
        var flat = InpaintMetrics.Score()
        var artwork = InpaintMetrics.Score()
        val flatMs = ArrayList<Long>()
        val artworkMs = ArrayList<Long>()
        var windows = 0
        val log = StringBuilder()
        for (p in InpaintFixtures.pages) {
            val page = Canvas.read(p.file)
            val truth = Canvas.read(p.clean)
            val cleaned = runBlocking { PageCleaner().clean(page, p.blocks()) { painter } }
            val out = page.cleaned(cleaned)
            flatMs += cleaned.stats.flatMs
            artworkMs += cleaned.stats.artworkMs
            windows += cleaned.stats.windows
            p.objects.forEachIndexed { i, o ->
                val x0 = max(0, o.box[0].toInt() - InpaintMetrics.MARGIN)
                val y0 = max(0, o.box[1].toInt() - InpaintMetrics.MARGIN)
                val x1 = min(p.width, o.box[2].toInt() + InpaintMetrics.MARGIN)
                val y1 = min(p.height, o.box[3].toInt() + InpaintMetrics.MARGIN)

                fun cut(a: IntArray) = IntArray((x1 - x0) * (y1 - y0)) { a[(y0 + it / (x1 - x0)) * p.width + x0 + it % (x1 - x0)] }
                val s = InpaintMetrics.score(cut(page.argb), cut(truth.argb), cut(out), x1 - x0)
                val method = cleaned.stats.methods.getValue(i)
                if (method == FillMethod.FLAT) flat += s else artwork += s
                log.appendLine("$name ${p.file} ${o.kind} ${o.fill} $method left ${f(s.leftPct)}% error ${f(s.error)} damage ${f(s.damagePct)}%")
            }
            report?.let { save(File(it, "$name-${p.file.substringBeforeLast('.')}.jpg"), p.width, p.height, page.argb, out) }
        }
        return Result(flat, artwork, flatMs, artworkMs, windows, log.toString())
    }

    /** Before and after, side by side. */
    private fun save(
        file: File,
        w: Int,
        h: Int,
        before: IntArray,
        after: IntArray,
    ) {
        val image = BufferedImage(2 * w + 20, h, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, w, h, before, 0, w)
        image.setRGB(w + 20, 0, w, h, after, 0, w)
        ImageIO.write(image, "jpg", file)
    }

    private fun f(v: Double) = "%.1f".format(Locale.ROOT, v)

    private fun check(
        name: String,
        r: Result,
        maxLeft: Double,
        maxError: Double,
    ) {
        fun json(s: InpaintMetrics.Score) = """{"texts": ${s.texts}, "leftPct": ${f(s.leftPct)}, "error": ${f(s.error)}, "damagePct": ${f(s.damagePct)}}"""
        val numbers = """{"plain": ${json(r.flat)}, "artwork": ${json(r.artwork)}, "plainMsPerPage": ${r.flatMs}, "artworkMsPerPage": ${r.artworkMs}, "windows": ${r.windows}}"""
        report?.let { File(it, "$name.json").writeText(numbers + "\n") }
        println("$name $numbers\n${r.log}")
        assertWithMessage("texts on plain ground\n${r.log}").that(r.flat.texts).isAtLeast(20)
        assertWithMessage("plain: lettering left in percent").that(r.flat.leftPct).isAtMost(0.1)
        assertWithMessage("plain: average error").that(r.flat.error).isAtMost(2.0)
        assertWithMessage("artwork: lettering left in percent\n${r.log}").that(r.artwork.leftPct).isAtMost(maxLeft)
        assertWithMessage("artwork: average error\n${r.log}").that(r.artwork.error).isAtMost(maxError)
        // Bubbles with a flat or shaded fill must never need the model.
        assertThat(r.log.lines().filter { " dialogue " in it && " tone " !in it && "FLAT" !in it }).isEmpty()
    }

    @Test
    fun fastSetting() = check("fast", run("fast", null), maxLeft = 6.0, maxError = 24.0)

    @Test
    fun bestSettingWithTheRealModel() {
        val file = model("mtl.inpaintModel")
        assumeTrue("no model file", file != null)
        assertThat(MessageDigest.getInstance("SHA-256").digest(file!!.readBytes()).joinToString("") { "%02x".format(it) }).isEqualTo(SHA256)
        OrtInferenceEngine().open(file, Accelerator.CPU, 2).use { s ->
            check("best", run("best", LamaInpainter { s.run(mapOf(s.inputNames.single() to it)).getValue(s.outputNames.single()) }), maxLeft = 5.0, maxError = 18.0)
        }
    }

    private fun model(property: String): File? {
        val file = System.getProperty(property)?.let(::File)?.takeIf { it.isFile }
        if (file == null && System.getProperty("mtl.requireInpaint") == "1") throw AssertionError("MTL_REQUIRE_INPAINT=1 but no model for $property")
        return file
    }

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

    /** M09.quality.ci, the whole path: the boxes come from the real detector and recogniser instead of the drawing script. */
    @Test
    fun bubblesFoundAndReadByTheRealModelsAreCleaned() {
        val detector = model("mtl.detectorModel")
        val ocr = model("mtl.ocrModel")
        assumeTrue("no model files", detector != null && ocr != null)
        var dialogue = InpaintMetrics.Score()
        var missed = 0
        val log = StringBuilder()
        val engine = OrtInferenceEngine()
        engine.open(detector!!, Accelerator.CPU, 2).use { det ->
            engine.open(ocr!!, Accelerator.CPU, 2).use { rec ->
                val reader = PageReader(CtcRecognizer { rec.run(mapOf(rec.inputNames.single() to it)).getValue(rec.outputNames.single()) })
                for (p in InpaintFixtures.pages) {
                    val page = Canvas.read(p.file)
                    val truth = Canvas.read(p.clean)
                    val text = runBlocking { reader.read(page, TextDetector().detect(page, EngineDetector(det))) }
                    val cleaned = runBlocking { PageCleaner().clean(page, text.blocks) }
                    val out = page.cleaned(cleaned)
                    report?.let { save(File(it, "path-${p.file.substringBeforeLast('.')}.jpg"), p.width, p.height, page.argb, out) }
                    for (o in p.objects.filter { it.kind == "dialogue" }) {
                        val box = Box(o.box[0], o.box[1], o.box[2], o.box[3])
                        val block = text.blocks.firstOrNull { box.fractionInside(it.box) >= 0.5f }
                        if (block == null) {
                            missed++
                            log.appendLine("path ${p.file} ${o.fill} '${o.text}' not found or not readable")
                            continue
                        }
                        // The whole bubble: its outline must survive as well.
                        val b = o.bubble!!.map { it.toInt() }
                        val w = b[2] - b[0]

                        fun cut(a: IntArray) = IntArray(w * (b[3] - b[1])) { a[(b[1] + it / w) * p.width + b[0] + it % w] }
                        val s = InpaintMetrics.score(cut(page.argb), cut(truth.argb), cut(out), w)
                        dialogue += s
                        log.appendLine("path ${p.file} ${o.fill} ${cleaned.stats.methods[block.order]} left ${f(s.leftPct)}% error ${f(s.error)} damage ${f(s.damagePct)}%")
                    }
                }
            }
        }
        val numbers = """{"bubbles": ${dialogue.texts}, "missed": $missed, "leftPct": ${f(dialogue.leftPct)}, "error": ${f(dialogue.error)}, "damagePct": ${f(dialogue.damagePct)}}"""
        report?.let { File(it, "path.json").writeText(numbers + "\n") }
        println("path $numbers\n$log")
        assertWithMessage("bubbles not found\n$log").that(missed).isAtMost(2)
        assertWithMessage("lettering left\n$log").that(dialogue.leftPct).isAtMost(1.0)
        assertWithMessage("damage inside bubbles\n$log").that(dialogue.damagePct).isAtMost(1.0)
    }

    private companion object {
        const val SHA256 = "502ce98fbd8d030501040d4505daea0616003266f4eb82b1d27fd4fca5b55f4a"
    }
}

package dev.rrachitp.mtl.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.fixtures.InpaintFixtures
import dev.rrachitp.mtl.core.fixtures.QualityFixtures
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DetectorModel
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.detect.Preprocess
import dev.rrachitp.mtl.ml.detect.RawDetection
import dev.rrachitp.mtl.ml.detect.RtDetrDetector
import dev.rrachitp.mtl.ml.detect.TextDetector
import dev.rrachitp.mtl.ml.inpaint.CleanPage
import dev.rrachitp.mtl.ml.inpaint.InpaintMetrics
import dev.rrachitp.mtl.ml.inpaint.LamaInpainter
import dev.rrachitp.mtl.ml.inpaint.PageCleaner
import dev.rrachitp.mtl.ml.ocr.CtcRecognizer
import dev.rrachitp.mtl.ml.ocr.PageReader
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.EngineSession
import dev.rrachitp.mtl.ml.runtime.session.OrtInferenceEngine
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import dev.rrachitp.mtl.ml.typeset.LetteringRenderer
import dev.rrachitp.mtl.ml.typeset.PageComposer
import dev.rrachitp.mtl.ml.typeset.PageLetterer
import dev.rrachitp.mtl.ml.typeset.PageLettering
import dev.rrachitp.mtl.ml.typeset.PaintMeasurer
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Locale

/**
 * M11.fix.skipped-text, M11.fix.smears and M11.fix.whole-words: the quality fixture set through the whole path, with the real detector
 * and recogniser. Before these fixes 38 of 42 texts were read and 11.5% of the lettering was left (ADR 0016). Pictures before and after,
 * and a line per text: build/reports/quality. Pages it was not tuned on: -Pmtl.qualityDir (only measured then).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class QualityPagesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val report = File("build/reports/quality").apply { mkdirs() }
    private val fonts = LetteringFonts(ApplicationProvider.getApplicationContext<Context>())

    private class Detector(
        private val s: EngineSession,
    ) : DetectorModel {
        override val inputSize = 640

        override fun detect(pixels: Pixels): List<RawDetection> {
            val out = s.run(mapOf(RtDetrDetector.IMAGES to Tensor.Floats(longArrayOf(1, 3, 640, 640), Preprocess.toModelInput(pixels, 640)), RtDetrDetector.SIZES to Tensor.Longs(longArrayOf(1, 2), longArrayOf(pixels.width.toLong(), pixels.height.toLong()))))
            return RtDetrDetector.decode((out.getValue(RtDetrDetector.LABELS) as Tensor.Longs).data, (out.getValue(RtDetrDetector.BOXES) as Tensor.Floats).data, (out.getValue(RtDetrDetector.SCORES) as Tensor.Floats).data)
        }
    }

    private fun model(property: String): File? {
        val file = System.getProperty(property)?.let(::File)?.takeIf { it.isFile }
        if (file == null && System.getProperty("mtl.requireOcr") == "1") throw AssertionError("MTL_REQUIRE_OCR=1 but no model for $property")
        return file
    }

    private fun pixels(open: InputStream): IntArray = open.use { BitmapFactory.decodeStream(it) }.let { b -> IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) } }

    private fun f(v: Double) = "%.1f".format(Locale.ROOT, v)

    private fun score(
        p: InpaintFixtures.Page,
        o: InpaintFixtures.Obj,
        page: IntArray,
        truth: IntArray,
        clean: CleanPage,
    ): InpaintMetrics.Score {
        val out = page.copyOf().also { clean.applyTo(Pixels(p.width, p.height, it), PixelRect(0, 0, p.width, p.height)) }
        val x0 = (o.box[0].toInt() - InpaintMetrics.MARGIN).coerceAtLeast(0)
        val y0 = (o.box[1].toInt() - InpaintMetrics.MARGIN).coerceAtLeast(0)
        val w = (o.box[2].toInt() + InpaintMetrics.MARGIN).coerceAtMost(p.width) - x0
        val h = (o.box[3].toInt() + InpaintMetrics.MARGIN).coerceAtMost(p.height) - y0

        fun cut(a: IntArray) = IntArray(w * h) { a[(y0 + it / w) * p.width + x0 + it % w] }
        return InpaintMetrics.score(cut(page), cut(truth), cut(out), w)
    }

    private class Totals(
        val log: String,
        val read: Int,
        val divided: Int,
        val lost: Int,
        /** As the app does it, with what it found and read. */
        val path: InpaintMetrics.Score,
        /** Text removal by itself, with the true boxes. */
        val masks: InpaintMetrics.Score,
    )

    @Test
    fun foundReadCleanedAndLettered() {
        val t = run("quality", FixturePage.quality, QualityFixtures.pages, QualityFixtures::stream)
        if (System.getProperty("mtl.qualityDir") != null) return
        assertWithMessage("texts read\n${t.log}").that(t.read).isAtLeast(41)
        assertWithMessage("lettering left, percent\n${t.log}").that(t.path.leftPct).isAtMost(1.5)
        assertWithMessage("average error\n${t.log}").that(t.path.error).isAtMost(4.0)
        assertWithMessage("texts with a divided word\n${t.log}").that(t.divided).isAtMost(6)
        assertWithMessage("words lost\n${t.log}").that(t.lost).isEqualTo(0)
    }

    /** M11.fix.blur and M11.fix.text-on-drawings: before, 45% of the drawing was left under the texts, and 3 of 12 were read (ADR 0017). */
    @Test
    fun textStraightOnDrawings() {
        assumeTrue("measuring other pages", System.getProperty("mtl.qualityDir") == null)
        val t = run("drawing", FixturePage.drawings, QualityFixtures.drawings, QualityFixtures::drawing)
        assertWithMessage("texts read\n${t.log}").that(t.read).isAtLeast(8)
        // The model draws finer lines than there were, and is measured for comparison only.
        if (System.getProperty("mtl.best") == null) assertWithMessage("drawing left, percent\n${t.log}").that(t.masks.drawnPct).isAtLeast(75.0)
        assertWithMessage("words lost\n${t.log}").that(t.lost).isEqualTo(0)
    }

    private fun run(
        name: String,
        fixtures: List<FixturePage>,
        truths: List<InpaintFixtures.Page>,
        open: (String) -> InputStream,
    ): Totals {
        val detector = model("mtl.detectorModel")
        val ocr = model("mtl.ocrModel")
        assumeTrue("no model files", detector != null && ocr != null)
        val style = LetteringSettings()
        val dialogue = fonts.typeface(style.font)
        val effects = fonts.soundEffects()
        val engine = OrtInferenceEngine()
        // -Pmtl.best=1: the text removal model as well.
        val lama = if (System.getProperty("mtl.best") == "1") engine.open(checkNotNull(model("mtl.inpaintModel")), Accelerator.CPU, 2) else null
        val painter = lama?.let { s -> LamaInpainter { s.run(mapOf(s.inputNames.single() to it)).getValue(s.outputNames.single()) } }
        val log = StringBuilder()
        var texts = 0
        var detected = 0
        var read = 0
        var divided = 0
        var lost = 0
        var path = InpaintMetrics.Score()
        var masks = InpaintMetrics.Score()
        engine.open(detector!!, Accelerator.CPU, 2).use { det ->
            engine.open(ocr!!, Accelerator.CPU, 2).use { rec ->
                val reader = PageReader(CtcRecognizer { rec.run(mapOf(rec.inputNames.single() to it)).getValue(rec.outputNames.single()) })
                for ((p, truthPage) in fixtures.zip(truths)) {
                    val file = File(tmp.root, p.file).also { f -> p.open().use { i -> f.outputStream().use { i.copyTo(it) } } }
                    val page = pixels(open(truthPage.file))
                    val truth = pixels(open(truthPage.clean))
                    BitmapPageSource.open(file).use { src ->
                        runBlocking {
                            val raw = Detector(det).detect(src.decode(PixelRect(0, 0, src.width, src.height), 1))
                            val found = TextDetector().detect(src, Detector(det))
                            val text = reader.read(src, found)
                            val english =
                                text.blocks.mapNotNull { b ->
                                    val o = p.blocks.maxBy { it.box.intersection(b.box) }
                                    if (o.box.fractionInside(b.box) >= 0.5f) b.order to p.english.getValue(o.order) else null
                                }.toMap()
                            val clean = PageCleaner().clean(src, text.blocks.filter { it.order in english && PageScript.isRemoved(it, style.soundEffects) }) { painter }
                            // The same with the true boxes: what text removal does by itself.
                            val trueClean = PageCleaner().clean(src, p.blocks) { painter }
                            val lettering = PageLetterer(PaintMeasurer(dialogue, true), PaintMeasurer(effects, true), style).letter(src, found.bubbles, text.blocks, english, clean)
                            log.appendLine("${p.file}: detect ${found.stats.totalMs} ms, read ${text.stats.totalMs} ms, removal ${trueClean.stats.flatMs + trueClean.stats.artworkMs} ms")
                            save(p, file, clean, lettering, dialogue, effects)
                            File(report, "${p.file.substringBeforeLast('.')}-clean.png").outputStream().use { o ->
                                val b = Bitmap.createBitmap(page.copyOf().also { a -> trueClean.applyTo(Pixels(p.width, p.height, a), PixelRect(0, 0, p.width, p.height)) }, p.width, p.height, Bitmap.Config.ARGB_8888)
                                b.compress(Bitmap.CompressFormat.PNG, 100, o)
                            }
                            for ((i, o) in truthPage.objects.withIndex()) {
                                val box = Box(o.box[0], o.box[1], o.box[2], o.box[3])
                                texts++
                                val region = found.texts.filter { box.fractionInside(it.box) >= 0.5f }.maxByOrNull { it.score }
                                val block = text.blocks.firstOrNull { box.fractionInside(it.box) >= 0.5f }
                                if (region != null) detected++
                                if (block != null) read++
                                val best = raw.filter { box.fractionInside(it.box) >= 0.6f && it.box.area < box.area * 6 }.groupBy { it.cls }.map { (c, d) -> "$c ${"%.2f".format(d.maxOf { it.score })}" }
                                val a = score(truthPage, o, page, truth, clean)
                                val b = score(truthPage, o, page, truth, trueClean)
                                path += a
                                masks += b
                                val item = lettering.items.firstOrNull { it.order == block?.order }
                                if (item != null && item.lines.any { it.text.endsWith("-") }) divided++
                                if (item != null && letters(item.lines.joinToString("") { it.text }) != letters(english.getValue(item.order))) lost++
                                log.appendLine(
                                    "${p.file} ${o.fill}${if (o.edge) "+edge" else ""}: ${if (region == null) {
                                        "NOT DETECTED"
                                    } else if (block == null) {
                                        "NOT READ"
                                    } else {
                                        "ok"
                                    }} raw $best | path left ${f(a.leftPct)} err ${f(a.error)} | true boxes ${trueClean.stats.methods[i]} left ${f(b.leftPct)} err ${f(b.error)} drawn ${f(b.drawnPct)} | " +
                                        "${o.text} -> ${block?.text} (${block?.confidence}) | ${item?.status} ${item?.size} ${item?.lines?.joinToString(" / ") { it.text }}",
                                )
                            }
                        }
                    }
                }
            }
        }
        log.appendLine("texts $texts detected $detected read $read divided $divided | path left ${f(path.leftPct)} err ${f(path.error)} damage ${f(path.damagePct)} | true boxes left ${f(masks.leftPct)} err ${f(masks.error)} damage ${f(masks.damagePct)} drawn ${f(masks.drawnPct)}")
        File(report, "$name.txt").writeText(log.toString())
        println(log)
        return Totals(log.toString(), read, divided, lost, path, masks)
    }

    private fun letters(s: String) = s.filter { it.isLetterOrDigit() }.uppercase()

    private suspend fun save(
        p: FixturePage,
        file: File,
        clean: CleanPage,
        lettering: PageLettering,
        dialogue: Typeface,
        effects: Typeface,
    ) {
        val before = BitmapFactory.decodeFile(file.path)
        val both = Bitmap.createBitmap(2 * p.width + 20, p.height, Bitmap.Config.ARGB_8888)
        Canvas(both).drawBitmap(before, 0f, 0f, null)
        PageComposer(LetteringRenderer(dialogue, effects)).compose(file, clean, lettering, PageSink { _, write -> ByteArrayOutputStream().also(write).toByteArray().let { Canvas(both).drawBitmap(BitmapFactory.decodeByteArray(it, 0, it.size), p.width + 20f, 0f, null) } })
        File(report, "${p.file.substringBeforeLast('.')}.jpg").outputStream().use { both.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }
}

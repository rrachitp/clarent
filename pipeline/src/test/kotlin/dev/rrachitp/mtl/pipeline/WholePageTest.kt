package dev.rrachitp.mtl.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DetectorModel
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.detect.Preprocess
import dev.rrachitp.mtl.ml.detect.RawDetection
import dev.rrachitp.mtl.ml.detect.RtDetrDetector
import dev.rrachitp.mtl.ml.detect.TextDetector
import dev.rrachitp.mtl.ml.inpaint.PageCleaner
import dev.rrachitp.mtl.ml.ocr.CtcRecognizer
import dev.rrachitp.mtl.ml.ocr.PageReader
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.EngineSession
import dev.rrachitp.mtl.ml.runtime.session.OrtInferenceEngine
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import dev.rrachitp.mtl.ml.typeset.LetteringRenderer
import dev.rrachitp.mtl.ml.typeset.LetteringStatus
import dev.rrachitp.mtl.ml.typeset.PageComposer
import dev.rrachitp.mtl.ml.typeset.PageLetterer
import dev.rrachitp.mtl.ml.typeset.PaintMeasurer
import dev.rrachitp.mtl.ml.typeset.TextRole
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
import kotlin.math.abs

/**
 * M10.whole-page: the same as [FixtureLetteringTest], but with the boxes the real detector and recogniser find, as on the phone;
 * only the translation is given. Pictures: build/reports/lettering/path-*.jpg.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class WholePageTest {
    @get:Rule
    val tmp = TemporaryFolder()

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

    @Test
    fun foundReadCleanedAndLettered() {
        val detector = model("mtl.detectorModel")
        val ocr = model("mtl.ocrModel")
        assumeTrue("no model files", detector != null && ocr != null)
        val report = File("build/reports/lettering").apply { mkdirs() }
        val fonts = LetteringFonts(ApplicationProvider.getApplicationContext<Context>())
        val style = LetteringSettings()
        val dialogue = fonts.typeface(style.font)
        val effects = fonts.soundEffects()
        val engine = OrtInferenceEngine()
        val log = StringBuilder()
        var texts = 0
        var bad = 0
        engine.open(detector!!, Accelerator.CPU, 2).use { det ->
            engine.open(ocr!!, Accelerator.CPU, 2).use { rec ->
                val reader = PageReader(CtcRecognizer { rec.run(mapOf(rec.inputNames.single() to it)).getValue(rec.outputNames.single()) })
                for (p in FixturePage.inpaint + FixturePage.ocr) {
                    val file = File(tmp.root, p.file).also { f -> p.open().use { i -> f.outputStream().use { i.copyTo(it) } } }
                    BitmapPageSource.open(file).use { src ->
                        runBlocking {
                            val found = TextDetector().detect(src, Detector(det))
                            val text = reader.read(src, found)
                            // The English of the true text a found one covers best.
                            val english =
                                text.blocks.mapNotNull { b ->
                                    val o = p.blocks.maxBy { it.box.intersection(b.box) }
                                    if (o.box.fractionInside(b.box) >= 0.5f) b.order to p.english.getValue(o.order) else null
                                }.toMap()
                            val clean = PageCleaner().clean(src, text.blocks.filter { it.order in english && PageScript.isRemoved(it, style.soundEffects) })
                            val lettering = PageLetterer(PaintMeasurer(dialogue, true), PaintMeasurer(effects, true), style).letter(src, found.bubbles, text.blocks, english, clean)
                            val parts = ArrayList<Bitmap>()
                            PageComposer(LetteringRenderer(dialogue, effects)).compose(file, clean, lettering, PageSink { _, write -> ByteArrayOutputStream().also(write).toByteArray().let { parts += BitmapFactory.decodeByteArray(it, 0, it.size) } })
                            val before = BitmapFactory.decodeFile(file.path)
                            val after = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
                            var y = 0f
                            for (part in parts) Canvas(after).drawBitmap(part, 0f, y, null).also { y += part.height }
                            save(File(report, "path-${p.file.substringBeforeLast('.')}.jpg"), before, after)
                            for (item in lettering.items) {
                                texts++
                                val truth = p.blocks.maxBy { it.box.intersection(text.blocks.first { b -> b.order == item.order }.box) }
                                val spill = if (truth.bubbleId == null || item.role != TextRole.DIALOGUE) 0 else spill(p.bubbleOf(truth.order)!!.box, item.bounds, before, after)
                                // Text removal must leave the bubble's outline alone.
                                val hurt = if (truth.bubbleId == null) 0 else outlineDamage(p.bubbleOf(truth.order)!!.box, truth.box, item.bounds, before, after)
                                val ok = spill == 0 && hurt <= 12 && item.status in setOf(LetteringStatus.FITS, LetteringStatus.DIVIDED)
                                if (!ok) bad++
                                log.appendLine("${if (ok) "ok " else "BAD"} ${p.file} ${item.role} ${item.status} ${"%.1f".format(item.size)} px spill $spill outline $hurt: ${item.lines.joinToString(" / ") { it.text }}")
                            }
                        }
                    }
                }
            }
        }
        log.appendLine("path: $texts texts, $bad not well placed")
        File(report, "path.txt").writeText(log.toString())
        println(log)
        assertWithMessage("texts found\n$log").that(texts).isAtLeast(125)
        assertWithMessage("texts outside their bubble or too small\n$log").that(bad).isAtMost(1)
    }

    private fun save(
        file: File,
        before: Bitmap,
        after: Bitmap,
    ) {
        val both = Bitmap.createBitmap(2 * before.width + 20, before.height, Bitmap.Config.ARGB_8888)
        Canvas(both).run {
            drawBitmap(before, 0f, 0f, null)
            drawBitmap(after, before.width + 20f, 0f, null)
        }
        file.outputStream().use { both.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }

    /** Black pixels of the bubble that became light, away from the old and the new text. Grey dots of screentone beside it don't count. */
    private fun outlineDamage(
        bubble: Box,
        text: Box,
        item: Box,
        before: Bitmap,
        after: Bitmap,
    ): Int {
        fun near(
            b: Box,
            x: Int,
            y: Int,
        ) = x >= b.left - 8 && x < b.right + 8 && y >= b.top - 8 && y < b.bottom + 8
        var n = 0
        for (y in bubble.top.toInt().coerceAtLeast(0) until bubble.bottom.toInt().coerceAtMost(before.height)) {
            for (x in bubble.left.toInt().coerceAtLeast(0) until bubble.right.toInt().coerceAtMost(before.width)) {
                if (!near(text, x, y) && !near(item, x, y) && (before.getPixel(x, y) shr 8 and 0xFF) < 60 && (after.getPixel(x, y) shr 8 and 0xFF) > 180) n++
            }
        }
        return n
    }

    /** Changed pixels of the lettering's area outside the true bubble. */
    private fun spill(
        bubble: Box,
        item: Box,
        before: Bitmap,
        after: Bitmap,
    ): Int {
        var n = 0
        for (y in item.top.toInt().coerceAtLeast(0) until item.bottom.toInt().coerceAtMost(before.height)) {
            for (x in item.left.toInt().coerceAtLeast(0) until item.right.toInt().coerceAtMost(before.width)) {
                val inside = x >= bubble.left && x < bubble.right && y >= bubble.top && y < bubble.bottom
                if (!inside && abs((before.getPixel(x, y) shr 8 and 0xFF) - (after.getPixel(x, y) shr 8 and 0xFF)) > 60) n++
            }
        }
        return n
    }
}

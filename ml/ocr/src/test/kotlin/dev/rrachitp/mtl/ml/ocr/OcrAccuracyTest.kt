package dev.rrachitp.mtl.ml.ocr

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.fixtures.OcrFixtures
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DetectorModel
import dev.rrachitp.mtl.ml.detect.PageSource
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.detect.Preprocess
import dev.rrachitp.mtl.ml.detect.RawDetection
import dev.rrachitp.mtl.ml.detect.RtDetrDetector
import dev.rrachitp.mtl.ml.detect.TextDetector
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

/**
 * The real detector and recogniser on the OCR fixture set (ROADMAP M06 AC "character error rate measured per language",
 * "reading-order tests pass"), on the JVM with ONNX Runtime's CPU provider. Without the model files the test is skipped,
 * except where MTL_REQUIRE_OCR=1 (CI). Results go to build/reports/ocr/accuracy.json and into the test log.
 */
class OcrAccuracyTest {
    private fun model(property: String): File? {
        val path = System.getProperty(property)
        val file = path?.let(::File)?.takeIf { it.isFile }
        if (file == null && System.getProperty("mtl.requireOcr") == "1") throw AssertionError("MTL_REQUIRE_OCR=1 but no model at '$path' ($property)")
        return file
    }

    private class ImagePage(
        private val image: BufferedImage,
    ) : PageSource {
        override val width = image.width
        override val height = image.height

        /** getRGB() brightens grey JPEGs (it treats them as linear light); Android gives the stored values. */
        private fun argb(
            x: Int,
            y: Int,
        ): Int = if (image.type == BufferedImage.TYPE_BYTE_GRAY) image.raster.getSample(x, y, 0) * 0x010101 or (0xFF shl 24) else image.getRGB(x, y)

        override fun decode(
            rect: PixelRect,
            sampleSize: Int,
        ): Pixels {
            // BitmapRegionDecoder averages blocks when subsampling JPEG; plain skipping is the harder case.
            val w = (rect.width + sampleSize - 1) / sampleSize
            val h = (rect.height + sampleSize - 1) / sampleSize
            val out = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) out[y * w + x] = argb(rect.x + x * sampleSize, rect.y + y * sampleSize)
            return Pixels(w, h, out)
        }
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

    @Test
    fun characterErrorRateAndReadingOrderPerLanguage() {
        val detectorFile = model("mtl.detectorModel")
        val ocrFile = model("mtl.ocrModel")
        assumeTrue("no model files", detectorFile != null && ocrFile != null)
        val sha = MessageDigest.getInstance("SHA-256").digest(ocrFile!!.readBytes()).joinToString("") { "%02x".format(it) }
        assertThat(sha).isEqualTo(SHA256)
        val engine = OrtInferenceEngine()
        val byLang = sortedMapOf<String, OcrMetrics.Cer>()
        var other = OcrMetrics.Cer()
        var pairs = 0 to 0
        var extra = 0
        val ms = ArrayList<Long>()
        val wrong = ArrayList<String>()
        val log = StringBuilder()
        engine.open(detectorFile!!, Accelerator.CPU, 2).use { det ->
            engine.open(ocrFile, Accelerator.CPU, 2).use { ocr ->
                val reader = PageReader(CtcRecognizer { ocr.run(mapOf(ocr.inputNames.single() to it)).getValue(ocr.outputNames.single()) })
                for (page in OcrFixtures.pages) {
                    val source = ImagePage(OcrFixtures.stream(page.file).use { ImageIO.read(it) })
                    val text = runBlocking { reader.read(source, TextDetector().detect(source, EngineDetector(det))) }
                    ms += text.stats.totalMs
                    val expected = when (page.lang) {
                        "ja" -> TextLanguage.JAPANESE
                        "zh-Hans" -> TextLanguage.CHINESE_SIMPLIFIED
                        else -> TextLanguage.CHINESE_TRADITIONAL
                    }
                    if (text.language != expected) wrong += "${page.file}: ${text.language} ${text.scripts}"
                    val direction = when {
                        page.layout == "strip" -> ReadingDirection.TOP_TO_BOTTOM
                        page.rtl -> ReadingDirection.RIGHT_TO_LEFT
                        else -> ReadingDirection.LEFT_TO_RIGHT
                    }
                    if (text.direction != direction) wrong += "${page.file}: ${text.direction}"
                    // Each true text takes the block that covers it best; a missed one counts as all wrong.
                    val used = HashSet<Int>()
                    val order = sortedMapOf<Int, Int>()
                    for (o in page.objects) {
                        val box = Box(o.box[0], o.box[1], o.box[2], o.box[3])
                        val block = text.blocks.filter { it.order !in used && box.fractionInside(it.box) >= 0.5f }.maxByOrNull { box.fractionInside(it.box) }
                        val c = OcrMetrics.cer(o.text, block?.text.orEmpty())
                        if (c.errors > 0) log.appendLine("${page.file} ${o.kind} ${o.font} ${o.size}px ruby=${o.ruby}: '${o.text}' read as '${block?.lines?.joinToString("/") { it.text }}' (${block?.confidence}, vertical=${block?.vertical})")
                        if (o.kind == "dialogue") byLang.merge(page.lang, c, OcrMetrics.Cer::plus) else other += c
                        if (block != null) {
                            used += block.order
                            if (o.kind == "dialogue") order[block.order] = o.order
                        }
                    }
                    extra += text.blocks.count { it.order !in used }
                    text.blocks.filter { it.order !in used }.forEach { log.appendLine("${page.file} extra: '${it.text}' ${it.kind} ${it.confidence}") }
                    val (ok, all) = OcrMetrics.orderedPairs(order.values.toList())
                    if (ok < all) log.appendLine("${page.file} order: ${order.values}")
                    pairs = pairs.first + ok to pairs.second + all
                }
            }
        }
        val all = byLang.values.reduce(OcrMetrics.Cer::plus)
        val numbers =
            (byLang + ("all" to all) + ("captionsAndSfx" to other)).map { (k, c) -> "  \"$k\": {\"cer\": ${f(c.rate)}, \"errors\": ${c.errors}, \"characters\": ${c.length}, \"exactBlocks\": ${c.exact}, \"blocks\": ${c.blocks}}" } +
                "  \"readingOrder\": {\"pairsInOrder\": ${pairs.first}, \"pairs\": ${pairs.second}}" + "  \"extraBlocks\": $extra" + "  \"medianMsPerPage\": ${ms.sorted()[ms.size / 2]}"
        System.getProperty("mtl.reportDir")?.let { dir ->
            File(dir).mkdirs()
            File(dir, "accuracy.json").writeText(numbers.joinToString(",\n", "{\n", "\n}\n"))
            File(dir, "errors.txt").writeText(wrong.joinToString("\n") + "\n" + log)
        }
        println(numbers.joinToString("\n") + "\n" + log)
        assertWithMessage("language and direction of every page").that(wrong).isEmpty()
        for ((lang, c) in byLang) assertWithMessage("CER of $lang\n$log").that(c.rate).isAtMost(0.05)
        assertWithMessage("reading order\n$log").that(pairs.first).isEqualTo(pairs.second)
        assertWithMessage("blocks that are not text\n$log").that(extra).isAtMost(2)
    }

    private fun f(v: Double) = String.format(Locale.ROOT, "%.4f", v)

    private companion object {
        const val SHA256 = "c5cc5038a98c3df3e2d37de5716f603e2b0bcd3536c74078fdd91876a48a25ef"
    }
}

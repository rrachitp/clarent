package dev.rrachitp.mtl.ml.ocr

import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import kotlin.math.max
import kotlin.math.roundToInt

/** Text of one line and how sure the model is (mean probability of its characters, 0..1). */
data class LineText(
    val text: String,
    val confidence: Float,
) {
    companion object {
        val EMPTY = LineText("", 0f)
    }
}

/** Reads one horizontal line (vertical lines are turned first). [CtcRecognizer] is the real one; tests use fakes. */
fun interface LineRecognizer {
    fun read(line: GrayImage): LineText
}

/** The characters of the recogniser's classes: class 0 is the CTC blank, then the dictionary, then a space. */
class OcrDictionary(
    private val chars: List<String>,
) {
    /** Classes the model must have. */
    val classes: Int = chars.size + 2

    fun text(cls: Int): String = when (cls) {
        0 -> ""
        chars.size + 1 -> " "
        else -> chars[cls - 1]
    }

    companion object {
        /** PP-OCRv6's dictionary (tools/ocr/make_tables.py; Apache-2.0, docs/THIRD_PARTY.md). */
        val ppOcrV6: OcrDictionary by lazy { OcrDictionary(resource("ppocrv6_dict.txt").split('\n')) }

        internal fun resource(name: String): String = requireNotNull(OcrDictionary::class.java.getResourceAsStream("/ocr/$name")) { "resource ocr/$name missing" }
            .use { it.readBytes().decodeToString() }
    }
}

/** Greedy CTC decoding: the best class per step, repeats collapsed, blanks removed. */
object CtcDecoder {
    fun decode(
        probabilities: FloatArray,
        steps: Int,
        dictionary: OcrDictionary,
    ): LineText {
        val classes = dictionary.classes
        if (probabilities.size != steps * classes) {
            throw EngineException("recogniser output has ${if (steps == 0) 0 else probabilities.size / steps} classes, the dictionary needs $classes")
        }
        val text = StringBuilder()
        var sum = 0f
        var n = 0
        var previous = 0
        for (t in 0 until steps) {
            var best = 0
            var p = Float.NEGATIVE_INFINITY
            for (c in 0 until classes) {
                val v = probabilities[t * classes + c]
                if (v > p) {
                    p = v
                    best = c
                }
            }
            if (best != 0 && best != previous) {
                text.append(dictionary.text(best))
                sum += p
                n++
            }
            previous = best
        }
        return if (n == 0) LineText.EMPTY else LineText(text.toString(), sum / n)
    }
}

/**
 * PP-OCR text line recognition (ADR 0010): the line is scaled to 48 px high (width follows, no padding), scaled to
 * -1..1 and read in one pass. [run] is the model: one float input, first output as (tensor).
 */
class CtcRecognizer(
    private val dictionary: OcrDictionary = OcrDictionary.ppOcrV6,
    private val run: (Tensor.Floats) -> Tensor,
) : LineRecognizer {
    override fun read(line: GrayImage): LineText {
        val width = (line.width.toFloat() * HEIGHT / line.height).roundToInt().coerceIn(MIN_WIDTH, MAX_WIDTH)
        val gray = Resize.gray(line, width, HEIGHT)
        val plane = width * HEIGHT
        val input = FloatArray(plane * 3)
        for (i in 0 until plane) {
            val v = gray[i] / 127.5f - 1f
            input[i] = v
            input[plane + i] = v
            input[2 * plane + i] = v
        }
        val out = run(Tensor.Floats(longArrayOf(1, 3, HEIGHT.toLong(), width.toLong()), input)) as? Tensor.Floats ?: throw EngineException("recogniser output is not float")
        if (out.shape.size != 3 || out.shape[0] != 1L) throw EngineException("not a line recogniser: output shape ${out.shape.contentToString()}")
        return CtcDecoder.decode(out.data, out.shape[1].toInt(), dictionary)
    }

    companion object {
        const val HEIGHT = 48
        private const val MIN_WIDTH = 16

        /** About 65 characters; longer lines are squeezed (memory stays bounded). */
        private const val MAX_WIDTH = 3200
    }
}

/** Grey resize with a triangle filter that widens when shrinking (like Pillow's BILINEAR, as the prototype used). */
internal object Resize {
    fun gray(
        src: GrayImage,
        width: Int,
        height: Int,
    ): FloatArray {
        val xs = taps(src.width, width)
        val ys = taps(src.height, height)
        val tmp = FloatArray(src.height * width)
        for (y in 0 until src.height) {
            for (x in 0 until width) {
                val (first, weights) = xs[x]
                var s = 0f
                for (k in weights.indices) s += src.at(first + k, y) * weights[k]
                tmp[y * width + x] = s
            }
        }
        val out = FloatArray(width * height)
        for (y in 0 until height) {
            val (first, weights) = ys[y]
            for (x in 0 until width) {
                var s = 0f
                for (k in weights.indices) s += tmp[(first + k) * width + x] * weights[k]
                out[y * width + x] = s
            }
        }
        return out
    }

    private fun taps(
        from: Int,
        to: Int,
    ): List<Pair<Int, FloatArray>> {
        val scale = from.toDouble() / to
        val support = max(scale, 1.0)
        return List(to) { o ->
            val center = (o + 0.5) * scale
            val lo = max(0, Math.floor(center - support).toInt())
            val hi = minOf(from, Math.ceil(center + support).toInt())
            val w = DoubleArray(hi - lo) { max(0.0, 1.0 - Math.abs((lo + it + 0.5 - center) / support)) }
            val sum = w.sum().takeIf { it > 0 } ?: 1.0
            lo to FloatArray(w.size) { (w[it] / sum).toFloat() }
        }
    }
}

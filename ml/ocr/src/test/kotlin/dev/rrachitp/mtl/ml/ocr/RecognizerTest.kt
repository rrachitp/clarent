package dev.rrachitp.mtl.ml.ocr

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import org.junit.Assert.assertThrows
import org.junit.Test

/** M06.recognizer: dictionary, CTC decoding, model input, and the error-rate metric. */
class RecognizerTest {
    private val abc = OcrDictionary(listOf("a", "b", "c"))

    /** One row of probabilities per step: class to its probability. */
    private fun steps(vararg best: Pair<Int, Float>) = FloatArray(best.size * abc.classes).also { p -> best.forEachIndexed { t, (c, v) -> p[t * abc.classes + c] = v } }

    @Test
    fun ctcCollapsesRepeatsAndDropsBlanks() {
        // a a _ a b b space c -> "aab c"
        val r = CtcDecoder.decode(steps(1 to 0.9f, 1 to 0.5f, 0 to 1f, 1 to 0.7f, 2 to 0.8f, 2 to 0.1f, 4 to 0.6f, 3 to 1f), 8, abc)
        assertThat(r.text).isEqualTo("aab c")
        assertThat(r.confidence).isWithin(1e-4f).of((0.9f + 0.7f + 0.8f + 0.6f + 1f) / 5)
        assertThat(CtcDecoder.decode(steps(0 to 1f, 0 to 1f), 2, abc)).isEqualTo(LineText.EMPTY)
        assertThrows(EngineException::class.java) { CtcDecoder.decode(FloatArray(12), 2, abc) }
    }

    @Test
    fun theBundledDictionaryFitsTheModel() {
        // The model card and the real model: 18 710 classes. A CRLF checkout or a trimmed line would break this.
        assertThat(OcrDictionary.ppOcrV6.classes).isEqualTo(18_710)
        assertThat(OcrDictionary.ppOcrV6.text(0)).isEmpty()
        assertThat(OcrDictionary.ppOcrV6.text(18_709)).isEqualTo(" ")
        assertThat((1..18_708).all { i -> OcrDictionary.ppOcrV6.text(i).let { it.isNotEmpty() && '\r' !in it } }).isTrue()
    }

    @Test
    fun linesBecomeAFortyEightPixelHighTensor() {
        var seen: Tensor.Floats? = null
        val line = GrayImage(200, 24, ByteArray(200 * 24) { if (it % 200 < 100) 0 else -1 })
        val r =
            CtcRecognizer(abc) {
                seen = it
                Tensor.Floats(longArrayOf(1, 1, 5), steps(2 to 0.75f))
            }.read(line)
        assertThat(r).isEqualTo(LineText("b", 0.75f))
        assertThat(seen!!.shape).isEqualTo(longArrayOf(1, 3, 48, 400))
        // black is -1, white is 1, the same in all three channels
        assertThat(listOf(0, 399, 400 * 48, 400 * 48 * 2 + 399).map { seen.data[it] }).containsExactly(-1f, 1f, -1f, 1f).inOrder()
        assertThrows(EngineException::class.java) { CtcRecognizer(abc) { Tensor.Floats(longArrayOf(5), FloatArray(5)) }.read(line) }
    }

    @Test
    fun rotatingPutsTheTopOfAColumnOnTheLeft() {
        val g = GrayImage(2, 3, byteArrayOf(1, 2, 3, 4, 5, 6))
        val r = g.rotateLeft()
        assertThat(r.width to r.height).isEqualTo(3 to 2)
        assertThat(r.data).isEqualTo(byteArrayOf(2, 4, 6, 1, 3, 5))
    }

    @Test
    fun errorRateIgnoresWidthButNotPunctuation() {
        assertThat(OcrMetrics.cer("待って！", "待って!").errors).isEqualTo(0)
        assertThat(OcrMetrics.cer("お腹すいた……", "お腹すいた…").errors).isEqualTo(0)
        assertThat(OcrMetrics.cer("よし、行こう", "よし行こう")).isEqualTo(OcrMetrics.Cer(1, 6, 0, 1))
        assertThat(OcrMetrics.cer("だった", "だつた").errors).isEqualTo(1)
        assertThat(OcrMetrics.cer("abc", "").rate).isEqualTo(1.0)
        val sum = OcrMetrics.cer("abcd", "abcd") + OcrMetrics.cer("ab", "ax")
        assertThat(sum).isEqualTo(OcrMetrics.Cer(1, 6, 1, 2))
        assertThat(OcrMetrics.orderedPairs(listOf(0, 2, 1))).isEqualTo(2 to 3)
    }
}

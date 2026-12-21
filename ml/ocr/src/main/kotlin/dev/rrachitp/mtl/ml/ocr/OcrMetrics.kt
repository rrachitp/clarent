package dev.rrachitp.mtl.ml.ocr

import java.text.Normalizer

/** Character error rate and reading-order scores (ROADMAP M06 AC, TESTING.md). */
object OcrMetrics {
    /** Errors and true length, added up over blocks; the rate is errors / length. */
    data class Cer(
        val errors: Int = 0,
        val length: Int = 0,
        val exact: Int = 0,
        val blocks: Int = 0,
    ) {
        val rate: Double get() = if (length == 0) 0.0 else errors.toDouble() / length

        operator fun plus(o: Cer) = Cer(errors + o.errors, length + o.length, exact + o.exact, blocks + o.blocks)
    }

    /**
     * Width variants and spaces do not count: NFKC folds full-width "！" and "!" together, "……" and "…" are the same
     * pause. Everything else does, punctuation and small kana included.
     */
    fun normalize(text: String): String = Normalizer
        .normalize(text, Normalizer.Form.NFKC)
        .filterNot { it.isWhitespace() }
        .replace(Regex("[.…・]{2,}|…"), "…")

    fun cer(
        truth: String,
        read: String,
    ): Cer {
        val a = normalize(truth)
        val e = distance(a, normalize(read))
        return Cer(e, a.length, if (e == 0) 1 else 0, 1)
    }

    /** Levenshtein distance. */
    fun distance(
        a: String,
        b: String,
    ): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /** Pairs in the right order out of all pairs ([found] holds the true positions, in the order they were read). */
    fun orderedPairs(found: List<Int>): Pair<Int, Int> {
        var ok = 0
        var all = 0
        for (i in found.indices) {
            for (j in i + 1 until found.size) {
                all++
                if (found[i] < found[j]) ok++
            }
        }
        return ok to all
    }
}

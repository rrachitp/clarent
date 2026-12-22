package dev.rrachitp.mtl.ml.typeset

import kotlin.math.max
import kotlin.math.min

/** A line of the translation: centred on [centerX], standing on [baseline]. */
data class SetLine(
    val text: String,
    val centerX: Float,
    val baseline: Float,
    val width: Float,
)

data class Fitted(
    val size: Float,
    val lines: List<SetLine>,
    /** A word had to be divided. */
    val hyphenated: Boolean,
)

/**
 * Sets a text as large as its [Shape] allows, up to a limit, with lines of even length around one axis. Sizes are font sizes in
 * page pixels. Every result keeps every word.
 */
class TextFitter(
    private val measurer: TextMeasurer,
    /** Capitals only: nothing hangs below the baseline. */
    private val capitals: Boolean,
) {
    /** Part of a line that can't be broken; [space]: a space follows on the same line; [soft]: a hyphen follows at a line's end. */
    private class Piece(
        val text: String,
        val width: Float,
        val space: Boolean,
        val soft: Boolean,
    )

    private val descent = if (capitals) 0f else measurer.descent
    private val spaceWidth = measurer.width(" ")
    private val hyphenWidth = measurer.width("-")

    /**
     * The largest layout between [min] and [max], or null if the text does not even fit at [min]. Words are divided only if the text
     * would be smaller than [comfortable] otherwise, and then no more than it takes to get there.
     */
    fun fit(
        text: String,
        shape: Shape,
        min: Float,
        max: Float,
        comfortable: Float = min,
    ): Fitted? {
        val whole = search(pieces(text, divide = false), shape, min, max, false)
        if (whole != null && whole.size >= min(comfortable, max)) return whole
        val divided = search(pieces(text, divide = true), shape, min, min(max, max(min, comfortable * 1.1f)), true) ?: return whole
        if (whole == null) return divided
        return if (divided.hyphenated && divided.size >= whole.size * WORTH_DIVIDING) divided else whole
    }

    private fun search(
        pieces: List<Piece>,
        shape: Shape,
        min: Float,
        max: Float,
        divide: Boolean,
    ): Fitted? {
        if (pieces.isEmpty()) return null
        var size = max(min, max)
        var largest = 0f
        var best: Fitted? = null
        var bestScore = 0f
        // The largest size that fits can have ugly lines; a slightly smaller one with even lines is better.
        while (largest == 0f || size >= largest * EVEN_LINES) {
            val found = layout(pieces, shape, size, divide)
            if (found != null) {
                if (largest == 0f) largest = size
                val score = size * (1 - UGLY * found.first)
                if (best == null || score > bestScore) {
                    best = found.second
                    bestScore = score
                }
            }
            if (size <= min) break
            size = max(min, size - max(0.5f, size * 0.03f))
        }
        return best
    }

    /** Baselines of [n] lines centred on the shape, and the width each may have; null if one has no room. */
    private fun room(
        shape: Shape,
        size: Float,
        n: Int,
        centerY: Float,
    ): FloatArray? {
        val pitch = measurer.lineHeight * size
        val cap = measurer.capHeight * size
        val hang = descent * size
        val first = centerY - ((n - 1) * pitch + cap + hang) / 2 + cap
        val widths = FloatArray(n)
        for (i in 0 until n) {
            val base = first + i * pitch
            widths[i] = 2 * shape.halfWidth(shape.centerX, base - cap, base + hang)
            if (widths[i] <= 0f) return null
        }
        return widths
    }

    private fun layout(
        pieces: List<Piece>,
        shape: Shape,
        size: Float,
        divide: Boolean,
    ): Pair<Float, Fitted>? {
        val total = (pieces.sumOf { (it.width + if (it.space) spaceWidth else 0f).toDouble() }.toFloat() - spaceWidth) * size
        val height = shape.bottom - shape.top
        val most = min(pieces.size, max(1, (height / (measurer.lineHeight * size)).toInt() + 1))
        var best: Pair<Float, Fitted>? = null
        val middle = (shape.top + shape.bottom) / 2
        for (centerY in listOf(shape.centerY, middle).distinct()) {
            var tried = 0
            for (n in 1..most) {
                val widths = room(shape, size, n, centerY) ?: if (n == 1) break else continue
                if (widths.sum() < total * 0.9f) continue
                val (cost, breaks) = divideIntoLines(pieces, widths, size) ?: continue
                if (best == null || cost < best.first) best = cost to build(pieces, breaks, shape, size, n, centerY, divide)
                // A few more lines than needed can look better in a tall bubble; many more never do.
                if (++tried == 3) break
            }
        }
        return best
    }

    /** Least uneven division into exactly widths.size lines (dynamic programming); null if a line would be too long. */
    private fun divideIntoLines(
        pieces: List<Piece>,
        widths: FloatArray,
        size: Float,
    ): Pair<Float, IntArray>? {
        val n = widths.size
        val m = pieces.size
        val prefix = FloatArray(m + 1)
        for (i in 0 until m) prefix[i + 1] = prefix[i] + pieces[i].width + if (pieces[i].space) spaceWidth else 0f

        fun width(
            from: Int,
            to: Int,
        ): Float {
            val last = pieces[to - 1]
            return (prefix[to] - prefix[from] - (if (last.space) spaceWidth else 0f) + (if (last.soft) hyphenWidth else 0f)) * size
        }
        val inf = Float.MAX_VALUE
        var cost = FloatArray(m + 1) { inf }.also { it[0] = 0f }
        val from = Array(n) { IntArray(m + 1) { -1 } }
        val longest = widths.max()
        for (line in 0 until n) {
            val next = FloatArray(m + 1) { inf }
            for (end in line + 1..m - (n - 1 - line)) {
                for (start in end - 1 downTo line) {
                    val w = width(start, end)
                    if (w > widths[line]) break
                    if (cost[start] == inf) continue
                    // Compared with the widest line, so a short line in the narrow top of a bubble is no fault.
                    val slack = (widths[line] - w) / longest
                    val c = cost[start] + slack * slack + if (pieces[end - 1].soft) DIVIDED_WORD else 0f
                    if (c < next[end]) {
                        next[end] = c
                        from[line][end] = start
                    }
                }
            }
            cost = next
        }
        if (cost[m] == inf) return null
        val breaks = IntArray(n + 1)
        breaks[n] = m
        for (line in n - 1 downTo 0) breaks[line] = from[line][breaks[line + 1]]
        return cost[m] / n + LINE * n to breaks
    }

    private fun build(
        pieces: List<Piece>,
        breaks: IntArray,
        shape: Shape,
        size: Float,
        n: Int,
        centerY: Float,
        divide: Boolean,
    ): Fitted {
        val pitch = measurer.lineHeight * size
        val cap = measurer.capHeight * size
        val first = centerY - ((n - 1) * pitch + cap + descent * size) / 2 + cap
        var hyphenated = false
        val lines =
            (0 until n).map { i ->
                val part = pieces.subList(breaks[i], breaks[i + 1])
                val text =
                    buildString {
                        part.forEachIndexed { j, p ->
                            append(p.text)
                            if (j < part.size - 1 && p.space) append(' ')
                        }
                        if (part.last().soft) {
                            append('-')
                            hyphenated = true
                        }
                    }
                SetLine(text, shape.centerX, first + i * pitch, measurer.width(text) * size)
            }
        return Fitted(size, lines, divide && hyphenated)
    }

    private fun pieces(
        text: String,
        divide: Boolean,
    ): List<Piece> = text.split(' ', '\n', '\t', '\u3000').filter { it.isNotEmpty() }.flatMap { word ->
        val parts = atHyphens(word)
        parts.flatMapIndexed { i, part ->
            val syllables = if (divide) Hyphenator.divide(part) else listOf(part)
            syllables.mapIndexed { j, s ->
                val lastPart = i == parts.size - 1 && j == syllables.size - 1
                Piece(s, measurer.width(s), space = lastPart, soft = j < syllables.size - 1)
            }
        }
    }

    /** "well-known" and "wait...what" may break after the hyphen or the dots, as they are. */
    private fun atHyphens(word: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        for (i in 1 until word.length) {
            val before = word[i - 1]
            if (word[i].isLetterOrDigit() && before in "-–—…." && word.substring(start, i).any { it.isLetterOrDigit() } && !(before == '.' && (i < 2 || word[i - 2] != '.'))) {
                out += word.substring(start, i)
                start = i
            }
        }
        out += word.substring(start)
        return out
    }

    private companion object {
        const val WORTH_DIVIDING = 1.2f
        const val DIVIDED_WORD = 0.35f
        const val LINE = 0.004f
        const val EVEN_LINES = 0.86f
        const val UGLY = 3f
    }
}

/** Where a long English word can be divided when there is no other way. Approximate: between consonants or before one. */
object Hyphenator {
    private const val SHORTEST = 7
    private const val EDGE = 3
    private val vowels = "aeiouy".toSet()
    private val together = setOf("th", "sh", "ch", "ph", "wh", "ck", "gh", "qu", "ng", "bl", "br", "cl", "cr", "dr", "fl", "fr", "gl", "gr", "pl", "pr", "sl", "sp", "st", "tr", "tw", "sc", "sk", "sm", "sn", "sw")

    fun divide(word: String): List<String> {
        val a = word.indexOfFirst { it.isLetter() }
        val b = word.indexOfLast { it.isLetter() }
        if (a < 0 || b - a + 1 < SHORTEST || (a..b).any { !word[it].isLetter() }) return listOf(word)
        val s = word.lowercase()
        val out = ArrayList<String>()
        var start = 0
        for (i in a + EDGE..b + 1 - EDGE) {
            if (i - max(start, a) < EDGE) continue
            val prev = s[i - 1]
            val here = s[i]
            val nextVowel = i + 1 <= b && s[i + 1] in vowels
            val split =
                when {
                    here in vowels -> false

                    // let-ter, win-dow, but not fa-ther -> fat-her
                    prev !in vowels -> (nextVowel || s.substring(i, min(i + 2, b + 1)) in together) && "$prev$here" !in together

                    // pro-mise, de-tective: a consonant (or a pair that belongs together) starts the next part
                    else -> nextVowel || (s.substring(i, min(i + 2, b + 1)) in together && i + 2 <= b && s[i + 2] in vowels)
                }
            if (split) {
                out += word.substring(start, i)
                start = i
            }
        }
        out += word.substring(start)
        return out
    }
}

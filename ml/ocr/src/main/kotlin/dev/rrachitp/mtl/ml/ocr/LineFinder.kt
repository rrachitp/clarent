package dev.rrachitp.mtl.ml.ocr

import dev.rrachitp.mtl.ml.detect.PixelRect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Lines found for one writing direction, in reading order (vertical: right to left; horizontal: top to bottom). */
data class LineLayout(
    val vertical: Boolean,
    val lines: List<PixelRect>,
)

/** What [LineFinder] sees in a text region. */
data class RegionLayout(
    val vertical: LineLayout,
    val horizontal: LineLayout,
    /** True/false when the shape of the text settles it; null when both ways should be read and compared. */
    val isVertical: Boolean?,
    /** How much the gaps speak for vertical (> 0) or horizontal (< 0) text; settles close calls. */
    val lean: Float,
    /** Light text on a dark background (the lines are inverted before recognition). */
    val lightOnDark: Boolean,
    /** Pixels of dust and splatter among the letters, or null if there is no crowd of it. */
    val specks: BooleanArray? = null,
    /** Sides at which the crop cuts through letters: the text goes on there. */
    val cut: Cut = Cut(),
)

data class Cut(
    val left: Boolean = false,
    val top: Boolean = false,
    val right: Boolean = false,
    val bottom: Boolean = false,
) {
    val any get() = left || top || right || bottom
}

/**
 * Splits a text region into lines without a second neural network (ADR 0010). In a bubble the text is ink on a plain
 * ground, so: threshold (Otsu), drop what is not lettering (the bubble's outline and artwork reaching in from the edge,
 * specks), then look at the empty gaps. Between lines the gap runs the whole length of the text; furigana shows up as
 * narrow lines right beside a wide one and is left out.
 */
object LineFinder {
    /** Furigana is at most this wide compared with the text it belongs to (usually 0.4 to 0.5). */
    private const val RUBY_MAX = 0.62f
    private const val RUBY_MIN = 0.22f

    /** Smaller "letters" than this (px) are texture; the model cannot read them either. */
    private const val MIN_EM = 7

    /** Marks below this share of the letter size count as dots. */
    private const val DOT = 0.2f
    private const val MAX_DOTS = 12

    /** Splatter: compact marks up to this share of the letter size. Strokes of that size are longer than wide, or few. */
    private const val SPECK = 0.45f
    private const val COMPACT = 0.45f

    /** Further than this from every stroke (in letter sizes), a dot is not part of a letter. */
    private const val ALONE = 0.3f
    private const val MIN_SPLATTER = 6

    /** Compared with the typical part of a letter; whole letters are up to about twice as large as their parts. */
    private const val LARGEST_LETTER = 2f

    /** On splattered ground a gap between lines may hold this share of the fullest line's ink. */
    private const val STRAY = 0.09f

    /** Difference between the two directions' gap shares above which the direction is clear. */
    private const val CLEAR = 0.10f

    /**
     * [core] is the detector's text box inside the [region] crop. The crop is a little larger, so letters the box cuts
     * are still whole; ink that lies mostly outside the box and touches the crop's edge belongs to something else.
     */
    fun find(
        region: GrayImage,
        core: PixelRect = PixelRect(0, 0, region.width, region.height),
        /** The crop is as large as it can get, so what its edge cuts is no letter (light text on dark only). */
        complete: Boolean = false,
    ): RegionLayout? {
        val w = region.width
        val h = region.height
        val threshold = region.otsu()
        val lightOnDark = isDark(region, threshold)
        val ink = BooleanArray(w * h) { ((region.data[it].toInt() and 0xFF) <= threshold) != lightOnDark }
        val specks = BooleanArray(ink.size)
        val beyond = ArrayList<Glyph>()
        val glyphs = clean(ink, w, h, core, specks, lightOnDark, complete, beyond)
        if (glyphs.isEmpty()) return null
        val splattered = specks.any { it }

        val columns = IntArray(w)
        val rows = IntArray(h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (ink[y * w + x]) {
                    columns[x]++
                    rows[y]++
                }
            }
        }
        if (splattered) {
            // What is left of the splatter (grown together with letters, or larger) must not close the gaps between lines.
            for (profile in listOf(columns, rows)) {
                val stray = (profile.max() * STRAY).toInt()
                for (i in profile.indices) if (profile[i] <= stray) profile[i] = 0
            }
        }
        val left = columns.indexOfFirst { it > 0 }
        val right = columns.indexOfLast { it > 0 } + 1
        val top = rows.indexOfFirst { it > 0 }
        val bottom = rows.indexOfLast { it > 0 } + 1
        if (left < 0) return null

        val cols = lines(columns, glyphs, vertical = true)
        val lns = lines(rows, glyphs, vertical = false)
        val lean = gap(cols) - gap(lns)
        val margin = 3
        val v = cols.lines.map { rect(it.first - margin, top - margin, it.second + margin, bottom + margin, w, h) }.reversed()
        val z = lns.lines.map { rect(left - margin, it.first - margin, right + margin, it.second + margin, w, h) }
        return RegionLayout(
            LineLayout(true, v),
            LineLayout(false, z),
            direction(lean, cols.lines.size, lns.lines.size, (right - left).toFloat() / (bottom - top)),
            lean,
            lightOnDark,
            specks.takeIf { splattered },
            cut(glyphs + beyond, glyphs, w, h),
        )
    }

    private fun direction(
        lean: Float,
        cols: Int,
        lines: Int,
        aspect: Float,
    ): Boolean? {
        if (cols == 1 && lines > 1) return true
        if (lines == 1 && cols > 1) return false
        if (cols == 1 && lines == 1) return aspect < 0.7f
        return when {
            lean >= CLEAR && aspect < 1.6f -> true
            lean <= -CLEAR && aspect > 0.6f -> false
            else -> null
        }
    }

    /** Lines found along one axis: with a little air for the recogniser ([lines]) and as inked ([ink]). */
    private class Lines(
        val lines: List<Pair<Int, Int>>,
        val ink: List<IntArray>,
    )

    /** The usual gap between lines, in line widths. The median: one comma leaves a hole that means nothing. */
    private fun gap(l: Lines): Float {
        if (l.ink.size < 2) return 0f
        val gaps = l.ink.zipWithNext { a, b -> b[0] - a[1] }.sorted()
        return gaps[gaps.size / 2].toFloat() / l.ink.maxOf { it[1] - it[0] }
    }

    private fun rect(
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        w: Int,
        h: Int,
    ): PixelRect {
        val l = x0.coerceIn(0, w - 1)
        val t = y0.coerceIn(0, h - 1)
        return PixelRect(l, t, x1.coerceIn(l + 1, w) - l, y1.coerceIn(t + 1, h) - t)
    }

    fun isDark(g: GrayImage): Boolean = isDark(g, g.otsu())

    /** Lettering plus its margin is mostly paper, so a mostly dark crop is light text on black. */
    private fun isDark(
        g: GrayImage,
        threshold: Int,
    ): Boolean = g.data.count { (it.toInt() and 0xFF) <= threshold } > g.data.size / 2

    private class Glyph(
        var x0: Int,
        var y0: Int,
        var x1: Int,
        var y1: Int,
        var pixels: Int = 0,
        var insideCore: Int = 0,
    ) {
        val w get() = x1 - x0
        val h get() = y1 - y0
        val size get() = max(w, h)
    }

    /** Connected components that look like lettering; everything else is erased from [ink]. */
    private fun clean(
        ink: BooleanArray,
        w: Int,
        h: Int,
        core: PixelRect,
        specks: BooleanArray,
        lightOnDark: Boolean,
        dropCut: Boolean,
        beyond: MutableList<Glyph>,
    ): List<Glyph> {
        val label = IntArray(ink.size)
        val all = ArrayList<Glyph>()
        val stack = IntArray(ink.size)
        for (start in ink.indices) {
            if (!ink[start] || label[start] != 0) continue
            val g = Glyph(w, h, 0, 0)
            all += g
            val id = all.size
            var sp = 0
            stack[sp++] = start
            label[start] = id
            while (sp > 0) {
                val p = stack[--sp]
                val x = p % w
                val y = p / w
                g.x0 = min(g.x0, x)
                g.y0 = min(g.y0, y)
                g.x1 = max(g.x1, x + 1)
                g.y1 = max(g.y1, y + 1)
                g.pixels++
                if (x >= core.x && x < core.right && y >= core.y && y < core.bottom) g.insideCore++
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) {
                    for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                        val n = ny * w + nx
                        if (ink[n] && label[n] == 0) {
                            label[n] = id
                            stack[sp++] = n
                        }
                    }
                }
            }
        }
        val keep = BooleanArray(all.size + 1)
        val kept = ArrayList<Glyph>()
        val likely =
            all.withIndex().filter { (_, g) ->
                val touches = touches(g, w, h)
                val outside = g.insideCore < g.pixels / 2
                // Outlines and panel borders: long, and mostly empty inside their own box.
                val outline = (g.w > w * 0.8f || g.h > h * 0.8f) && g.pixels < g.w.toLong() * g.h * 0.12f
                g.size > 2 && !(touches && (outside || outline)) && !(outline && all.size > 1)
            }
        // What lies beyond the torn edge of a bubble reaches in from the crop's edge, and is larger than any letter.
        val whole = likely.map { it.value }.filterNot { touches(it, w, h) }
        val letter = if (whole.isEmpty()) Int.MAX_VALUE else weightedSize(whole)
        val candidates = if (letter < MIN_EM) likely else likely.filterNot { (_, g) -> lightOnDark && touches(g, w, h) && (dropCut || g.size > letter * LARGEST_LETTER) }
        if (candidates.isEmpty()) {
            ink.fill(false)
            return kept
        }
        // Outside the detector's box and cut by the crop: an outline, or the next line of the text ([cut] tells).
        beyond += all.filter { touches(it, w, h) && it.insideCore < it.pixels / 2 && it.size >= letter * SPECK && it.size <= letter * 1.6f }
        // Letter size from the ink, not the count: a patch of screentone has far more dots than the text has strokes.
        val em = weightedSize(candidates.map { it.value })
        if (em < MIN_EM) {
            ink.fill(false)
            return kept
        }
        // A few dots are punctuation ("……", "!"); a crowd of them is screentone.
        val dots = candidates.count { it.value.size < em * DOT }
        val screentone = dots > max(MAX_DOTS, 2 * (candidates.size - dots))
        // Splatter comes in all sizes, so its larger drops look like small strokes: they are told by their form and by lying alone.
        val (round, strokes) = candidates.partition { (_, g) -> g.size < em * SPECK && g.pixels >= g.w * g.h * COMPACT && max(g.w, g.h) <= 2 * min(g.w, g.h) }
        val loose = round.filter { (_, d) -> strokes.none { (_, g) -> distance(d, g) < em * ALONE } }
        val crowd = round.size > max(MAX_DOTS, strokes.size)
        val drops = (
            if (crowd) {
                round
            } else if (isScattered(loose.map { it.value }, em)) {
                loose
            } else {
                emptyList()
            }
            ).map { it.index }.toSet()
        if (drops.isNotEmpty()) for (p in ink.indices) specks[p] = ink[p] && (label[p] - 1 in drops || all[label[p] - 1].size < em * 0.07f)
        for ((i, g) in candidates) {
            if (g.size < em * 0.07f || (screentone && g.size < em * DOT) || i in drops) continue
            keep[i + 1] = true
            kept += g
        }
        for (p in ink.indices) ink[p] = ink[p] && keep[label[p]]
        return kept
    }

    /** A side cuts the text if it cuts a letter inside the detector's box, or several parts as large as letters next to it. */
    private fun cut(
        all: List<Glyph>,
        kept: List<Glyph>,
        w: Int,
        h: Int,
    ): Cut {
        fun side(at: (Glyph) -> Boolean) = kept.any(at) || all.count(at) >= 2
        return Cut(side { it.x0 == 0 }, side { it.y0 == 0 }, side { it.x1 == w }, side { it.y1 == h })
    }

    private fun touches(
        g: Glyph,
        w: Int,
        h: Int,
    ) = g.x0 == 0 || g.y0 == 0 || g.x1 == w || g.y1 == h

    /** Dots all over the place, not the ones of "……", which stand in a row. */
    private fun isScattered(
        dots: List<Glyph>,
        em: Int,
    ): Boolean {
        if (dots.size < MIN_SPLATTER) return false

        fun inRow(at: (Glyph) -> Int) = dots.maxOf { d -> dots.count { abs(at(it) - at(d)) <= em / 4 } }
        return max(inRow { it.x0 + it.x1 }, inRow { it.y0 + it.y1 }) <= dots.size * 0.6f
    }

    private fun distance(
        a: Glyph,
        b: Glyph,
    ) = max(max(a.x0 - b.x1, b.x0 - a.x1), max(a.y0 - b.y1, b.y0 - a.y1))

    /** The component size that half of the ink belongs to. */
    private fun weightedSize(glyphs: List<Glyph>): Int {
        val half = glyphs.sumOf { it.pixels.toLong() } / 2
        var sum = 0L
        for (g in glyphs.sortedBy { it.size }) {
            sum += g.pixels
            if (sum >= half) return g.size
        }
        return 0
    }

    /** Runs of ink across the lines, tidied up, without furigana, in ascending position. */
    private fun lines(
        profile: IntArray,
        glyphs: List<Glyph>,
        vertical: Boolean,
    ): Lines {
        val raw = ArrayList<IntArray>()
        var start = -1
        for (i in 0..profile.size) {
            val on = i < profile.size && profile[i] > 0
            if (on && start < 0) start = i
            if (!on && start >= 0) {
                raw += intArrayOf(start, i)
                start = -1
            }
        }
        val main = raw.maxOf { it[1] - it[0] }
        // A character made of separate strokes can leave a hairline gap: join runs that together are one line wide.
        val joined = ArrayList<IntArray>()
        for (r in raw) {
            val last = joined.lastOrNull()
            if (last != null && r[1] - last[0] <= main * 1.12f && r[0] - last[1] <= main * 0.2f) last[1] = r[1] else joined += r
        }
        if (joined.size == 1) return Lines(listOf(joined[0][0] to joined[0][1]), joined)

        val kept =
            joined.filterIndexed { i, r ->
                val size = r[1] - r[0]
                // Leftover screentone away from the text ("……" on a line of its own keeps the line spacing).
                if (size < main * DOT) {
                    val before = joined.getOrNull(i - 1)?.let { r[0] - it[1] } ?: Int.MAX_VALUE
                    val after = joined.getOrNull(i + 1)?.let { it[0] - r[1] } ?: Int.MAX_VALUE
                    val nearText = (before < main && joined[i - 1].let { it[1] - it[0] } > main * RUBY_MAX) || (after < main && joined[i + 1].let { it[1] - it[0] } > main * RUBY_MAX)
                    if (!nearText) return@filterIndexed false
                    // One or two dots beside the text are a star or dust; "…" has three.
                    if (glyphs.count { g -> if (vertical) g.x0 >= r[0] && g.x1 <= r[1] else g.y0 >= r[0] && g.y1 <= r[1] } < 3 && glyphs.none { g -> g.size > main * DOT && (if (vertical) g.x0 >= r[0] && g.x1 <= r[1] else g.y0 >= r[0] && g.y1 <= r[1]) }) return@filterIndexed false
                }
                if (size > main * RUBY_MAX || size < main * RUBY_MIN) return@filterIndexed true
                // Vertical text has its furigana to the right of the line, horizontal text above it.
                val base = joined.getOrNull(if (vertical) i - 1 else i + 1) ?: return@filterIndexed true
                val gap = if (vertical) r[0] - base[1] else base[0] - r[1]
                val isWide = base[1] - base[0] > main * RUBY_MAX
                val small =
                    glyphs
                        .filter { g -> if (vertical) g.x0 >= r[0] && g.x1 <= r[1] else g.y0 >= r[0] && g.y1 <= r[1] }
                        .all { it.size <= main * RUBY_MAX }
                // In a blurred scan furigana run together, so right beside the line their length no longer matters.
                !(isWide && (gap <= main * 0.2f || (gap <= main * 0.45f && small)))
            }
        // Thin lines ("……", "一") keep the full line height, or they would be blown up to a different character.
        val lines = kept.mapIndexed { i, r ->
            val missing = main - (r[1] - r[0])
            if (missing <= main * 0.3f) return@mapIndexed r[0] to r[1]
            val lo = kept.getOrNull(i - 1)?.get(1) ?: 0
            val hi = kept.getOrNull(i + 1)?.get(0) ?: profile.size
            max(lo, r[0] - missing / 2) to min(hi, r[1] + missing / 2)
        }
        return Lines(lines, kept)
    }
}

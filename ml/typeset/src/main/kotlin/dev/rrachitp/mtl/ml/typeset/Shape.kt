package dev.rrachitp.mtl.ml.typeset

import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.PixelRect
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The room for a text, as the free stretch from left to right in rows of [step] page pixels from [top] on. A row without room has
 * right <= left.
 */
class Shape(
    val top: Float,
    val step: Float,
    val lefts: FloatArray,
    val rights: FloatArray,
) {
    init {
        require(lefts.size == rights.size && lefts.isNotEmpty() && step > 0f)
    }

    val rows: Int get() = lefts.size
    val bottom: Float get() = top + rows * step

    private fun open(i: Int) = rights[i] > lefts[i]

    /** Middle of the free area, which for a bubble with a tail is not the middle of its box. */
    val centerX: Float
    val centerY: Float
    val area: Float

    init {
        var a = 0.0
        var x = 0.0
        var y = 0.0
        for (i in 0 until rows) {
            if (!open(i)) continue
            val w = (rights[i] - lefts[i]).toDouble()
            a += w
            x += w * (lefts[i] + rights[i]) / 2
            y += w * (top + (i + 0.5) * step)
        }
        area = (a * step).toFloat()
        centerX = if (a > 0) (x / a).toFloat() else (lefts[0] + rights[0]) / 2
        centerY = if (a > 0) (y / a).toFloat() else (top + rows * step / 2)
    }

    /** Free on both sides of [axis] at every height from [y0] to [y1]: half the width a centred line may have, or 0. */
    fun halfWidth(
        axis: Float,
        y0: Float,
        y1: Float,
    ): Float {
        if (y0 < top - EPS || y1 > bottom + EPS) return 0f
        val a = ((y0 - top) / step).toInt().coerceIn(0, rows - 1)
        val b = ((y1 - top - EPS) / step).toInt().coerceIn(a, rows - 1)
        var half = Float.MAX_VALUE
        for (i in a..b) half = min(half, min(axis - lefts[i], rights[i] - axis))
        return max(0f, half)
    }

    companion object {
        private const val EPS = 0.01f
        private const val ROWS = 120

        fun rectangle(b: Box): Shape = of(b) { b.left to b.right }

        /** Rounder than a rectangle, fuller than an ellipse: what most speech bubbles look like. */
        fun bubble(
            b: Box,
            exponent: Float = 2.3f,
        ): Shape = of(b) { y ->
            val t = abs(y - b.centerY) / (b.height / 2)
            val half = b.width / 2 * (1 - min(1f, t).pow(exponent)).pow(1 / exponent)
            b.centerX - half to b.centerX + half
        }

        private fun of(
            b: Box,
            row: (Float) -> Pair<Float, Float>,
        ): Shape {
            val step = max(1f, b.height / ROWS)
            val n = max(1, (b.height / step).toInt())
            val lefts = FloatArray(n)
            val rights = FloatArray(n)
            for (i in 0 until n) {
                // The narrower end of the row counts.
                val (l0, r0) = row(b.top + i * step)
                val (l1, r1) = row(b.top + (i + 1) * step)
                lefts[i] = max(l0, l1)
                rights[i] = min(r0, r1)
            }
            return Shape(b.top, step, lefts, rights)
        }
    }

    fun inset(margin: Float): Shape {
        val cut = (margin / step).toInt()
        val a = (0 until rows).firstOrNull(::open) ?: return this
        val b = (0 until rows).last(::open)
        val l = FloatArray(rows) { lefts[it] + margin }
        val r = FloatArray(rows) { if (it in a + cut..b - cut) rights[it] - margin else l[it] }
        return Shape(top, step, l, r)
    }
}

/**
 * Finds the free room in a bubble from the page itself (its text already removed): the ground around the text, grown until it
 * meets an outline. Tails, neighbouring texts and drawings that reach into the bubble are left out.
 */
object ShapeFinder {
    /** Cells along the longer side: fine enough for a tail, few enough to be instant. */
    private const val CELLS = 220
    private const val TOLERANCE = 46

    /**
     * [argb] shows [rect] of the page. Returns null when the ground is not plain enough to tell (screentone, artwork); the caller
     * then uses [Shape.bubble].
     */
    fun find(
        argb: IntArray,
        rect: PixelRect,
        bubble: Box,
        text: Box,
        others: List<Box> = emptyList(),
        /** What limits the text where the ground has no edge. */
        open: Shape = Shape.bubble(bubble),
    ): Shape? {
        require(argb.size == rect.width * rect.height) { "${argb.size} pixels for $rect" }
        val k = max(1, max(rect.width, rect.height) / CELLS)
        val w = rect.width / k
        val h = rect.height / k
        if (w < 4 || h < 4) return null

        fun lum(i: Int): Int = argb[i].let { ((it shr 16 and 0xFF) * 77 + (it shr 8 and 0xFF) * 150 + (it and 0xFF) * 29) shr 8 }

        fun cellX(x: Float) = ((x - rect.x) / k).toInt()

        fun cellY(y: Float) = ((y - rect.y) / k).toInt()
        val tx = max(0, cellX(text.left))..min(w - 1, cellX(text.right))
        val ty = max(0, cellY(text.top))..min(h - 1, cellY(text.bottom))
        if (tx.isEmpty() || ty.isEmpty()) return null
        val histogram = IntArray(256)
        for (y in ty) for (x in tx) histogram[lum(y * k * rect.width + x * k)]++
        val ground = median(histogram)

        // A cell is free if all of its pixels are ground: a thin outline must not slip between the samples.
        val free = BooleanArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var ok = true
                var yy = y * k
                while (ok && yy < (y + 1) * k) {
                    val from = yy * rect.width + x * k
                    for (i in from until from + k) if (abs(lum(i) - ground) > TOLERANCE) ok = false
                    yy++
                }
                free[y * w + x] = ok
            }
        }
        fillSpecks(free, w, h)
        // Texts that share a bubble share its room: every place belongs to the nearest one.
        if (others.isNotEmpty()) {
            for (y in 0 until h) {
                for (x in 0 until w) {
                    if (!free[y * w + x]) continue
                    val px = rect.x + (x + 0.5f) * k
                    val py = rect.y + (y + 0.5f) * k
                    val own = distance(text, px, py)
                    if (others.any { distance(it, px, py) <= own + k }) free[y * w + x] = false
                }
            }
        }

        val inside = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        for (y in ty) {
            for (x in tx) {
                val i = y * w + x
                if (free[i] && !inside[i]) {
                    inside[i] = true
                    queue[tail++] = i
                }
            }
        }
        if (tail < tx.count() * ty.count() * MIN_FREE_TEXT) return null
        var touchesEdge = false
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            if (x == 0 || y == 0 || x == w - 1 || y == h - 1) touchesEdge = true
            if (x > 0) {
                (i - 1).let {
                    if (free[it] && !inside[it]) {
                        inside[it] = true
                        queue[tail++] = it
                    }
                }
            }
            if (x < w - 1) {
                (i + 1).let {
                    if (free[it] && !inside[it]) {
                        inside[it] = true
                        queue[tail++] = it
                    }
                }
            }
            if (y > 0) {
                (i - w).let {
                    if (free[it] && !inside[it]) {
                        inside[it] = true
                        queue[tail++] = it
                    }
                }
            }
            if (y < h - 1) {
                (i + w).let {
                    if (free[it] && !inside[it]) {
                        inside[it] = true
                        queue[tail++] = it
                    }
                }
            }
        }
        val shape = rows(inside, w, h, k, rect, text) ?: return null
        // The ground runs out of the bubble (an open or broken outline): [open] is the limit then.
        val limited = if (touchesEdge) within(shape, open) else shape
        return limited.takeIf { it.area >= bubble.area * MIN_COVERAGE }
    }

    private fun distance(
        b: Box,
        x: Float,
        y: Float,
    ): Float = hypot(max(0f, max(b.left - x, x - b.right)), max(0f, max(b.top - y, y - b.bottom)))

    /** Single dark cells (dust, a leftover dot of a letter) do not split a bubble. */
    private fun fillSpecks(
        free: BooleanArray,
        w: Int,
        h: Int,
    ) {
        val before = free.copyOf()
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                if (before[i]) continue
                var n = 0
                for (dy in -1..1) for (dx in -1..1) if (before[i + dy * w + dx]) n++
                if (n >= 7) free[i] = true
            }
        }
    }

    /** The free stretch of each row that holds the text's middle, or else the widest one. */
    private fun rows(
        inside: BooleanArray,
        w: Int,
        h: Int,
        k: Int,
        rect: PixelRect,
        text: Box,
    ): Shape? {
        val lefts = FloatArray(h)
        val rights = FloatArray(h)
        val axis = ((text.centerX - rect.x) / k).toInt()
        for (y in 0 until h) {
            var best = 0
            var bestFrom = 0
            var x = 0
            while (x < w) {
                if (!inside[y * w + x]) {
                    x++
                    continue
                }
                val from = x
                while (x < w && inside[y * w + x]) x++
                val holdsAxis = axis in from until x
                if (holdsAxis || x - from > best) {
                    best = x - from
                    bestFrom = from
                    if (holdsAxis) break
                }
            }
            lefts[y] = (rect.x + bestFrom * k).toFloat()
            rights[y] = (rect.x + (bestFrom + best) * k).toFloat()
        }
        // Tails and slivers: rows much narrower than the bubble at the top and the bottom.
        val widest = (0 until h).maxOf { rights[it] - lefts[it] }
        if (widest <= 0f) return null
        val limit = widest * TAIL
        val a = (0 until h).first { rights[it] - lefts[it] >= limit }
        val b = (0 until h).last { rights[it] - lefts[it] >= limit }
        return Shape((rect.y + a * k).toFloat(), k.toFloat(), lefts.copyOfRange(a, b + 1), rights.copyOfRange(a, b + 1))
    }

    private fun within(
        s: Shape,
        limit: Shape,
    ): Shape {
        val l = s.lefts.copyOf()
        val r = s.rights.copyOf()
        for (i in 0 until s.rows) {
            val y = s.top + (i + 0.5f) * s.step
            val j = ((y - limit.top) / limit.step).toInt()
            if (y < limit.top || j >= limit.rows) {
                r[i] = l[i]
            } else {
                l[i] = max(l[i], limit.lefts[j])
                r[i] = min(r[i], limit.rights[j])
            }
        }
        return Shape(s.top, s.step, l, r)
    }

    private fun median(histogram: IntArray): Int {
        val half = histogram.sum() / 2
        var n = 0
        for (i in histogram.indices) {
            n += histogram[i]
            if (n > half) return i
        }
        return 255
    }

    private const val MIN_FREE_TEXT = 0.6
    private const val MIN_COVERAGE = 0.4f
    private const val TAIL = 0.3f
}

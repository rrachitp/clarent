package dev.rrachitp.mtl.ml.inpaint

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Repaints a drawing that repeats nowhere, without a model (ADR 0017): from the rim inwards, small squares are copied from the
 * place nearby that agrees best with what is already there. Where lines run into the hole comes first, so they are continued.
 * Everything painted is a copy of real strokes: it can be wrong, but it is as sharp as the drawing around it.
 */
internal object PatchFill {
    /** Squares of 2 * HALF + 1 pixels, looked for this far away. */
    private const val HALF = 5
    private const val REACH = 56

    /** With fewer squares to choose from than this there is nothing to copy. */
    private const val MIN_SOURCES = 400

    /** Per pixel of distance, on the average squared difference: of two equally good places the nearer one. */
    private const val DISTANCE = 1.5

    /** Fills [hole] in [out]; false (and [out] unchanged) if there is too little to copy from. [unusable] is never copied from. */
    fun fill(
        out: IntArray,
        hole: Mask,
        /** Not known yet: this hole and the others. */
        unknown: Mask,
        unusable: Mask,
    ): Boolean {
        val w = hole.width
        val h = hole.height
        val source = sources(unusable)
        val holeAt = bounds(hole) ?: return true
        val sources = (holeAt.y0 - REACH until holeAt.y1 + REACH).sumOf { y -> (holeAt.x0 - REACH until holeAt.x1 + REACH).count { x -> x in 0 until w && y in 0 until h && source[y * w + x] } }
        if (sources < MIN_SOURCES) return false
        val light = IntArray(out.size) { light(out[it]) }
        val known = BooleanArray(out.size) { !unknown.on[it] }
        val left = hole.on.copyOf()
        // How far a pixel can be trusted: what was drawn counts fully, what was copied less and less towards the middle.
        val trust = FloatArray(out.size) { if (known[it]) 1f else 0f }
        val priority = FloatArray(out.size) { -1f }

        fun isRim(i: Int): Boolean {
            val x = i % w
            val y = i / w
            return left[i] && ((x > 0 && known[i - 1]) || (x < w - 1 && known[i + 1]) || (y > 0 && known[i - w]) || (y < h - 1 && known[i + w]))
        }

        fun rate(i: Int) {
            priority[i] = if (isRim(i)) priority(i % w, i / w, w, h, light, known, trust) else -1f
        }
        for (y in holeAt.y0 until holeAt.y1) for (x in holeAt.x0 until holeAt.x1) rate(y * w + x)
        while (true) {
            var at = -1
            for (y in holeAt.y0 until holeAt.y1) for (x in holeAt.x0 until holeAt.x1) if (priority[y * w + x] >= 0 && (at < 0 || priority[y * w + x] > priority[at])) at = y * w + x
            if (at < 0) break
            val x = at % w
            val y = at / w
            val from = best(x, y, w, h, light, known, source)
            if (from < 0) return false
            val t = priorityTrust(x, y, w, h, trust)
            for (dy in max(-HALF, -y)..min(HALF, h - 1 - y)) {
                for (dx in max(-HALF, -x)..min(HALF, w - 1 - x)) {
                    val i = at + dy * w + dx
                    if (!left[i]) continue
                    out[i] = out[from + dy * w + dx]
                    light[i] = light[from + dy * w + dx]
                    known[i] = true
                    left[i] = false
                    trust[i] = t
                }
            }
            for (ny in max(holeAt.y0, y - 2 * HALF - 1) until min(holeAt.y1, y + 2 * HALF + 2)) for (nx in max(holeAt.x0, x - 2 * HALF - 1) until min(holeAt.x1, x + 2 * HALF + 2)) rate(ny * w + nx)
        }
        return true
    }

    /** Centres of squares that lie on the page and touch nothing unusable. */
    private fun sources(unusable: Mask): BooleanArray {
        val w = unusable.width
        val h = unusable.height
        val sum = IntArray((w + 1) * (h + 1))
        for (y in 0 until h) for (x in 0 until w) sum[(y + 1) * (w + 1) + x + 1] = sum[(y + 1) * (w + 1) + x] + sum[y * (w + 1) + x + 1] - sum[y * (w + 1) + x] + if (unusable.on[y * w + x]) 1 else 0
        return BooleanArray(w * h) {
            val x = it % w
            val y = it / w
            if (x < HALF || y < HALF || x >= w - HALF || y >= h - HALF) return@BooleanArray false
            val x0 = x - HALF
            val x1 = x + HALF + 1
            val y0 = (y - HALF) * (w + 1)
            val y1 = (y + HALF + 1) * (w + 1)
            sum[y1 + x1] - sum[y1 + x0] - sum[y0 + x1] + sum[y0 + x0] == 0
        }
    }

    private fun priorityTrust(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        trust: FloatArray,
    ): Float {
        var sum = 0f
        for (py in max(0, y - HALF)..min(h - 1, y + HALF)) for (px in max(0, x - HALF)..min(w - 1, x + HALF)) sum += trust[py * w + px]
        return sum / ((2 * HALF + 1) * (2 * HALF + 1))
    }

    /** Trust times the strongest edge that is cut off here: known pixels beside each other along the rim that differ. */
    private fun priority(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        light: IntArray,
        known: BooleanArray,
        trust: FloatArray,
    ): Float {
        // The rim's direction from which neighbours are known.
        var nx = 0
        var ny = 0
        for (dy in -1..1) {
            for (dx in -1..1) {
                val px = x + dx
                val py = y + dy
                if (px in 0 until w && py in 0 until h && known[py * w + px]) {
                    nx += dx
                    ny += dy
                }
            }
        }
        var edge = 0f
        val long = max(1f, kotlin.math.sqrt((nx * nx + ny * ny).toFloat()))
        for (py in max(0, y - 3)..min(h - 2, y + 3)) {
            for (px in max(0, x - 3)..min(w - 2, x + 3)) {
                val i = py * w + px
                if (!known[i] || !known[i + 1] || !known[i + w]) continue
                val gx = light[i + 1] - light[i]
                val gy = light[i + w] - light[i]
                // An edge crosses the rim if the shade changes along the rim.
                edge = max(edge, abs(-ny * gx + nx * gy) / long)
            }
        }
        return priorityTrust(x, y, w, h, trust) * (edge + 12f)
    }

    /** The usable square within reach that differs least from what is known around ([x], [y]). */
    private fun best(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        light: IntArray,
        known: BooleanArray,
        source: BooleanArray,
    ): Int {
        val offsets = IntArray((2 * HALF + 1) * (2 * HALF + 1))
        val values = IntArray(offsets.size)
        var n = 0
        // Pixels far apart first: a bad square is given up after a few.
        for (k in offsets.indices) {
            val j = k * 37 % offsets.size
            val dx = j % (2 * HALF + 1) - HALF
            val dy = j / (2 * HALF + 1) - HALF
            if (x + dx !in 0 until w || y + dy !in 0 until h || !known[(y + dy) * w + x + dx]) continue
            offsets[n] = dy * w + dx
            values[n++] = light[(y + dy) * w + x + dx]
        }
        var reach = REACH
        while (true) {
            var found = -1
            var least = Float.MAX_VALUE
            for (sy in max(HALF, y - reach)..min(h - 1 - HALF, y + reach)) {
                for (sx in max(HALF, x - reach)..min(w - 1 - HALF, x + reach)) {
                    val s = sy * w + sx
                    if (!source[s]) continue
                    var sum = (n * DISTANCE * max(abs(sx - x), abs(sy - y))).toFloat()
                    for (k in 0 until n) {
                        val d = light[s + offsets[k]] - values[k]
                        sum += d * d
                        if (sum >= least) break
                    }
                    if (sum < least) {
                        least = sum
                        found = s
                    }
                }
            }
            if (found >= 0 || reach > max(w, h)) return found
            reach *= 2
        }
    }

    private class Bounds(
        val x0: Int,
        val y0: Int,
        val x1: Int,
        val y1: Int,
    )

    private fun bounds(m: Mask): Bounds? {
        var x0 = m.width
        var y0 = m.height
        var x1 = 0
        var y1 = 0
        for (i in m.on.indices) {
            if (!m.on[i]) continue
            x0 = min(x0, i % m.width)
            x1 = max(x1, i % m.width + 1)
            y0 = min(y0, i / m.width)
            y1 = max(y1, i / m.width + 1)
        }
        return if (x1 == 0) null else Bounds(x0, y0, x1, y1)
    }

    private fun light(c: Int) = (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
}

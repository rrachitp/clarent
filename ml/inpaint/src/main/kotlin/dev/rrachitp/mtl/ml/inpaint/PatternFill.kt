package dev.rrachitp.mtl.ml.inpaint

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Repaints artwork without a model (the "Fast" setting). Manga artwork is full of repetition: screentone, hatching,
 * straight lines. For every connected hole the offset is searched at which the page, laid over itself, agrees best with
 * the rim of the hole, and the hole is filled from there. Soft shades, and places where nothing agrees, get a smooth transition.
 */
internal object PatternFill {
    /** How far to look for the same pattern, in pixels. */
    const val REACH = 48
    private const val RIM = 7
    private const val SAMPLES = 300
    private const val RELAX_ROUNDS = 30

    /** An offset that leaves less than this share of the rim's contrast unexplained may be a true repeat. */
    private const val REPEATS = 0.12

    /** Rim pixels that differ by this much (of 765) belong to something else, such as a line crossing the pattern. */
    private const val FOREIGN = 240
    private const val MAX_FOREIGN = 0.005

    /** Average step between pixels two apart (of 765) below which the artwork is a soft shade, not a pattern. */
    private const val SOFT = 18

    class Filled(
        val argb: IntArray,
        /** Holes a true repeat was found for, and all of whose pixels were copied from it. */
        val certain: Mask,
    )

    fun fill(
        argb: IntArray,
        mask: Mask,
    ): Filled {
        val out = smooth(argb, mask)
        val certain = Mask(mask.width, mask.height)
        val w = mask.width
        val h = mask.height
        val holes = Parts(mask.dilate(2))
        for (k in 1..holes.parts.size) {
            val p = holes.parts[k - 1]
            val hole = Mask(w, h, BooleanArray(w * h) { mask.on[it] && holes.label[it] == k })
            val rim = rim(hole, mask, p)
            if (rim.size < 20 || isSoft(argb, mask, rim)) continue
            val (dx, dy, repeats) = offset(argb, mask, rim) ?: continue
            var copied = 0
            // The found offset first, then its multiples for the parts whose source lies in a hole itself.
            for (y in p.y0 until p.y1) {
                for (x in p.x0 until p.x1) {
                    if (!hole.on[y * w + x]) continue
                    for (m in MULTIPLES) {
                        if (abs(m) * max(abs(dx), abs(dy)) > FURTHEST) break
                        val sx = x + m * dx
                        val sy = y + m * dy
                        if (sx !in 0 until w || sy !in 0 until h || mask.on[sy * w + sx]) continue
                        out[y * w + x] = argb[sy * w + sx]
                        copied++
                        break
                    }
                }
            }
            if (repeats && copied == hole.on.count { it }) for (i in hole.on.indices) if (hole.on[i]) certain.on[i] = true
        }
        return Filled(out, certain)
    }

    /** Repeats of the offset, nearest first; none further than [FURTHEST] pixels. */
    private val MULTIPLES = (1..16).flatMap { listOf(it, -it) }.toIntArray()
    private const val FURTHEST = 2 * REACH

    /** Known pixels around the hole; at most [SAMPLES], the same ones every time. */
    private fun rim(
        hole: Mask,
        mask: Mask,
        p: Parts.Part,
    ): IntArray {
        val grown = hole.dilate(RIM)
        val all = ArrayList<Int>()
        for (y in max(0, p.y0 - RIM) until min(mask.height, p.y1 + RIM)) {
            for (x in max(0, p.x0 - RIM) until min(mask.width, p.x1 + RIM)) {
                val i = y * mask.width + x
                if (grown.on[i] && !mask.on[i]) all += i
            }
        }
        return if (all.size <= SAMPLES) all.toIntArray() else all.shuffled(Random(9)).take(SAMPLES).toIntArray()
    }

    private data class Offset(
        val dx: Int,
        val dy: Int,
        val repeats: Boolean,
    )

    private fun offset(
        argb: IntArray,
        mask: Mask,
        rim: IntArray,
    ): Offset? {
        val w = mask.width
        val h = mask.height
        // How different the rim is from its own average: an offset must do clearly better than one flat colour.
        val mean = IntArray(3) { k -> rim.sumOf { (argb[it] shr (16 - 8 * k)) and 0xFF } / rim.size }
        val flat = rim.sumOf { difference(argb[it], (mean[0] shl 16) or (mean[1] shl 8) or mean[2]) }.toDouble() / rim.size
        var best = 0.55 * flat + 9
        var found: Offset? = null
        for (dy in -REACH..REACH) {
            for (dx in -REACH..REACH) {
                val far = abs(dx) + abs(dy)
                if (far < 6) continue
                var sum = 0
                var n = 0
                for ((seen, i) in rim.withIndex()) {
                    val x = i % w + dx
                    val y = i / w + dy
                    if (x in 0 until w && y in 0 until h && !mask.on[y * w + x]) {
                        sum += difference(argb[i], argb[y * w + x])
                        n++
                    }
                    if (seen == 60 && n > 20 && sum > n * best * 1.6) break
                }
                if (n < rim.size * 0.7) continue
                val e = sum.toDouble() / n + 0.06 * far
                if (e < best) {
                    best = e
                    found = Offset(dx, dy, false)
                }
            }
        }
        return found?.let { it.copy(repeats = repeats(argb, mask, rim, it, REPEATS * flat)) }
    }

    /**
     * A true repeat: the rim agrees almost everywhere at the offset, nothing foreign crosses it, and it does not agree at
     * half the offset. If it does, the artwork is merely smooth, or lines run along the offset (speed lines).
     */
    private fun repeats(
        argb: IntArray,
        mask: Mask,
        rim: IntArray,
        o: Offset,
        limit: Double,
    ): Boolean {
        val at = differences(argb, mask, rim, o.dx, o.dy)
        if (at.isEmpty() || at.average() >= limit || at.count { it > FOREIGN } > at.size * MAX_FOREIGN) return false
        val half = differences(argb, mask, rim, o.dx / 2, o.dy / 2)
        return half.isNotEmpty() && half.average() > 3 * limit
    }

    private fun differences(
        argb: IntArray,
        mask: Mask,
        rim: IntArray,
        dx: Int,
        dy: Int,
    ): List<Int> = rim.toList().mapNotNull { i ->
        val x = i % mask.width + dx
        val y = i / mask.width + dy
        if (x in 0 until mask.width && y in 0 until mask.height && !mask.on[y * mask.width + x]) difference(argb[i], argb[y * mask.width + x]) else null
    }

    /** Sky, skin, a painted glow: nothing to copy, and copying would leave jagged seams. */
    private fun isSoft(
        argb: IntArray,
        mask: Mask,
        rim: IntArray,
    ): Boolean {
        val steps = differences(argb, mask, rim, 2, 0) + differences(argb, mask, rim, 0, 2)
        return steps.isNotEmpty() && steps.average() < SOFT
    }

    private fun difference(
        a: Int,
        b: Int,
    ) = abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) + abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) + abs((a and 0xFF) - (b and 0xFF))

    /** A smooth transition from the colours around each hole: averages over ever larger blocks, then relaxation. */
    fun smooth(
        argb: IntArray,
        mask: Mask,
    ): IntArray {
        val w = mask.width
        val h = mask.height
        val out = argb.copyOf()
        val holes = mask.on.indices.filter { mask.on[it] }.toIntArray()
        if (holes.isEmpty()) return out
        val planes = Array(3) { k -> spread(FloatArray(w * h) { ((argb[it] shr (16 - 8 * k)) and 0xFF).toFloat() }, BooleanArray(w * h) { !mask.on[it] }, w, h) }
        for (v in planes) {
            repeat(RELAX_ROUNDS) {
                for (i in holes) {
                    val x = i % w
                    val y = i / w
                    v[i] = (v[if (x > 0) i - 1 else i] + v[if (x < w - 1) i + 1 else i] + v[if (y > 0) i - w else i] + v[if (y < h - 1) i + w else i]) / 4
                }
            }
        }
        for (i in holes) out[i] = (0xFF shl 24) or (byte(planes[0][i]) shl 16) or (byte(planes[1][i]) shl 8) or byte(planes[2][i])
        return out
    }

    private fun byte(v: Float) = (v + 0.5f).toInt().coerceIn(0, 255)

    /** Unknown values from the average of the known ones in their 2 x 2 block, recursively. */
    private fun spread(
        v: FloatArray,
        known: BooleanArray,
        w: Int,
        h: Int,
    ): FloatArray {
        if (known.all { it } || w * h <= 1) return v
        val w2 = (w + 1) / 2
        val h2 = (h + 1) / 2
        val sum = FloatArray(w2 * h2)
        val n = IntArray(w2 * h2)
        for (i in v.indices) {
            if (!known[i]) continue
            val j = i / w / 2 * w2 + i % w / 2
            sum[j] += v[i]
            n[j]++
        }
        val coarse = spread(FloatArray(sum.size) { if (n[it] > 0) sum[it] / n[it] else 0f }, BooleanArray(sum.size) { n[it] > 0 }, w2, h2)
        return FloatArray(v.size) { i ->
            if (known[i]) return@FloatArray v[i]
            // Between the centres of the four nearest blocks.
            val fx = (i % w - 0.5f) / 2
            val fy = (i / w - 0.5f) / 2
            val x0 = fx.toInt().coerceIn(0, w2 - 1)
            val y0 = fy.toInt().coerceIn(0, h2 - 1)
            val x1 = min(w2 - 1, x0 + 1)
            val y1 = min(h2 - 1, y0 + 1)
            val ax = (fx - x0).coerceIn(0f, 1f)
            val ay = (fy - y0).coerceIn(0f, 1f)
            (coarse[y0 * w2 + x0] * (1 - ax) + coarse[y0 * w2 + x1] * ax) * (1 - ay) + (coarse[y1 * w2 + x0] * (1 - ax) + coarse[y1 * w2 + x1] * ax) * ay
        }
    }
}

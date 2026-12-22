package dev.rrachitp.mtl.ml.inpaint

import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.ocr.GrayImage
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Where a text's letters are, and whether the ground behind them is plain. */
internal class Lettering(
    val rect: PixelRect,
    /** Pixels to repaint, in [rect]. */
    val mask: Mask,
    /** The ground's colour if it is plain or evenly shaded; null for artwork. */
    val ground: Ground?,
)

/** A colour that changes evenly over the region: `c0 + cx * x + cy * y` for red, green and blue. */
internal class Ground(
    private val c: Array<DoubleArray>,
    private val width: Int,
    private val height: Int,
) {
    fun at(
        channel: Int,
        x: Int,
        y: Int,
    ): Double = c[channel][0] + c[channel][1] * (x.toDouble() / width - 0.5) + c[channel][2] * (y.toDouble() / height - 0.5)

    fun argb(
        x: Int,
        y: Int,
    ): Int = (0xFF shl 24) or (channel(0, x, y) shl 16) or (channel(1, x, y) shl 8) or channel(2, x, y)

    private fun channel(
        i: Int,
        x: Int,
        y: Int,
    ) = at(i, x, y).roundToInt().coerceIn(0, 255)

    /** The largest difference of the three channels from [argb]. */
    fun distance(
        argb: Int,
        x: Int,
        y: Int,
    ): Double = max(abs(((argb shr 16) and 0xFF) - at(0, x, y)), max(abs(((argb shr 8) and 0xFF) - at(1, x, y)), abs((argb and 0xFF) - at(2, x, y))))
}

/**
 * Finds the letters of one text without a segmentation network (ADR 0013). The ground's colour is the most common one
 * around the text, fitted as an even shade. If nearly everything that differs from it is lettering, the ground is plain:
 * those pixels are the mask and the ground is the paint. Otherwise the text stands on artwork, and the mask is the
 * strokes inside the recogniser's line boxes, grown over the edge such lettering usually has.
 */
internal object TextMasker {
    /** Further than this from the ground's colour is ink. */
    private const val INK = 24.0

    /** Average difference of the plain ground from its fitted colour (paper grain, JPEG); two flat colours exceed it. */
    private const val MAX_ROUGHNESS = 6.5

    /** Parts smaller than this share of the letter size are dots: punctuation, or screentone if there are many. */
    private const val DOT = 0.2f

    /** An outline that crosses the end of a line box covers no more of it than this. */
    private const val MAX_OUTLINE_SHARE = 0.08f

    fun rectOf(
        box: Box,
        lines: List<Box>,
        pageWidth: Int,
        pageHeight: Int,
    ): PixelRect {
        val c = core(box, lines, pageWidth, pageHeight)
        val m = max(6, (letterSize(lines, box) * 0.4f).toInt())
        val x = max(0, c.x - m)
        val y = max(0, c.y - m)
        return PixelRect(x, y, min(pageWidth, c.right + m) - x, min(pageHeight, c.bottom + m) - y)
    }

    /** Line thickness, the size of one letter. */
    private fun letterSize(
        lines: List<Box>,
        box: Box,
    ): Float = max(8f, lines.ifEmpty { listOf(box) }.map { min(it.width, it.height) }.sorted().let { it[it.size / 2] })

    /** Everything that belongs to the text: its lines, and furigana beside them (inside the detector's box). */
    private fun core(
        box: Box,
        lines: List<Box>,
        w: Int,
        h: Int,
    ): PixelRect {
        val all = lines.fold(box, Box::union)
        val pad = max(4f, letterSize(lines, box) * 0.25f)
        val x0 = floor(all.left - pad).toInt().coerceIn(0, w - 1)
        val y0 = floor(all.top - pad).toInt().coerceIn(0, h - 1)
        return PixelRect(x0, y0, ceil(all.right + pad).toInt().coerceIn(x0 + 1, w) - x0, ceil(all.bottom + pad).toInt().coerceIn(y0 + 1, h) - y0)
    }

    /** [pixels] show [rect] (from [rectOf]) of a [pageWidth] x [pageHeight] page. */
    fun find(
        pixels: Pixels,
        rect: PixelRect,
        box: Box,
        lines: List<Box>,
        pageWidth: Int,
        pageHeight: Int,
    ): Lettering {
        val w = rect.width
        val h = rect.height
        require(pixels.width == w && pixels.height == h) { "${pixels.width} x ${pixels.height} pixels for $rect" }
        val em = letterSize(lines, box)
        val core = Mask(w, h).also { m -> core(box, lines, pageWidth, pageHeight).let { m.fill(it.x - rect.x, it.y - rect.y, it.right - rect.x, it.bottom - rect.y) } }
        val inLines = Mask(w, h)
        for (l in lines.ifEmpty { listOf(box) }) inLines.fill(floor(l.left).toInt() - rect.x, floor(l.top).toInt() - rect.y, ceil(l.right).toInt() - rect.x, ceil(l.bottom).toInt() - rect.y)
        plain(pixels, rect, core, inLines, lines.ifEmpty { listOf(box) }, em)?.let { return it }
        return Lettering(rect, strokes(pixels, rect, lines.ifEmpty { listOf(box) }, em), null)
    }

    private fun plain(
        pixels: Pixels,
        rect: PixelRect,
        core: Mask,
        inLines: Mask,
        lines: List<Box>,
        em: Float,
    ): Lettering? {
        val w = rect.width
        val h = rect.height
        val ground = ground(pixels, core) ?: return null
        val away = DoubleArray(w * h) { ground.distance(pixels.argb[it], it % w, it / w) }
        val ink = Mask(w, h, BooleanArray(w * h) { away[it] > INK })
        var clear = 0
        var rough = 0.0
        val coreSize = core.on.count { it }
        for (i in away.indices) {
            if (core.on[i] && !ink.on[i]) {
                clear++
                rough += away[i] * away[i]
            }
        }
        if (clear < coreSize * 0.4 || sqrt(rough / clear) > MAX_ROUGHNESS) return null

        val parts = Parts(ink)
        val inside = IntArray(parts.parts.size + 1)
        for (i in ink.on.indices) if (core.on[i]) inside[parts.label[i]]++
        var dots = 0
        var letters = 0
        val keep = BooleanArray(parts.parts.size + 1)
        parts.parts.forEachIndexed { k, p ->
            // The bubble's outline and artwork reaching in: at the crop's edge, mostly outside the text, or a wide frame.
            val touches = p.x0 == 0 || p.y0 == 0 || p.x1 == w || p.y1 == h
            val frame = ((p.width > w * 0.8f && p.height > h * 0.5f) || (p.height > h * 0.8f && p.width > w * 0.5f)) && p.pixels < p.width.toLong() * p.height * 0.12f
            if (touches || frame || inside[k + 1] < p.pixels / 2) return@forEachIndexed
            keep[k + 1] = true
            if (p.size < em * DOT) dots++ else letters++
        }
        if (dots > max(16, 2 * letters)) return null
        // Artwork among the letters, and letters that have grown together with it, are no plain ground. Vertical lines are read with
        // boxes that all end where the longest one does, though, so an empty end may lie over a round bubble's outline.
        val foreign = lines.sumOf { foreignInk(it, rect, ink, parts, keep, inLines) }
        if (foreign > inLines.on.count { it } * 0.004) return null

        val text = Mask(w, h, BooleanArray(w * h) { ink.on[it] && keep[parts.label[it]] })
        val mask = text.dilate(max(2, (em * 0.06f).roundToInt()))
        // Never over an outline the letters nearly touch.
        for (i in mask.on.indices) if (ink.on[i] && !keep[parts.label[i]]) mask.on[i] = false
        return Lettering(rect, mask, ground)
    }

    /** Ink in the box of a [line] that is neither a letter nor an outline crossing the box's empty end. */
    private fun foreignInk(
        line: Box,
        rect: PixelRect,
        ink: Mask,
        parts: Parts,
        keep: BooleanArray,
        inLines: Mask,
    ): Int {
        val w = ink.width
        val x0 = max(0, floor(line.left).toInt() - rect.x)
        val x1 = min(w, ceil(line.right).toInt() - rect.x)
        val y0 = max(0, floor(line.top).toInt() - rect.y)
        val y1 = min(ink.height, ceil(line.bottom).toInt() - rect.y)
        if (x1 <= x0 || y1 <= y0) return 0
        val letters = Extent()
        val others = HashMap<Int, Extent>()
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val label = parts.label[y * w + x]
                if (!ink.on[y * w + x]) continue
                if (keep[label]) letters.add(x, y) else others.getOrPut(label) { Extent() }.add(x, y)
            }
        }
        val total = others.values.sumOf { it.count }
        val few = others.size <= 2 && total <= (x1 - x0) * (y1 - y0) * MAX_OUTLINE_SHARE
        return if (few && letters.count > 0 && others.all { (label, inside) -> !inside.meets(letters) && isCurve(label, inside, parts, inLines) }) 0 else total
    }

    /** A line has the same thickness everywhere; with letters grown to it, it has more ink for its length among them. */
    private fun isCurve(
        label: Int,
        inside: Extent,
        parts: Parts,
        inLines: Mask,
    ): Boolean {
        val outside = Extent()
        val w = inLines.width
        for (i in parts.label.indices) if (parts.label[i] == label && !inLines.on[i]) outside.add(i % w, i / w)
        return outside.count >= max(8, inside.count / 4) && inside.inkPerLength <= outside.inkPerLength * 1.5f + 1
    }

    private class Extent {
        var count = 0
            private set
        private var x0 = Int.MAX_VALUE
        private var y0 = Int.MAX_VALUE
        private var x1 = -1
        private var y1 = -1

        fun add(
            x: Int,
            y: Int,
        ) {
            count++
            x0 = min(x0, x)
            y0 = min(y0, y)
            x1 = max(x1, x)
            y1 = max(y1, y)
        }

        fun meets(o: Extent) = x0 <= o.x1 && o.x0 <= x1 && y0 <= o.y1 && o.y0 <= y1

        val inkPerLength: Float get() = count.toFloat() / max(1, max(x1 - x0, y1 - y0) + 1)
    }

    /** The most common colour in [core], then an even shade fitted to everything close to it, three times closer each. */
    private fun ground(
        pixels: Pixels,
        core: Mask,
    ): Ground? {
        val w = pixels.width
        val h = pixels.height
        val counts = IntArray(1 shl 12)

        fun bin(c: Int) = ((c shr 12) and 0xF00) or ((c shr 8) and 0xF0) or ((c shr 4) and 0xF)
        for (i in core.on.indices) if (core.on[i]) counts[bin(pixels.argb[i])]++
        val top = counts.indices.maxBy { counts[it] }
        val sum = LongArray(3)
        for (i in core.on.indices) {
            val c = pixels.argb[i]
            if (core.on[i] && bin(c) == top) for (k in 0..2) sum[k] += (c shr (16 - 8 * k)) and 0xFF
        }
        var ground = Ground(Array(3) { doubleArrayOf(sum[it].toDouble() / max(1, counts[top]), 0.0, 0.0) }, w, h)
        for (tolerance in doubleArrayOf(48.0, 36.0, 28.0, 24.0)) {
            val a = Array(3) { DoubleArray(3) }
            val b = Array(3) { DoubleArray(3) }
            for (i in core.on.indices) {
                if (!core.on[i]) continue
                val x = i % w
                val y = i / w
                val c = pixels.argb[i]
                if (ground.distance(c, x, y) > tolerance) continue
                val v = doubleArrayOf(1.0, x.toDouble() / w - 0.5, y.toDouble() / h - 0.5)
                for (r in 0..2) {
                    for (s in 0..2) a[r][s] += v[r] * v[s]
                    for (k in 0..2) b[k][r] += v[r] * ((c shr (16 - 8 * k)) and 0xFF)
                }
            }
            if (a[0][0] < 50) return null
            ground = Ground(Array(3) { solve(a, b[it]) ?: return null }, w, h)
        }
        return ground
    }

    /** A 3 x 3 system by Cramer's rule. */
    private fun solve(
        a: Array<DoubleArray>,
        b: DoubleArray,
    ): DoubleArray? {
        fun det(m: Array<DoubleArray>) = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0])
        val d = det(a)
        if (abs(d) < 1e-6) return null
        return DoubleArray(3) { k -> det(Array(3) { r -> DoubleArray(3) { s -> if (s == k) b[r] else a[r][s] } }) / d }
    }

    /** Letters on artwork: per line, the darker or lighter pixels, whichever keep away from the line box's rim. */
    private fun strokes(
        pixels: Pixels,
        rect: PixelRect,
        lines: List<Box>,
        em: Float,
    ): Mask {
        val gray = GrayImage.of(pixels)
        val out = Mask(rect.width, rect.height)
        val pad = max(2, (em / 12).toInt())
        for (l in lines) {
            val x0 = (floor(l.left).toInt() - rect.x - pad).coerceIn(0, rect.width - 1)
            val y0 = (floor(l.top).toInt() - rect.y - pad).coerceIn(0, rect.height - 1)
            val r = PixelRect(x0, y0, (ceil(l.right).toInt() - rect.x + pad).coerceIn(x0 + 1, rect.width) - x0, (ceil(l.bottom).toInt() - rect.y + pad).coerceIn(y0 + 1, rect.height) - y0)
            val line = gray.crop(r)
            val t = line.otsu()
            val best = listOf(true, false).map { dark -> letters(line, t, dark, em) }.minBy { rim(it) }
            for (y in 0 until r.height) for (x in 0 until r.width) if (best.on[y * r.width + x]) out.on[(y + r.y) * rect.width + x + r.x] = true
        }
        return out.dilate(max(3, (em * 0.14f).roundToInt()))
    }

    private fun letters(
        line: GrayImage,
        threshold: Int,
        dark: Boolean,
        em: Float,
    ): Mask {
        val side = Mask(line.width, line.height, BooleanArray(line.data.size) { ((line.data[it].toInt() and 0xFF) <= threshold) == dark })
        val parts = Parts(side)
        val large = parts.parts.map { it.size >= em * DOT }
        val small = parts.parts.map { it.size >= max(2f, em * 0.07f) && it.size < em * DOT }
        // A few small parts are strokes and punctuation; a crowd is screentone.
        val withSmall = small.count { it } <= max(6, 2 * large.count { it })
        return Mask(line.width, line.height, BooleanArray(side.on.size) { i -> parts.label[i].let { it > 0 && (large[it - 1] || (withSmall && small[it - 1])) } })
    }

    /** How much of the image's rim is on: lettering stays inside its box, the ground does not. */
    private fun rim(m: Mask): Float {
        var on = 0
        for (x in 0 until m.width) {
            if (m.on[x]) on++
            if (m.on[(m.height - 1) * m.width + x]) on++
        }
        for (y in 0 until m.height) {
            if (m.on[y * m.width]) on++
            if (m.on[y * m.width + m.width - 1]) on++
        }
        return on.toFloat() / (2 * (m.width + m.height))
    }
}

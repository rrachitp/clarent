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
    /** The ground is soft but not even (clouds, a wash): paint a smooth transition instead of one shade. What must not colour it. */
    val foreign: Mask? = null,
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

    /** Blocks of the ground, and how far their average colours may lie from the fitted shade (root mean square) before it is uneven. */
    private const val BLOCK = 16
    private const val UNEVEN = 1.6

    /** Parts smaller than this share of the letter size are dots: punctuation, or screentone if there are many. */
    private const val DOT = 0.2f

    /** An outline that crosses the end of a line box covers no more of it than this. */
    private const val MAX_OUTLINE_SHARE = 0.08f

    /** An edge has one shade, give or take this much, in at least this share of the pixels at the same distance from the letters. */
    private const val EDGE_STEP = 30
    private const val EDGE_SHARE = 0.8

    /** Ground with steps of that size at fewer of its pixels is soft. */
    private const val BUSY = 0.05
    private const val CORNER = 4
    private const val MOST_CORNERS = 0.35

    /** More than this is artwork, even in a bubble. */
    private const val MAX_TOUCHING = 0.3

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
        /** The text stands in a bubble: on plain ground, the only thing besides letters is the bubble's outline. */
        inBubble: Boolean = false,
    ): Lettering {
        val w = rect.width
        val h = rect.height
        require(pixels.width == w && pixels.height == h) { "${pixels.width} x ${pixels.height} pixels for $rect" }
        val em = letterSize(lines, box)
        val core = Mask(w, h).also { m -> core(box, lines, pageWidth, pageHeight).let { m.fill(it.x - rect.x, it.y - rect.y, it.right - rect.x, it.bottom - rect.y) } }
        val inLines = Mask(w, h)
        for (l in lines.ifEmpty { listOf(box) }) inLines.fill(floor(l.left).toInt() - rect.x, floor(l.top).toInt() - rect.y, ceil(l.right).toInt() - rect.x, ceil(l.bottom).toInt() - rect.y)
        plain(pixels, rect, core, inLines, lines.ifEmpty { listOf(box) }, em, inBubble)?.let { return it }
        return Lettering(rect, strokes(pixels, rect, lines.ifEmpty { listOf(box) }, em), null)
    }

    private fun plain(
        pixels: Pixels,
        rect: PixelRect,
        core: Mask,
        inLines: Mask,
        lines: List<Box>,
        em: Float,
        inBubble: Boolean,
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
        val grown = Mask(w, h)
        val foreign = lines.sumOf { foreignInk(it, rect, ink, parts, keep, inLines, grown) }
        val share = foreign.toDouble() / max(1, inLines.on.count { it })
        // In a bubble, letters that touch the outline are taken off it: a small gap in the outline is better than guessing at artwork.
        val touching = inBubble && share < MAX_TOUCHING
        if (share > 0.004 && !touching) return null

        val text = Mask(w, h, BooleanArray(w * h) { ink.on[it] && (keep[parts.label[it]] || (touching && grown.on[it])) })
        val mask = text.dilate(max(2, (em * 0.06f).roundToInt()))
        // Never over an outline the letters nearly touch.
        for (i in mask.on.indices) if (ink.on[i] && !text.on[i]) mask.on[i] = false
        return Lettering(rect, mask, ground, if (isUneven(pixels, core, ink, ground)) ink else null)
    }

    /** Whether the ground between the letters wanders from the fitted shade over larger areas, which paper grain does not. */
    private fun isUneven(
        pixels: Pixels,
        core: Mask,
        ink: Mask,
        ground: Ground,
    ): Boolean {
        val w = core.width
        val columns = w / BLOCK + 1
        val sum = DoubleArray(columns * (core.height / BLOCK + 1))
        val n = IntArray(sum.size)
        val clear = ink.dilate(2)
        for (i in core.on.indices) {
            if (!core.on[i] || clear.on[i]) continue
            val b = i / w / BLOCK * columns + i % w / BLOCK
            sum[b] += ((pixels.argb[i] shr 8) and 0xFF) - ground.at(1, i % w, i / w)
            n[b]++
        }
        val means = sum.indices.filter { n[it] >= BLOCK * BLOCK / 8 }.map { sum[it] / n[it] }
        return means.size >= 4 && sqrt(means.sumOf { it * it } / means.size) > UNEVEN
    }

    /** Ink in the box of a [line] that is neither a letter nor an outline crossing the box's empty end. */
    private fun foreignInk(
        line: Box,
        rect: PixelRect,
        ink: Mask,
        parts: Parts,
        keep: BooleanArray,
        inLines: Mask,
        /** Receives what is not an outline: letters grown together with it. */
        grown: Mask,
    ): Int {
        val w = ink.width
        val x0 = max(0, floor(line.left).toInt() - rect.x)
        val x1 = min(w, ceil(line.right).toInt() - rect.x)
        val y0 = max(0, floor(line.top).toInt() - rect.y)
        val y1 = min(ink.height, ceil(line.bottom).toInt() - rect.y)
        if (x1 <= x0 || y1 <= y0) return 0
        var letters = 0
        var total = 0
        val other = Mask(x1 - x0, y1 - y0)
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                if (!ink.on[y * w + x]) continue
                if (keep[parts.label[y * w + x]]) {
                    letters++
                } else {
                    total++
                    other.on[(y - y0) * other.width + x - x0] = true
                }
            }
        }
        if (total == 0) return 0
        // An outline may cut several corners of the box, so every piece of it is looked at by itself.
        val pieces = Parts(other)
        val inside = Array(pieces.parts.size) { Extent() }
        val label = IntArray(pieces.parts.size)
        for (i in other.on.indices) {
            val k = pieces.label[i] - 1
            if (k < 0) continue
            inside[k].add(i % other.width, i / other.width)
            label[k] = parts.label[(i / other.width + y0) * w + i % other.width + x0]
        }
        val outline = BooleanArray(inside.size) { isCurve(label[it], inside[it], parts, inLines) }
        for (i in other.on.indices) {
            val k = pieces.label[i] - 1
            if (k >= 0 && !outline[k]) grown.on[(i / other.width + y0) * w + i % other.width + x0] = true
        }
        val few = letters > 0 && total <= (x1 - x0) * (y1 - y0) * MAX_OUTLINE_SHARE
        return if (few && outline.all { it }) 0 else total
    }

    /** A piece of an outline is as thin as the outline is elsewhere; a letter grown to it has several strokes side by side. */
    private fun isCurve(
        label: Int,
        inside: Extent,
        parts: Parts,
        inLines: Mask,
    ): Boolean {
        val w = inLines.width
        val h = inLines.height
        var count = 0
        var rim = 0
        for (i in parts.label.indices) {
            if (parts.label[i] != label || inLines.on[i]) continue
            count++
            val x = i % w
            val y = i / w
            // Beyond the crop the line goes on.
            if ((x > 0 && parts.label[i - 1] != label) || (x < w - 1 && parts.label[i + 1] != label) || (y > 0 && parts.label[i - w] != label) || (y < h - 1 && parts.label[i + w] != label)) rim++
        }
        val thickness = 2f * count / max(1, rim)
        return count >= max(8, inside.count / 4) && inside.inkPerLength <= thickness * 2 + 1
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
            val dark = listOf(true, false).minBy { rim(letters(line, t, it, em)) }
            val widest = max(3, (em * 0.14f).roundToInt())
            val best = withCores(line, t, dark, letters(line, t, dark, em), widest)
            val letters = Mask(rect.width, rect.height)
            for (y in 0 until r.height) for (x in 0 until r.width) if (best.on[y * r.width + x]) letters.on[(y + r.y) * rect.width + x + r.x] = true
            val grown = edged(gray, letters, widest)
            for (i in out.on.indices) if (grown.on[i]) out.on[i] = true
        }
        return out.dilate(1)
    }

    /** Light letters with a dark edge may be found by their edge (or the other way round): what lies within close reach all over belongs to them. */
    private fun withCores(
        line: GrayImage,
        threshold: Int,
        dark: Boolean,
        letters: Mask,
        reach: Int,
    ): Mask {
        val near = letters.dilate(reach)
        val parts = Parts(Mask(line.width, line.height, BooleanArray(line.data.size) { ((line.data[it].toInt() and 0xFF) <= threshold) != dark }))
        val outside = IntArray(parts.parts.size + 1)
        for (i in near.on.indices) if (!near.on[i]) outside[parts.label[i]]++
        return Mask(line.width, line.height, BooleanArray(near.on.size) { i -> letters.on[i] || parts.label[i].let { it > 0 && outside[it] == 0 } })
    }

    /**
     * The [letters] with the edge drawn around them, up to [widest] pixels: it reaches as far as nearly every pixel at that distance
     * has one and the same shade. Without an edge the artwork begins right beside the letters, and is left alone.
     */
    private fun edged(
        gray: GrayImage,
        letters: Mask,
        widest: Int,
    ): Mask {
        // The first pixels are the letters' own soft rim, which the model would otherwise continue.
        var grown = letters.dilate(3)
        if (letters.on.none { it }) return grown

        fun at(i: Int) = gray.data[i].toInt() and 0xFF
        val all = letters.dilate(widest)
        val beyond = letters.dilate(widest + 6)
        val near = letters.dilate(widest + 2)
        val around = near.on.indices.filter { beyond.on[it] && !near.on[it] && it % gray.width < gray.width - 1 && it / gray.width < gray.height - 1 }
        // On a soft ground there is nothing to spare, and a rest of the edge would only smudge it.
        val soft = around.count { max(abs(at(it) - at(it + 1)), abs(at(it) - at(it + gray.width))) > EDGE_STEP } < around.size * BUSY
        var shade = -1
        var hasEdge = false
        for (d in 4..widest) {
            val next = letters.dilate(d)
            val counts = IntArray(256)
            for (i in next.on.indices) if (next.on[i] && !grown.on[i]) counts[at(i)]++
            val ring = counts.sum()
            if (ring == 0) break
            if (shade < 0) shade = counts.indices.maxBy { c -> (max(0, c - EDGE_STEP)..min(255, c + EDGE_STEP)).sumOf { counts[it] } }
            if ((max(0, shade - EDGE_STEP)..min(255, shade + EDGE_STEP)).sumOf { counts[it] } < ring * EDGE_SHARE) break
            grown = next
            hasEdge = true
        }
        if (soft) grown = all
        // The pointed corners of an edge reach further than its sides.
        if (hasEdge || soft) {
            val mean = around.sumOf { at(it) } / max(1, around.size)
            val corners = letters.dilate(widest + CORNER)
            val rest = corners.on.indices.filter { corners.on[it] && !grown.on[it] }
            val pointed = rest.filter { if (soft) abs(at(it) - mean) > 2 * EDGE_STEP else abs(at(it) - shade) <= EDGE_STEP }
            // More of it than corners is the ground itself.
            if (pointed.size < rest.size * MOST_CORNERS) for (i in pointed) grown.on[i] = true
        }
        return grown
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

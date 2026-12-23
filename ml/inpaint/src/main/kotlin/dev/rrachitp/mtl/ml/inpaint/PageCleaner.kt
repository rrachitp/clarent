package dev.rrachitp.mtl.ml.inpaint

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DecodeBudget
import dev.rrachitp.mtl.ml.detect.DetectionRefusedException
import dev.rrachitp.mtl.ml.detect.PageSource
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.ocr.TextBlock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.max
import kotlin.math.min

data class InpaintConfig(
    /** Artwork the model sees on every side of a hole, in its own pixels. */
    val context: Int = 64,
    /** Pages are shown to the model at half size (a quarter, ...) while their short side stays at least this. */
    val modelShortSide: Int = 900,
    /** Texts whose region has more pixels than this are left alone. */
    val maxRegionPixels: Int = 6_000_000,
)

/**
 * Removes the lettering of a read page (ROADMAP M09). Text by text: find the letters, repaint plain ground at once.
 * Artwork that repeats exactly (screentone, hatching) is continued by [PatternFill]; the rest is repainted by the model,
 * window by window, or by [PatternFill] as well as it can when there is no model. Only one region or window is decoded at
 * a time; cancellation is checked between them.
 */
class PageCleaner(
    private val config: InpaintConfig = InpaintConfig(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** [model] is asked only if there is artwork that does not repeat; null means [PatternFill]. */
    suspend fun clean(
        page: PageSource,
        texts: List<TextBlock>,
        budget: DecodeBudget = DecodeBudget.Unlimited,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        /** Text that stays on the page: nothing is copied from it. */
        staying: List<Box> = emptyList(),
        model: suspend () -> Inpainter? = { null },
    ): CleanPage {
        val start = clock()
        val patches = ArrayList<Patch>()
        val methods = sortedMapOf<Int, FillMethod>()
        val artwork = ArrayList<Pair<TextBlock, Lettering>>()
        for (t in texts) {
            currentCoroutineContext().ensureActive()
            val lines = t.lines.map { it.box }
            val rect = TextMasker.rectOf(t.box, lines, page.width, page.height)
            if (rect.width.toLong() * rect.height > config.maxRegionPixels) {
                methods[t.order] = FillMethod.SKIPPED
                continue
            }
            val pixels = decode(page, rect, 1, budget)
            val found = TextMasker.find(pixels, rect, t.box, lines, page.width, page.height, inBubble = t.bubbleId != null)
            val ground = found.ground
            if (ground == null) {
                artwork += t to found
                continue
            }
            val soft = found.foreign?.let { PatternFill.smooth(pixels.argb, found.mask, it.dilate(2)) }
            patches += Patch(rect, IntArray(rect.width * rect.height) { if (found.mask.on[it]) soft?.get(it) ?: ground.argb(it % rect.width, it / rect.width) else 0 })
            methods[t.order] = FillMethod.FLAT
            onProgress(methods.size, texts.size)
        }
        val flatMs = clock() - start
        var windows = 0
        var artworkMs = 0L
        if (artwork.isNotEmpty()) {
            val holes = artwork.map { it.second }
            val t0 = clock()
            val unsure = ArrayList<Pair<TextBlock, Pattern>>()
            for ((text, found) in artwork) {
                currentCoroutineContext().ensureActive()
                val p = pattern(page, found, holes, texts.map { it.box }, staying, budget, patches)
                if (!p.certain) {
                    unsure += text to p
                    continue
                }
                p.patch?.let { patches += it }
                methods[text.order] = FillMethod.PATTERN
                onProgress(methods.size, texts.size)
            }
            artworkMs = clock() - t0
            if (unsure.isNotEmpty()) {
                val painter = model()
                val t1 = clock()
                if (painter == null) {
                    unsure.forEach { (_, p) -> p.patch?.let { patches += it } }
                } else {
                    windows = repaint(page, unsure.map { it.second.of }, painter, budget, patches) { share -> onProgress(methods.size + (unsure.size * share).toInt(), texts.size) }
                }
                for ((text, _) in unsure) methods[text.order] = if (painter == null) FillMethod.PATTERN else FillMethod.MODEL
                onProgress(methods.size, texts.size)
                artworkMs += clock() - t1
            }
        }
        val stats = InpaintStats(methods, windows, flatMs, artworkMs, clock() - start)
        Log.d(TAG) { "page ${page.width}x${page.height}: ${texts.size} texts, $stats" }
        return CleanPage(page.width, page.height, patches, stats)
    }

    private fun decode(
        page: PageSource,
        rect: PixelRect,
        sample: Int,
        budget: DecodeBudget,
    ): Pixels {
        budget.refuse(4L * rect.width * rect.height / (sample * sample))?.let { throw DetectionRefusedException(it) }
        return page.decode(rect, sample)
    }

    /** Every hole that reaches into [rect]; another text's letters must not serve as artwork to copy. */
    private fun holesIn(
        rect: PixelRect,
        all: List<Lettering>,
    ): Mask {
        val out = Mask(rect.width, rect.height)
        for (l in all) {
            val r = l.rect
            for (y in max(rect.y, r.y) until min(rect.bottom, r.bottom)) {
                for (x in max(rect.x, r.x) until min(rect.right, r.right)) {
                    if (l.mask.on[(y - r.y) * r.width + x - r.x]) out.on[(y - rect.y) * rect.width + x - rect.x] = true
                }
            }
        }
        return out
    }

    private fun pattern(
        page: PageSource,
        found: Lettering,
        all: List<Lettering>,
        texts: List<Box>,
        staying: List<Box>,
        budget: DecodeBudget,
        done: List<Patch>,
    ): Pattern {
        val r = found.rect
        val m = PatternFill.REACH + 8
        val x = max(0, r.x - m)
        val y = max(0, r.y - m)
        val around = PixelRect(x, y, min(page.width, r.right + m) - x, min(page.height, r.bottom + m) - y)
        val argb = decode(page, around, 1, budget).argb
        CleanPage.overlay(done, argb, around)
        val holes = holesIn(around, all)
        val text = holes.dilate(4)
        val kept = Mask(holes.width, holes.height)

        fun mark(
            on: Mask,
            b: Box,
        ) {
            val near = (min(b.width, b.height) * 0.1f).coerceIn(4f, 12f).toInt()
            on.fill(b.left.toInt() - near - around.x, b.top.toInt() - near - around.y, b.right.toInt() + near - around.x, b.bottom.toInt() + near - around.y)
        }
        texts.forEach { mark(text, it) }
        staying.forEach { mark(kept, it) }
        val filled = PatternFill.fill(argb, holes, text, kept)
        val certain = found.mask.on.indices.all { !found.mask.on[it] || filled.certain.on[(it / r.width + r.y - around.y) * around.width + it % r.width + r.x - around.x] }
        return Pattern(found, patch(r, found.mask) { px, py -> filled.argb[(py - around.y) * around.width + px - around.x] }, certain)
    }

    /** What [PatternFill] made of one text; [certain] if the artwork truly repeats there. */
    private class Pattern(
        val of: Lettering,
        val patch: Patch?,
        val certain: Boolean,
    )

    /** The masked part of [rect], cut to what is needed. */
    private inline fun patch(
        rect: PixelRect,
        mask: Mask,
        colour: (x: Int, y: Int) -> Int,
    ): Patch? {
        var x0 = rect.width
        var y0 = rect.height
        var x1 = 0
        var y1 = 0
        for (i in mask.on.indices) {
            if (!mask.on[i]) continue
            x0 = min(x0, i % rect.width)
            x1 = max(x1, i % rect.width + 1)
            y0 = min(y0, i / rect.width)
            y1 = max(y1, i / rect.width + 1)
        }
        if (x1 == 0) return null
        val r = PixelRect(rect.x + x0, rect.y + y0, x1 - x0, y1 - y0)
        val argb = IntArray(r.width * r.height)
        for (y in y0 until y1) for (x in x0 until x1) if (mask.on[y * rect.width + x]) argb[(y - y0) * r.width + x - x0] = colour(rect.x + x, rect.y + y) or (0xFF shl 24)
        return Patch(r, argb)
    }

    /** Model windows over all [found] holes. Holes close to each other share one; long ones take several, overlapping. */
    private suspend fun repaint(
        page: PageSource,
        found: List<Lettering>,
        painter: Inpainter,
        budget: DecodeBudget,
        patches: MutableList<Patch>,
        onProgress: (Float) -> Unit,
    ): Int {
        var s = 1
        while (min(page.width, page.height) / (s * 2) >= config.modelShortSide) s *= 2
        val side = painter.size * s
        val windows = WindowPlanner.plan(found.mapNotNull { bounds(it) }, side, config.context * s, page.width, page.height)
        var run = 0
        for ((i, rect) in windows.withIndex()) {
            currentCoroutineContext().ensureActive()
            val holes = holesIn(rect, found)
            // What was painted before counts as artwork now.
            for (l in patches) clear(holes, rect, l)
            if (holes.any()) {
                val pixels = decode(page, rect, s, budget)
                val w = pixels.width
                val h = pixels.height
                val argb = pixels.argb
                overlaySampled(patches, argb, rect, w, h, s)
                val small = Mask(w, h)
                for (k in holes.on.indices) if (holes.on[k]) small.on[min(h - 1, k / rect.width / s) * w + min(w - 1, k % rect.width / s)] = true
                val painted = paint(painter, argb, small)
                val grey = isGrey(argb, small)
                patch(rect, holes) { x, y -> sample(painted, w, h, (x - rect.x + 0.5f) / s - 0.5f, (y - rect.y + 0.5f) / s - 0.5f, grey) }?.let { patches += it }
                run++
            }
            onProgress((i + 1f) / windows.size)
        }
        return run
    }

    private fun bounds(l: Lettering): PixelRect? = patch(l.rect, l.mask) { _, _ -> 0 }?.rect

    private fun clear(
        holes: Mask,
        rect: PixelRect,
        p: Patch,
    ) {
        for (y in max(rect.y, p.rect.y) until min(rect.bottom, p.rect.bottom)) {
            for (x in max(rect.x, p.rect.x) until min(rect.right, p.rect.right)) {
                if (p.argb[(y - p.rect.y) * p.rect.width + x - p.rect.x] != 0) holes.on[(y - rect.y) * rect.width + x - rect.x] = false
            }
        }
    }

    private fun overlaySampled(
        patches: List<Patch>,
        argb: IntArray,
        rect: PixelRect,
        w: Int,
        h: Int,
        s: Int,
    ) {
        if (s == 1) return CleanPage.overlay(patches, argb, rect)
        for (p in patches) {
            for (y in 0 until h) {
                val py = rect.y + y * s + s / 2 - p.rect.y
                if (py !in 0 until p.rect.height) continue
                for (x in 0 until w) {
                    val px = rect.x + x * s + s / 2 - p.rect.x
                    if (px !in 0 until p.rect.width) continue
                    val c = p.argb[py * p.rect.width + px]
                    if (c != 0) argb[y * w + x] = c
                }
            }
        }
    }

    /** Runs the model; a window larger than the page is filled up with the page's mirror image. */
    private fun paint(
        painter: Inpainter,
        argb: IntArray,
        holes: Mask,
    ): IntArray {
        val n = painter.size
        val w = holes.width
        val h = holes.height
        if (w == n && h == n) return painter.paint(argb, holes.on)
        val from = IntArray(n * n) { mirror(it / n, h) * w + mirror(it % n, w) }
        val out = painter.paint(IntArray(n * n) { argb[from[it]] }, BooleanArray(n * n) { holes.on[from[it]] })
        return IntArray(w * h) { out[it / w * n + it % w] }
    }

    private fun mirror(
        i: Int,
        size: Int,
    ): Int {
        if (size == 1) return 0
        val k = i % (2 * size - 2)
        return if (k < size) k else 2 * size - 2 - k
    }

    /** Black and white pages must stay so: the model may tint them slightly. */
    private fun isGrey(
        argb: IntArray,
        holes: Mask,
    ) = argb.indices.all { i ->
        val r = (argb[i] shr 16) and 0xFF
        val g = (argb[i] shr 8) and 0xFF
        val b = argb[i] and 0xFF
        holes.on[i] || max(r, max(g, b)) - min(r, min(g, b)) < 10
    }

    private fun sample(
        argb: IntArray,
        w: Int,
        h: Int,
        fx: Float,
        fy: Float,
        grey: Boolean,
    ): Int {
        val x0 = fx.toInt().coerceIn(0, w - 1)
        val y0 = fy.toInt().coerceIn(0, h - 1)
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val ax = (fx - x0).coerceIn(0f, 1f)
        val ay = (fy - y0).coerceIn(0f, 1f)
        var out = 0
        var sum = 0
        for (shift in intArrayOf(16, 8, 0)) {
            fun c(
                x: Int,
                y: Int,
            ) = (argb[y * w + x] shr shift) and 0xFF
            val v = ((c(x0, y0) * (1 - ax) + c(x1, y0) * ax) * (1 - ay) + (c(x0, y1) * (1 - ax) + c(x1, y1) * ax) * ay + 0.5f).toInt()
            out = out or (v shl shift)
            sum += v
        }
        return if (grey) (sum + 1) / 3 * 0x010101 else out
    }

    private companion object {
        const val TAG = "Inpaint"
    }
}

/** Square windows for the model such that every hole is seen with artwork around it. */
internal object WindowPlanner {
    fun plan(
        holes: List<PixelRect>,
        side: Int,
        context: Int,
        pageWidth: Int,
        pageHeight: Int,
    ): List<PixelRect> {
        val step = side - 2 * context
        require(step > 0) { "context $context leaves nothing of a $side window" }
        val groups = holes.toMutableList()
        // Join holes while the joined box still fits one window.
        var i = 0
        while (i < groups.size) {
            val j = (i + 1 until groups.size).firstOrNull { union(groups[i], groups[it]).let { u -> u.width <= step && u.height <= step } }
            if (j == null) i++ else groups[i] = union(groups[i], groups.removeAt(j))
        }
        return groups.flatMap { g ->
            val nx = (g.width + step - 1) / step
            val ny = (g.height + step - 1) / step
            (0 until ny).flatMap { y -> (0 until nx).map { x -> window(g.x + (2 * x + 1) * g.width / (2 * nx), g.y + (2 * y + 1) * g.height / (2 * ny), side, pageWidth, pageHeight) } }
        }.distinct()
    }

    private fun window(
        cx: Int,
        cy: Int,
        side: Int,
        w: Int,
        h: Int,
    ): PixelRect {
        val x = (cx - side / 2).coerceIn(0, max(0, w - side))
        val y = (cy - side / 2).coerceIn(0, max(0, h - side))
        return PixelRect(x, y, min(side, w), min(side, h))
    }

    private fun union(
        a: PixelRect,
        b: PixelRect,
    ): PixelRect {
        val x = min(a.x, b.x)
        val y = min(a.y, b.y)
        return PixelRect(x, y, max(a.right, b.right) - x, max(a.bottom, b.bottom) - y)
    }
}

package dev.rrachitp.mtl.ml.ocr

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.ReadingRules
import dev.rrachitp.mtl.core.model.SourceLanguage
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DecodeBudget
import dev.rrachitp.mtl.ml.detect.DetectionRefusedException
import dev.rrachitp.mtl.ml.detect.PageDetection
import dev.rrachitp.mtl.ml.detect.PageSource
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.detect.TextRegion
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class OcrConfig(
    /** Blocks the model is less sure of than this are dropped. */
    val minConfidence: Float = 0.5f,
    /** Free text is often artwork the detector mistook for lettering, so it must be clearer. */
    val minFreeConfidence: Float = 0.6f,
    /** Regions the detector was unsure of ([PageDetection.unsure]) count only if they read as clearly as this. */
    val minUnsureConfidence: Float = 0.9f,
    /** The same for those the detector was sure of in the closer look: their score is at least [sureScore]. */
    val minCloserConfidence: Float = 0.75f,
    val sureScore: Float = 0.5f,
    /** Regions larger than this many pixels are decoded subsampled. */
    val maxRegionPixels: Int = 4_000_000,
)

/**
 * Reads the text of a detected page (ROADMAP M06): decodes one region at a time, splits it into lines, reads them,
 * then works out the language and the reading order. Cancellation is checked between regions.
 */
class PageReader(
    private val recognizer: LineRecognizer,
    private val config: OcrConfig = OcrConfig(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Reading(
        val vertical: Boolean,
        val lines: List<TextLine>,
        val confidence: Float,
    ) {
        val chars get() = lines.sumOf { it.text.length }
    }

    /** A region's result; [other] is the other writing direction's when both had to be read. */
    private class Read(
        val region: TextRegion,
        val best: Reading,
        val other: Reading?,
        /** See [RegionLayout.lean]. */
        val lean: Float,
    ) {
        /** Characters read, less for those that are doubtful. */
        val worth: Float get() = listOfNotNull(best, other).maxOf { r -> r.lines.sumOf { ((it.confidence - DOUBTFUL) * it.text.length).toDouble() }.toFloat() }
    }

    suspend fun read(
        page: PageSource,
        detection: PageDetection,
        hints: ReadingHints = ReadingHints(),
        budget: DecodeBudget = DecodeBudget.Unlimited,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): PageText {
        val start = clock()
        var decodeMs = 0L
        var peak = 0L
        val reads = ArrayList<Read>()
        val regions = detection.texts + detection.unsure
        val unsure = detection.unsure.filter { it.score < config.sureScore }.map { it.id }.toSet()
        val closer = detection.unsure.map { it.id }.toSet() - unsure
        regions.forEachIndexed { i, region ->
            currentCoroutineContext().ensureActive()
            val bubble = detection.bubbles.firstOrNull { it.id == region.bubbleId }?.box

            // A text never grows into its neighbours.
            val others = regions.filter { it.id != region.id && it.id !in unsure }.map { it.box } + detection.bubbles.filter { it.id != region.bubbleId }.map { it.box }

            fun crop(rect: PixelRect): GrayImage {
                val sample = sampleFor(rect)
                budget.refuse(4L * rect.width * rect.height / (sample * sample))?.let { throw DetectionRefusedException(it) }
                val t0 = clock()
                val pixels = page.decode(rect, sample)
                decodeMs += clock() - t0
                peak = max(peak, pixels.bytes)
                return GrayImage.of(pixels)
            }
            readAround(region, region.box, bubble, page, others, isUnsure = region.id in unsure, ::crop)?.let { read ->
                // A box much smaller than its bubble may hold only a part of the text.
                val whole = bubble?.takeIf { b -> region.box.area < b.area * PART && regions.count { it.bubbleId == region.bubbleId } == 1 }?.let { b ->
                    val box = inner(b).union(region.box)
                    // Finding lines is quick, reading them is not: only if there is clearly more than was read.
                    val more = inkedArea(box, page, ::crop) > read.best.lines.sumOf { it.box.area.toDouble() } * 1.15
                    if (more) readAround(region, box, b, page, others, isUnsure = false, ::crop) else null
                }
                reads += if (whole != null && whole.worth > read.worth + 0.5f) whole else read
            }
            onProgress(i + 1, regions.size)
        }
        val inferMs = clock() - start - decodeMs
        val settled = settleDirection(reads)
        val kept = settled.filter { (region, r) -> readable(region.kind, r) && (region.id !in unsure || isClear(r, config.minUnsureConfidence, 3)) && (region.id !in closer || isClear(r, config.minCloserConfidence, 2)) }

        val scripts = kept.fold(ScriptCounts()) { a, (_, r) -> a + LanguageDetector.count(r.lines.joinToString("") { it.text }) }
        val language = LanguageDetector.detect(scripts, hints.source)
        val direction = ReadingRules.direction(hints.choice, page.width, page.height, sourceLanguage(language, hints.source), verticalShare(kept))
        val bubbles = detection.bubbles.associateBy { it.id }
        val anchors = kept.map { (region, _) -> bubbles[region.bubbleId]?.box ?: region.box }
        val panels = if (direction == ReadingDirection.TOP_TO_BOTTOM || kept.size < 2) emptyList() else panels(page, direction, budget)
        val order = ReadingOrder.order(anchors, direction, panels)
        val blocks =
            order.mapIndexed { position, i ->
                val (region, r) = kept[i]
                TextBlock(position, region.id, region.bubbleId, region.kind, r.lines.fold(region.box) { a, l -> a.union(l.box) }.takeIf { it.area > region.box.area * GREW } ?: region.box, r.vertical, r.lines, r.confidence)
            }
        val stats = OcrStats(regions.size, regions.size - kept.size, blocks.sumOf { it.lines.size }, decodeMs, inferMs, clock() - start, peak)
        // Counts only: page text never goes into the log.
        Log.d(TAG) { "page ${page.width}x${page.height}: ${blocks.size} blocks, $language, $direction, ${panels.size} panels; $stats" }
        return PageText(page.width, page.height, blocks, language, direction, scripts, stats)
    }

    private fun sourceLanguage(
        language: TextLanguage,
        source: SourceLanguage,
    ) = when {
        language == TextLanguage.JAPANESE -> SourceLanguage.JAPANESE
        language.isChinese -> SourceLanguage.CHINESE
        else -> source
    }

    private fun verticalShare(kept: List<Pair<TextRegion, Reading>>): Float? {
        val dialogue = kept.filter { it.first.kind == TextKind.DIALOGUE }
        val total = dialogue.sumOf { it.second.chars }
        return if (total == 0) null else dialogue.filter { it.second.vertical }.sumOf { it.second.chars }.toFloat() / total
    }

    private fun readable(
        kind: TextKind,
        r: Reading,
    ): Boolean {
        if (r.chars == 0) return false
        if (kind == TextKind.DIALOGUE) return r.confidence >= config.minConfidence
        return r.confidence >= config.minFreeConfidence && r.lines.any { l -> l.text.any { it.isLetterOrDigit() } }
    }

    /** Artwork now and then reads as a character or two, but not as several different ones, and surely. */
    private fun isClear(
        r: Reading,
        confidence: Float,
        letters: Int,
    ): Boolean = r.confidence >= confidence && r.lines.joinToString("") { it.text }.filter { it.isLetter() }.toSet().size >= letters

    /**
     * Regions whose shape did not settle vertical or horizontal were read both ways. Chinese characters read well in
     * either order, so confidence alone cannot decide a square block: the gaps in it and the rest of the page count too.
     */
    private fun settleDirection(reads: List<Read>): List<Pair<TextRegion, Reading>> {
        val page = reads.filter { it.region.kind == TextKind.DIALOGUE }.sumOf { it.lean.toDouble() }
        val bonus = if (abs(page) >= CLEAR_PAGE) CLEAR_PAGE_BONUS else PAGE_BONUS
        return reads.map { r ->
            val o = r.other ?: return@map r.region to r.best
            // Read the wrong way, kana make no sense to the recogniser.
            val sure = listOf(r.best, o).maxBy { it.confidence }
            // On a page that is otherwise written the other way it takes more: splatter lowers the right reading's confidence too.
            val against = abs(page) >= CLEAR_PAGE && sure.vertical != page > 0
            if (sure.confidence > min(r.best.confidence, o.confidence) + if (against) MUCH_SURER else SURER) return@map r.region to sure
            val pick =
                listOf(r.best, o).maxBy {
                    val sign = if (it.vertical) 1 else -1
                    it.confidence + sign * (r.lean + if (page > 0) bonus else -bonus)
                }
            r.region to pick
        }
    }

    /** Reads the text in and around [box], looking further where the crop cuts letters. */
    private fun readAround(
        region: TextRegion,
        box: Box,
        bubble: Box?,
        page: PageSource,
        others: List<Box>,
        isUnsure: Boolean,
        crop: (PixelRect) -> GrayImage,
    ): Read? {
        var rect = cropRect(box, page)
        var tries = 0
        var first: (() -> Read?)? = null
        while (true) {
            val image = crop(rect)
            val core = coreOf(box, image, rect, tries)
            val found = LineFinder.find(image, core)
            val larger = found?.cut?.takeIf { it.any && tries < MAX_GROWTH }?.let { grown(rect, it, box, bubble, page) }?.takeIf { r -> others.none { it.shareOf(r) > it.shareOf(rect) } }
            if (larger != null && larger != rect) {
                if (tries == 0) {
                    val at = rect
                    if (isUnsure && LineFinder.find(image, core, complete = true)?.let { looksLikeText(image, it, doubt = true) } != true) return null
                    first = { LineFinder.find(image, core, complete = true)?.let { readRegion(region, image, at, it, doubt = true) } }
                }
                rect = larger
                tries++
                continue
            }
            val cut = found?.cut?.any == true
            val layout = if (cut) LineFinder.find(image, core, complete = true) ?: found else found
            // Most places the detector was unsure of are artwork, and a line or two are enough to tell.
            if (isUnsure && tries == 0 && layout != null && !looksLikeText(image, layout, doubt = cut)) return null
            val last = layout?.let { readRegion(region, image, rect, it, doubt = cut) }
            if (region.kind == TextKind.FREE && !isUnsure) {
                val usual = listOfNotNull(first?.invoke(), last).maxByOrNull { it.worth }
                return if (usual != null && usual.best.lines.sumOf { it.box.area.toDouble() } >= box.area * COVERED && usual.best.lines.all { it.confidence >= SURE }) usual else listOfNotNull(usual, readEvenly(region, box, page, crop)).maxByOrNull { it.worth }
            }
            // Around a torn bubble a larger crop may only have brought in artwork: the better reading counts.
            return if (last == null || cut || last.best.lines.any { it.confidence < SURE }) listOfNotNull(first?.invoke(), last).maxByOrNull { it.worth } else last
        }
    }

    /**
     * Text straight on a drawing leaves no gaps to find lines by. But its lines are evenly wide and evenly spaced, and the detector's
     * box is tight, so the box is divided into one, two, three... lines, and the recogniser tells which division is right.
     */
    private fun readEvenly(
        region: TextRegion,
        box: Box,
        page: PageSource,
        crop: (PixelRect) -> GrayImage,
    ): Read? {
        val rect = cropRect(box, page)
        val image = crop(rect)
        if (image.data.maxOf { it.toInt() and 0xFF } - image.data.minOf { it.toInt() and 0xFF } < MIN_CONTRAST) return null
        val ink = if (LineFinder.isDark(image)) image.inverted() else image
        val sx = rect.width.toFloat() / image.width
        val sy = rect.height.toFloat() / image.height

        fun line(
            vertical: Boolean,
            count: Int,
            i: Int,
        ): TextLine? {
            val across = if (vertical) box.width else box.height
            val size = across / (count + (count - 1) * SPACING)
            val at = if (count == 1) 0f else i * (across - size) / (count - 1)
            val more = size * 0.08f
            val b = if (vertical) Box(box.right - at - size - more, box.top - more, box.right - at + more, box.bottom + more) else Box(box.left - more, box.top + at - more, box.right + more, box.top + at + size + more)
            val x0 = ((b.left - rect.x) / sx).toInt().coerceIn(0, image.width - 1)
            val y0 = ((b.top - rect.y) / sy).toInt().coerceIn(0, image.height - 1)
            val r = PixelRect(x0, y0, ceil((b.right - rect.x) / sx).toInt().coerceIn(x0 + 1, image.width) - x0, ceil((b.bottom - rect.y) / sy).toInt().coerceIn(y0 + 1, image.height) - y0)
            if (min(r.width, r.height) < MIN_LINE) return null
            val t = recognizer.read(ink.crop(r).let { if (vertical) it.rotateLeft() else it })
            return TextLine(Box(rect.x + r.x * sx, rect.y + r.y * sy, rect.x + r.right * sx, rect.y + r.bottom * sy), t.text.trim(), t.confidence)
        }

        fun worth(l: TextLine) = (l.confidence - DOUBTFUL) * l.text.length

        // The first line alone tells most wrong divisions. A line is at least two letters long.
        val divisions =
            listOf(true, false).flatMap { vertical ->
                val across = if (vertical) box.width else box.height
                val along = if (vertical) box.height else box.width
                (1..MAX_EVEN).filter { n -> along >= 1.6f * across / (n + (n - 1) * SPACING) }.mapNotNull { n -> line(vertical, n, 0)?.let { Triple(vertical, n, it) } }
            }
        return divisions
            .filter { worth(it.third) > 0 }
            .sortedByDescending { worth(it.third) }
            .take(3)
            .map { (vertical, n, first) ->
                val lines = (listOf(first) + (1 until n).mapNotNull { line(vertical, n, it) }).filter { it.text.isNotEmpty() && !isTexture(it.text) && it.confidence >= config.minFreeConfidence }
                val chars = lines.sumOf { it.text.length }
                Read(region, Reading(vertical, lines, if (chars == 0) 0f else (lines.sumOf { (it.confidence * it.text.length).toDouble() } / chars).toFloat()), null, 0f)
            }.maxByOrNull { it.worth }
    }

    private fun looksLikeText(
        image: GrayImage,
        layout: RegionLayout,
        doubt: Boolean,
    ): Boolean {
        val ink = if (layout.lightOnDark) image.inverted() else image
        val ways = if (layout.isVertical == null || doubt) listOf(layout.vertical, layout.horizontal) else listOf(if (layout.isVertical) layout.vertical else layout.horizontal)
        return ways.any { l ->
            // The two largest: one of them may be a piece of artwork beside the text.
            l.lines.sortedByDescending { it.width * it.height }.take(2).any { line ->
                recognizer.read(ink.crop(line).let { if (l.vertical) it.rotateLeft() else it }).let { it.confidence >= DOUBTFUL && it.text.length >= 2 }
            }
        }
    }

    /** What the lines in and around [box] cover, in square pixels of the page. */
    private fun inkedArea(
        box: Box,
        page: PageSource,
        crop: (PixelRect) -> GrayImage,
    ): Double {
        val rect = cropRect(box, page)
        val image = crop(rect)
        val layout = LineFinder.find(image, coreOf(box, image, rect, 0), complete = true) ?: return 0.0
        val lines = (if (layout.isVertical == false) layout.horizontal else layout.vertical).lines
        return lines.sumOf { it.width.toDouble() * it.height } * rect.width / image.width * rect.height / image.height
    }

    private fun readRegion(
        region: TextRegion,
        image: GrayImage,
        rect: PixelRect,
        layout: RegionLayout,
        /** Artwork reaches into the crop, so its shape does not settle the writing direction. */
        doubt: Boolean,
    ): Read {
        val sx = rect.width.toFloat() / image.width
        val sy = rect.height.toFloat() / image.height
        val ink = if (layout.lightOnDark) image.inverted() else image

        // Splatter between the strokes confuses the recogniser, but without it dots of letters may be missing: the surer reading counts.
        val swept = layout.specks?.let { ink.without(it) }

        fun best(
            r: PixelRect,
            vertical: Boolean,
        ): LineText {
            fun read(from: GrayImage) = from.crop(r).let { recognizer.read(if (vertical) it.rotateLeft() else it) }
            val asItIs = read(ink)
            if (swept == null || asItIs.confidence >= SURE) return asItIs
            return listOf(asItIs, read(swept)).maxBy { it.confidence }
        }

        fun read(l: LineLayout): Reading {
            val lines =
                l.lines.map { r ->
                    val t = best(r, l.vertical)
                    TextLine(Box(rect.x + r.x * sx, rect.y + r.y * sy, rect.x + r.right * sx, rect.y + r.bottom * sy), t.text.trim(), t.confidence)
                }.filter { it.text.isNotEmpty() && !isTexture(it.text) && (region.kind == TextKind.DIALOGUE || it.confidence >= config.minFreeConfidence) }
            val chars = lines.sumOf { it.text.length }
            return Reading(l.vertical, lines, if (chars == 0) 0f else (lines.sumOf { (it.confidence * it.text.length).toDouble() } / chars).toFloat())
        }
        return when (layout.isVertical.takeUnless { (doubt || layout.specks != null) && layout.vertical.lines.size > 1 && layout.horizontal.lines.size > 1 }) {
            true -> Read(region, read(layout.vertical), null, layout.lean)
            false -> Read(region, read(layout.horizontal), null, layout.lean)
            null -> Read(region, read(layout.vertical), read(layout.horizontal), layout.lean)
        }
    }

    /** The detector's box in the crop; after the crop has [grown], what it gained on every side counts as well, but for the old margin. */
    private fun coreOf(
        box: Box,
        image: GrayImage,
        rect: PixelRect,
        tries: Int,
    ): PixelRect {
        val sx = rect.width.toFloat() / image.width
        val sy = rect.height.toFloat() / image.height
        val pad = if (tries == 0) 0f else margin(box)
        val b = if (tries == 0) box else Box(min(box.left, rect.x + pad), min(box.top, rect.y + pad), max(box.right, rect.right - pad), max(box.bottom, rect.bottom - pad))
        val x = floor((b.left - rect.x) / sx).toInt().coerceIn(0, image.width - 1)
        val y = floor((b.top - rect.y) / sy).toInt().coerceIn(0, image.height - 1)
        return PixelRect(x, y, max(1, min(image.width - x, ceil(b.width / sx).toInt())), max(1, min(image.height - y, ceil(b.height / sy).toInt())))
    }

    /** [rect] with more room on the sides that cut letters: inside the bubble, or a little way around a text without one. */
    private fun grown(
        rect: PixelRect,
        cut: Cut,
        b: Box,
        bubble: Box?,
        page: PageSource,
    ): PixelRect {
        val step = (min(b.width, b.height) * 0.5f).coerceIn(12f, 60f).toInt()
        val limit = bubble?.union(b) ?: Box(b.left - 2 * step, b.top - 2 * step, b.right + 2 * step, b.bottom + 2 * step)
        val x0 = if (cut.left) max(min(rect.x, limit.left.toInt()), rect.x - step) else rect.x
        val y0 = if (cut.top) max(min(rect.y, limit.top.toInt()), rect.y - step) else rect.y
        val x1 = if (cut.right) min(max(rect.right, limit.right.toInt()), rect.right + step) else rect.right
        val y1 = if (cut.bottom) min(max(rect.bottom, limit.bottom.toInt()), rect.bottom + step) else rect.bottom
        val x = x0.coerceIn(0, page.width - 1)
        val y = y0.coerceIn(0, page.height - 1)
        return PixelRect(x, y, min(page.width, x1) - x, min(page.height, y1) - y)
    }

    /** A bubble without its outline and rim. */
    private fun inner(b: Box) = Box(b.left + b.width * 0.1f, b.top + b.height * 0.1f, b.right - b.width * 0.1f, b.bottom - b.height * 0.1f)

    private fun Box.shareOf(r: PixelRect) = intersection(Box(r.x.toFloat(), r.y.toFloat(), r.right.toFloat(), r.bottom.toFloat()))

    private fun margin(b: Box) = (max(b.width, b.height) * 0.06f).coerceIn(6f, 24f)

    /** Hatching and screentone read as one or two characters over and over ("++++++", "十十十十"). */
    private fun isTexture(text: String): Boolean = text.length >= 8 && text.toSet().size <= max(2, text.length / 6)

    /** The region plus a margin, so letters cut by the detector's box are whole. */
    private fun cropRect(
        b: Box,
        page: PageSource,
    ): PixelRect {
        val pad = margin(b)
        val x0 = floor(b.left - pad).toInt().coerceIn(0, page.width - 1)
        val y0 = floor(b.top - pad).toInt().coerceIn(0, page.height - 1)
        val x1 = ceil(b.right + pad).toInt().coerceIn(x0 + 1, page.width)
        val y1 = ceil(b.bottom + pad).toInt().coerceIn(y0 + 1, page.height)
        return PixelRect(x0, y0, x1 - x0, y1 - y0)
    }

    private fun sampleFor(rect: PixelRect): Int {
        var s = 1
        while (rect.width.toLong() * rect.height / (s.toLong() * s) > config.maxRegionPixels) s *= 2
        return s
    }

    /** Panels from a small grey copy of the whole page (short side 300 to 800 px). */
    private fun panels(
        page: PageSource,
        direction: ReadingDirection,
        budget: DecodeBudget,
    ): List<Box> {
        var s = 1
        while (min(page.width, page.height) / (s * 2) >= PANEL_SIDE) s *= 2
        // Reading order still works without panels, so a tight budget only skips them.
        if (budget.refuse(4L * page.width * page.height / (s * s)) != null) return emptyList()
        val pixels = page.decode(PixelRect(0, 0, page.width, page.height), s)
        val fx = page.width.toFloat() / pixels.width
        val fy = page.height.toFloat() / pixels.height
        return PanelFinder.find(GrayImage.of(pixels), direction).map { Box(it.x * fx, it.y * fy, it.right * fx, it.bottom * fy) }
    }

    private companion object {
        const val TAG = "Ocr"
        const val PAGE_BONUS = 0.08f
        const val CLEAR_PAGE_BONUS = 0.25f
        const val PANEL_SIDE = 400

        /** A line read this surely on splattered ground is not read again without the splatter. */
        const val SURE = 0.92f
        const val MAX_GROWTH = 6

        /** [readEvenly]: the usual gap between lines in line widths, the most lines tried, and the thinnest line in pixels. */
        const val SPACING = 0.42f

        /** Lines that cover less of the detector's box than this are not the whole text. */
        const val COVERED = 0.45f
        const val MAX_EVEN = 6
        const val MIN_LINE = 10

        /** Between the darkest and the lightest pixel; with less there is nothing drawn here. */
        const val MIN_CONTRAST = 60
        const val DOUBTFUL = 0.7f
        const val SURER = 0.12f
        const val MUCH_SURER = 0.3f

        /** Sum of [RegionLayout.lean] over a page's dialogue from which its writing direction is clear. */
        const val CLEAR_PAGE = 0.5

        /** A text usually takes a third of its bubble or more. */
        const val PART = 0.25f

        /** A text that turned out this much larger than the detector's box gets a box of its own. */
        const val GREW = 1.15f
    }
}

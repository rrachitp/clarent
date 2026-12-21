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
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class OcrConfig(
    /** Blocks the model is less sure of than this are dropped. */
    val minConfidence: Float = 0.5f,
    /** Free text is often artwork the detector mistook for lettering, so it must be clearer. */
    val minFreeConfidence: Float = 0.6f,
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
    )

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
        val regions = detection.texts
        regions.forEachIndexed { i, region ->
            currentCoroutineContext().ensureActive()
            val rect = cropRect(region, page)
            val sample = sampleFor(rect)
            budget.refuse(4L * rect.width * rect.height / (sample * sample))?.let { throw DetectionRefusedException(it) }
            val t0 = clock()
            val pixels = page.decode(rect, sample)
            decodeMs += clock() - t0
            peak = max(peak, pixels.bytes)
            readRegion(region, GrayImage.of(pixels), rect)?.let { reads += it }
            onProgress(i + 1, regions.size)
        }
        val inferMs = clock() - start - decodeMs
        val settled = settleDirection(reads)
        val kept = settled.filter { (region, r) -> readable(region.kind, r) }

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
                TextBlock(position, region.id, region.bubbleId, region.kind, region.box, r.vertical, r.lines, r.confidence)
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

    /**
     * Regions whose shape did not settle vertical or horizontal were read both ways. Chinese characters read well in
     * either order, so confidence alone cannot decide a square block: the gaps in it and the rest of the page count too.
     */
    private fun settleDirection(reads: List<Read>): List<Pair<TextRegion, Reading>> {
        val page = reads.filter { it.region.kind == TextKind.DIALOGUE }.sumOf { it.lean.toDouble() }
        return reads.map { r ->
            val o = r.other ?: return@map r.region to r.best
            val pick =
                listOf(r.best, o).maxBy {
                    val sign = if (it.vertical) 1 else -1
                    it.confidence + sign * (r.lean + if (page > 0) PAGE_BONUS else -PAGE_BONUS)
                }
            r.region to pick
        }
    }

    private fun readRegion(
        region: TextRegion,
        image: GrayImage,
        rect: PixelRect,
    ): Read? {
        val sx = rect.width.toFloat() / image.width
        val sy = rect.height.toFloat() / image.height
        val b = region.box
        val x = floor((b.left - rect.x) / sx).toInt().coerceIn(0, image.width - 1)
        val y = floor((b.top - rect.y) / sy).toInt().coerceIn(0, image.height - 1)
        val core = PixelRect(x, y, max(1, min(image.width - x, ceil(b.width / sx).toInt())), max(1, min(image.height - y, ceil(b.height / sy).toInt())))
        val layout = LineFinder.find(image, core) ?: return null
        val ink = if (layout.lightOnDark) image.inverted() else image

        fun read(l: LineLayout): Reading {
            val lines =
                l.lines.map { r ->
                    val crop = ink.crop(r)
                    val t = recognizer.read(if (l.vertical) crop.rotateLeft() else crop)
                    TextLine(Box(rect.x + r.x * sx, rect.y + r.y * sy, rect.x + r.right * sx, rect.y + r.bottom * sy), t.text.trim(), t.confidence)
                }.filter { it.text.isNotEmpty() && !isTexture(it.text) && (region.kind == TextKind.DIALOGUE || it.confidence >= config.minFreeConfidence) }
            val chars = lines.sumOf { it.text.length }
            return Reading(l.vertical, lines, if (chars == 0) 0f else (lines.sumOf { (it.confidence * it.text.length).toDouble() } / chars).toFloat())
        }
        return when (layout.isVertical) {
            true -> Read(region, read(layout.vertical), null, layout.lean)
            false -> Read(region, read(layout.horizontal), null, layout.lean)
            null -> Read(region, read(layout.vertical), read(layout.horizontal), layout.lean)
        }
    }

    /** Hatching and screentone read as one or two characters over and over ("++++++", "十十十十"). */
    private fun isTexture(text: String): Boolean = text.length >= 8 && text.toSet().size <= max(2, text.length / 6)

    /** The region plus a margin, so letters cut by the detector's box are whole. */
    private fun cropRect(
        region: TextRegion,
        page: PageSource,
    ): PixelRect {
        val b = region.box
        val pad = (max(b.width, b.height) * 0.06f).coerceIn(6f, 24f)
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
        const val PANEL_SIDE = 400
    }
}

package dev.rrachitp.mtl.ml.detect

import dev.rrachitp.mtl.core.logging.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * A page image the detector can read part by part. The Android one ([BitmapPageSource]) decodes regions with
 * BitmapRegionDecoder, so a 1080 x 20000 strip is never in memory at once (DESIGN.md §6).
 */
interface PageSource : AutoCloseable {
    val width: Int
    val height: Int

    /** Decodes [rect] of the page, subsampled by [sampleSize] (a power of two). */
    fun decode(
        rect: PixelRect,
        sampleSize: Int,
    ): Pixels

    override fun close() {}
}

/** Asked before each tile is decoded: null to go ahead, or why not (the memory budget, DESIGN.md §6). */
fun interface DecodeBudget {
    fun refuse(bytes: Long): String?

    companion object {
        val Unlimited = DecodeBudget { null }
    }
}

class DetectionRefusedException(
    message: String,
) : Exception(message)

data class TileProgress(
    val done: Int,
    val total: Int,
)

/**
 * Runs the detector over one page (ROADMAP M05): plans tiles, decodes and detects them one at a time (only one tile's
 * pixels are alive at once), moves boxes into page pixels and post-processes. Cancellation is checked between tiles.
 */
class TextDetector(
    private val config: DetectorConfig = DetectorConfig(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val post = PostProcessor(config)

    suspend fun detect(
        page: PageSource,
        model: DetectorModel,
        budget: DecodeBudget = DecodeBudget.Unlimited,
        onProgress: (TileProgress) -> Unit = {},
    ): PageDetection {
        val start = clock()
        val plan = TilePlanner.plan(page.width, page.height, config.copy(inputSize = model.inputSize))
        val s = plan.sampleSize
        var decodeMs = 0L
        var inferMs = 0L
        var peak = 0L
        var raw = 0
        val results = ArrayList<TileDetections>(plan.tiles.size)
        for (tile in plan.tiles) {
            currentCoroutineContext().ensureActive()
            val r = tile.rect
            val bytes = 4L * ((r.width + s - 1) / s) * ((r.height + s - 1) / s)
            budget.refuse(bytes)?.let { throw DetectionRefusedException(it) }
            val t0 = clock()
            val pixels = page.decode(r, s)
            val t1 = clock()
            peak = maxOf(peak, pixels.bytes)
            // The model returns boxes in decoded-tile pixels; scale by the actual decode factor, then offset.
            val fx = r.width.toFloat() / pixels.width
            val fy = r.height.toFloat() / pixels.height
            val found =
                model.detect(pixels).map { d ->
                    val b = d.box
                    d.copy(box = Box(b.left * fx + r.x, b.top * fy + r.y, b.right * fx + r.x, b.bottom * fy + r.y))
                }
            val t2 = clock()
            decodeMs += t1 - t0
            inferMs += t2 - t1
            raw += found.size
            results += TileDetections(tile, found)
            onProgress(TileProgress(tile.index + 1, plan.tiles.size))
        }
        val t3 = clock()
        val (bubbles, texts) = post.process(page.width, page.height, results)
        val end = clock()
        val stats = DetectionStats(plan.tiles.size, s, decodeMs, inferMs, end - t3, end - start, peak, raw)
        Log.d(TAG) { "page ${page.width}x${page.height}: ${bubbles.size} bubbles, ${texts.size} texts; $stats" }
        return PageDetection(page.width, page.height, bubbles, texts, stats, post.unsure(page.width, page.height, results, bubbles, texts))
    }

    private companion object {
        const val TAG = "Detect"
    }
}

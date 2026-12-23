package dev.rrachitp.mtl.ml.detect

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Detector settings. The defaults were chosen on the fixture set (ADR 0009). */
data class DetectorConfig(
    /** The model's square input side. */
    val inputSize: Int = 640,
    /** A tile is this many times as long as the page is wide (a manga page is about 1.41). */
    val tileAspect: Float = 1.4f,
    /** Neighbouring tiles share at least this fraction of a tile, so a bubble cut by one tile is whole in the next. */
    val overlap: Float = 0.3f,
    /** Pages no longer than this (long side / short side) run as one tile. */
    val singleTileMaxAspect: Float = 1.6f,
    /** Boxes below this score are dropped. */
    val scoreThreshold: Float = 0.5f,
    /** Text boxes from here up to [scoreThreshold] are worth a look by the reader ([PageDetection.unsure]). */
    val unsureThreshold: Float = 0.1f,
    /** The same for text outside bubbles, where low scores are mostly artwork. */
    val unsureFreeThreshold: Float = 0.2f,
    /** Same-class boxes overlapping more than this (IoU) are duplicates; the higher score wins. */
    val nmsIou: Float = 0.5f,
    /** A box this close (fraction of the tile length, at least 3 px) to a tile's inner edge counts as cut by it. */
    val cutEdgeFraction: Float = 0.004f,
    /** Join every piece of text the model found inside one bubble into one region. */
    val mergeTextPerBubble: Boolean = true,
    /** Look at the four corners of an ordinary page enlarged as well: small or ragged texts are missed on the whole page (ADR 0017). */
    val closerLook: Boolean = true,
) {
    init {
        require(inputSize in 64..4096) { "inputSize $inputSize" }
        require(tileAspect >= 1f) { "tileAspect $tileAspect" }
        require(overlap in 0.05f..0.6f) { "overlap $overlap" }
        require(singleTileMaxAspect >= tileAspect) { "singleTileMaxAspect must be >= tileAspect" }
        require(scoreThreshold in 0f..1f && nmsIou in 0f..1f)
    }
}

/**
 * One part of the page that goes through the model on its own. [cutBefore]/[cutAfter] say whether the tile's
 * leading/trailing edge (top/bottom for a tall strip, left/right for a wide spread) cuts through the page, so boxes
 * touching that edge may be incomplete.
 */
data class Tile(
    val index: Int,
    val rect: PixelRect,
    val vertical: Boolean,
    val cutBefore: Boolean,
    val cutAfter: Boolean,
)

data class TilePlan(
    val pageWidth: Int,
    val pageHeight: Int,
    val tiles: List<Tile>,
    /** Power-of-two decode subsampling: the largest that keeps a tile's short side at least the model's input. */
    val sampleSize: Int,
)

/**
 * Splits tall manhua/webtoon strips (and very wide spreads) into overlapping tiles along their long side (ROADMAP
 * M05). Ordinary pages are one tile. Tiles are spread evenly, so every overlap is at least [DetectorConfig.overlap].
 */
object TilePlanner {
    fun plan(
        width: Int,
        height: Int,
        config: DetectorConfig = DetectorConfig(),
    ): TilePlan {
        require(width > 0 && height > 0) { "page $width x $height" }
        val vertical = height >= width
        val long = max(width, height)
        val short = minOf(width, height)
        val sample = sampleSize(short, config.inputSize)
        if (long <= short * config.singleTileMaxAspect) {
            return TilePlan(width, height, listOf(Tile(0, PixelRect(0, 0, width, height), vertical, false, false)), sample)
        }
        val length = (short * config.tileAspect).roundToInt().coerceAtMost(long)
        val stride = length * (1f - config.overlap)
        val count = ceil((long - length) / stride).toInt() + 1
        val step = if (count == 1) 0.0 else (long - length).toDouble() / (count - 1)
        val tiles =
            (0 until count).map { i ->
                val start = if (i == count - 1) long - length else (i * step).roundToInt()
                val rect = if (vertical) PixelRect(0, start, width, length) else PixelRect(start, 0, length, height)
                Tile(i, rect, vertical, cutBefore = i > 0, cutAfter = i < count - 1)
            }
        return TilePlan(width, height, tiles, sample)
    }

    /** Four overlapping parts of a page that is one tile; none for strips, whose tiles are large already. */
    fun closer(
        width: Int,
        height: Int,
    ): List<PixelRect> {
        val w = (width * CLOSER).roundToInt()
        val h = (height * CLOSER).roundToInt()
        return listOf(0, height - h).flatMap { y -> listOf(0, width - w).map { x -> PixelRect(x, y, w, h) } }
    }

    private const val CLOSER = 0.6

    /** The largest power of two that keeps [shortSide] / sample at or above [inputSize]. */
    fun sampleSize(
        shortSide: Int,
        inputSize: Int,
    ): Int {
        var s = 1
        while (shortSide / (s * 2) >= inputSize) s *= 2
        return s
    }
}

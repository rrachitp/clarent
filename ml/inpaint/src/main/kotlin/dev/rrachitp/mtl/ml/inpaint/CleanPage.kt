package dev.rrachitp.mtl.ml.inpaint

import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import kotlin.math.max
import kotlin.math.min

/** Repainted pixels of the page: ARGB, row by row; alpha 0 means "keep what the page has". */
class Patch(
    val rect: PixelRect,
    val argb: IntArray,
) {
    init {
        require(argb.size == rect.width * rect.height) { "patch $rect with ${argb.size} pixels" }
    }
}

enum class FillMethod {
    /** Plain or evenly shaded ground, repainted in its own colour. */
    FLAT,

    /** Artwork, continued from the pattern beside it. */
    PATTERN,

    /** Artwork, repainted by the inpainting model. */
    MODEL,

    /** Left as it is: too large to work on. */
    SKIPPED,
}

data class InpaintStats(
    /** How each text was removed, by [dev.rrachitp.mtl.ml.ocr.TextBlock.order]. */
    val methods: Map<Int, FillMethod>,
    /** Runs of the model. */
    val windows: Int,
    /** Finding the letters and filling plain ground. */
    val flatMs: Long,
    /** Artwork, with the model or without (loading it is not included). */
    val artworkMs: Long,
    val totalMs: Long,
) {
    fun count(method: FillMethod) = methods.values.count { it == method }
}

/**
 * A page without its lettering, as the parts that changed: a whole strip never has to be in memory. Later patches lie
 * on top of earlier ones.
 */
class CleanPage(
    val width: Int,
    val height: Int,
    val patches: List<Patch>,
    val stats: InpaintStats,
) {
    /** Lays the repainted parts over [pixels], which show [rect] of the page at full size. */
    fun applyTo(
        pixels: Pixels,
        rect: PixelRect,
    ) = overlay(patches, pixels.argb, rect)

    internal companion object {
        fun overlay(
            patches: List<Patch>,
            argb: IntArray,
            rect: PixelRect,
        ) {
            require(argb.size == rect.width * rect.height) { "${argb.size} pixels for $rect" }
            for (p in patches) {
                val x0 = max(rect.x, p.rect.x)
                val x1 = min(rect.right, p.rect.right)
                for (y in max(rect.y, p.rect.y) until min(rect.bottom, p.rect.bottom)) {
                    for (x in x0 until x1) {
                        val c = p.argb[(y - p.rect.y) * p.rect.width + x - p.rect.x]
                        if (c != 0) argb[(y - rect.y) * rect.width + x - rect.x] = c
                    }
                }
            }
        }
    }
}

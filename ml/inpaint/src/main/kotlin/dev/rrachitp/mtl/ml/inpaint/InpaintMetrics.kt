package dev.rrachitp.mtl.ml.inpaint

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Compares a cleaned page with the same page drawn without text (the M09 fixture set). All images are ARGB of the same
 * size, normally the text's box plus [MARGIN].
 */
object InpaintMetrics {
    const val MARGIN = 12

    /** Differences from this on (of 255) are visible. */
    private const val VISIBLE = 40

    data class Score(
        val inkPixels: Long = 0,
        /** Letter pixels that still look more like the lettering than like the clean page. */
        val leftPixels: Long = 0,
        val nearPixels: Long = 0,
        val errorSum: Long = 0,
        /** Visibly changed pixels further than 4 pixels from any letter. */
        val damagedPixels: Long = 0,
        val texts: Int = 0,
    ) {
        /** Share of the lettering still there, in percent. */
        val leftPct get() = if (inkPixels == 0L) 0.0 else 100.0 * leftPixels / inkPixels

        /** Average difference from the clean page where the letters were, 0..255. */
        val error get() = if (nearPixels == 0L) 0.0 else errorSum.toDouble() / nearPixels

        /** Damage outside the letters, in percent of the lettering's size. */
        val damagePct get() = if (inkPixels == 0L) 0.0 else 100.0 * damagedPixels / inkPixels

        operator fun plus(o: Score) = Score(inkPixels + o.inkPixels, leftPixels + o.leftPixels, nearPixels + o.nearPixels, errorSum + o.errorSum, damagedPixels + o.damagedPixels, texts + o.texts)
    }

    fun score(
        page: IntArray,
        clean: IntArray,
        result: IntArray,
        width: Int,
    ): Score {
        require(page.size == clean.size && page.size == result.size && page.size % width == 0) { "images differ in size" }
        val ink = Mask(width, page.size / width, BooleanArray(page.size) { difference(page[it], clean[it]) > VISIBLE })
        val near = ink.dilate(4)
        var left = 0L
        var sum = 0L
        var damaged = 0L
        for (i in page.indices) {
            val e = difference(result[i], clean[i])
            if (ink.on[i] && difference(result[i], page[i]) < e) left++
            if (near.on[i]) {
                sum += e
            } else if (e > VISIBLE) {
                damaged++
            }
        }
        return Score(ink.on.count { it }.toLong(), left, near.on.count { it }.toLong(), sum, damaged, 1)
    }

    private fun difference(
        a: Int,
        b: Int,
    ): Int = max(max(abs(c(a, 16) - c(b, 16)), abs(c(a, 8) - c(b, 8))), abs(c(a, 0) - c(b, 0)))

    private fun c(
        v: Int,
        shift: Int,
    ) = min(255, (v shr shift) and 0xFF)
}

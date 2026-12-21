package dev.rrachitp.mtl.ml.detect

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Decoded pixels of one tile: ARGB_8888 ints, row by row. */
class Pixels(
    val width: Int,
    val height: Int,
    val argb: IntArray,
) {
    init {
        require(width > 0 && height > 0 && argb.size == width * height) { "pixels $width x $height, ${argb.size} values" }
    }

    val bytes: Long get() = argb.size.toLong() * 4
}

/**
 * Turns tile pixels into the detector's input (ADR 0009): resized to [size] x [size] (the model was trained on
 * resized, not cropped, pages), RGB scaled to 0..1, planar (CHW), no mean/std normalisation (the model's
 * preprocessor config). The resize is a separable triangle filter whose width follows the scale, like Pillow's
 * BILINEAR, so thin lettering is averaged rather than skipped when a tile is shrunk.
 */
object Preprocess {
    fun toModelInput(
        pixels: Pixels,
        size: Int,
    ): FloatArray {
        val w = pixels.width
        val h = pixels.height
        val xs = weights(w, size)
        val ys = weights(h, size)
        // Horizontal pass: h rows x size columns x 3 channels.
        val tmp = FloatArray(h * size * 3)
        val src = pixels.argb
        for (y in 0 until h) {
            val row = y * w
            val out = y * size * 3
            for (x in 0 until size) {
                val f = xs[x]
                var r = 0f
                var g = 0f
                var b = 0f
                for (k in f.weights.indices) {
                    val p = src[row + f.first + k]
                    val wt = f.weights[k]
                    r += ((p shr 16) and 0xFF) * wt
                    g += ((p shr 8) and 0xFF) * wt
                    b += (p and 0xFF) * wt
                }
                val o = out + x * 3
                tmp[o] = r
                tmp[o + 1] = g
                tmp[o + 2] = b
            }
        }
        // Vertical pass into planar RGB, scaled to 0..1.
        val plane = size * size
        val input = FloatArray(plane * 3)
        for (y in 0 until size) {
            val f = ys[y]
            for (x in 0 until size) {
                var r = 0f
                var g = 0f
                var b = 0f
                for (k in f.weights.indices) {
                    val o = ((f.first + k) * size + x) * 3
                    val wt = f.weights[k]
                    r += tmp[o] * wt
                    g += tmp[o + 1] * wt
                    b += tmp[o + 2] * wt
                }
                val i = y * size + x
                input[i] = (r / 255f).coerceIn(0f, 1f)
                input[plane + i] = (g / 255f).coerceIn(0f, 1f)
                input[2 * plane + i] = (b / 255f).coerceIn(0f, 1f)
            }
        }
        return input
    }

    private class Taps(
        val first: Int,
        val weights: FloatArray,
    )

    /** Pillow-style triangle filter taps for resizing [inSize] samples to [outSize]. */
    private fun weights(
        inSize: Int,
        outSize: Int,
    ): Array<Taps> {
        val scale = inSize.toDouble() / outSize
        val support = max(scale, 1.0)
        return Array(outSize) { o ->
            val center = (o + 0.5) * scale
            val lo = max(0, floor(center - support).toInt())
            val hi = min(inSize, ceil(center + support).toInt())
            val ws = DoubleArray(hi - lo) { k -> max(0.0, 1.0 - abs((lo + k + 0.5 - center) / support)) }
            val sum = ws.sum().takeIf { it > 0 } ?: 1.0
            Taps(lo, FloatArray(ws.size) { (ws[it] / sum).toFloat() })
        }
    }
}

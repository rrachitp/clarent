package dev.rrachitp.mtl.ml.inpaint

import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.Tensor

/** Repaints the holes of one square window. [LamaInpainter] is the real one; tests use fakes. */
interface Inpainter {
    /** Side of the window in pixels. */
    val size: Int

    /** [argb] and [hole] are [size] x [size]; returns the whole window repainted (only the holes are used). */
    fun paint(
        argb: IntArray,
        hole: BooleanArray,
    ): IntArray
}

/**
 * LaMa trained on manga (ADR 0013). One input, 1 x 4 x 512 x 512: red, green and blue as 0..1 with the holes black, then
 * the holes as 1. One output, 1 x 3 x 512 x 512, 0..1.
 */
class LamaInpainter(
    override val size: Int = SIZE,
    private val run: (Tensor.Floats) -> Tensor,
) : Inpainter {
    override fun paint(
        argb: IntArray,
        hole: BooleanArray,
    ): IntArray {
        val n = size * size
        require(argb.size == n && hole.size == n) { "window of ${argb.size} pixels" }
        val input = FloatArray(4 * n)
        for (i in 0 until n) {
            if (hole[i]) {
                input[3 * n + i] = 1f
            } else {
                input[i] = ((argb[i] shr 16) and 0xFF) / 255f
                input[n + i] = ((argb[i] shr 8) and 0xFF) / 255f
                input[2 * n + i] = (argb[i] and 0xFF) / 255f
            }
        }
        val s = size.toLong()
        val out = run(Tensor.Floats(longArrayOf(1, 4, s, s), input)) as? Tensor.Floats ?: throw EngineException("not an inpainting model: its output is not float")
        if (out.data.size != 3 * n) throw EngineException("not a supported inpainting model: output ${out.shape.contentToString()}")
        return IntArray(n) { i -> (0xFF shl 24) or (byte(out.data[i]) shl 16) or (byte(out.data[n + i]) shl 8) or byte(out.data[2 * n + i]) }
    }

    private fun byte(v: Float): Int = if (v.isFinite()) (v * 255f + 0.5f).toInt().coerceIn(0, 255) else throw EngineException("the inpainting model returned a broken number")

    companion object {
        const val SIZE = 512
    }
}

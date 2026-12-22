package dev.rrachitp.mtl.ml.inpaint

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A yes/no image, row by row. */
internal class Mask(
    val width: Int,
    val height: Int,
    val on: BooleanArray = BooleanArray(width * height),
) {
    fun any() = on.any { it }

    fun fill(
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
    ) {
        for (y in max(0, y0) until min(height, y1)) for (x in max(0, x0) until min(width, x1)) on[y * width + x] = true
    }

    /** Grown by [r] pixels in every direction (a disc). */
    fun dilate(r: Int): Mask {
        val out = Mask(width, height)
        // How far each pixel is from the nearest one that is on, along its row.
        val near = IntArray(on.size)
        for (y in 0 until height) {
            var d = FAR
            for (x in 0 until width) {
                d = if (on[y * width + x]) 0 else min(FAR, d + 1)
                near[y * width + x] = d
            }
            d = FAR
            for (x in width - 1 downTo 0) {
                d = if (on[y * width + x]) 0 else min(FAR, d + 1)
                near[y * width + x] = min(near[y * width + x], d)
            }
        }
        for (dy in -r..r) {
            val reach = sqrt((r * r - dy * dy).toDouble() + 0.5).toInt()
            for (y in max(0, -dy) until min(height, height - dy)) {
                for (x in 0 until width) if (near[(y + dy) * width + x] <= reach) out.on[y * width + x] = true
            }
        }
        return out
    }

    private companion object {
        const val FAR = 1 shl 20
    }
}

/** Connected parts of a [Mask] (8 neighbours), numbered from 1; part 0 is what is off. */
internal class Parts(
    mask: Mask,
) {
    class Part(
        var x0: Int,
        var y0: Int,
        var x1: Int = 0,
        var y1: Int = 0,
        var pixels: Int = 0,
    ) {
        val width get() = x1 - x0
        val height get() = y1 - y0
        val size get() = max(width, height)
    }

    val label = IntArray(mask.on.size)
    val parts = ArrayList<Part>()

    init {
        val w = mask.width
        val h = mask.height
        val stack = IntArray(mask.on.size)
        for (start in mask.on.indices) {
            if (!mask.on[start] || label[start] != 0) continue
            val p = Part(w, h)
            parts += p
            var sp = 0
            stack[sp++] = start
            label[start] = parts.size
            while (sp > 0) {
                val i = stack[--sp]
                val x = i % w
                val y = i / w
                p.x0 = min(p.x0, x)
                p.y0 = min(p.y0, y)
                p.x1 = max(p.x1, x + 1)
                p.y1 = max(p.y1, y + 1)
                p.pixels++
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) {
                    for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                        val n = ny * w + nx
                        if (mask.on[n] && label[n] == 0) {
                            label[n] = parts.size
                            stack[sp++] = n
                        }
                    }
                }
            }
        }
    }
}

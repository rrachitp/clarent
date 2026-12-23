package dev.rrachitp.mtl.ml.ocr

import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import kotlin.math.max
import kotlin.math.min

/** An 8-bit grey image (0 black, 255 white), row by row. Text recognition needs no colour. */
class GrayImage(
    val width: Int,
    val height: Int,
    val data: ByteArray,
) {
    init {
        require(width > 0 && height > 0 && data.size == width * height) { "grey image $width x $height, ${data.size} values" }
    }

    fun at(
        x: Int,
        y: Int,
    ): Int = data[y * width + x].toInt() and 0xFF

    fun crop(r: PixelRect): GrayImage {
        require(r.x >= 0 && r.y >= 0 && r.right <= width && r.bottom <= height) { "crop $r outside $width x $height" }
        val out = ByteArray(r.width * r.height)
        for (y in 0 until r.height) System.arraycopy(data, (r.y + y) * width + r.x, out, y * r.width, r.width)
        return GrayImage(r.width, r.height, out)
    }

    /** Turned a quarter to the left, so a vertical line lies down with its first character at the left. */
    fun rotateLeft(): GrayImage {
        val out = ByteArray(data.size)
        for (y in 0 until height) for (x in 0 until width) out[(width - 1 - x) * height + y] = data[y * width + x]
        return GrayImage(height, width, out)
    }

    fun inverted(): GrayImage = GrayImage(width, height, ByteArray(data.size) { (255 - (data[it].toInt() and 0xFF)).toByte() })

    /** The same image with the [marked] pixels in the colour of the paper (the usual brightness of the lighter class). */
    fun without(marked: BooleanArray): GrayImage {
        val t = otsu()
        val light = data.indices.filter { !marked[it] && (data[it].toInt() and 0xFF) > t }.map { data[it].toInt() and 0xFF }.sorted()
        val paper = (if (light.isEmpty()) 255 else light[light.size / 2]).toByte()
        val out = data.copyOf()
        for (y in 0 until height) {
            for (x in 0 until width) {
                // One pixel more on every side: the soft edge of the mark.
                val near = (max(0, y - 1)..min(height - 1, y + 1)).any { yy -> (max(0, x - 1)..min(width - 1, x + 1)).any { marked[yy * width + it] } }
                if (near) out[y * width + x] = paper
            }
        }
        return GrayImage(width, height, out)
    }

    /** Otsu's threshold: values at or below it are the darker class. */
    fun otsu(): Int {
        val h = LongArray(256)
        for (b in data) h[b.toInt() and 0xFF]++
        val total = data.size.toDouble()
        var sum = 0.0
        for (i in 0..255) sum += i.toDouble() * h[i]
        var w = 0.0
        var m = 0.0
        var best = -1.0
        var at = 127
        for (i in 0..254) {
            w += h[i]
            m += i.toDouble() * h[i]
            if (w == 0.0 || w == total) continue
            val d = sum * w - m * total
            val v = d * d / (w * (total - w))
            if (v > best) {
                best = v
                at = i
            }
        }
        return at
    }

    companion object {
        /** Rec. 601 luma of ARGB pixels. */
        fun of(p: Pixels): GrayImage = GrayImage(
            p.width,
            p.height,
            ByteArray(p.argb.size) {
                val c = p.argb[it]
                ((((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114 + 500) / 1000).toByte()
            },
        )
    }
}

package dev.rrachitp.mtl.ml.detect

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import dev.rrachitp.mtl.core.storage.image.ImageHeader
import dev.rrachitp.mtl.core.storage.image.ImageLimits
import java.io.File

/**
 * A page file read region by region (DESIGN.md §6): BitmapRegionDecoder keeps the compressed image and decodes only
 * the requested tile, so a 1080 x 20000 strip needs one tile's pixels at a time, not 86 MB. The header is checked
 * against [ImageLimits] first (65 000 px side, 150 MP), like every page the app opens (M03). Not thread-safe; one
 * owner closes it.
 */
class BitmapPageSource private constructor(
    private val decoder: BitmapRegionDecoder,
) : PageSource {
    override val width: Int = decoder.width
    override val height: Int = decoder.height

    override fun decode(
        rect: PixelRect,
        sampleSize: Int,
    ): Pixels {
        check(!decoder.isRecycled) { "page source is closed" }
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        // A reduced part may be a pixel larger than calculated; whoever asks for one goes by the size of the result.
        val bitmap =
            (if (sampleSize <= 1) decoder.decodeExactly(rect, options) else decoder.decodeRegion(Rect(rect.x, rect.y, rect.right, rect.bottom), options))
                ?: throw IllegalStateException("could not decode region $rect")
        try {
            val w = bitmap.width
            val h = bitmap.height
            val argb = IntArray(w * h)
            bitmap.getPixels(argb, 0, w, 0, 0, w, h)
            return Pixels(w, h, argb)
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() {
        decoder.recycle()
    }

    companion object {
        /** Throws ImageRejectedException for a file that is not an image or is too large, IOException if unreadable. */
        fun open(
            file: File,
            limits: ImageLimits = ImageLimits(),
        ): BitmapPageSource {
            file.inputStream().use { limits.check(ImageHeader.probe(it)) }
            return BitmapPageSource(BitmapRegionDecoder.newInstance(file.absolutePath))
        }
    }
}

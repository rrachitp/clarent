package dev.rrachitp.mtl.ml.detect

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect

/**
 * [rect] of the picture at full size, neither more nor less, or null if it can't be decoded. Android decodes WebP pictures from an even
 * column and row on: for a part that begins at an odd one it returns a column or a row more, without a word (M11.fix.webp-region).
 */
fun BitmapRegionDecoder.decodeExactly(
    rect: PixelRect,
    options: BitmapFactory.Options,
): Bitmap? {
    require(options.inSampleSize <= 1) { "full size only" }
    val x = rect.x and 1.inv()
    val y = rect.y and 1.inv()
    val region = decodeRegion(Rect(x, y, rect.right, rect.bottom), options) ?: return null
    if (region.width == rect.width && region.height == rect.height) return region
    return try {
        Bitmap.createBitmap(region, rect.x - x, rect.y - y, rect.width, rect.height)
    } finally {
        region.recycle()
    }
}

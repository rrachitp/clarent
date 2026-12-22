package dev.rrachitp.mtl.ml.typeset

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.core.storage.image.ImageHeader
import dev.rrachitp.mtl.core.storage.image.ImageLimits
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.decodeExactly
import dev.rrachitp.mtl.ml.inpaint.CleanPage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException

/** How a page is written: rows [from, to) of each part, and the reduction for pages too large to hold. */
data class ComposePlan(
    val parts: List<IntRange>,
    val sampleSize: Int,
) {
    companion object {
        /** 6 MP (24 MB) for a part of a strip; 24 MP (96 MB) for a page in one piece. */
        const val PART_PIXELS = 6_000_000L
        const val PAGE_PIXELS = 24_000_000L
        private const val STRIP = 2.2f

        /**
         * A tall strip becomes several pictures (a reader shows them without a seam), cut where no lettering stands. Any other
         * page stays one picture and is reduced if it is larger than a phone can hold.
         */
        fun of(
            width: Int,
            height: Int,
            lettering: PageLettering,
        ): ComposePlan {
            if (height > width * STRIP && width.toLong() * height > PART_PIXELS) {
                val most = (PART_PIXELS / width).toInt().coerceIn(1, height)
                val parts = ArrayList<IntRange>()
                var y = 0
                while (y < height) {
                    val limit = y + most
                    val end = if (limit >= height) height else cut(y, limit, lettering)
                    parts += y until end
                    y = end
                }
                return ComposePlan(parts, 1)
            }
            var s = 1
            while (width.toLong() / s * (height / s) > PAGE_PIXELS) s *= 2
            return ComposePlan(listOf(0 until height), s)
        }

        /** The lowest row up to [limit] that crosses no lettering; [limit] itself if the last third has none. */
        private fun cut(
            from: Int,
            limit: Int,
            lettering: PageLettering,
        ): Int {
            var y = limit
            while (y > from + (limit - from) * 2 / 3) {
                val crossing = lettering.items.map { it.bounds }.filter { it.top < y && it.bottom > y }
                if (crossing.isEmpty()) return y
                y = crossing.minOf { it.top }.toInt()
            }
            return limit
        }
    }
}

data class ComposeResult(
    /** The page had nothing to change: its own file was copied, bit for bit. */
    val copied: Boolean,
    val parts: Int,
    val sampleSize: Int,
    /** Largest picture held at one time. */
    val peakBytes: Long,
)

/** Writes a finished page: the original, the repainted parts, the lettering. One picture in memory at a time. */
class PageComposer(
    private val renderer: LetteringRenderer,
    private val limits: ImageLimits = ImageLimits(),
) {
    suspend fun compose(
        file: File,
        clean: CleanPage?,
        lettering: PageLettering,
        sink: PageSink,
    ): ComposeResult {
        val info = file.inputStream().use { limits.check(ImageHeader.probe(it)) }
        if (lettering.items.isEmpty() && clean?.patches.isNullOrEmpty()) {
            sink.page(info.format.extension) { out -> file.inputStream().use { it.copyTo(out) } }
            return ComposeResult(copied = true, parts = 1, sampleSize = 1, peakBytes = 0)
        }
        val plan = ComposePlan.of(info.width, info.height, lettering)
        var peak = 0L
        val decoder = if (plan.parts.size > 1) BitmapRegionDecoder.newInstance(file.absolutePath) else null
        try {
            for (rows in plan.parts) {
                currentCoroutineContext().ensureActive()
                val bitmap = if (decoder != null) part(decoder, rows, info.width) else whole(file, plan.sampleSize)
                try {
                    peak = maxOf(peak, bitmap.byteCount.toLong() * if (decoder != null) 2 else 1)
                    val canvas = Canvas(bitmap)
                    canvas.scale(bitmap.width / info.width.toFloat(), bitmap.height / (rows.last + 1f - rows.first))
                    canvas.translate(0f, -rows.first.toFloat())
                    if (clean != null) LetteringRenderer.drawPatches(canvas, clean, rows.first, rows.last + 1)
                    for (item in lettering.items) if (item.bounds.bottom > rows.first && item.bounds.top <= rows.last) renderer.draw(canvas, item)
                    sink.page("jpg") { out -> if (!bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) throw IOException("the page could not be encoded") }
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            decoder?.recycle()
        }
        return ComposeResult(copied = false, parts = plan.parts.size, sampleSize = plan.sampleSize, peakBytes = peak)
    }

    private fun whole(
        file: File,
        sample: Int,
    ): Bitmap {
        val options =
            BitmapFactory.Options().apply {
                inMutable = true
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        // Not decodeFile: the file has to be closed now, not some time later, because the caller deletes it (M11.fix.page-closed).
        return file.inputStream().use { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("the page could not be decoded")
    }

    private fun part(
        decoder: BitmapRegionDecoder,
        rows: IntRange,
        width: Int,
    ): Bitmap {
        val region = decoder.decodeExactly(PixelRect(0, rows.first, width, rows.last + 1 - rows.first), BitmapFactory.Options()) ?: throw IOException("the page could not be decoded")
        if (region.isMutable) return region
        return try {
            region.copy(Bitmap.Config.ARGB_8888, true)
        } finally {
            region.recycle()
        }
    }

    private companion object {
        const val QUALITY = 92
    }
}

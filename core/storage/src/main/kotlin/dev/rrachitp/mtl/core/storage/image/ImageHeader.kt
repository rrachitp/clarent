package dev.rrachitp.mtl.core.storage.image

import java.io.IOException
import java.io.InputStream

enum class ImageFormat(
    /** For files the app writes. */
    val extension: String,
) {
    JPEG("jpg"),
    PNG("png"),
    WEBP("webp"),
    GIF("gif"),
    BMP("bmp"),
    AVIF("avif"),
    HEIF("heif"),
    JXL("jxl"),
    UNKNOWN("bin"),
}

/** Size of an image read from its header only (no decoding). */
data class ImageInfo(
    val format: ImageFormat,
    val width: Int,
    val height: Int,
) {
    val pixels: Long get() = width.toLong() * height.toLong()
}

enum class ImageRejectReason { NOT_AN_IMAGE, UNSUPPORTED_FORMAT, NO_SIZE, TOO_MANY_PIXELS, SIDE_TOO_LONG }

class ImageRejectedException(
    val reason: ImageRejectReason,
    message: String,
) : IOException("$reason: $message")

/**
 * Pages larger than this are refused before anything is decoded (DESIGN.md §6-7). A 1080x20000 webtoon strip is
 * 21.6 MP; the pipeline decodes big pages in tiles, so the cap is about absurd headers, not real pages.
 */
data class ImageLimits(
    val maxPixels: Long = 150_000_000L,
    val maxSide: Int = 65_000,
) {
    /** Returns [info] if it is within the limits; otherwise throws [ImageRejectedException]. */
    fun check(info: ImageInfo): ImageInfo {
        if (info.width <= 0 || info.height <= 0) throw ImageRejectedException(ImageRejectReason.NO_SIZE, "${info.format} without a size")
        if (info.width > maxSide || info.height > maxSide) {
            throw ImageRejectedException(ImageRejectReason.SIDE_TOO_LONG, "${info.width}x${info.height} (max side $maxSide)")
        }
        if (info.pixels > maxPixels) throw ImageRejectedException(ImageRejectReason.TOO_MANY_PIXELS, "${info.width}x${info.height} (max $maxPixels pixels)")
        return info
    }
}

/**
 * Reads the width and height of JPEG, PNG, WebP, GIF, BMP and AVIF/HEIF images from the first bytes of a stream.
 * At most [MAX_SCAN] bytes are read (JPEG metadata can push the frame header back), so a hostile file can't make it
 * read forever. JPEG XL is recognised but its size is not parsed (Android can't decode it yet).
 */
object ImageHeader {
    const val HEAD = 64 * 1024
    const val MAX_SCAN = 4 * 1024 * 1024

    fun probe(input: InputStream): ImageInfo {
        val head = ByteArray(HEAD)
        val n = readUpTo(input, head)
        if (n < 12) throw ImageRejectedException(ImageRejectReason.NOT_AN_IMAGE, "only $n bytes")
        val b = Bytes(head, n)
        return when {
            b.u8(0) == 0xFF && b.u8(1) == 0xD8 -> jpeg(b, input)
            b.ascii(1, 3) == "PNG" && b.u8(0) == 0x89 -> png(b)
            b.ascii(0, 4) == "RIFF" && b.ascii(8, 4) == "WEBP" -> webp(b)
            b.ascii(0, 6) == "GIF87a" || b.ascii(0, 6) == "GIF89a" -> ImageInfo(ImageFormat.GIF, b.le16(6), b.le16(8))
            b.ascii(0, 2) == "BM" && n >= 26 -> ImageInfo(ImageFormat.BMP, b.le32(18), kotlin.math.abs(b.le32(22)))
            b.ascii(4, 4) == "ftyp" -> isoBmff(b)
            (b.u8(0) == 0xFF && b.u8(1) == 0x0A) || b.ascii(4, 4) == "JXL " -> throw ImageRejectedException(ImageRejectReason.UNSUPPORTED_FORMAT, "JPEG XL")
            else -> throw ImageRejectedException(ImageRejectReason.NOT_AN_IMAGE, "unknown format")
        }
    }

    fun probe(bytes: ByteArray): ImageInfo = probe(bytes.inputStream())

    /** Like InputStream.readNBytes (API 33+; minSdk is 31). */
    private fun readUpTo(
        input: InputStream,
        buffer: ByteArray,
    ): Int {
        var n = 0
        while (n < buffer.size) {
            val r = input.read(buffer, n, buffer.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    private fun png(b: Bytes): ImageInfo {
        if (b.size < 24 || b.ascii(12, 4) != "IHDR") throw ImageRejectedException(ImageRejectReason.NO_SIZE, "PNG without IHDR")
        return ImageInfo(ImageFormat.PNG, b.be32(16), b.be32(20))
    }

    private fun webp(b: Bytes): ImageInfo {
        if (b.size < 30) throw ImageRejectedException(ImageRejectReason.NO_SIZE, "WebP header cut off")
        return when (b.ascii(12, 4)) {
            "VP8 " -> ImageInfo(ImageFormat.WEBP, b.le16(26) and 0x3FFF, b.le16(28) and 0x3FFF)

            "VP8L" -> {
                val bits = b.le32(21)
                ImageInfo(ImageFormat.WEBP, (bits and 0x3FFF) + 1, ((bits ushr 14) and 0x3FFF) + 1)
            }

            "VP8X" -> ImageInfo(ImageFormat.WEBP, b.le24(24) + 1, b.le24(27) + 1)

            else -> throw ImageRejectedException(ImageRejectReason.NO_SIZE, "WebP without a VP8 chunk")
        }
    }

    /** Walks JPEG markers until a start-of-frame; segments after the first 64 KB are skipped on the stream. */
    private fun jpeg(
        b: Bytes,
        rest: InputStream,
    ): ImageInfo {
        val reader = JpegReader(b, rest)
        reader.skip(2)
        while (reader.position < MAX_SCAN) {
            var marker = reader.u8()
            if (marker != 0xFF) throw ImageRejectedException(ImageRejectReason.NO_SIZE, "JPEG marker expected at ${reader.position - 1}")
            while (marker == 0xFF) marker = reader.u8()
            when (marker) {
                0xD8, 0x01, in 0xD0..0xD7 -> continue
                0xD9, 0xDA -> throw ImageRejectedException(ImageRejectReason.NO_SIZE, "JPEG without a frame header")
            }
            val length = reader.be16()
            if (length < 2) throw ImageRejectedException(ImageRejectReason.NO_SIZE, "bad JPEG segment length")
            val isFrame = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (isFrame) {
                reader.skip(1)
                val height = reader.be16()
                val width = reader.be16()
                return ImageInfo(ImageFormat.JPEG, width, height)
            }
            reader.skip(length - 2L)
        }
        throw ImageRejectedException(ImageRejectReason.NO_SIZE, "no JPEG frame header in the first $MAX_SCAN bytes")
    }

    /** AVIF/HEIF: brand from 'ftyp', size from the first 'ispe' property (meta/iprp/ipco/ispe). */
    private fun isoBmff(b: Bytes): ImageInfo {
        val brands = (8 until minOf(b.size, b.be32(0)) step 4).map { b.ascii(it, 4) }
        val format =
            when {
                brands.any { it == "avif" || it == "avis" } -> ImageFormat.AVIF
                brands.any { it == "heic" || it == "heix" || it == "mif1" || it == "msf1" } -> ImageFormat.HEIF
                else -> throw ImageRejectedException(ImageRejectReason.NOT_AN_IMAGE, "ISO media file that is not an image")
            }
        val ispe = findBox(b, 0, b.size, listOf("meta", "iprp", "ipco", "ispe"))
            ?: throw ImageRejectedException(ImageRejectReason.NO_SIZE, "$format without 'ispe' in the first ${b.size} bytes")
        return ImageInfo(format, b.be32(ispe + 12), b.be32(ispe + 16))
    }

    private fun findBox(
        b: Bytes,
        start: Int,
        end: Int,
        path: List<String>,
    ): Int? {
        var p = start
        while (p + 8 <= end) {
            val size = b.be32(p)
            val type = b.ascii(p + 4, 4)
            if (size < 8 || p + size > end) return null
            if (type == path.first()) {
                if (path.size == 1) return p
                // 'meta' is a full box: 4 bytes of version/flags before its children.
                val childStart = if (type == "meta") p + 12 else p + 8
                return findBox(b, childStart, p + size, path.drop(1))
            }
            p += size
        }
        return null
    }

    private class Bytes(
        val data: ByteArray,
        val size: Int,
    ) {
        fun u8(i: Int): Int {
            if (i >= size) throw ImageRejectedException(ImageRejectReason.NO_SIZE, "header cut off")
            return data[i].toInt() and 0xFF
        }

        fun ascii(
            i: Int,
            len: Int,
        ): String = if (i + len > size) "" else String(data, i, len, Charsets.ISO_8859_1)

        fun le16(i: Int) = u8(i) or (u8(i + 1) shl 8)

        fun le24(i: Int) = le16(i) or (u8(i + 2) shl 16)

        fun le32(i: Int) = le24(i) or (u8(i + 3) shl 24)

        fun be16(i: Int) = (u8(i) shl 8) or u8(i + 1)

        fun be32(i: Int) = (be16(i) shl 16) or be16(i + 2)
    }

    /** Reads the buffered head first, then the rest of the stream (skipping without buffering). */
    private class JpegReader(
        private val head: Bytes,
        private val rest: InputStream,
    ) {
        var position = 0L

        fun u8(): Int {
            val v =
                if (position < head.size) {
                    head.u8(position.toInt())
                } else {
                    rest.read().also { if (it < 0) throw ImageRejectedException(ImageRejectReason.NO_SIZE, "JPEG ends early") }
                }
            position++
            return v
        }

        fun be16(): Int = (u8() shl 8) or u8()

        fun skip(count: Long) {
            var left = count
            while (left > 0 && position < head.size) {
                position++
                left--
            }
            while (left > 0) {
                val s = rest.skip(left)
                if (s <= 0) {
                    if (rest.read() < 0) throw ImageRejectedException(ImageRejectReason.NO_SIZE, "JPEG ends early")
                    left--
                    position++
                } else {
                    left -= s
                    position += s
                }
            }
        }
    }
}

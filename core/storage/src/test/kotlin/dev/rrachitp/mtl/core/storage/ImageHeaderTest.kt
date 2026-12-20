package dev.rrachitp.mtl.core.storage

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.TinyImages
import dev.rrachitp.mtl.core.storage.image.ImageFormat
import dev.rrachitp.mtl.core.storage.image.ImageHeader
import dev.rrachitp.mtl.core.storage.image.ImageInfo
import dev.rrachitp.mtl.core.storage.image.ImageLimits
import dev.rrachitp.mtl.core.storage.image.ImageRejectReason
import dev.rrachitp.mtl.core.storage.image.ImageRejectedException
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** M03.image.limits: page sizes come from headers only, and oversized pages are refused before decoding. */
class ImageHeaderTest {
    @Test
    fun pngSize() {
        assertThat(ImageHeader.probe(TinyImages.png(7, 9))).isEqualTo(ImageInfo(ImageFormat.PNG, 7, 9))
    }

    @Test
    fun jpegFrameAfterLargeMetadataIsFound() {
        // The frame header sits after 70 KB of APP1 data, beyond the first buffered 64 KB.
        assertThat(ImageHeader.probe(TinyImages.jpegHeader(1080, 20_000))).isEqualTo(ImageInfo(ImageFormat.JPEG, 1080, 20_000))
    }

    @Test
    fun gifBmpAndWebpVariants() {
        val gif = "GIF89a".toByteArray() + le16(320) + le16(200) + ByteArray(10)
        assertThat(ImageHeader.probe(gif)).isEqualTo(ImageInfo(ImageFormat.GIF, 320, 200))

        val bmp = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
        bmp.put('B'.code.toByte()).put('M'.code.toByte())
        bmp.putInt(18, 640).putInt(22, -480)
        assertThat(ImageHeader.probe(bmp.array())).isEqualTo(ImageInfo(ImageFormat.BMP, 640, 480))

        assertThat(
            ImageHeader.probe(
                webp("VP8X") {
                    it.position(24)
                    put24(it, 1079)
                    put24(it, 19_999)
                },
            ),
        ).isEqualTo(ImageInfo(ImageFormat.WEBP, 1080, 20_000))
        assertThat(
            ImageHeader.probe(
                webp("VP8L") {
                    it.position(20)
                    it.put(0x2F)
                    it.putInt((99) or (49 shl 14))
                },
            ),
        ).isEqualTo(ImageInfo(ImageFormat.WEBP, 100, 50))
        assertThat(
            ImageHeader.probe(
                webp("VP8 ") {
                    it.position(26)
                    it.putShort(800)
                    it.putShort(600)
                },
            ),
        ).isEqualTo(ImageInfo(ImageFormat.WEBP, 800, 600))
    }

    @Test
    fun avifSizeFromIspe() {
        fun box(type: String, body: ByteArray): ByteArray = ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()
        val ispe = box("ispe", ByteBuffer.allocate(12).putInt(0).putInt(1200).putInt(1800).array())
        val meta = box("meta", ByteArray(4) + box("hdlr", ByteArray(20)) + box("iprp", box("ipco", ispe)))
        val ftyp = box("ftyp", "avif".toByteArray() + ByteArray(4) + "mif1".toByteArray() + "avif".toByteArray())
        assertThat(ImageHeader.probe(ftyp + meta)).isEqualTo(ImageInfo(ImageFormat.AVIF, 1200, 1800))
    }

    @Test
    fun limitsRefuseAbsurdSizesButAllowTallStrips() {
        val limits = ImageLimits()
        assertThat(limits.check(ImageInfo(ImageFormat.JPEG, 1080, 20_000)).pixels).isEqualTo(21_600_000L)
        assertThat(reason { limits.check(ImageInfo(ImageFormat.PNG, 100_000, 10)) }).isEqualTo(ImageRejectReason.SIDE_TOO_LONG)
        assertThat(reason { limits.check(ImageInfo(ImageFormat.PNG, 60_000, 60_000)) }).isEqualTo(ImageRejectReason.TOO_MANY_PIXELS)
        assertThat(reason { limits.check(ImageInfo(ImageFormat.PNG, 0, 10)) }).isEqualTo(ImageRejectReason.NO_SIZE)
    }

    @Test
    fun brokenAndUnknownInputIsRefusedNotCrashed() {
        assertThat(reason { ImageHeader.probe(ByteArray(5)) }).isEqualTo(ImageRejectReason.NOT_AN_IMAGE)
        assertThat(reason { ImageHeader.probe("hello, this is text".toByteArray()) }).isEqualTo(ImageRejectReason.NOT_AN_IMAGE)
        assertThat(reason { ImageHeader.probe(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x7F, 0xFF.toByte()) + ByteArray(20)) }).isEqualTo(ImageRejectReason.NO_SIZE)
        assertThat(reason { ImageHeader.probe(byteArrayOf(0xFF.toByte(), 0x0A) + ByteArray(20)) }).isEqualTo(ImageRejectReason.UNSUPPORTED_FORMAT)
    }

    private fun reason(block: () -> Unit): ImageRejectReason = assertThrows(ImageRejectedException::class.java) { block() }.reason

    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())

    private fun put24(b: ByteBuffer, v: Int) {
        b.put(v.toByte()).put((v shr 8).toByte()).put((v shr 16).toByte())
    }

    private fun webp(chunk: String, fill: (ByteBuffer) -> Unit): ByteArray {
        val b = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(32).put("WEBP".toByteArray()).put(chunk.toByteArray())
        fill(b)
        return b.array()
    }
}

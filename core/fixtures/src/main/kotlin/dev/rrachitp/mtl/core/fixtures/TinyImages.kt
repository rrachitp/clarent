package dev.rrachitp.mtl.core.fixtures

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/** Small, valid image files (and header-only fakes with absurd sizes) for storage and pipeline tests. */
object TinyImages {
    /** A real, decodable RGB PNG filled with one colour. */
    fun png(
        width: Int,
        height: Int,
        rgb: Int = 0xF2F2F2,
    ): ByteArray {
        val raw = ByteArrayOutputStream()
        val row = ByteArray(1 + width * 3)
        for (x in 0 until width) {
            row[1 + x * 3] = (rgb shr 16).toByte()
            row[2 + x * 3] = (rgb shr 8).toByte()
            row[3 + x * 3] = rgb.toByte()
        }
        repeat(height) { raw.write(row) }
        val d = Deflater(Deflater.BEST_SPEED)
        d.setInput(raw.toByteArray())
        d.finish()
        val idat = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!d.finished()) idat.write(buf, 0, d.deflate(buf))
        d.end()
        return pngWith(width, height, idat.toByteArray())
    }

    /** A PNG whose header claims [width] x [height] (no real pixel data): tests the size limits without the memory. */
    fun pngHeaderOnly(
        width: Int,
        height: Int,
    ): ByteArray = pngWith(width, height, ByteArray(0))

    /** A JPEG with a big APP1 segment before the frame header (as phones and editors write), then SOF0 with the size. */
    fun jpegHeader(
        width: Int,
        height: Int,
        app1Bytes: Int = 70_000,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.writeShort(0xFFD8)
        var left = app1Bytes
        while (left > 0) {
            val chunk = minOf(left, 65_000)
            d.writeShort(0xFFE1)
            d.writeShort(chunk + 2)
            d.write(ByteArray(chunk))
            left -= chunk
        }
        d.writeShort(0xFFC0)
        d.writeShort(17)
        d.writeByte(8)
        d.writeShort(height)
        d.writeShort(width)
        d.writeByte(3)
        repeat(3) { i ->
            d.writeByte(i + 1)
            d.writeByte(0x11)
            d.writeByte(0)
        }
        d.writeShort(0xFFD9)
        return out.toByteArray()
    }

    private fun pngWith(
        width: Int,
        height: Int,
        idat: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A))
        val ihdr = ByteArrayOutputStream()
        DataOutputStream(ihdr).apply {
            writeInt(width)
            writeInt(height)
            writeByte(8)
            writeByte(2)
            writeByte(0)
            writeByte(0)
            writeByte(0)
        }
        chunk(out, "IHDR", ihdr.toByteArray())
        if (idat.isNotEmpty()) chunk(out, "IDAT", idat)
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun chunk(
        out: ByteArrayOutputStream,
        type: String,
        data: ByteArray,
    ) {
        val d = DataOutputStream(out)
        d.writeInt(data.size)
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        d.write(typeBytes)
        d.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        d.writeInt(crc.value.toInt())
    }
}

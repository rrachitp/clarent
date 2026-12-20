package dev.rrachitp.mtl.core.fixtures

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Writes ZIP files byte by byte, so tests can build archives that normal ZIP writers refuse to produce: lying sizes,
 * unsafe names, overlapping entries, encryption flags, ZIP64 markers. Valid by default; each [Entry] field can be
 * overridden to break exactly one rule.
 */
class RawZip {
    data class Entry(
        val name: String,
        val data: ByteArray,
        val deflate: Boolean = false,
        val flags: Int = 0x0800,
        val methodOverride: Int? = null,
        /** Size written into the headers instead of the real one (a "lying" header). */
        val declaredSize: Long? = null,
        val crcOverride: Long? = null,
        /** Write the local header with this name instead (local/central mismatch). */
        val localName: String? = null,
        /** Point the central entry at the local header of entry number [shareDataOf] (overlapping-entry bomb). */
        val shareDataOf: Int? = null,
    )

    private val entries = ArrayList<Entry>()
    var centralEntryCountOverride: Int? = null
    var zip64Locator = false
    var diskNumber = 0

    fun add(entry: Entry) = apply { entries += entry }

    fun add(
        name: String,
        data: ByteArray,
        deflate: Boolean = false,
    ) = add(Entry(name, data, deflate))

    fun build(): ByteArray {
        val out = ByteArrayOutputStream()
        val offsets = ArrayList<Long>()
        val written = ArrayList<Triple<ByteArray, Long, Long>>() // compressed bytes, crc, size
        for (e in entries) {
            val payload = if (e.deflate) deflate(e.data) else e.data
            val crc = e.crcOverride ?: CRC32().apply { update(e.data) }.value
            val size = e.declaredSize ?: e.data.size.toLong()
            written += Triple(payload, crc, size)
            if (e.shareDataOf != null) {
                offsets += offsets[e.shareDataOf]
                continue
            }
            offsets += out.size().toLong()
            val name = (e.localName ?: e.name).toByteArray()
            out.write(
                le(30) { b ->
                    b.putInt(0x04034b50)
                    b.putShort(20)
                    b.putShort(e.flags.toShort())
                    b.putShort(method(e).toShort())
                    b.putShort(0)
                    b.putShort(0x21)
                    b.putInt(crc.toInt())
                    b.putInt(payload.size)
                    b.putInt(size.toInt())
                    b.putShort(name.size.toShort())
                    b.putShort(0)
                },
            )
            out.write(name)
            out.write(payload)
        }
        val cdStart = out.size().toLong()
        entries.forEachIndexed { i, e ->
            val (payload, crc, size) = written[i]
            val compressed = if (e.shareDataOf != null) written[e.shareDataOf].first.size else payload.size
            val name = e.name.toByteArray()
            out.write(
                le(46) { b ->
                    b.putInt(0x02014b50)
                    b.putShort(20)
                    b.putShort(20)
                    b.putShort(e.flags.toShort())
                    b.putShort(method(e).toShort())
                    b.putShort(0)
                    b.putShort(0x21)
                    b.putInt(crc.toInt())
                    b.putInt(compressed)
                    b.putInt(size.toInt())
                    b.putShort(name.size.toShort())
                    b.putShort(0)
                    b.putShort(0)
                    b.putShort(diskNumber.toShort())
                    b.putShort(0)
                    b.putInt(0)
                    b.putInt(offsets[i].toInt())
                },
            )
            out.write(name)
        }
        val cdSize = out.size() - cdStart
        if (zip64Locator) {
            out.write(
                le(20) { b ->
                    b.putInt(0x07064b50)
                    b.putInt(0)
                    b.putLong(0)
                    b.putInt(1)
                },
            )
        }
        val count = centralEntryCountOverride ?: entries.size
        out.write(
            le(22) { b ->
                b.putInt(0x06054b50)
                b.putShort(diskNumber.toShort())
                b.putShort(0)
                b.putShort(count.toShort())
                b.putShort(count.toShort())
                b.putInt(cdSize.toInt())
                b.putInt(cdStart.toInt())
                b.putShort(0)
            },
        )
        return out.toByteArray()
    }

    private fun method(e: Entry) = e.methodOverride ?: if (e.deflate) 8 else 0

    companion object {
        fun deflate(data: ByteArray): ByteArray {
            val d = Deflater(Deflater.BEST_COMPRESSION, true)
            d.setInput(data)
            d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            d.end()
            return out.toByteArray()
        }

        private inline fun le(
            size: Int,
            fill: (ByteBuffer) -> Unit,
        ): ByteArray = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).also(fill).array()
    }
}

package dev.rrachitp.mtl.core.storage.zip

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Why an archive (or one entry) was refused. Stored with rejected chapters and shown to the user. */
enum class ZipRejectReason {
    NOT_A_ZIP,
    CORRUPT,
    MULTI_DISK,
    ZIP64_UNSUPPORTED,
    TOO_MANY_ENTRIES,
    CENTRAL_DIRECTORY_TOO_LARGE,
    UNSAFE_PATH,
    NAME_TOO_LONG,
    DUPLICATE_NAME,
    ENCRYPTED,
    UNSUPPORTED_METHOD,
    ENTRY_TOO_LARGE,
    TOTAL_TOO_LARGE,
    RATIO_TOO_HIGH,
    OVERLAPPING_ENTRIES,
    LOCAL_HEADER_MISMATCH,
    SIZE_MISMATCH,
    CRC_MISMATCH,
}

class ZipRejectedException(
    val reason: ZipRejectReason,
    message: String,
) : IOException("$reason: $message")

/**
 * Limits for untrusted archives (DESIGN.md §7). Defaults fit real manga/manhua chapters with a wide margin: a long
 * webtoon chapter has a few hundred pages of at most a few MB each.
 */
data class ZipLimits(
    val maxEntries: Int = 5_000,
    val maxNameBytes: Int = 512,
    val maxEntryBytes: Long = 128L * MIB,
    val maxTotalBytes: Long = 1024L * MIB,
    /** Uncompressed/compressed ratio allowed for entries bigger than [ratioMinBytes]. Images barely compress. */
    val maxRatio: Int = 100,
    val ratioMinBytes: Long = 1L * MIB,
    val maxCentralDirectoryBytes: Long = 8L * MIB,
) {
    companion object {
        const val MIB = 1024L * 1024L
    }
}

/** One file in the archive, as listed in the central directory (already checked against [ZipLimits]). */
data class ZipEntryInfo(
    val name: String,
    val method: Int,
    val compressedSize: Long,
    val size: Long,
    val crc: Long,
    internal val localHeaderOffset: Long,
    internal val nameBytes: ByteArray,
    /** Where the next entry (or the central directory) starts; this entry's data must end before it. */
    internal val dataLimit: Long,
) {
    val isDirectory: Boolean get() = name.endsWith('/')

    override fun equals(other: Any?): Boolean = other is ZipEntryInfo && other.name == name && other.localHeaderOffset == localHeaderOffset

    override fun hashCode(): Int = name.hashCode() * 31 + localHeaderOffset.hashCode()

    companion object {
        const val STORED = 0
        const val DEFLATED = 8
    }
}

/**
 * A ZIP/CBZ archive read safely and in a streaming way: only the central directory is held in memory, entries are
 * inflated on demand through small buffers, and every declared size and CRC is verified while reading. Guards: zip-slip
 * names, zip bombs (sizes, ratio, overlapping entries, sizes that lie), entry count, encryption, ZIP64, multi-disk.
 *
 * Not thread-safe for one stream, but several streams of one archive may be read in parallel (positional reads).
 */
class SafeZip private constructor(
    private val source: RandomAccessSource,
    val entries: List<ZipEntryInfo>,
) : Closeable {
    private val byName = entries.associateBy { it.name }

    fun entry(name: String): ZipEntryInfo? = byName[name]

    /** Opens [entry] as a stream that verifies its size and CRC; reading past the declared size fails. */
    fun open(entry: ZipEntryInfo): InputStream {
        require(byName[entry.name] === entry) { "entry is not from this archive" }
        val dataStart = checkLocalHeader(entry)
        val raw = BoundedSourceStream(source, dataStart, entry.compressedSize)
        return when (entry.method) {
            ZipEntryInfo.STORED -> VerifyingStream(raw, entry)
            else -> VerifyingStream(InflatingStream(raw, entry), entry)
        }
    }

    /** Reads a small entry fully (e.g. ComicInfo.xml); refuses entries larger than [maxBytes]. */
    fun readBytes(
        entry: ZipEntryInfo,
        maxBytes: Int,
    ): ByteArray {
        if (entry.size > maxBytes) throw ZipRejectedException(ZipRejectReason.ENTRY_TOO_LARGE, "${entry.name} is ${entry.size} bytes (max $maxBytes)")
        return open(entry).use { it.readBytes() }
    }

    override fun close() = source.close()

    private fun checkLocalHeader(entry: ZipEntryInfo): Long {
        val header = ByteArray(LOCAL_HEADER_SIZE)
        source.readFully(entry.localHeaderOffset, header)
        val h = ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        if (h.getInt(0) != LOCAL_SIG) throw ZipRejectedException(ZipRejectReason.CORRUPT, "no local header for ${entry.name}")
        val flags = h.getShort(6).toInt() and 0xFFFF
        val method = h.getShort(8).toInt() and 0xFFFF
        val nameLen = h.getShort(26).toInt() and 0xFFFF
        val extraLen = h.getShort(28).toInt() and 0xFFFF
        if (flags and FLAG_ENCRYPTED != 0) throw ZipRejectedException(ZipRejectReason.ENCRYPTED, entry.name)
        if (method != entry.method) throw ZipRejectedException(ZipRejectReason.LOCAL_HEADER_MISMATCH, "method differs for ${entry.name}")
        val name = ByteArray(nameLen)
        source.readFully(entry.localHeaderOffset + LOCAL_HEADER_SIZE, name)
        if (!name.contentEquals(entry.nameBytes)) throw ZipRejectedException(ZipRejectReason.LOCAL_HEADER_MISMATCH, "local name differs for ${entry.name}")
        val dataStart = entry.localHeaderOffset + LOCAL_HEADER_SIZE + nameLen + extraLen
        if (dataStart + entry.compressedSize > entry.dataLimit) {
            throw ZipRejectedException(ZipRejectReason.OVERLAPPING_ENTRIES, "${entry.name} runs into the next entry")
        }
        return dataStart
    }

    /** Checks the declared size and CRC once the whole entry has been read. */
    private class VerifyingStream(
        private val inner: InputStream,
        private val entry: ZipEntryInfo,
    ) : InputStream() {
        private val crc = CRC32()
        private var count = 0L
        private var done = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xFF
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (done) return -1
            val n = inner.read(b, off, len)
            if (n == -1) {
                done = true
                if (count != entry.size) throw ZipRejectedException(ZipRejectReason.SIZE_MISMATCH, "${entry.name}: $count bytes, header says ${entry.size}")
                if (crc.value != entry.crc) throw ZipRejectedException(ZipRejectReason.CRC_MISMATCH, entry.name)
                return -1
            }
            count += n
            if (count > entry.size) throw ZipRejectedException(ZipRejectReason.SIZE_MISMATCH, "${entry.name} is bigger than its header says (${entry.size})")
            crc.update(b, off, n)
            return n
        }

        override fun close() = inner.close()
    }

    /** Inflates through a 16 KB window; the Inflater's native memory is released on close. */
    private class InflatingStream(
        private val raw: InputStream,
        private val entry: ZipEntryInfo,
    ) : InputStream() {
        private val inflater = Inflater(true)
        private val input = ByteArray(BUFFER)
        private var ended = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xFF
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (ended || len == 0) return if (ended) -1 else 0
            try {
                while (true) {
                    val n = inflater.inflate(b, off, len)
                    if (n > 0) return n
                    if (inflater.finished()) {
                        ended = true
                        return -1
                    }
                    if (inflater.needsDictionary()) throw ZipRejectedException(ZipRejectReason.CORRUPT, "${entry.name} needs a dictionary")
                    if (inflater.needsInput()) {
                        val r = raw.read(input, 0, input.size)
                        if (r == -1) throw ZipRejectedException(ZipRejectReason.CORRUPT, "${entry.name}: compressed data ends early")
                        inflater.setInput(input, 0, r)
                    }
                }
            } catch (e: DataFormatException) {
                throw ZipRejectedException(ZipRejectReason.CORRUPT, "${entry.name}: ${e.message}")
            }
        }

        override fun close() {
            inflater.end()
            raw.close()
        }
    }

    private class BoundedSourceStream(
        private val source: RandomAccessSource,
        private var position: Long,
        private var remaining: Long,
    ) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xFF
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (remaining <= 0) return -1
            val n = source.read(position, b, off, minOf(len.toLong(), remaining).toInt())
            if (n <= 0) throw ZipRejectedException(ZipRejectReason.CORRUPT, "archive ends inside an entry")
            position += n
            remaining -= n
            return n
        }
    }

    companion object {
        private const val EOCD_SIG = 0x06054b50
        private const val CEN_SIG = 0x02014b50
        private const val LOCAL_SIG = 0x04034b50
        private const val ZIP64_LOCATOR_SIG = 0x07064b50
        private const val EOCD_SIZE = 22
        private const val CEN_SIZE = 46
        private const val LOCAL_HEADER_SIZE = 30
        private const val MAX_COMMENT = 0xFFFF
        private const val FLAG_ENCRYPTED = 0x0001
        private const val FLAG_STRONG_ENCRYPTION = 0x0040
        private const val FLAG_UTF8 = 0x0800
        private const val BUFFER = 16 * 1024

        /**
         * Reads and checks the central directory. The [source] is owned by the returned archive (closed with it), and
         * closed here if the archive is refused.
         */
        fun open(
            source: RandomAccessSource,
            limits: ZipLimits = ZipLimits(),
        ): SafeZip {
            try {
                return SafeZip(source, readCentralDirectory(source, limits))
            } catch (t: Throwable) {
                source.close()
                if (t is java.io.EOFException) throw ZipRejectedException(ZipRejectReason.CORRUPT, t.message ?: "truncated")
                throw t
            }
        }

        private fun reject(
            reason: ZipRejectReason,
            message: String,
        ): Nothing = throw ZipRejectedException(reason, message)

        private fun readCentralDirectory(
            source: RandomAccessSource,
            limits: ZipLimits,
        ): List<ZipEntryInfo> {
            val size = source.size
            if (size < EOCD_SIZE) reject(ZipRejectReason.NOT_A_ZIP, "file is too small ($size bytes)")
            val tailLen = minOf(size, (EOCD_SIZE + MAX_COMMENT).toLong()).toInt()
            val tailStart = size - tailLen
            val tail = ByteArray(tailLen)
            source.readFully(tailStart, tail)
            val t = ByteBuffer.wrap(tail).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            // The end record whose comment reaches exactly the end of the file (a fake record inside a comment can't).
            var eocd = -1
            for (i in tailLen - EOCD_SIZE downTo 0) {
                if (t.getInt(i) == EOCD_SIG && i + EOCD_SIZE + (t.getShort(i + 20).toInt() and 0xFFFF) == tailLen) {
                    eocd = i
                    break
                }
            }
            if (eocd < 0) reject(ZipRejectReason.NOT_A_ZIP, "no end of central directory record")
            val disk = t.getShort(eocd + 4).toInt() and 0xFFFF
            val cdDisk = t.getShort(eocd + 6).toInt() and 0xFFFF
            val entriesOnDisk = t.getShort(eocd + 8).toInt() and 0xFFFF
            val totalEntries = t.getShort(eocd + 10).toInt() and 0xFFFF
            val cdSize = t.getInt(eocd + 12).toLong() and 0xFFFFFFFFL
            val cdOffset = t.getInt(eocd + 16).toLong() and 0xFFFFFFFFL
            val eocdPos = tailStart + eocd
            val hasZip64Locator = eocd >= 20 && t.getInt(eocd - 20) == ZIP64_LOCATOR_SIG
            if (hasZip64Locator || totalEntries == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
                reject(ZipRejectReason.ZIP64_UNSUPPORTED, "ZIP64 archives are not supported")
            }
            if (disk != 0 || cdDisk != 0 || entriesOnDisk != totalEntries) reject(ZipRejectReason.MULTI_DISK, "split archives are not supported")
            if (totalEntries > limits.maxEntries) reject(ZipRejectReason.TOO_MANY_ENTRIES, "$totalEntries entries (max ${limits.maxEntries})")
            if (cdSize > limits.maxCentralDirectoryBytes) reject(ZipRejectReason.CENTRAL_DIRECTORY_TOO_LARGE, "$cdSize bytes")
            if (cdOffset + cdSize > eocdPos) reject(ZipRejectReason.CORRUPT, "central directory overlaps its end record")

            val cd = ByteArray(cdSize.toInt())
            source.readFully(cdOffset, cd)
            val c = ByteBuffer.wrap(cd).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val decoder =
                Charsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
            val raw = ArrayList<ZipEntryInfo>(totalEntries)
            val names = HashSet<String>(totalEntries * 2)
            var total = 0L
            var p = 0
            repeat(totalEntries) {
                if (p + CEN_SIZE > cd.size || c.getInt(p) != CEN_SIG) reject(ZipRejectReason.CORRUPT, "bad central directory entry ${raw.size}")
                val flags = c.getShort(p + 8).toInt() and 0xFFFF
                val method = c.getShort(p + 10).toInt() and 0xFFFF
                val crc = c.getInt(p + 16).toLong() and 0xFFFFFFFFL
                val compressed = c.getInt(p + 20).toLong() and 0xFFFFFFFFL
                val uncompressed = c.getInt(p + 24).toLong() and 0xFFFFFFFFL
                val nameLen = c.getShort(p + 28).toInt() and 0xFFFF
                val extraLen = c.getShort(p + 30).toInt() and 0xFFFF
                val commentLen = c.getShort(p + 32).toInt() and 0xFFFF
                val diskStart = c.getShort(p + 34).toInt() and 0xFFFF
                val localOffset = c.getInt(p + 42).toLong() and 0xFFFFFFFFL
                val next = p + CEN_SIZE + nameLen + extraLen + commentLen
                if (next > cd.size) reject(ZipRejectReason.CORRUPT, "central directory entry ${raw.size} is cut off")
                if (nameLen > limits.maxNameBytes) reject(ZipRejectReason.NAME_TOO_LONG, "$nameLen bytes")
                val nameBytes = cd.copyOfRange(p + CEN_SIZE, p + CEN_SIZE + nameLen)
                val name =
                    try {
                        decoder.reset().decode(ByteBuffer.wrap(nameBytes)).toString()
                    } catch (_: java.nio.charset.CharacterCodingException) {
                        // Not UTF-8 (old CP437 names): keep a lossless Latin-1 reading; still checked for unsafe paths.
                        if (flags and FLAG_UTF8 != 0) reject(ZipRejectReason.CORRUPT, "name is not valid UTF-8")
                        String(nameBytes, Charsets.ISO_8859_1)
                    }
                checkName(name)
                if (!names.add(name)) reject(ZipRejectReason.DUPLICATE_NAME, name)
                if (flags and (FLAG_ENCRYPTED or FLAG_STRONG_ENCRYPTION) != 0) reject(ZipRejectReason.ENCRYPTED, name)
                if (method != ZipEntryInfo.STORED && method != ZipEntryInfo.DEFLATED) reject(ZipRejectReason.UNSUPPORTED_METHOD, "$name uses method $method")
                if (compressed == 0xFFFFFFFFL || uncompressed == 0xFFFFFFFFL || localOffset == 0xFFFFFFFFL || diskStart == 0xFFFF) {
                    reject(ZipRejectReason.ZIP64_UNSUPPORTED, name)
                }
                if (diskStart != 0) reject(ZipRejectReason.MULTI_DISK, name)
                if (method == ZipEntryInfo.STORED && compressed != uncompressed) reject(ZipRejectReason.SIZE_MISMATCH, "stored entry $name has two sizes")
                if (uncompressed > limits.maxEntryBytes) reject(ZipRejectReason.ENTRY_TOO_LARGE, "$name is $uncompressed bytes")
                total += uncompressed
                if (total > limits.maxTotalBytes) reject(ZipRejectReason.TOTAL_TOO_LARGE, "more than ${limits.maxTotalBytes} bytes in total")
                if (uncompressed > limits.ratioMinBytes && (compressed == 0L || uncompressed / compressed > limits.maxRatio)) {
                    reject(ZipRejectReason.RATIO_TOO_HIGH, "$name expands from $compressed to $uncompressed bytes")
                }
                if (localOffset + LOCAL_HEADER_SIZE + nameLen + compressed > cdOffset) reject(ZipRejectReason.CORRUPT, "$name points past the data area")
                raw += ZipEntryInfo(name, method, compressed, uncompressed, crc, localOffset, nameBytes, dataLimit = 0)
                p = next
            }
            // Entries must not share or overlap data (the "overlapping files" zip bomb reuses one compressed block).
            val byOffset = raw.sortedBy { it.localHeaderOffset }
            val limited = HashMap<ZipEntryInfo, Long>(raw.size * 2)
            for (i in byOffset.indices) {
                val e = byOffset[i]
                val limit = if (i + 1 < byOffset.size) byOffset[i + 1].localHeaderOffset else cdOffset
                if (e.localHeaderOffset + LOCAL_HEADER_SIZE + e.nameBytes.size + e.compressedSize > limit) {
                    reject(ZipRejectReason.OVERLAPPING_ENTRIES, "${e.name} overlaps the next entry")
                }
                limited[e] = limit
            }
            return raw.map { it.copy(dataLimit = limited.getValue(it)) }
        }

        /** Zip-slip and odd names: only plain relative paths with normal segments are accepted. */
        internal fun checkName(name: String) {
            fun unsafe(why: String): Nothing = reject(ZipRejectReason.UNSAFE_PATH, "'${name.take(80)}' $why")
            if (name.isEmpty()) unsafe("is empty")
            if (name.any { it.code < 0x20 || it.code == 0x7F }) unsafe("has control characters")
            if ('\\' in name) unsafe("uses backslashes")
            if (name.startsWith('/')) unsafe("is absolute")
            if (name.length >= 2 && name[1] == ':') unsafe("has a drive letter")
            val segments = name.removeSuffix("/").split('/')
            if (segments.any { it.isEmpty() || it == "." || it == ".." }) unsafe("has an empty, '.' or '..' segment")
        }
    }
}

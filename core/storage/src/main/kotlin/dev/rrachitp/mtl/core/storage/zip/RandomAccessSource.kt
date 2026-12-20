package dev.rrachitp.mtl.core.storage.zip

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Bytes that can be read at any position without moving a shared cursor, so several entry streams of one archive can
 * be open at once. Implementations: a [FileChannel] (a plain file or a SAF file descriptor) and a byte array (tests).
 */
interface RandomAccessSource : Closeable {
    val size: Long

    /** Reads up to [length] bytes at [position]; returns the number read, or -1 at the end. */
    fun read(
        position: Long,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int
}

/** Reads exactly [length] bytes at [position] or throws [EOFException]. */
fun RandomAccessSource.readFully(
    position: Long,
    buffer: ByteArray,
    offset: Int = 0,
    length: Int = buffer.size,
) {
    var done = 0
    while (done < length) {
        val n = read(position + done, buffer, offset + done, length - done)
        if (n <= 0) throw EOFException("unexpected end of archive at ${position + done}")
        done += n
    }
}

/** A [FileChannel] read with positional reads (thread-safe). [owner] is closed with the source (e.g. a SAF fd). */
class FileChannelSource(
    private val channel: FileChannel,
    private val owner: Closeable? = null,
) : RandomAccessSource {
    override val size: Long = channel.size()

    override fun read(
        position: Long,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (position >= size) return -1
        return channel.read(ByteBuffer.wrap(buffer, offset, length), position)
    }

    override fun close() {
        try {
            channel.close()
        } finally {
            owner?.close()
        }
    }

    companion object {
        fun open(file: File): FileChannelSource {
            val raf = RandomAccessFile(file, "r")
            return FileChannelSource(raf.channel, raf)
        }
    }
}

/** In-memory source, for tests and small embedded archives. */
class ByteArraySource(
    private val bytes: ByteArray,
) : RandomAccessSource {
    override val size: Long get() = bytes.size.toLong()

    override fun read(
        position: Long,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (position >= bytes.size) return -1
        val n = minOf(length.toLong(), bytes.size - position).toInt()
        System.arraycopy(bytes, position.toInt(), buffer, offset, n)
        return n
    }

    override fun close() = Unit
}

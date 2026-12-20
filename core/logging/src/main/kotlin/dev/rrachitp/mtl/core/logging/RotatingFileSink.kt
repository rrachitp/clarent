package dev.rrachitp.mtl.core.logging

import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter

/**
 * Writes log lines to `<prefix>-0.log` in [directory] and rotates when the file passes [maxFileBytes]:
 * `-0` becomes `-1`, and so on, keeping at most [maxFiles] files. Disk use is bounded by
 * `maxFileBytes * maxFiles` (plus one line).
 *
 * Writes are synchronous; wrap it in [AsyncSink] so the UI thread never touches the disk. The directory is
 * resolved on first use (from [directoryProvider]), so creating the sink on the main thread does no disk access
 * (StrictMode, M02.fix.strictmode).
 */
class RotatingFileSink(
    private val directoryProvider: () -> File,
    private val prefix: String,
    private val maxFileBytes: Long = 1_000_000,
    private val maxFiles: Int = 5,
) : LogSink {
    constructor(
        directory: File,
        prefix: String,
        maxFileBytes: Long = 1_000_000,
        maxFiles: Int = 5,
    ) : this({ directory }, prefix, maxFileBytes, maxFiles)

    private val directory: File by lazy(directoryProvider)

    init {
        require(maxFiles >= 1) { "maxFiles must be at least 1" }
        require(maxFileBytes >= 1024) { "maxFileBytes must be at least 1 KB" }
    }

    private var writer: BufferedWriter? = null
    private var currentBytes = 0L

    fun file(index: Int): File = File(directory, "$prefix-$index.log")

    /** Log files from newest to oldest. */
    fun files(): List<File> = (0 until maxFiles).map(::file).filter { it.exists() }

    @Synchronized
    override fun write(entry: LogEntry) {
        val bytes = (entry.format() + "\n").toByteArray(Charsets.UTF_8)
        val out = openIfNeeded()
        if (currentBytes > 0 && currentBytes + bytes.size > maxFileBytes) {
            rotate()
            return write(entry)
        }
        out.write(String(bytes, Charsets.UTF_8))
        currentBytes += bytes.size
    }

    @Synchronized
    override fun flush() {
        writer?.flush()
    }

    @Synchronized
    fun close() {
        writer?.close()
        writer = null
    }

    private fun openIfNeeded(): BufferedWriter {
        writer?.let { return it }
        directory.mkdirs()
        val target = file(0)
        currentBytes = if (target.exists()) target.length() else 0L
        return BufferedWriter(OutputStreamWriter(FileOutputStream(target, true), Charsets.UTF_8)).also { writer = it }
    }

    private fun rotate() {
        writer?.close()
        writer = null
        file(maxFiles - 1).delete()
        for (i in maxFiles - 2 downTo 0) {
            val from = file(i)
            if (from.exists()) from.renameTo(file(i + 1))
        }
        currentBytes = 0
    }
}

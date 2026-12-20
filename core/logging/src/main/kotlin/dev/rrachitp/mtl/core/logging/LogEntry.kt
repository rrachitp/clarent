package dev.rrachitp.mtl.core.logging

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class LogLevel(
    val letter: Char,
) {
    VERBOSE('V'),
    DEBUG('D'),
    INFO('I'),
    WARN('W'),
    ERROR('E'),
}

/**
 * One log line. [message] and [throwable] are already redacted when an entry reaches a sink.
 * [jobId] links every line of one pipeline job (one chapter) so a run can be followed end to end.
 */
data class LogEntry(
    val time: Instant,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val throwable: String? = null,
    val jobId: String? = null,
    val thread: String = Thread.currentThread().name,
) {
    /** Stable one-line text format used by the file sink and diagnostics: `time L/tag [job] [thread] message`. */
    fun format(): String = buildString {
        append(TIME_FORMAT.format(time))
        append(' ').append(level.letter).append('/').append(tag)
        if (jobId != null) append(" [job=").append(jobId).append(']')
        append(" [").append(thread).append("] ")
        append(message)
        if (throwable != null) {
            throwable.lineSequence().forEach { append("\n    ").append(it) }
        }
    }

    companion object {
        private val TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    }
}

/** Destination for log entries. Implementations must be thread-safe. */
interface LogSink {
    fun write(entry: LogEntry)

    fun flush() {}
}

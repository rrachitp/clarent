package dev.rrachitp.mtl.logging

import dev.rrachitp.mtl.core.logging.LogEntry
import dev.rrachitp.mtl.core.logging.LogLevel
import dev.rrachitp.mtl.core.logging.LogSink

/** Mirrors log entries to logcat (debug builds only). */
class LogcatSink(
    private val tagPrefix: String,
) : LogSink {
    override fun write(entry: LogEntry) {
        val tag = "$tagPrefix/${entry.tag}".take(MAX_TAG)
        val job = entry.jobId?.let { "[job=$it] " }.orEmpty()
        val text = job + entry.message + (entry.throwable?.let { "\n$it" }.orEmpty())
        when (entry.level) {
            LogLevel.VERBOSE -> android.util.Log.v(tag, text)
            LogLevel.DEBUG -> android.util.Log.d(tag, text)
            LogLevel.INFO -> android.util.Log.i(tag, text)
            LogLevel.WARN -> android.util.Log.w(tag, text)
            LogLevel.ERROR -> android.util.Log.e(tag, text)
        }
    }

    private companion object {
        const val MAX_TAG = 23
    }
}

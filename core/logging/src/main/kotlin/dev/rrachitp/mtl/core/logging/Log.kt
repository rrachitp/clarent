package dev.rrachitp.mtl.core.logging

import dev.rrachitp.mtl.core.common.Clock

/**
 * The app's logging facade (DESIGN.md §8). No third-party logging or analytics.
 *
 * Call [install] once at app start. Until then, logging is a no-op, which keeps unit tests quiet.
 * Messages below [LogConfig.minLevel] are dropped before any string work happens when the lambda overloads
 * are used.
 */
object Log {
    data class LogConfig(
        val minLevel: LogLevel = LogLevel.INFO,
        val sinks: List<LogSink> = emptyList(),
        val redactor: Redactor = Redactor(),
        val clock: Clock = Clock.System,
    )

    @Volatile
    private var config = LogConfig()

    fun install(newConfig: LogConfig) {
        config = newConfig
    }

    fun reset() {
        config = LogConfig()
    }

    val redactor: Redactor get() = config.redactor

    fun isLoggable(level: LogLevel): Boolean = level >= config.minLevel && config.sinks.isNotEmpty()

    fun v(
        tag: String,
        message: String,
        jobId: String? = null,
    ) = log(LogLevel.VERBOSE, tag, message, null, jobId)

    fun d(
        tag: String,
        message: String,
        jobId: String? = null,
    ) = log(LogLevel.DEBUG, tag, message, null, jobId)

    fun i(
        tag: String,
        message: String,
        jobId: String? = null,
    ) = log(LogLevel.INFO, tag, message, null, jobId)

    fun w(
        tag: String,
        message: String,
        throwable: Throwable? = null,
        jobId: String? = null,
    ) = log(LogLevel.WARN, tag, message, throwable, jobId)

    fun e(
        tag: String,
        message: String,
        throwable: Throwable? = null,
        jobId: String? = null,
    ) = log(LogLevel.ERROR, tag, message, throwable, jobId)

    /** Lazy variant: [message] is only built when the level is enabled. */
    inline fun d(
        tag: String,
        jobId: String? = null,
        message: () -> String,
    ) {
        if (isLoggable(LogLevel.DEBUG)) d(tag, message(), jobId)
    }

    fun log(
        level: LogLevel,
        tag: String,
        message: String,
        throwable: Throwable? = null,
        jobId: String? = null,
    ) {
        val current = config
        if (level < current.minLevel || current.sinks.isEmpty()) return
        val entry =
            LogEntry(
                time = current.clock.now(),
                level = level,
                tag = tag,
                message = current.redactor.redact(message),
                throwable = throwable?.let { current.redactor.redact(it.stackTraceToString()) },
                jobId = jobId,
            )
        for (sink in current.sinks) {
            try {
                sink.write(entry)
            } catch (_: Throwable) {
                // A broken sink must never crash the app.
            }
        }
    }

    fun flush() {
        for (sink in config.sinks) {
            try {
                sink.flush()
            } catch (_: Throwable) {
                // ignore
            }
        }
    }
}

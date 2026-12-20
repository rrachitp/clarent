package dev.rrachitp.mtl.core.logging

import dev.rrachitp.mtl.core.common.Clock
import java.io.File
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Records uncaught exceptions as redacted `crash-<time>.txt` files and then hands the crash to the previous
 * handler (so Android still shows its normal crash behaviour). On the next start the app asks
 * [pendingCrashes] and offers to export them. The directory is resolved on first use (from [directoryProvider]),
 * so installing the reporter on the main thread does no disk access.
 */
class CrashReporter(
    private val directoryProvider: () -> File,
    private val redactor: Redactor,
    private val buildInfo: Map<String, String>,
    private val clock: Clock = Clock.System,
    private val maxCrashFiles: Int = 10,
    private val beforeWrite: () -> Unit = {},
) {
    constructor(
        directory: File,
        redactor: Redactor,
        buildInfo: Map<String, String>,
        clock: Clock = Clock.System,
        maxCrashFiles: Int = 10,
        beforeWrite: () -> Unit = {},
    ) : this({ directory }, redactor, buildInfo, clock, maxCrashFiles, beforeWrite)

    private val directory: File by lazy(directoryProvider)

    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                beforeWrite()
                record(thread, throwable)
            } catch (_: Throwable) {
                // Never throw from the crash handler.
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** Writes one crash file and returns it. Public so it can be tested without crashing a thread. */
    fun record(
        thread: Thread,
        throwable: Throwable,
    ): File {
        directory.mkdirs()
        val now = clock.now()
        var file = File(directory, "crash-${FILE_TIME.format(now)}.txt")
        var n = 1
        while (file.exists()) file = File(directory, "crash-${FILE_TIME.format(now)}-${n++}.txt")
        val text =
            buildString {
                appendLine("Crash report")
                appendLine("time: $now")
                appendLine("thread: ${thread.name}")
                buildInfo.toSortedMap().forEach { (k, v) -> appendLine("$k: $v") }
                appendLine()
                append(throwable.stackTraceToString())
            }
        file.writeText(redactor.redact(text), Charsets.UTF_8)
        prune()
        return file
    }

    fun pendingCrashes(): List<File> = directory
        .listFiles { f -> f.isFile && f.name.startsWith("crash-") && f.name.endsWith(".txt") }
        ?.sortedByDescending { it.name }
        .orEmpty()

    fun clear() {
        pendingCrashes().forEach { it.delete() }
    }

    private fun prune() {
        pendingCrashes().drop(maxCrashFiles).forEach { it.delete() }
    }

    companion object {
        private val FILE_TIME: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC)
    }
}

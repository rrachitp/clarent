package dev.rrachitp.mtl.logging

import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.rrachitp.mtl.BuildConfig
import dev.rrachitp.mtl.core.logging.AsyncSink
import dev.rrachitp.mtl.core.logging.CrashReporter
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.logging.LogLevel
import dev.rrachitp.mtl.core.logging.LogSink
import dev.rrachitp.mtl.core.logging.Redactor
import dev.rrachitp.mtl.core.logging.RingBufferSink
import dev.rrachitp.mtl.core.logging.RotatingFileSink
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wires the logging system for the app (DESIGN.md §8):
 * rotating files in app storage (5 × 1 MB, written off the main thread), an in-memory ring buffer for the
 * Logs screen, logcat in debug builds, and the crash reporter.
 */
@Singleton
class AppLogging
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
) {
    // context.filesDir touches the disk, so it is only resolved on first use: by the log writer thread, or by
    // the crash check on Dispatchers.IO. Hilt builds this class on the main thread (StrictMode, M02.fix.strictmode).
    private val filesDir: File by lazy { context.filesDir }
    val logDir: File get() = File(filesDir, "logs")
    val crashDir: File get() = File(filesDir, "crashes")

    val redactor = Redactor()
    val ringBuffer = RingBufferSink(capacity = 2_000)
    val fileSink = RotatingFileSink({ logDir }, BuildConfig.LOG_FILE_PREFIX, maxFileBytes = 1_000_000, maxFiles = 5)
    private val asyncFileSink = AsyncSink(fileSink)

    val crashReporter =
        CrashReporter(
            directoryProvider = { crashDir },
            redactor = redactor,
            buildInfo = buildInfo(),
            beforeWrite = { asyncFileSink.flush(1_000) },
        )

    @Volatile
    var installed = false
        private set

    @Synchronized
    fun install() {
        if (installed) return
        val sinks = mutableListOf<LogSink>(asyncFileSink, ringBuffer)
        if (BuildConfig.DEBUG) sinks += LogcatSink(BuildConfig.LOG_FILE_PREFIX)
        Log.install(
            Log.LogConfig(
                minLevel = if (BuildConfig.DEBUG) LogLevel.DEBUG else LogLevel.INFO,
                sinks = sinks,
                redactor = redactor,
            ),
        )
        crashReporter.install()
        installed = true
    }

    /** Waits until queued log lines are on disk (used by tests and before exporting). */
    fun flush(timeoutMs: Long = 2_000): Boolean = asyncFileSink.flush(timeoutMs)

    fun buildInfo(): Map<String, String> = mapOf(
        "app" to BuildConfig.APP_NAME,
        "version" to BuildConfig.VERSION_NAME,
        "versionCode" to BuildConfig.VERSION_CODE.toString(),
        "buildType" to BuildConfig.BUILD_TYPE,
        "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
        "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    )
}

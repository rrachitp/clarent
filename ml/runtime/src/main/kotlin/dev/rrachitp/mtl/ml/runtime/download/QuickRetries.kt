package dev.rrachitp.mtl.ml.runtime.download

import dev.rrachitp.mtl.core.logging.Log
import kotlinx.coroutines.delay

/**
 * A short hiccup (a dropped connection, a busy server) is tried again within seconds. WorkManager's own retry waits at least
 * 30 s and doubles each time, which looks like a stuck download (M07.fix.download-stall). It still follows when these fail.
 * A try that brought the file further starts the count again, so a bad network costs time, not the download.
 */
internal object QuickRetries {
    private val WAITS_MS = listOf(1_500L, 4_000L)
    private const val PROGRESS_BYTES = 256L * 1024

    suspend fun run(
        pause: suspend (Long) -> Unit = { delay(it) },
        download: suspend () -> DownloadResult,
    ): DownloadResult {
        var tries = 0
        var best = 0L
        while (true) {
            val r = download()
            if (r !is DownloadResult.Failed || !r.failure.retryable) return r
            // Compared with the most ever kept: a server that always starts from 0 can't keep this going forever.
            if (r.keptBytes >= best + PROGRESS_BYTES) {
                best = r.keptBytes
                tries = 0
            }
            val wait = WAITS_MS.getOrNull(tries++) ?: return r
            Log.w("Models", "${r.failure} with ${r.keptBytes} bytes kept, trying again in $wait ms")
            pause(wait)
        }
    }
}

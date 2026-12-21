package dev.rrachitp.mtl.ml.runtime.download

import dev.rrachitp.mtl.core.logging.Log
import kotlinx.coroutines.delay

/**
 * A short hiccup (a dropped connection, a busy server) is tried again within seconds. WorkManager's own retry waits at least
 * 30 s and doubles each time, which looks like a stuck download (M07.fix.download-stall). It still follows when these fail.
 */
internal object QuickRetries {
    private val WAITS_MS = listOf(1_500L, 4_000L)

    suspend fun run(
        pause: suspend (Long) -> Unit = { delay(it) },
        download: suspend () -> DownloadResult,
    ): DownloadResult {
        for (wait in WAITS_MS) {
            val r = download()
            if (r !is DownloadResult.Failed || !r.failure.retryable) return r
            Log.w("Models", "${r.failure}, trying again in $wait ms")
            pause(wait)
        }
        return download()
    }
}

package dev.rrachitp.mtl.ml.runtime.download

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import dev.rrachitp.mtl.ml.runtime.store.ModelStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Why a download did not produce an installed model. */
sealed interface DownloadFailure {
    /** Worth trying again later (network, server error, rate limit, cut-off connection). */
    val retryable: Boolean

    data class Http(
        val code: Int,
    ) : DownloadFailure {
        override val retryable get() = code == 408 || code == 429 || code >= 500
    }

    data class Network(
        val message: String,
    ) : DownloadFailure {
        override val retryable get() = true
    }

    /** The file arrived but its SHA-256 did not match, on every attempt. */
    data class Checksum(
        val attempts: Int,
    ) : DownloadFailure {
        override val retryable get() = false
    }

    /** The server sent more or less than the manifest says. */
    data class Size(
        val expected: Long,
        val got: Long,
    ) : DownloadFailure {
        override val retryable get() = false
    }

    data class NoSpace(
        val neededBytes: Long,
        val freeBytes: Long,
    ) : DownloadFailure {
        override val retryable get() = false
    }

    /** Offline mode is on (More). Bytes already downloaded are kept for a later resume. */
    data object Offline : DownloadFailure {
        override val retryable get() = false
    }

    data class NotHttps(
        val url: String,
    ) : DownloadFailure {
        override val retryable get() = false
    }
}

sealed interface DownloadResult {
    data class Installed(
        val model: InstalledModel,
        /** Full downloads started (1 normally; 2 when a corrupted download was detected and redone). */
        val attempts: Int,
        /** Bytes that were already on disk from an earlier, interrupted download. */
        val resumedFromBytes: Long,
        val downloadedBytes: Long,
    ) : DownloadResult

    data class Failed(
        val failure: DownloadFailure,
        /** Bytes kept on disk for the next try. */
        val keptBytes: Long = 0,
    ) : DownloadResult
}

/** Download progress: [bytes] of [total] are on disk. */
fun interface DownloadProgress {
    fun onProgress(
        bytes: Long,
        total: Long,
    )
}

/**
 * Downloads a model file into the store (ROADMAP M04):
 * - **resumable**: an interrupted download (cancelled worker, lost connection, reboot) keeps its bytes and continues
 *   with an HTTP Range request; if the server ignores the range or the file changed (ETag), it starts again;
 * - **verified**: once the size is complete, SHA-256 is computed over the whole file (resumed bytes included); a
 *   mismatch deletes the file and downloads it once more from scratch ([maxAttempts]), so a corrupted download is
 *   detected and redone;
 * - **atomic**: only a verified file is moved into place ([ModelStore.install]);
 * - **HTTPS only**, with a free-space check before it starts;
 * - **no dead connections** (M07.fix.dead-connection): nothing received for [stallTimeoutMs] ends the try, stopping a
 *   download closes its connection at once, and every try opens a new one. With a shared HTTP/2 connection, a connection
 *   that had silently died was used again by every restart;
 * - **one writer**: a download started again waits until the stopped one has let go of the file.
 */
class ModelDownloader(
    /** Asked for with the first download, never on the main thread: building a client loads the phone's certificates (M11.fix.http-off-main). */
    private val client: () -> OkHttpClient,
    private val store: ModelStore,
    private val freeSpace: (File) -> Long = { it.usableSpace },
    private val maxAttempts: Int = 2,
    private val isOffline: () -> Boolean = { false },
    private val stallTimeoutMs: Long = 15_000,
) {
    /** HTTP/1.1 and no idle connections: one connection per try, closed when the call ends or is cancelled. */
    private val http by lazy {
        client()
            .newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .readTimeout(stallTimeoutMs, TimeUnit.MILLISECONDS)
            .build()
    }
    private val writers = ConcurrentHashMap<String, Mutex>()

    suspend fun download(
        spec: ModelSpec,
        progress: DownloadProgress = DownloadProgress { _, _ -> },
    ): DownloadResult {
        if (!spec.url.startsWith("https://")) return DownloadResult.Failed(DownloadFailure.NotHttps(spec.url))
        return writers.getOrPut(spec.id) { Mutex() }.withLock { withContext(Dispatchers.IO) { downloadAlone(spec, progress) } }
    }

    private suspend fun downloadAlone(
        spec: ModelSpec,
        progress: DownloadProgress,
    ): DownloadResult {
        var attempt = 0
        var resumedFrom = 0L
        var downloaded = 0L
        while (attempt < maxAttempts) {
            attempt++
            val part = store.partialFile(spec)
            part.parentFile?.mkdirs()
            val info = store.partialInfo(spec)
            val sameFile = info != null && info.url == spec.url && info.sha256 == spec.sha256 && info.sizeBytes == spec.sizeBytes
            if (!sameFile || part.length() > spec.sizeBytes) store.deletePartial(spec)
            val have = part.length()
            if (attempt == 1) resumedFrom = have
            val free = freeSpace(part.parentFile ?: part)
            val needed = spec.sizeBytes - have + SPACE_MARGIN
            if (free in 0 until needed) return DownloadResult.Failed(DownloadFailure.NoSpace(needed, free))

            if (have > 0) progress.onProgress(have, spec.sizeBytes)
            val step = fetch(spec, part, have, store.partialInfo(spec)?.etag, progress)
            when (step) {
                is Step.Failed -> return DownloadResult.Failed(step.failure, part.length())
                is Step.Done -> downloaded += step.bytesWritten
            }
            val size = part.length()
            if (size != spec.sizeBytes) {
                if (size > spec.sizeBytes) store.deletePartial(spec)
                // Fewer bytes = the connection ended early: keep them, the next try resumes.
                return if (size < spec.sizeBytes) {
                    DownloadResult.Failed(DownloadFailure.Network("connection ended at $size of ${spec.sizeBytes} bytes"), size)
                } else {
                    DownloadResult.Failed(DownloadFailure.Size(spec.sizeBytes, size))
                }
            }
            val sha = sha256(part)
            if (sha == spec.sha256) {
                val installed = store.install(spec, part)
                return DownloadResult.Installed(installed, attempt, resumedFrom, downloaded)
            }
            Log.w(TAG, "checksum mismatch for ${spec.id} (attempt $attempt of $maxAttempts): got ${sha.take(12)}, expected ${spec.sha256.take(12)}; deleting and downloading again")
            store.deletePartial(spec)
        }
        return DownloadResult.Failed(DownloadFailure.Checksum(attempt))
    }

    private sealed interface Step {
        data class Done(
            val bytesWritten: Long,
        ) : Step

        data class Failed(
            val failure: DownloadFailure,
        ) : Step
    }

    private suspend fun fetch(
        spec: ModelSpec,
        part: File,
        have: Long,
        etag: String?,
        progress: DownloadProgress,
    ): Step {
        if (have == spec.sizeBytes) return Step.Done(0)
        val request =
            Request
                .Builder()
                .url(spec.url)
                .header("Accept-Encoding", "identity")
                .apply {
                    if (have > 0) {
                        header("Range", "bytes=$have-")
                        if (etag != null) header("If-Range", etag)
                    }
                }.build()
        val call = http.newCall(request)
        return call.closedOnCancel { transfer(call, spec, part, have, progress) }
    }

    private suspend fun transfer(
        call: Call,
        spec: ModelSpec,
        part: File,
        have: Long,
        progress: DownloadProgress,
    ): Step {
        val response =
            try {
                call.await()
            } catch (e: IOException) {
                return Step.Failed(networkFailure(e))
            }
        response.use { r ->
            val append =
                when {
                    r.code == 206 && have > 0 -> {
                        val start = Regex("bytes (\\d+)-").find(r.header("Content-Range").orEmpty())?.groupValues?.get(1)?.toLongOrNull()
                        if (start != have) return Step.Failed(DownloadFailure.Http(r.code)).also { store.deletePartial(spec) }
                        true
                    }

                    r.code == 200 -> false

                    r.code == 416 -> {
                        // Our partial file is longer than the server's file or the file changed: start over next time.
                        store.deletePartial(spec)
                        return Step.Failed(DownloadFailure.Http(416))
                    }

                    else -> return Step.Failed(DownloadFailure.Http(r.code))
                }
            if (!append && have > 0) Log.i(TAG, "${spec.id}: server sent the whole file, restarting from 0")
            store.writePartialInfo(spec, ModelStore.PartialInfo(spec.url, spec.sha256, spec.sizeBytes, r.header("ETag"), r.header("Last-Modified")))
            val body = r.body
            val base = if (append) have else 0L
            var written = 0L
            var lastReport = base
            // At most a few hundred reports: each one is a database write, and a language model has gigabytes.
            val reportEvery = maxOf(REPORT_EVERY, spec.sizeBytes / 400)
            try {
                FileOutputStream(part, append).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(BUFFER)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            written += n
                            if (base + written > spec.sizeBytes) break
                            val now = base + written
                            if (now - lastReport >= reportEvery || now == spec.sizeBytes) {
                                lastReport = now
                                progress.onProgress(now, spec.sizeBytes)
                            }
                        }
                    }
                    out.fd.sync()
                }
            } catch (e: IOException) {
                // A stopped download closes its connection, which looks like a network error here.
                currentCoroutineContext().ensureActive()
                return Step.Failed(networkFailure(e))
            }
            return Step.Done(written)
        }
    }

    /** Switching offline mode on cancels a running call, which OkHttp reports as a plain IOException. */
    private fun networkFailure(e: IOException): DownloadFailure = if (isOffline()) DownloadFailure.Offline else DownloadFailure.Network(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))

    companion object {
        private const val TAG = "Models"
        private const val BUFFER = 64 * 1024
        private const val REPORT_EVERY = 256L * 1024

        /** Kept free besides the model itself, so a download never fills the phone. */
        const val SPACE_MARGIN = 64L * 1024 * 1024

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** Runs [block]; cancelling the coroutine cancels the call at once, also while [block] is blocked reading the body. */
private suspend fun <T> Call.closedOnCancel(block: suspend () -> T): T = coroutineScope {
    val watcher =
        // Not on the reading thread, which is blocked just when this is needed.
        launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                cancel()
            }
        }
    try {
        block()
    } finally {
        watcher.cancel()
    }
}

/** Runs the call on OkHttp's thread pool; cancelling the coroutine cancels the call. */
private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onFailure(
                call: Call,
                e: IOException,
            ) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(
                call: Call,
                response: Response,
            ) {
                cont.resume(response) { _, unused, _ -> unused.close() }
            }
        },
    )
}

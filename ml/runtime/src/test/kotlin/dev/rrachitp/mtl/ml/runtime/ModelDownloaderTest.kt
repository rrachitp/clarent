package dev.rrachitp.mtl.ml.runtime

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.OnnxModels
import dev.rrachitp.mtl.ml.runtime.download.DownloadFailure
import dev.rrachitp.mtl.ml.runtime.download.DownloadResult
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloader
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.store.ModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * M04.download: the downloader against a local HTTPS server. Covers the AC "a corrupted download is detected and
 * redone", resuming with Range requests, servers that ignore ranges, cancellation, HTTP errors and free space.
 */
class ModelDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private lateinit var client: OkHttpClient
    private lateinit var store: ModelStore
    private val model = OnnxModels.matMul(OnnxModels.SELFTEST_N)

    @Before
    fun setUp() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        server.start()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        client =
            OkHttpClient
                .Builder()
                .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
        store = ModelStore(File(tmp.root, "models"))
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun url() = server.url("/models/selftest.onnx").toString()

    private fun ok(bytes: ByteArray) = MockResponse
        .Builder()
        .code(200)
        .setHeader("ETag", "\"v1\"")
        .body(Buffer().write(bytes))
        .build()

    private fun downloader(free: Long = Long.MAX_VALUE) = ModelDownloader({ client }, store, freeSpace = { free })

    private fun corrupted() = model.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }

    /** M11.fix.http-off-main: the app's first screen creates this on the main thread. */
    @Test
    fun theHttpClientIsNotBuiltBeforeTheFirstDownload() {
        ModelDownloader({ error("built too early") }, store)
    }

    @Test
    fun downloadsVerifiesAndInstalls() = runBlocking {
        server.enqueue(ok(model))
        val s = spec(model, url())
        val reports = mutableListOf<Long>()
        val r = downloader().download(s) { bytes, _ -> reports += bytes }
        r as DownloadResult.Installed
        assertThat(r.attempts).isEqualTo(1)
        assertThat(r.model.file.readBytes()).isEqualTo(model)
        assertThat(store.isCurrent(s)).isTrue()
        assertThat(reports.last()).isEqualTo(model.size.toLong())
        assertThat(store.partialFile(s).exists()).isFalse()
        assertThat(server.takeRequest().headers["Range"]).isNull()
    }

    /** M07: with offline mode on a download fails with its own reason and keeps what it has. */
    @Test
    fun offlineModeIsNamedAsTheReason() = runBlocking {
        val blocked = client.newBuilder().addInterceptor { throw java.io.IOException("offline mode is on") }.build()
        val r = ModelDownloader({ blocked }, store, freeSpace = { Long.MAX_VALUE }, isOffline = { true }).download(spec(model, url()))
        assertThat(r).isEqualTo(DownloadResult.Failed(DownloadFailure.Offline))
        assertThat(DownloadFailure.Offline.retryable).isFalse()
        assertThat(server.requestCount).isEqualTo(0)
    }

    /** ROADMAP M04 AC: a corrupted download is detected and redone. */
    @Test
    fun corruptedDownloadIsDetectedAndRedone() = runBlocking {
        server.enqueue(ok(corrupted()))
        server.enqueue(ok(model))
        val s = spec(model, url())
        val r = downloader().download(s)
        r as DownloadResult.Installed
        assertThat(r.attempts).isEqualTo(2)
        assertThat(server.requestCount).isEqualTo(2)
        assertThat(ModelDownloader.sha256(r.model.file)).isEqualTo(s.sha256)
        // The redo started from scratch, not from the bad bytes.
        server.takeRequest()
        assertThat(server.takeRequest().headers["Range"]).isNull()
    }

    @Test
    fun corruptedTwiceFailsAndLeavesNothingBehind() = runBlocking {
        server.enqueue(ok(corrupted()))
        server.enqueue(ok(corrupted()))
        val s = spec(model, url())
        val r = downloader().download(s)
        assertThat(r).isEqualTo(DownloadResult.Failed(DownloadFailure.Checksum(2)))
        assertThat(store.installed(s.id)).isNull()
        assertThat(store.partialFile(s).exists()).isFalse()
    }

    @Test
    fun resumesWithARangeRequest() = runBlocking {
        val s = spec(model, url())
        val half = model.size / 2
        store.partialFile(s).apply { parentFile!!.mkdirs() }.writeBytes(model.copyOfRange(0, half))
        store.writePartialInfo(s, ModelStore.PartialInfo(s.url, s.sha256, s.sizeBytes, "\"v1\""))
        server.enqueue(
            MockResponse
                .Builder()
                .code(206)
                .setHeader("Content-Range", "bytes $half-${model.size - 1}/${model.size}")
                .body(Buffer().write(model.copyOfRange(half, model.size)))
                .build(),
        )
        val r = downloader().download(s) as DownloadResult.Installed
        assertThat(r.resumedFromBytes).isEqualTo(half.toLong())
        assertThat(r.downloadedBytes).isEqualTo((model.size - half).toLong())
        assertThat(r.model.file.readBytes()).isEqualTo(model)
        val req = server.takeRequest()
        assertThat(req.headers["Range"]).isEqualTo("bytes=$half-")
        assertThat(req.headers["If-Range"]).isEqualTo("\"v1\"")
    }

    @Test
    fun serverThatIgnoresTheRangeStartsOver() = runBlocking {
        val s = spec(model, url())
        store.partialFile(s).apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(1000) { 9 })
        store.writePartialInfo(s, ModelStore.PartialInfo(s.url, s.sha256, s.sizeBytes))
        server.enqueue(ok(model))
        val r = downloader().download(s) as DownloadResult.Installed
        assertThat(r.model.file.readBytes()).isEqualTo(model)
    }

    @Test
    fun partialBytesOfAnotherFileAreNeverReused() = runBlocking {
        val s = spec(model, url())
        store.partialFile(s).apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(1000) { 9 })
        store.writePartialInfo(s, ModelStore.PartialInfo("https://elsewhere.example/x", "0".repeat(64), 5))
        server.enqueue(ok(model))
        downloader().download(s) as DownloadResult.Installed
        assertThat(server.takeRequest().headers["Range"]).isNull()
    }

    @Test
    fun cancelledDownloadKeepsItsBytesAndTheNextOneResumes() = runBlocking {
        val model = OnnxModels.matMul(1024)
        val s = spec(model, url())
        // ~64 KB per 100 ms: the download is cancelled while it is still running.
        server.enqueue(
            MockResponse
                .Builder()
                .code(200)
                .body(Buffer().write(model))
                .throttleBody(64 * 1024, 100, TimeUnit.MILLISECONDS)
                .build(),
        )
        val started = CompletableDeferred<Unit>()
        withContext(Dispatchers.IO) {
            val job = async { downloader().download(s) { bytes, _ -> if (bytes > 0) started.complete(Unit) } }
            withTimeout(10_000) { started.await() }
            job.cancel()
            job.join()
        }
        val kept = store.partialFile(s).length()
        assertThat(kept).isGreaterThan(0L)
        assertThat(kept).isLessThan(model.size.toLong())
        server.takeRequest()

        server.enqueue(
            MockResponse
                .Builder()
                .code(206)
                .setHeader("Content-Range", "bytes $kept-${model.size - 1}/${model.size}")
                .body(Buffer().write(model.copyOfRange(kept.toInt(), model.size)))
                .build(),
        )
        val r = downloader().download(s) as DownloadResult.Installed
        assertThat(r.resumedFromBytes).isEqualTo(kept)
        assertThat(r.model.file.readBytes()).isEqualTo(model)
        assertThat(server.takeRequest().headers["Range"]).isEqualTo("bytes=$kept-")
    }

    @Test
    fun shortBodyIsARetryableNetworkFailureAndKeepsTheBytes() = runBlocking {
        val s = spec(model, url())
        server.enqueue(ok(model.copyOfRange(0, 1000)))
        val r = downloader().download(s) as DownloadResult.Failed
        assertThat(r.failure).isInstanceOf(DownloadFailure.Network::class.java)
        assertThat(r.failure.retryable).isTrue()
        assertThat(store.partialFile(s).length()).isEqualTo(1000)
    }

    @Test
    fun longerBodyThanTheManifestSaysIsRefused() = runBlocking {
        val s = spec(model.copyOfRange(0, 1000), url())
        server.enqueue(ok(model))
        val r = downloader().download(s) as DownloadResult.Failed
        assertThat(r.failure).isInstanceOf(DownloadFailure.Size::class.java)
        assertThat(r.failure.retryable).isFalse()
        assertThat(store.partialFile(s).exists()).isFalse()
    }

    @Test
    fun httpErrorsSayWhetherARetryMakesSense() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).build())
        server.enqueue(MockResponse.Builder().code(503).build())
        val s = spec(model, url())
        val notFound = (downloader().download(s) as DownloadResult.Failed).failure
        val unavailable = (downloader().download(s) as DownloadResult.Failed).failure
        assertThat(notFound).isEqualTo(DownloadFailure.Http(404))
        assertThat(notFound.retryable).isFalse()
        assertThat(unavailable).isEqualTo(DownloadFailure.Http(503))
        assertThat(unavailable.retryable).isTrue()
    }

    @Test
    fun refusesWithoutEnoughFreeSpace() = runBlocking {
        val s = spec(model, url())
        val r = downloader(free = 1000).download(s) as DownloadResult.Failed
        assertThat(r.failure).isEqualTo(DownloadFailure.NoSpace(model.size + ModelDownloader.SPACE_MARGIN, 1000))
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun refusesPlainHttp() = runBlocking {
        val s: ModelSpec = spec(model, "http://example.org/m.onnx")
        val r = downloader().download(s) as DownloadResult.Failed
        assertThat(r.failure).isInstanceOf(DownloadFailure.NotHttps::class.java)
    }

    @Test
    fun alreadyCompletePartialIsVerifiedWithoutTheNetwork() = runBlocking {
        val s = spec(model, url())
        store.partialFile(s).apply { parentFile!!.mkdirs() }.writeBytes(model)
        store.writePartialInfo(s, ModelStore.PartialInfo(s.url, s.sha256, s.sizeBytes))
        downloader().download(s) as DownloadResult.Installed
        assertThat(server.requestCount).isEqualTo(0)
    }
}

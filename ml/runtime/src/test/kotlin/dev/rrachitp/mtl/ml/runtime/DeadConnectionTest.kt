package dev.rrachitp.mtl.ml.runtime

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.runtime.download.DownloadResult
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloader
import dev.rrachitp.mtl.ml.runtime.download.QuickRetries
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.store.ModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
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
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * M07.fix.dead-connection: the stall seen on the phone on 2026-12-21. A connection stops delivering without being closed (a Wi-Fi
 * or carrier hiccup); starting the download again must not use it again. The proxy swallows everything the server sends on the
 * first [deadConnections] connections after [passBytes] bytes; later connections work.
 */
class DeadConnectionTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file = ByteArray(3_000_000) { (it * 31 % 251).toByte() }
    private val server = MockWebServer()
    private lateinit var proxy: ServerSocket
    private val connections = AtomicInteger()
    private val passBytes = 1_000_000L

    @Volatile private var deadConnections = 1
    private lateinit var client: OkHttpClient
    private lateinit var store: ModelStore

    @Before
    fun setUp() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val from = request.headers["Range"]?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                    val b = MockResponse.Builder().setHeader("ETag", "\"v1\"").body(Buffer().write(file, from, file.size - from))
                    if (from > 0) b.code(206).setHeader("Content-Range", "bytes $from-${file.size - 1}/${file.size}")
                    return b.build()
                }
            }
        server.start()
        proxy = ServerSocket(0, 50, InetAddress.getByName("localhost"))
        thread(isDaemon = true) {
            while (!proxy.isClosed) {
                val inbound = try {
                    proxy.accept()
                } catch (_: IOException) {
                    break
                }
                val dead = connections.incrementAndGet() <= deadConnections
                val outbound = Socket("localhost", server.port)
                pump(inbound, outbound, Long.MAX_VALUE)
                pump(outbound, inbound, if (dead) passBytes else Long.MAX_VALUE)
            }
        }
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).readTimeout(60, TimeUnit.SECONDS).build()
        store = ModelStore(File(tmp.root, "models"))
    }

    private fun pump(from: Socket, to: Socket, limit: Long) = thread(isDaemon = true) {
        try {
            val buf = ByteArray(16_384)
            var passed = 0L
            while (true) {
                val n = from.getInputStream().read(buf)
                if (n < 0) break
                if (passed < limit) to.getOutputStream().write(buf, 0, n)
                passed += n
            }
            to.close()
        } catch (_: IOException) {
            from.close()
            to.close()
        }
    }

    @After
    fun tearDown() {
        proxy.close()
        server.close()
    }

    private val spec by lazy {
        val f = File(tmp.root, "x").apply { writeBytes(file) }
        ModelSpec("m", "M", ModelPurpose.SELFTEST, "1", "onnx", "https://localhost:${proxy.localPort}/m.onnx", file.size.toLong(), ModelDownloader.sha256(f), "MIT", null, 256, 8, null)
    }

    private fun downloader(stallMs: Long = 15_000) = ModelDownloader({ client }, store, freeSpace = { Long.MAX_VALUE }, stallTimeoutMs = stallMs)

    private fun assertInstalled(r: DownloadResult?) {
        assertThat(r).isInstanceOf(DownloadResult.Installed::class.java)
        assertThat((r as DownloadResult.Installed).model.file.readBytes()).isEqualTo(file)
        assertThat(r.resumedFromBytes).isGreaterThan(0L)
        assertThat(r.downloadedBytes + r.resumedFromBytes).isEqualTo(file.size.toLong())
    }

    @Test
    fun startingAgainDoesNotReuseTheDeadConnection() = runBlocking<Unit> {
        val downloader = downloader()
        val t0 = System.nanoTime()
        // Stopped by the user or replaced by a new start while nothing arrives.
        assertThat(withTimeoutOrNull(3_000) { downloader.download(spec) }).isNull()
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(8_000)
        assertInstalled(withTimeoutOrNull(8_000) { downloader.download(spec) })
        assertThat(connections.get()).isEqualTo(2)
    }

    @Test
    fun aStallEndsTheTryAndTheNextOneContinuesOnANewConnection() = runBlocking<Unit> {
        deadConnections = 4
        val downloader = downloader(stallMs = 700)
        // More dead connections than quick retries: each one still brought the file further.
        val r = withTimeoutOrNull(30_000) { QuickRetries.run(pause = {}) { downloader.download(spec) } }
        assertInstalled(r)
        assertThat(connections.get()).isGreaterThan(2)
    }

    @Test
    fun aNewStartWaitsForTheStoppedOneToLetGoOfTheFile() = runBlocking<Unit> {
        deadConnections = 0
        val downloader = downloader()
        val holding = CountDownLatch(1)
        val letGo = CountDownLatch(1)
        // The first download is stopped while it is busy with the file and can't react yet.
        val first =
            launch(Dispatchers.Default) {
                downloader.download(spec) { _, _ ->
                    holding.countDown()
                    letGo.await(20, TimeUnit.SECONDS)
                }
            }
        withContext(Dispatchers.IO) { assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue() }
        first.cancel()
        val second = async(Dispatchers.Default) { downloader.download(spec) }
        delay(500)
        assertThat(connections.get()).isEqualTo(1)
        letGo.countDown()
        assertInstalled(withTimeoutOrNull(8_000) { second.await() })
        assertThat(connections.get()).isEqualTo(2)
    }
}

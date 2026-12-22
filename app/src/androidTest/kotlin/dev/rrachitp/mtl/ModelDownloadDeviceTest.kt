package dev.rrachitp.mtl

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.OnnxModels
import dev.rrachitp.mtl.ml.runtime.SelfTest
import dev.rrachitp.mtl.ml.runtime.download.DownloadResult
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloader
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.AndroidMemoryBudget
import dev.rrachitp.mtl.ml.runtime.session.ModelRuntime
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ml.runtime.session.OrtInferenceEngine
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
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * M04 downloads on the phone, against a local HTTPS server inside the test (no internet needed): the AC "a corrupted
 * download is detected and redone" with the phone's real file system, then the installed file loads in ONNX Runtime;
 * and an interrupted download resumes with a Range request.
 */
@RunWith(AndroidJUnit4::class)
class ModelDownloadDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val server = MockWebServer()
    private lateinit var client: OkHttpClient
    private lateinit var store: ModelStore
    private lateinit var root: File

    @Before
    fun setUp() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        server.start(java.net.InetAddress.getByName("localhost"), 0)
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).readTimeout(10, TimeUnit.SECONDS).build()
        root = File(context.cacheDir, "checker-downloads").apply { deleteRecursively() }
        store = ModelStore(File(root, "models"))
    }

    @After
    fun tearDown() {
        server.close()
        root.deleteRecursively()
    }

    private fun spec(bytes: ByteArray) = ModelSpec(
        "selftest-device", "Self-test", ModelPurpose.SELFTEST, "1", "onnx", server.url("/selftest.onnx").toString(), bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, "MIT", null, 512, 8, null,
    )

    private fun body(bytes: ByteArray) = MockResponse.Builder().code(200).body(Buffer().write(bytes)).build()

    @Test
    fun corruptedDownloadIsDetectedAndRedone() = runBlocking {
        val model = OnnxModels.matMul(OnnxModels.SELFTEST_N)
        val bad = model.copyOf().also { it[it.size / 3] = (it[it.size / 3] + 1).toByte() }
        server.enqueue(body(bad))
        server.enqueue(body(model))
        val s = spec(model)
        val t0 = System.nanoTime()
        val r = ModelDownloader({ client }, store).download(s)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertThat(r).isInstanceOf(DownloadResult.Installed::class.java)
        r as DownloadResult.Installed
        assertThat(r.attempts).isEqualTo(2)
        assertThat(server.requestCount).isEqualTo(2)
        // The installed file is the right one: it loads and gives the self-test answer.
        val rt = ModelRuntime(OrtInferenceEngine(), AndroidMemoryBudget(context))
        val opened = rt.open(s, r.model) as OpenResult.Opened
        val ok = opened.session.use { SelfTest.verify(it) }
        assertThat(ok).isTrue()
        DeviceTestSupport.saveCheckerJson("M04-download.json", """{"attempts":${r.attempts},"requests":${server.requestCount},"bytes":${r.downloadedBytes},"ms":$ms,"selftestOk":$ok}""")
    }

    @Test
    fun interruptedDownloadResumes() = runBlocking {
        val model = OnnxModels.matMul(1024)
        val s = spec(model)
        server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(model)).throttleBody(64 * 1024, 100, TimeUnit.MILLISECONDS).build())
        val started = CompletableDeferred<Unit>()
        withContext(Dispatchers.IO) {
            val job = async { ModelDownloader({ client }, store).download(s) { b, _ -> if (b > 0) started.complete(Unit) } }
            withTimeout(15_000) { started.await() }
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
        val r = ModelDownloader({ client }, store).download(s) as DownloadResult.Installed
        assertThat(r.resumedFromBytes).isEqualTo(kept)
        assertThat(server.takeRequest().headers["Range"]).isEqualTo("bytes=$kept-")
        assertThat(ModelDownloader.sha256(r.model.file)).isEqualTo(s.sha256)
    }
}

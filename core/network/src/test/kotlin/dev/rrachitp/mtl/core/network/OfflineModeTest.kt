package dev.rrachitp.mtl.core.network

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** M07.offline: with the switch on nothing leaves the phone, and nothing in the app can go around it. */
class OfflineModeTest {
    private val server = MockWebServer()
    private val prefs = MemoryPreferences()
    private val offline = DataStoreOfflineMode(prefs)
    private val client = offline.client()

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun get() = client.newCall(Request.Builder().url(server.url("/x")).build())

    @Test
    fun callsGoThroughUntilTheSwitchIsOnAndAgainAfterwards() = runBlocking {
        server.enqueue(MockResponse(body = "a"))
        server.enqueue(MockResponse(body = "b"))
        assertThat(offline.enabled.first()).isFalse()
        assertThat(get().execute().use { it.body.string() }).isEqualTo("a")
        offline.set(true)
        assertThrows(OfflineException::class.java) { get().execute() }
        assertThat(server.requestCount).isEqualTo(1)
        offline.set(false)
        assertThat(get().execute().use { it.body.string() }).isEqualTo("b")
    }

    @Test
    fun aDerivedClientKeepsTheGuard() = runBlocking<Unit> {
        offline.set(true)
        val derived = client.newBuilder().readTimeout(1, TimeUnit.SECONDS).build()
        assertThrows(OfflineException::class.java) { derived.newCall(Request.Builder().url(server.url("/")).build()).execute() }
        assertThat(server.requestCount).isEqualTo(0)
    }

    /** A long download is still reading its body after the response arrived; that has to stop as well. */
    @Test
    fun switchingOnStopsARunningDownload() = runBlocking {
        server.enqueue(MockResponse.Builder().body("x".repeat(200_000)).throttleBody(1_000, 100, TimeUnit.MILLISECONDS).build())
        val call = get()
        val response = call.execute()
        var error: IOException? = null
        val reader =
            thread {
                try {
                    response.use { it.body.string() }
                } catch (e: IOException) {
                    error = e
                }
            }
        Thread.sleep(300)
        offline.set(true)
        reader.join(5_000)
        assertThat(reader.isAlive).isFalse()
        assertThat(error).isNotNull()
        assertThat(call.isCanceled()).isTrue()
    }

    @Test
    fun aRedirectIsNotFollowedAfterTheSwitch() = runBlocking<Unit> {
        // The first request is answered while the switch is turned on: the second one must not be sent.
        server.enqueue(
            MockResponse
                .Builder()
                .code(302)
                .setHeader("Location", "/next")
                .headersDelay(500, TimeUnit.MILLISECONDS)
                .build(),
        )
        server.enqueue(MockResponse(body = "next"))
        var error: IOException? = null
        val t =
            thread {
                try {
                    get().execute().close()
                } catch (e: IOException) {
                    error = e
                }
            }
        server.takeRequest()
        offline.set(true)
        t.join(5_000)
        assertThat(error).isNotNull()
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun unreadableSettingsMeanNoNetwork() {
        prefs.broken = true
        assertThat(offline.isOn()).isTrue()
        assertThrows(OfflineException::class.java) { get().execute() }
    }

    /** No module may open a connection of its own: everything uses the client from :core:network. */
    @Test
    fun onlyThisModuleCreatesConnections() {
        val root = File(System.getProperty("mtl.repoRoot")!!)
        val forbidden = Regex("OkHttpClient\\s*\\(|OkHttpClient\\s*\\.\\s*Builder|HttpURLConnection|HttpsURLConnection|\\.openConnection\\(|\\bURL\\(|\\bSocket\\(|\\bDatagramSocket\\(|\\bWebView\\b|DownloadManager")
        val sources =
            root
                .walkTopDown()
                .onEnter { it.name != "build" && it.name != ".gradle" && it.name != ".git" }
                .filter { it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath }
                .toList()
        assertThat(sources.size).isGreaterThan(60)
        val hits = sources.filter { "/core/network/" !in it.invariantSeparatorsPath && forbidden.containsMatchIn(it.readText()) }.map { it.relativeTo(root).invariantSeparatorsPath }
        assertWithMessage("files that go around the offline switch").that(hits).isEmpty()
    }
}

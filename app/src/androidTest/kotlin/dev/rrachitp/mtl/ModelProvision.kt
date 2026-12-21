package dev.rrachitp.mtl

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.ml.runtime.ModelPrefs
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloader
import dev.rrachitp.mtl.ui.AppEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.File

/**
 * Gets a model for a device test: an install that is already there, the test APK's assets (CI emulators), or a real
 * download through the app (only with `-e mtlNetwork true`, which the phone checker passes). Skips the test if there
 * is none.
 *
 * Models a test installed are noted in a file on the phone and removed again with [removeInstalledByTest]. With
 * `-e mtlKeepModels true` they stay for the next test class, so one checker run downloads each model once, and a run that
 * was stopped halfway is cleaned up by the next one (M07.fix.download-stall).
 */
object ModelProvision {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)
    private val marker get() = File(inst.targetContext.filesDir, "checker-models.txt")

    private fun argument(name: String) = InstrumentationRegistry.getArguments().getString(name) == "true"

    private fun marked(): Set<String> = marker.takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() }?.toSet().orEmpty()

    /** Where the model came from: "installed", "test-assets" or "download" (with its time in ms). */
    data class Source(
        val kind: String,
        val bytes: Long,
        val downloadMs: Long? = null,
        val host: String? = null,
    ) {
        fun json(): String = listOfNotNull("\"source\":\"$kind\"", "\"bytes\":$bytes", downloadMs?.let { "\"downloadMs\":$it" }, host?.let { "\"host\":\"$it\"" }).joinToString(",", "{", "}")
    }

    fun ensure(id: String): Source = runBlocking {
        val spec = requireNotNull(entry.modelCatalog().find(id)) { "manifest has no $id" }
        if (entry.modelStore().isCurrent(spec)) return@runBlocking Source("installed", spec.sizeBytes)
        val asset = runCatching { inst.context.assets.open(spec.url.substringAfterLast('/')) }.getOrNull()
        if (asset != null) {
            val tmp = File(inst.targetContext.cacheDir, "provision-$id.onnx")
            asset.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            assertThat(ModelDownloader.sha256(tmp)).isEqualTo(spec.sha256)
            entry.modelStore().install(spec, tmp)
            marker.writeText((marked() + id).joinToString("\n"))
            return@runBlocking Source("test-assets", spec.sizeBytes)
        }
        assumeTrue("no $id: install it in Settings > Storage, or run with -e mtlNetwork true (the phone checker does)", argument("mtlNetwork"))
        val settings = entry.modelSettings()
        val saved: ModelPrefs = settings.prefs.first()
        try {
            settings.update { it.copy(wifiOnly = false) }
            val t0 = System.nanoTime()
            marker.writeText((marked() + id).joinToString("\n"))
            download(id)
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertThat(ModelDownloader.sha256(entry.modelStore().installed(id)!!.file)).isEqualTo(spec.sha256)
            Source("download", spec.sizeBytes, ms, java.net.URI(spec.url).host)
        } finally {
            settings.update { saved }
        }
    }

    /** The recommended on-device language model. */
    const val LLM = "gemma-4-e2b"

    /**
     * A language model for the M08 tests: one the user has, or (only with `-e mtlLlm true`, which the checker passes after
     * asking) a real download over Wi-Fi. It stays installed: nobody wants to download gigabytes for every run.
     */
    fun ensureLlm() = runBlocking {
        if (entry.onDeviceModel().inUse() != null) return@runBlocking
        assumeTrue("no translation model on the phone: get one in Settings > Storage, or say yes when the checker asks", argument("mtlLlm"))
        val saved = entry.modelSettings().prefs.first()
        try {
            entry.modelSettings().update { it.copy(wifiOnly = true) }
            download(LLM, LLM_TIMEOUT_MS)
        } finally {
            entry.modelSettings().update { saved }
        }
    }

    /**
     * Downloads through the app and watches it. A download that shows no progress for [STUCK_MS] is started again; when
     * nothing helps, the error tells the whole story (state changes, reasons, the phone's network) instead of "timed out".
     */
    private suspend fun download(
        id: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val story = ArrayList<String>()
        val t0 = System.currentTimeMillis()

        fun note(text: String) {
            val line = "${(System.currentTimeMillis() - t0) / 1000}s $text"
            story += line
            progress("$id: $text")
        }
        var starts = 1
        var last: DownloadState? = null
        var changed = t0
        var bytes = 0L
        var noted = t0
        note("start, ${network()}")
        entry.models().download(id)
        while (!entry.modelStore().isCurrent(entry.modelCatalog().find(id)!!)) {
            val now = System.currentTimeMillis()
            val state = entry.models().entries.first().firstOrNull { it.spec.id == id }?.download
            if (state != last) {
                // Bytes go to the console only; the story keeps the turning points.
                if (state is DownloadState.Running) bytes = state.bytes
                if (state is DownloadState.Running && last is DownloadState.Running) progress("$id: ${state.bytes / 1024} of ${state.total / 1024} KB") else note("$state")
                last = state
                changed = now
            }
            if (now - noted > NOTE_EVERY_MS) {
                note("${bytes / 1024} KB")
                noted = now
            }
            check(now - t0 < timeoutMs) { "$id did not download in ${timeoutMs / 1000} s: ${story.joinToString("; ")}; now ${network()}" }
            if (state is DownloadState.Failed || now - changed > STUCK_MS) {
                check(starts < MAX_STARTS) { "$id did not download after $starts starts: ${story.joinToString("; ")}; now ${network()}" }
                starts++
                note("start again")
                entry.models().download(id)
                last = null
                changed = now
            }
            delay(500)
        }
        // Also when it worked: a slow or bumpy download is worth seeing in the evidence log.
        dev.rrachitp.mtl.core.logging.Log.i("Checker", "download $id: ${story.joinToString("; ")}")
    }

    private fun network(): String {
        val cm = inst.targetContext.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "no network"
        val kind = if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            "VPN"
        } else if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            "Wi-Fi"
        } else {
            "mobile"
        }
        return "$kind, internet checked by Android: ${c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}"
    }

    /** A line for the checker's console while a test is running (status code 2 = information only). */
    fun progress(text: String) = inst.sendStatus(2, Bundle().apply { putString("mtlProgress", text) })

    fun removeInstalledByTest() = runBlocking {
        if (argument("mtlKeepModels")) return@runBlocking
        marked().forEach { entry.models().delete(it) }
        marker.delete()
        Unit
    }

    // A slow network may take this long while bytes keep coming; without progress it ends after MAX_STARTS x STUCK_MS.
    private const val TIMEOUT_MS = 300_000L

    // 2.5 GB in 40 minutes = 1 MB a second.
    private const val LLM_TIMEOUT_MS = 40 * 60_000L

    // Longer than the app's own recovery: 15 s without data, a short wait, a new connection.
    private const val STUCK_MS = 40_000L
    private const val NOTE_EVERY_MS = 15_000L
    private const val MAX_STARTS = 3
}

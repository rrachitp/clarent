package dev.rrachitp.mtl

import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.ml.runtime.ModelPrefs
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloader
import dev.rrachitp.mtl.ui.AppEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.File

/**
 * Gets a model for a device test: an install that is already there, the test APK's assets (CI emulators), or a real
 * download through the app (only with `-e mtlNetwork true`, which the phone checker passes). Skips the test if there
 * is none. Models a test installed are removed again with [removeInstalledByTest].
 */
object ModelProvision {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)
    private val installedByTest = LinkedHashSet<String>()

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
            installedByTest += id
            return@runBlocking Source("test-assets", spec.sizeBytes)
        }
        assumeTrue(
            "no $id: install it in Settings > Storage, or run with -e mtlNetwork true (the phone checker does)",
            InstrumentationRegistry.getArguments().getString("mtlNetwork") == "true",
        )
        val settings = entry.modelSettings()
        val saved: ModelPrefs = settings.prefs.first()
        try {
            settings.update { it.copy(wifiOnly = false) }
            val t0 = System.nanoTime()
            installedByTest += id
            entry.models().download(id)
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (!entry.modelStore().isCurrent(spec)) {
                check(System.currentTimeMillis() < deadline) { "$id did not download in ${TIMEOUT_MS / 1000} s" }
                Thread.sleep(500)
            }
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertThat(ModelDownloader.sha256(entry.modelStore().installed(id)!!.file)).isEqualTo(spec.sha256)
            Source("download", spec.sizeBytes, ms, java.net.URI(spec.url).host)
        } finally {
            settings.update { saved }
        }
    }

    fun removeInstalledByTest() = runBlocking {
        installedByTest.forEach { entry.models().delete(it) }
        installedByTest.clear()
    }

    private const val TIMEOUT_MS = 240_000L
}

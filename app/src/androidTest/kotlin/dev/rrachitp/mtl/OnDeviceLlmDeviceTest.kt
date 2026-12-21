package dev.rrachitp.mtl

import android.app.ActivityManager
import android.os.Debug
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.DeviceTestSupport.keepScreenOn
import dev.rrachitp.mtl.DeviceTestSupport.openCategory
import dev.rrachitp.mtl.DeviceTestSupport.openSettings
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.fixtures.TranslationEval
import dev.rrachitp.mtl.core.model.TranslationRoute
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.translate.Generation
import dev.rrachitp.mtl.translate.ModelPrompt
import dev.rrachitp.mtl.translate.PromptedProvider
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.TextModel
import dev.rrachitp.mtl.translate.ondevice.LlmException
import dev.rrachitp.mtl.translate.ondevice.LlmRun
import dev.rrachitp.mtl.translate.ondevice.OnDeviceModel
import dev.rrachitp.mtl.translate.ondevice.OnDeviceProvider
import dev.rrachitp.mtl.ui.AppEntryPoint
import dev.rrachitp.mtl.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * M08 on the phone: LiteRT-LM's native library, the route in the settings, and (with a model installed) speed, memory and
 * quality on the evaluation set. With `-e mtlCloud true` and a saved key, Gemini translates the same lines to compare.
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceLlmDeviceTest {
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)

    private fun f(v: Double) = "%.1f".format(Locale.ROOT, v)

    private fun text(s: String) = s.replace("\\", "").replace("\"", "'").replace("\n", " ")

    @Before
    fun screenOn() = compose.keepScreenOn()

    /** M08.device.library: the native library is there and loads, and a file that is no model is an error, not a crash. */
    @Test
    fun aBrokenModelFailsCleanlyOnEveryBackend() {
        val junk = File(inst.targetContext.cacheDir, "broken.litertlm").apply { writeBytes(ByteArray(64 * 1024) { (it * 31).toByte() }) }
        try {
            for (backend in listOf(Accelerator.CPU, Accelerator.GPU)) {
                val e = assertThrows(backend.name, LlmException::class.java) { entry.llmEngine().open(junk, backend, 1024, "broken-1") }
                assertWithMessage("$backend: ${e.message}").that(e.cause).isNotInstanceOf(LinkageError::class.java)
            }
        } finally {
            junk.delete()
        }
    }

    /** M08.device.route: chosen on the screen, saved, and used by the router. */
    @Test
    fun theRouteIsChosenAndSaved() {
        val saved = runBlocking { entry.translationSettings().route.first() }
        try {
            runBlocking { entry.translationSettings().setRoute(TranslationRoute.AUTOMATIC) }
            compose.openSettings()
            compose.openCategory("translation")
            compose.waitForTag("translation_list")
            compose.onNodeWithTag("translation_list").performScrollToNode(hasTestTag("route_device_only"))
            compose.onNodeWithTag("route_device_only").performClick()
            compose.waitUntil(5_000) { runBlocking { entry.translationSettings().route.first() } == TranslationRoute.DEVICE_ONLY }
            compose.onNodeWithTag("route_device_only").assertIsSelected()
            compose.saveScreenshot("M08-route")
            val order = runBlocking { entry.translationRouter().order(TranslationEval.pages.first().request()) }
            assertThat(order.map { it.id }).containsExactly(OnDeviceModel.ID)
            val installed = runBlocking { entry.onDeviceModel().inUse() } != null
            compose.waitUntil(15_000) {
                // The model list comes from WorkManager a moment after the screen.
                runCatching { compose.onNodeWithTag("translation_list").performScrollToNode(hasTestTag(if (installed) "device_test" else "device_none")) }.isSuccess
            }
            compose.saveScreenshot("M08-device")
        } finally {
            runBlocking { entry.translationSettings().setRoute(saved) }
        }
    }

    private data class Memory(
        val pssMb: Double,
        val freeMb: Double,
    )

    private fun memory(): Memory {
        val info = ActivityManager.MemoryInfo()
        inst.targetContext.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return Memory(Debug.getPss() / 1024.0, info.availMem / 1048576.0)
    }

    private fun settled(): Memory {
        repeat(3) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            Thread.sleep(500)
        }
        return memory()
    }

    /** Keeps what every single answer cost; the model itself only shows the last one. */
    private class Counting(
        private val model: OnDeviceModel,
    ) : TextModel by model {
        val runs = ArrayList<LlmRun>()

        override suspend fun generate(prompt: ModelPrompt): Generation = model.generate(prompt).also { if (it is Generation.Text) runs += model.lastRun.value!! }
    }

    private fun List<Double>.median() = sorted()[size / 2]

    /** M08.device.speed, .memory, .quality and .unload (ROADMAP M08 AC: tokens/s and peak memory on the S25). */
    @Test
    fun theModelTranslatesTheEvaluationSetOnThePhone() {
        ModelProvision.ensureLlm()
        val settings = entry.onDeviceSettings()
        val model = entry.onDeviceModel()
        val saved = runBlocking { settings.prefs.first() }
        val peak = AtomicLong()
        val leastFree = AtomicLong(Long.MAX_VALUE)
        val sampling = AtomicBoolean(true)
        var sampler: Thread? = null
        try {
            runBlocking {
                model.release()
                settings.setCpuOnly(false)
                if (model.available().any { it.id == ModelProvision.LLM }) settings.choose(ModelProvision.LLM)
            }
            val before = settled()
            sampler =
                thread(name = "memory") {
                    while (sampling.get()) {
                        val m = memory()
                        peak.accumulateAndGet((m.pssMb * 10).toLong(), ::maxOf)
                        leastFree.accumulateAndGet((m.freeMb * 10).toLong(), ::minOf)
                        Thread.sleep(200)
                    }
                }
            ModelProvision.progress("translating ${TranslationEval.pages.size} pages")
            val counting = Counting(model)
            val r = runBlocking { TranslationEval.run(OnDeviceProvider(counting)) }
            assertWithMessage("answers; failures ${r.failures}").that(counting.runs).isNotEmpty()
            val loaded = counting.runs.first().loaded
            val peakMb = peak.get() / 10.0
            val dropMb = before.freeMb - leastFree.get() / 10.0
            sampling.set(false)
            sampler.join(3_000)
            runBlocking { model.release() }
            val stillLoaded = model.loaded.value
            val after = settled()

            // The same first pages on the CPU alone, to see what the GPU is worth.
            val cpu = Counting(model)
            if (loaded.backend != Accelerator.CPU) {
                ModelProvision.progress("comparing with the CPU")
                runBlocking {
                    settings.setCpuOnly(true)
                    TranslationEval.run(OnDeviceProvider(cpu), TranslationEval.pages.take(2))
                    model.release()
                }
            }
            val cpuSpeed = cpu.runs.takeIf { it.isNotEmpty() }?.map { it.answer.tokensPerSecond }?.median()
            DeviceTestSupport.saveCheckerJson(
                "M08-llm.json",
                """{"model":"${text(counting.runs.first().modelName)}","backend":"${loaded.backend}","fallbacks":"${text(loaded.fallbacks.joinToString("; "))}","loadMs":${loaded.loadMs},""" +
                    """"tokensPerSecond":${f(counting.runs.map { it.answer.tokensPerSecond }.median())},"promptTokensPerSecond":${f(counting.runs.map { it.answer.promptTokensPerSecond }.median())},""" +
                    """"cpuTokensPerSecond":${cpuSpeed?.let(::f) ?: "null"},"pages":${r.pages},"msPerPage":${(r.ms - loaded.loadMs) / r.pages},"tokensIn":${r.usage.input},"tokensOut":${r.usage.output},""" +
                    """"startMb":${f(before.pssMb)},"peakMb":${f(peakMb)},"afterMb":${f(after.pssMb)},"freeDropMb":${f(dropMb)},"stillLoaded":${stillLoaded != null},""" +
                    """"chrf":${f(r.chrf)},"meaning":${f(r.meaning)},"failed":${r.failures.size},"repaired":${r.repaired},"missed":"${r.missed.joinToString(" ")}",""" +
                    """"sample":"${text(r.lines.first().second)}"}""",
            )
            assertThat(stillLoaded).isNull()
            assertWithMessage("pages without a translation").that(r.failures).isEmpty()
        } finally {
            sampling.set(false)
            sampler?.join(3_000)
            runBlocking {
                model.release()
                settings.setCpuOnly(saved.cpuOnly)
                settings.choose(saved.modelId)
            }
        }
    }

    /** M08.cloud.compare: Gemini on the same lines. About 8 requests and 12 000 tokens with the user's own key. */
    @Test
    fun geminiTranslatesTheSameEvaluationSet() {
        assumeTrue("run the checker with -WithCloud to compare with Gemini", InstrumentationRegistry.getArguments().getString("mtlCloud") == "true")
        assumeTrue("no Gemini key saved in the app (Settings > Translation)", runBlocking { entry.gemini().state.first() }.hasKey)
        val r = runBlocking { TranslationEval.run(PromptedProvider(entry.geminiModel())) }
        // The Google account, or Google's service being down after the app has waited: not a fault of the app, and scores with
        // a page missing would compare nothing.
        val why = r.failures.entries.joinToString("; ") { "${it.key} ${it.value.reason} ${it.value.detail.orEmpty()}" }
        assumeTrue("Google: $why", r.failures.isEmpty() || !r.failures.values.all(::outside))
        assertWithMessage("pages without a translation: $why").that(r.failures).isEmpty()
        val model = runBlocking { entry.gemini().state.first() }.inUse?.id.orEmpty()
        DeviceTestSupport.saveCheckerJson(
            "M08-gemini.json",
            """{"model":"${text(model)}","pages":${r.pages},"ms":${r.ms},"input":${r.usage.input},"output":${r.usage.output},"chrf":${f(r.chrf)},"meaning":${f(r.meaning)},"missed":"${r.missed.joinToString(" ")}"}""",
        )
    }

    private companion object {
        /** SERVER also stands for an answer the app could not read, which may be our fault: only Google's own HTTP 5xx counts. */
        fun outside(f: ProviderFailure) = f.reason in ACCOUNT || (f.reason == ProviderFailure.Reason.SERVER && f.detail.orEmpty().startsWith("HTTP 5"))

        val ACCOUNT =
            setOf(
                ProviderFailure.Reason.PAYMENT_NEEDED,
                ProviderFailure.Reason.QUOTA_USED_UP,
                ProviderFailure.Reason.RATE_LIMITED,
                ProviderFailure.Reason.BAD_KEY,
                ProviderFailure.Reason.NOT_ALLOWED,
            )
    }
}

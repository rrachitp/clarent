package dev.rrachitp.mtl

import android.os.Debug
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.core.fixtures.OcrFixtures
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.DetectOutcome
import dev.rrachitp.mtl.ml.ocr.OcrOutcome
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.AcceleratorPreference
import dev.rrachitp.mtl.ui.AppEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Two open questions from the M06 phone run (WORKLOG 2026-12-21 15:10): is reading slower on XNNPACK than on the plain CPU
 * provider, and does the memory seen after a page belong to garbage or to a leak? Reads the same pages on both, in rounds,
 * with memory sampled during the work and again after a collection.
 */
@RunWith(AndroidJUnit4::class)
class OcrPerformanceDeviceTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)

    @Before
    fun setUp() {
        ModelProvision.ensure("comic-detector-v4s")
        ModelProvision.ensure("ppocr-v6s-manga")
    }

    private data class Run(
        val accelerator: Accelerator,
        val detectMs: Long,
        val readMs: Long,
        val texts: List<String>,
    )

    private fun readAll(files: List<File>): List<Run> = files.map { f ->
        BitmapPageSource.open(f).use { src ->
            runBlocking {
                val d = entry.detection().detect(src) as DetectOutcome.Done
                val r = entry.ocr().read(src, d.detection) as OcrOutcome.Done
                Run(r.accelerator, d.detection.stats.totalMs, r.page.stats.totalMs, r.page.blocks.map { it.text })
            }
        }
    }

    private fun settledPssMb(): Double {
        repeat(3) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            Thread.sleep(300)
        }
        return Debug.getPss() / 1024.0
    }

    @Test
    fun acceleratorsAreComparedAndMemoryComesBack() {
        val dir = File(inst.targetContext.cacheDir, "checker-ocr-perf").apply { mkdirs() }
        val settings = entry.modelSettings()
        val saved = runBlocking { settings.prefs.first() }
        val peak = AtomicLong()
        val sampling = AtomicBoolean(true)
        val sampler =
            thread(name = "pss") {
                while (sampling.get()) {
                    peak.accumulateAndGet(Debug.getPss(), ::maxOf)
                    Thread.sleep(50)
                }
            }
        try {
            val files = OcrFixtures.pages.take(PAGES).map { p -> File(dir, p.file).also { f -> OcrFixtures.stream(p.file).use { i -> f.outputStream().use { i.copyTo(it) } } } }

            fun use(p: AcceleratorPreference) = runBlocking { settings.update { it.copy(accelerator = p) } }
            // Warm-up, so the first-page cost lands on neither side.
            for (p in AcceleratorPreference.entries) {
                use(p)
                readAll(files.take(1))
            }
            val start = settledPssMb()
            val after = ArrayList<Double>()
            val runs = AcceleratorPreference.entries.associateWith { ArrayList<Run>() }
            repeat(ROUNDS) { round ->
                // Alternating order: a warming phone then slows both, not just the second.
                val order = if (round % 2 == 0) AcceleratorPreference.entries else AcceleratorPreference.entries.reversed()
                for (p in order) {
                    use(p)
                    runs.getValue(p) += readAll(files)
                }
                after += settledPssMb()
            }
            val auto = runs.getValue(AcceleratorPreference.AUTO)
            val cpu = runs.getValue(AcceleratorPreference.CPU_ONLY)

            fun List<Long>.median() = sorted()[size / 2]
            val growth = after.last() - after.first()
            val differing = auto.zip(cpu).sumOf { (a, b) -> if (a.texts.size != b.texts.size) maxOf(a.texts.size, b.texts.size) else a.texts.zip(b.texts).count { (x, y) -> x != y } }
            val f = { v: Double -> "%.1f".format(Locale.ROOT, v) }
            DeviceTestSupport.saveCheckerJson(
                "M07-ocr-perf.json",
                """{"pages":$PAGES,"rounds":$ROUNDS,"auto":"${auto.first().accelerator}","autoReadMs":${auto.map { it.readMs }.median()},"cpuReadMs":${cpu.map { it.readMs }.median()},"autoDetectMs":${auto.map { it.detectMs }.median()},"cpuDetectMs":${cpu.map { it.detectMs }.median()},"blocks":${auto.sumOf { it.texts.size }},"blocksDiffering":$differing,"startMb":${f(start)},"peakMb":${f(peak.get() / 1024.0)},"afterMb":[${after.joinToString(",") { f(it) }}],"growthMb":${f(growth)}}""",
            )
            assertThat(cpu.map { it.accelerator }.toSet()).containsExactly(Accelerator.CPU)
            assertThat(auto.sumOf { it.texts.size }).isGreaterThan(0)
            assertThat(entry.modelRuntime().openSessions.value).isEmpty()
            assertWithMessage("memory kept from the first to the last round, after a collection: $after MB").that(growth).isLessThan(if (EMULATOR) MAX_GROWTH_MB * 4 else MAX_GROWTH_MB)
        } finally {
            sampling.set(false)
            sampler.join(2_000)
            runBlocking { settings.update { saved } }
            dir.deleteRecursively()
        }
    }

    companion object {
        private const val PAGES = 4
        private const val ROUNDS = 4
        private const val MAX_GROWTH_MB = 48.0

        /** Emulator memory readings jump around; the limit that counts is the phone's. */
        private val EMULATOR = android.os.Build.HARDWARE in setOf("ranchu", "goldfish")

        @JvmStatic
        @AfterClass
        fun removeTestModels() = ModelProvision.removeInstalledByTest()
    }
}

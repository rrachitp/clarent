package dev.rrachitp.mtl

import android.os.Debug
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.OnnxModels
import dev.rrachitp.mtl.ml.runtime.SelfTest
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloader
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.AndroidMemoryBudget
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.AcceleratorPreference
import dev.rrachitp.mtl.ml.runtime.session.ModelRuntime
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ml.runtime.session.OrtInferenceEngine
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** M04 runtime on the phone (real ONNX Runtime): accelerators, a broken model, and the 20x load/unload leak check. */
@RunWith(AndroidJUnit4::class)
class ModelRuntimeDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "checker-runtime").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun model(
        bytes: ByteArray,
        name: String,
        memoryMb: Int,
    ): Pair<ModelSpec, InstalledModel> {
        val f = File(dir, "$name.onnx").apply { writeBytes(bytes) }
        val sha = ModelDownloader.sha256(f)
        val spec = ModelSpec(name, name, ModelPurpose.SELFTEST, "1", "onnx", "https://example.org/$name.onnx", f.length(), sha, "MIT", null, MIN_RAM_MB, memoryMb, null)
        return spec to InstalledModel(name, "1", sha, f.length(), f, 0)
    }

    private fun runtime() = ModelRuntime(OrtInferenceEngine(), AndroidMemoryBudget(context))

    /** M04.device.ort-accelerators: the self-test model gives the right answer on XNNPACK and on the plain CPU path. */
    @Test
    fun selftestModelIsCorrectOnEveryAccelerator() {
        val (spec, m) = model(OnnxModels.matMul(OnnxModels.SELFTEST_N), "selftest", 8)
        val rt = runtime()
        val used = mutableMapOf<AcceleratorPreference, Accelerator>()
        for (pref in AcceleratorPreference.entries) {
            val r = rt.open(spec, m, pref)
            assertThat(r).isInstanceOf(OpenResult.Opened::class.java)
            (r as OpenResult.Opened).session.use { s ->
                used[pref] = s.accelerator
                assertThat(SelfTest.verify(s)).isTrue()
            }
        }
        assertThat(used[AcceleratorPreference.CPU_ONLY]).isEqualTo(Accelerator.CPU)
        assertThat(rt.openSessions.value).isEmpty()
        DeviceTestSupport.saveCheckerJson("M04-accelerators.json", """{"auto":"${used[AcceleratorPreference.AUTO]}","cpuOnly":"${used[AcceleratorPreference.CPU_ONLY]}","ort":"${rt.engineVersion}"}""")
    }

    /** M04.device.ort-broken-model: a file that is not a model fails on every accelerator without crashing. */
    @Test
    fun brokenModelFailsCleanly() {
        val (spec, m) = model(OnnxModels.garbage(), "garbage", 8)
        val rt = runtime()
        val r = rt.open(spec, m)
        assertThat(r).isInstanceOf(OpenResult.Failed::class.java)
        assertThat((r as OpenResult.Failed).errors).hasSize(2)
        assertThat(rt.openSessions.value).isEmpty()
    }

    /**
     * ROADMAP M04 AC: loading/unloading 20 times leaks no native memory. A 16 MB model (2048 x 2048 weights) is opened,
     * run once and closed 20 times after 3 warm-up rounds; a leaked session would add 16+ MB each time. Native heap
     * (allocated bytes) and the process's own `dumpsys meminfo` (what the checker reads) are recorded before and after.
     */
    @Test
    fun loadUnloadTwentyTimesLeaksNoNativeMemory() {
        val n = 2048
        val (spec, m) = model(OnnxModels.matMul(n), "leak", 40)
        val rt = runtime()
        val input = FloatArray(n) { 1f }
        val expectedFirst = (0 until n).sumOf { i -> OnnxModels.weight(i, 0).toDouble() }.toFloat()
        var accelerator = ""

        fun cycle(): Long {
            val r = rt.open(spec, m) as OpenResult.Opened
            r.session.use { s ->
                accelerator = s.accelerator.name
                val out = s.runFloat("x", longArrayOf(1, n.toLong()), input)
                assertThat(abs(out[0] - expectedFirst)).isLessThan(1e-2f)
                return s.loadMs
            }
        }
        repeat(WARMUP) { cycle() }
        settle()
        val nativeBefore = Debug.getNativeHeapAllocatedSize()
        val before = DeviceMemInfo.read()
        var peak = nativeBefore
        val loadMs = mutableListOf<Long>()
        repeat(ROUNDS) {
            loadMs += cycle()
            peak = maxOf(peak, Debug.getNativeHeapAllocatedSize())
        }
        settle()
        val nativeAfter = Debug.getNativeHeapAllocatedSize()
        val after = DeviceMemInfo.read()
        val growthMb = (nativeAfter - nativeBefore) / MB
        DeviceTestSupport.saveCheckerJson(
            "M04-loadunload.json",
            """{"rounds":$ROUNDS,"modelMb":${m.sizeBytes / (1024 * 1024)},"accelerator":"$accelerator","nativeBeforeMb":${"%.1f".format(nativeBefore / MB)},"nativeAfterMb":${"%.1f".format(nativeAfter / MB)},"nativePeakMb":${"%.1f".format(peak / MB)},"nativeGrowthMb":${"%.1f".format(growthMb)},"pssBeforeMb":${"%.1f".format(before.pssMb)},"pssAfterMb":${"%.1f".format(after.pssMb)},"nativePssBeforeMb":${"%.1f".format(before.nativeMb)},"nativePssAfterMb":${"%.1f".format(after.nativeMb)},"meanLoadMs":${loadMs.average().toLong()},"openAfter":${rt.openSessions.value.size}}""",
        )
        assertThat(rt.openSessions.value).isEmpty()
        // Half of one model: a single leaked session would already exceed it.
        assertThat(growthMb).isLessThan(MAX_GROWTH_MB)
    }

    private fun settle() {
        repeat(3) {
            Runtime.getRuntime().gc()
            Thread.sleep(150)
        }
    }

    private companion object {
        const val MB = 1024.0 * 1024
        const val WARMUP = 3
        const val ROUNDS = 20
        const val MAX_GROWTH_MB = 8.0

        // CI emulators have about 2 GB of RAM; the budget rules themselves are unit-tested (MemoryPolicyTest).
        const val MIN_RAM_MB = 512
    }
}

/** The app process's own `dumpsys meminfo` (the same numbers the checker reads), via the test's shell access. */
object DeviceMemInfo {
    data class Mem(
        val pssMb: Double,
        val nativeMb: Double,
    )

    fun read(): Mem {
        val inst = InstrumentationRegistry.getInstrumentation()
        val pkg = inst.targetContext.packageName
        val pfd = inst.uiAutomation.executeShellCommand("dumpsys meminfo $pkg")
        val text = android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().decodeToString() }
        fun kb(r: Regex) = r.find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.div(1024) ?: -1.0
        val pss = kb(Regex("TOTAL PSS:\\s+(\\d+)")).takeIf { it >= 0 } ?: kb(Regex("(?m)^\\s*TOTAL\\s+(\\d+)"))
        return Mem(pss, kb(Regex("(?m)^\\s*Native Heap\\s+(\\d+)")))
    }
}

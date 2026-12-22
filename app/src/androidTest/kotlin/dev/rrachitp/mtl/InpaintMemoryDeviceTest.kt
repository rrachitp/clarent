package dev.rrachitp.mtl

import android.os.Debug
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.ml.inpaint.LamaInpainter
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.AcceleratorPreference
import dev.rrachitp.mtl.ml.runtime.session.ModelSession
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ui.AppEntryPoint
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * The two questions M09 left open. The checker starts every class in a new process, so here nothing else has loaded a model
 * before the memory test (it runs first, by name): does the text removal model's memory come back, and does it grow from round to
 * round? Then: how many threads does the model need?
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class InpaintMemoryDeviceTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)

    private val argb = IntArray(SIDE * SIDE) { i -> (0xFF shl 24) or (if ((i % SIDE / 4 + i / SIDE / 4) % 2 == 0) 0xFFFFFF else 0x909090) }
    private val hole = BooleanArray(argb.size) { it / SIDE in 200..260 && it % SIDE in 150..350 }

    @Before
    fun setUp() {
        assumeTrue("speed and memory are measured on a phone", android.os.Build.HARDWARE !in setOf("ranchu", "goldfish"))
        ModelProvision.ensure(MODEL)
    }

    private fun open(threads: Int? = null): ModelSession {
        val spec = runBlocking { entry.modelCatalog().find(MODEL) }!!
        val r = entry.modelRuntime().open(spec, entry.modelStore().installed(MODEL)!!, AcceleratorPreference.AUTO, threads)
        assertWithMessage("$r").that(r).isInstanceOf(OpenResult.Opened::class.java)
        return (r as OpenResult.Opened).session
    }

    private fun paint(s: ModelSession) = LamaInpainter { s.run(mapOf(s.inputNames.single() to it)).getValue(s.outputNames.single()) }.paint(argb, hole)

    private fun settledPssMb(): Double {
        repeat(3) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            Thread.sleep(300)
        }
        return Debug.getPss() / 1024.0
    }

    private fun f(v: Double) = "%.1f".format(Locale.ROOT, v)

    /** M10.device.inpaint-memory. */
    @Test
    fun aMemoryComesBackAndDoesNotGrow() {
        val start = settledPssMb()
        val peak = AtomicLong()
        val sampling = AtomicBoolean(true)
        val sampler =
            thread(name = "pss") {
                while (sampling.get()) {
                    peak.accumulateAndGet(Debug.getPss(), ::maxOf)
                    Thread.sleep(50)
                }
            }
        val after = ArrayList<Double>()
        try {
            repeat(ROUNDS) { round ->
                ModelProvision.progress("text removal model, round ${round + 1} of $ROUNDS")
                open().use { paint(it) }
                after += settledPssMb()
            }
        } finally {
            sampling.set(false)
            sampler.join(2_000)
        }
        val growth = after.last() - after.first()
        DeviceTestSupport.saveCheckerJson(
            "M10-inpaint-memory.json",
            """{"rounds":$ROUNDS,"startMb":${f(start)},"peakMb":${f(peak.get() / 1024.0)},"afterMb":[${after.joinToString(",") { f(it) }}],"growthMb":${f(growth)},"keptMb":${f(after.last() - start)}}""",
        )
        assertThat(entry.modelRuntime().openSessions.value).isEmpty()
        assertWithMessage("memory grows from round to round: $after MB").that(growth).isLessThan(MAX_GROWTH_MB)
    }

    /** M10.device.inpaint-threads. */
    @Test
    fun bThreadsCompared() {
        val cores = Runtime.getRuntime().availableProcessors()
        val ms = LinkedHashMap<Int, Long>()
        for (n in listOf(2, 4, 6, 8).filter { it <= cores }) {
            open(n).use { s ->
                assertThat(s.accelerator).isEqualTo(Accelerator.CPU)
                paint(s)
                ms[n] =
                    (1..3)
                        .map {
                            val t0 = System.nanoTime()
                            paint(s)
                            (System.nanoTime() - t0) / 1_000_000
                        }.sorted()[1]
                ModelProvision.progress("text removal model with $n threads: ${ms[n]} ms a window")
            }
        }
        DeviceTestSupport.saveCheckerJson("M10-inpaint-threads.json", ms.entries.joinToString(",", "{\"cores\":$cores,\"ms\":{", "}}") { "\"t${it.key}\":${it.value}" })
        assertThat(ms).isNotEmpty()
    }

    companion object {
        private const val MODEL = "lama-manga"
        private const val SIDE = 512
        private const val ROUNDS = 4
        private const val MAX_GROWTH_MB = 60.0

        @JvmStatic
        @AfterClass
        fun removeTestModels() = ModelProvision.removeInstalledByTest()
    }
}

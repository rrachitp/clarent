package dev.rrachitp.mtl.ml.runtime

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.runtime.memory.LoadDecision
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.memory.MemoryPolicy
import dev.rrachitp.mtl.ml.runtime.memory.MemoryPressure
import dev.rrachitp.mtl.ml.runtime.memory.MemorySnapshot
import org.junit.Test

/** M04.memory: the memory budget refuses models that won't fit, and says why. */
class MemoryPolicyTest {
    private val mb = 1024L * 1024

    /** A Galaxy S25: 12 GB sold, about 11 GB reported. */
    private fun phone(
        availMb: Long = 5000,
        totalMb: Long = 11_000,
        thresholdMb: Long = 700,
        low: Boolean = false,
        pressure: MemoryPressure = MemoryPressure.NONE,
    ) = MemorySnapshot(totalMb * mb, availMb * mb, thresholdMb * mb, low, pressure)

    @Test
    fun smallModelLoadsWithHeadroom() {
        val d = MemoryPolicy.decide(memoryMb = 8, minRamMb = 2048, snapshot = phone())
        assertThat(d).isEqualTo(LoadDecision.Allowed(8 * mb + 64 * mb))
        // Headroom is a quarter of the model once that is more than 64 MB.
        assertThat(MemoryPolicy.neededBytes(1000)).isEqualTo(1250 * mb)
    }

    @Test
    fun phoneWithLessRamThanTheModelNeedsIsRefusedForGood() {
        val d = MemoryPolicy.decide(memoryMb = 900, minRamMb = 6000, snapshot = phone(totalMb = 3700, availMb = 2000)) as LoadDecision.Refused
        assertThat(d.refusal).isEqualTo(LoadRefusal.DeviceTooSmall(totalMb = 3700, requiredMb = 6000))
    }

    @Test
    fun reportedRamSlightlyBelowTheSoldSizeStillCounts() {
        // An 8 GB phone reports ~7.4 GB: within the 10% slack of minRamMb 8000.
        val d = MemoryPolicy.decide(memoryMb = 100, minRamMb = 8000, snapshot = phone(totalMb = 7400))
        assertThat(d).isInstanceOf(LoadDecision.Allowed::class.java)
    }

    @Test
    fun modelBiggerThanHalfTheRamIsRefused() {
        val d = MemoryPolicy.decide(memoryMb = 5000, minRamMb = 2048, snapshot = phone(availMb = 9000)) as LoadDecision.Refused
        assertThat(d.refusal).isInstanceOf(LoadRefusal.DeviceTooSmall::class.java)
    }

    @Test
    fun notEnoughFreeMemoryRightNowSaysHowMuchIsNeededAndFree() {
        val d = MemoryPolicy.decide(memoryMb = 1000, minRamMb = 4000, snapshot = phone(availMb = 1500, thresholdMb = 700)) as LoadDecision.Refused
        assertThat(d.refusal).isEqualTo(LoadRefusal.NotEnoughFree(neededMb = 1250, freeMb = 800))
    }

    @Test
    fun underPressureOnlySmallModelsLoad() {
        val bg = phone(pressure = MemoryPressure.BACKGROUND)
        assertThat(MemoryPolicy.decide(8, 2048, bg)).isInstanceOf(LoadDecision.Allowed::class.java)
        val big = MemoryPolicy.decide(400, 2048, bg) as LoadDecision.Refused
        assertThat(big.refusal).isEqualTo(LoadRefusal.SystemPressure(500, MemoryPressure.BACKGROUND, false))
        val low = MemoryPolicy.decide(400, 2048, phone(low = true)) as LoadDecision.Refused
        assertThat(low.refusal).isInstanceOf(LoadRefusal.SystemPressure::class.java)
        // A hidden UI alone is not pressure.
        assertThat(MemoryPolicy.decide(400, 2048, phone(pressure = MemoryPressure.UI_HIDDEN))).isInstanceOf(LoadDecision.Allowed::class.java)
    }

    @Test
    fun availableBelowTheKillThresholdCountsAsNothingFree() {
        val s = phone(availMb = 500, thresholdMb = 700)
        assertThat(s.usableBytes).isEqualTo(0)
        val d = MemoryPolicy.decide(8, 2048, s) as LoadDecision.Refused
        assertThat(d.refusal).isEqualTo(LoadRefusal.NotEnoughFree(72, 0))
    }
}

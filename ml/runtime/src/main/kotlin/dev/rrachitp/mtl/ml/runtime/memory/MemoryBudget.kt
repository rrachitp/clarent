package dev.rrachitp.mtl.ml.runtime.memory

import kotlin.math.max

private const val MB = 1024L * 1024

/** How hard Android is asking for memory back (from onTrimMemory; API 34+ only reports these two levels). */
enum class MemoryPressure {
    NONE,

    /** The app's UI was hidden (TRIM_MEMORY_UI_HIDDEN). */
    UI_HIDDEN,

    /** The app is in the background list and may be killed (TRIM_MEMORY_BACKGROUND or above). */
    BACKGROUND,
}

/** The device's memory right now (ActivityManager.MemoryInfo plus the latest trim level). */
data class MemorySnapshot(
    val totalBytes: Long,
    val availableBytes: Long,
    /** Below this much available memory Android starts killing background apps. */
    val thresholdBytes: Long,
    val lowMemory: Boolean,
    val pressure: MemoryPressure = MemoryPressure.NONE,
) {
    /** What a model may use without pushing the phone into its low-memory state. */
    val usableBytes: Long get() = max(0, availableBytes - thresholdBytes)
}

/** Why a model was not loaded. Shown to the user in words (feature modules turn these into strings). */
sealed interface LoadRefusal {
    /** The phone has too little RAM in total for this model, now or ever. */
    data class DeviceTooSmall(
        val totalMb: Long,
        val requiredMb: Long,
    ) : LoadRefusal

    /** Not enough free memory right now; closing other apps can help. */
    data class NotEnoughFree(
        val neededMb: Long,
        val freeMb: Long,
    ) : LoadRefusal

    /** Android reports low memory or asked the app to free memory; big models wait. */
    data class SystemPressure(
        val neededMb: Long,
        val pressure: MemoryPressure,
        val lowMemory: Boolean,
    ) : LoadRefusal
}

sealed interface LoadDecision {
    data class Allowed(
        val neededBytes: Long,
    ) : LoadDecision

    data class Refused(
        val refusal: LoadRefusal,
    ) : LoadDecision
}

/**
 * Decides whether a model of [memoryMb] may be loaded (DESIGN.md §6). Pure, so every rule is unit-tested:
 * 1. the phone's total RAM must reach the model's `minRamMb` (with 10% slack: phones report less than they are sold with);
 * 2. no model may need more than half of the total RAM;
 * 3. while Android reports low memory or has trimmed the app to the background, only small models load;
 * 4. the model plus headroom (25%, at least 64 MB) must fit in the memory that is free above Android's kill threshold.
 */
object MemoryPolicy {
    /** Models up to this size still load under pressure (small vision models; the self-test). */
    const val SMALL_MODEL_MB = 64L

    fun neededBytes(memoryMb: Int): Long {
        val model = memoryMb * MB
        return model + max(64 * MB, model / 4)
    }

    fun decide(
        memoryMb: Int,
        minRamMb: Int,
        snapshot: MemorySnapshot,
    ): LoadDecision {
        val totalMb = snapshot.totalBytes / MB
        val needed = neededBytes(memoryMb)
        val neededMb = needed / MB
        if (totalMb < minRamMb * 9L / 10) return LoadDecision.Refused(LoadRefusal.DeviceTooSmall(totalMb, minRamMb.toLong()))
        if (needed > snapshot.totalBytes / 2) return LoadDecision.Refused(LoadRefusal.DeviceTooSmall(totalMb, neededMb * 2))
        val underPressure = snapshot.lowMemory || snapshot.pressure == MemoryPressure.BACKGROUND
        if (underPressure && memoryMb > SMALL_MODEL_MB) {
            return LoadDecision.Refused(LoadRefusal.SystemPressure(neededMb, snapshot.pressure, snapshot.lowMemory))
        }
        if (needed > snapshot.usableBytes) return LoadDecision.Refused(LoadRefusal.NotEnoughFree(neededMb, snapshot.usableBytes / MB))
        return LoadDecision.Allowed(needed)
    }
}

/** Reads the device's memory state; the Android implementation is [AndroidMemoryBudget]. */
interface MemoryBudget {
    fun snapshot(): MemorySnapshot

    fun decide(
        memoryMb: Int,
        minRamMb: Int,
    ): LoadDecision = MemoryPolicy.decide(memoryMb, minRamMb, snapshot())
}

package dev.rrachitp.mtl.ml.runtime.memory

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.rrachitp.mtl.core.logging.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The device's memory from ActivityManager, plus Android's trim requests (DESIGN.md §6). [install] registers for
 * onTrimMemory once, at app start. A BACKGROUND trim counts as pressure for [PRESSURE_WINDOW_MS] (Android does not
 * say when it is over); UI_HIDDEN only tells owners that the screen is gone. Listeners (the ML runtime) are told
 * about every trim so they can release what they keep.
 */
@Singleton
class AndroidMemoryBudget
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
) : MemoryBudget,
    ComponentCallbacks2 {
    private val am get() = context.getSystemService(ActivityManager::class.java)
    private val _pressure = MutableStateFlow(MemoryPressure.NONE)
    val pressure: StateFlow<MemoryPressure> = _pressure.asStateFlow()
    private val listeners = CopyOnWriteArrayList<(MemoryPressure) -> Unit>()

    @Volatile private var pressureAtMs = 0L

    @Volatile private var installed = false

    fun install() {
        if (installed) return
        installed = true
        context.registerComponentCallbacks(this)
    }

    fun addTrimListener(listener: (MemoryPressure) -> Unit) {
        listeners += listener
    }

    override fun snapshot(): MemorySnapshot {
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        var p = _pressure.value
        if (p == MemoryPressure.BACKGROUND && System.currentTimeMillis() - pressureAtMs > PRESSURE_WINDOW_MS) {
            p = MemoryPressure.NONE
            _pressure.value = p
        }
        return MemorySnapshot(info.totalMem, info.availMem, info.threshold, info.lowMemory, p)
    }

    override fun onTrimMemory(level: Int) {
        // Only UI_HIDDEN (20) and BACKGROUND (40) are delivered on Android 14+; the other levels are deprecated, so
        // they are compared by value instead of using their constants.
        val p = if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            MemoryPressure.BACKGROUND
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            MemoryPressure.UI_HIDDEN
        } else {
            return
        }
        if (p == MemoryPressure.BACKGROUND) pressureAtMs = System.currentTimeMillis()
        _pressure.value = p
        Log.i(TAG, "onTrimMemory level=$level -> $p")
        listeners.forEach { it(p) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() = Unit

    companion object {
        private const val TAG = "Memory"
        const val PRESSURE_WINDOW_MS = 60_000L
    }
}

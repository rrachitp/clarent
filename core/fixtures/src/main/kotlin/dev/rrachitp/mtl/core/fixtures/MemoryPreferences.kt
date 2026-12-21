package dev.rrachitp.mtl.core.fixtures

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * A settings store in memory. The real DataStore can't replace its file on a Windows host JVM (M02.fix.datastore-windows),
 * so tests that write more than once use this one and run on both CI systems.
 */
class MemoryPreferences(
    initial: Preferences = emptyPreferences(),
) : DataStore<Preferences> {
    private val state = MutableStateFlow(initial)
    private val lock = Mutex()

    /** Makes every read fail, like a broken settings file. */
    @Volatile
    var broken = false

    override val data: Flow<Preferences> = state.map { if (broken) throw IOException("broken") else it }

    val current: Preferences get() = state.value

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = lock.withLock { transform(state.value).also { state.value = it } }
}

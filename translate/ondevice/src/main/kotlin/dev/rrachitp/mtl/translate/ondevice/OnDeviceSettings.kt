package dev.rrachitp.mtl.translate.ondevice

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.rrachitp.mtl.core.logging.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

data class OnDevicePrefs(
    /** The model to use; null = the first installed one of the model list. */
    val modelId: String? = null,
    /** Leave the GPU (and NPU) alone. */
    val cpuOnly: Boolean = false,
)

/**
 * The user's choices, and what this phone's drivers can't do. A GPU driver that crashes takes the whole app with it, so
 * nothing can be caught: a note is written before a backend is used and removed after its first answer. A note that is still
 * there at the next try means the app died in between, and that backend is left out from then on.
 */
class OnDeviceSettings(
    private val store: DataStore<Preferences>,
) {
    private val data = store.data.catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    val prefs: Flow<OnDevicePrefs> = data.map { OnDevicePrefs(it[MODEL], it[CPU_ONLY] ?: false) }.distinctUntilChanged()

    suspend fun choose(modelId: String?) {
        store.edit { if (modelId == null) it -= MODEL else it[MODEL] = modelId }
    }

    suspend fun setCpuOnly(on: Boolean) {
        store.edit { it[CPU_ONLY] = on }
    }

    /** True if [key] (model, version, backend, library version) failed before. */
    suspend fun failedBefore(key: String): Boolean {
        val p = data.first()
        if (key in p[BAD].orEmpty()) return true
        if (key !in p[TRYING].orEmpty()) return false
        Log.w("OnDevice", "$key was in use when the app died, leaving it out")
        failed(key)
        return true
    }

    suspend fun trying(key: String) {
        store.edit { it[TRYING] = it[TRYING].orEmpty() + key }
    }

    suspend fun worked(key: String) {
        store.edit { it[TRYING] = it[TRYING].orEmpty() - key }
    }

    suspend fun failed(key: String) {
        store.edit {
            it[TRYING] = it[TRYING].orEmpty() - key
            it[BAD] = it[BAD].orEmpty() + key
        }
    }

    /** The user asked for a test: every backend gets a new chance. */
    suspend fun forgetFailures() {
        store.edit {
            it -= TRYING
            it -= BAD
        }
    }

    private companion object {
        val MODEL = stringPreferencesKey("ondevice_model")
        val CPU_ONLY = booleanPreferencesKey("ondevice_cpu_only")
        val TRYING = stringSetPreferencesKey("ondevice_trying")
        val BAD = stringSetPreferencesKey("ondevice_bad")
    }
}

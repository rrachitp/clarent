package dev.rrachitp.mtl.ml.runtime

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.rrachitp.mtl.ml.runtime.session.AcceleratorPreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class ModelPrefs(
    /** Downloads wait for an unmetered network (Wi-Fi) when on. */
    val wifiOnly: Boolean = true,
    val accelerator: AcceleratorPreference = AcceleratorPreference.AUTO,
)

interface ModelSettingsRepository {
    val prefs: Flow<ModelPrefs>

    suspend fun update(transform: (ModelPrefs) -> ModelPrefs)
}

/** Stored in the app's one settings DataStore (provided by :core:data, excluded from backups). */
@Singleton
class DataStoreModelSettings
@Inject
constructor(
    private val store: DataStore<Preferences>,
) : ModelSettingsRepository {
    override val prefs: Flow<ModelPrefs> =
        store.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .map(::read)
            .distinctUntilChanged()

    override suspend fun update(transform: (ModelPrefs) -> ModelPrefs) {
        store.edit { p ->
            val next = transform(read(p))
            p[KEY_WIFI] = next.wifiOnly
            p[KEY_ACCEL] = next.accelerator.name
        }
    }

    internal companion object {
        val KEY_WIFI = booleanPreferencesKey("models_wifi_only")
        val KEY_ACCEL = stringPreferencesKey("models_accelerator")

        fun read(p: Preferences): ModelPrefs {
            val d = ModelPrefs()
            return ModelPrefs(
                wifiOnly = p[KEY_WIFI] ?: d.wifiOnly,
                accelerator = AcceleratorPreference.entries.firstOrNull { it.name == p[KEY_ACCEL] } ?: d.accelerator,
            )
        }
    }
}

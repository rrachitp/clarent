package dev.rrachitp.mtl.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import dev.rrachitp.mtl.core.model.BackgroundSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Settings > Background (M11): when the queue works, and whether new downloads are translated by themselves. */
interface BackgroundSettingsRepository {
    val settings: Flow<BackgroundSettings>

    /** Switching it on starts from now: chapters that are already there are not taken. */
    suspend fun setAutoTranslate(on: Boolean)

    suspend fun setChargingOnly(on: Boolean)

    suspend fun setWifiOnly(on: Boolean)
}

@Singleton
class DataStoreBackgroundSettings(
    private val store: DataStore<Preferences>,
    private val now: () -> Long,
) : BackgroundSettingsRepository {
    @Inject
    constructor(store: DataStore<Preferences>) : this(store, System::currentTimeMillis)

    override val settings: Flow<BackgroundSettings> =
        store.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .map { BackgroundSettings(it[AUTO] ?: false, it[AUTO_SINCE] ?: 0, it[CHARGING] ?: false, it[WIFI] ?: false) }
            .distinctUntilChanged()

    override suspend fun setAutoTranslate(on: Boolean) {
        store.edit {
            if (on && it[AUTO] != true) it[AUTO_SINCE] = now()
            it[AUTO] = on
        }
    }

    override suspend fun setChargingOnly(on: Boolean) {
        store.edit { it[CHARGING] = on }
    }

    override suspend fun setWifiOnly(on: Boolean) {
        store.edit { it[WIFI] = on }
    }

    private companion object {
        val AUTO = booleanPreferencesKey("auto_translate")
        val AUTO_SINCE = longPreferencesKey("auto_translate_since")
        val CHARGING = booleanPreferencesKey("queue_charging_only")
        val WIFI = booleanPreferencesKey("queue_wifi_only")
    }
}

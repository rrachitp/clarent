package dev.rrachitp.mtl.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.ContrastLevel
import dev.rrachitp.mtl.core.model.ThemeMode
import dev.rrachitp.mtl.core.model.ThemeSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The user's appearance choices. */
interface AppearanceRepository {
    val settings: Flow<ThemeSettings>

    suspend fun update(transform: (ThemeSettings) -> ThemeSettings)
}

/**
 * Stores [ThemeSettings] in Preferences DataStore. Enum values are stored by name; an unknown or missing value
 * (e.g. from a newer version) falls back to the default instead of failing.
 */
@Singleton
class DataStoreAppearanceRepository
@Inject
constructor(
    private val store: DataStore<Preferences>,
) : AppearanceRepository {
    override val settings: Flow<ThemeSettings> =
        store.data
            .catch { e ->
                if (e is IOException) {
                    Log.w(TAG, "settings could not be read, using defaults", e)
                    emit(emptyPreferences())
                } else {
                    throw e
                }
            }.map(::read)
            .distinctUntilChanged()

    override suspend fun update(transform: (ThemeSettings) -> ThemeSettings) {
        store.edit { prefs ->
            val next = transform(read(prefs))
            write(prefs, next)
        }
    }

    internal companion object {
        const val TAG = "Settings"
        const val VERSION = 1
        val KEY_VERSION = intPreferencesKey("appearance_version")
        val KEY_MODE = stringPreferencesKey("theme_mode")
        val KEY_SOURCE = stringPreferencesKey("color_source")
        val KEY_PRESET = stringPreferencesKey("preset_id")
        val KEY_SEED = intPreferencesKey("custom_seed")
        val KEY_PURE_BLACK = booleanPreferencesKey("pure_black")
        val KEY_CONTRAST = stringPreferencesKey("contrast")

        fun read(p: Preferences): ThemeSettings {
            val d = ThemeSettings()
            return ThemeSettings(
                mode = enumOr(p[KEY_MODE], d.mode),
                colorSource = enumOr(p[KEY_SOURCE], d.colorSource),
                presetId = p[KEY_PRESET] ?: d.presetId,
                customSeed = p[KEY_SEED] ?: d.customSeed,
                pureBlack = p[KEY_PURE_BLACK] ?: d.pureBlack,
                contrast = enumOr(p[KEY_CONTRAST], d.contrast),
            )
        }

        fun write(
            p: MutablePreferences,
            s: ThemeSettings,
        ) {
            p[KEY_VERSION] = VERSION
            p[KEY_MODE] = s.mode.name
            p[KEY_SOURCE] = s.colorSource.name
            p[KEY_PRESET] = s.presetId
            p[KEY_SEED] = s.customSeed
            p[KEY_PURE_BLACK] = s.pureBlack
            p[KEY_CONTRAST] = s.contrast.name
        }

        inline fun <reified E : Enum<E>> enumOr(
            name: String?,
            default: E,
        ): E = enumValues<E>().firstOrNull { it.name == name } ?: default
    }
}

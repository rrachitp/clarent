package dev.rrachitp.mtl.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.rrachitp.mtl.core.model.LetteringFont
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.LetteringSize
import dev.rrachitp.mtl.core.model.NameTemplate
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Settings > Pipeline: how pages are made (M09 text removal, M10 lettering, sound effects and folder names). */
interface PipelineSettingsRepository {
    val textRemoval: Flow<TextRemovalQuality>

    suspend fun setTextRemoval(quality: TextRemovalQuality)

    val lettering: Flow<LetteringSettings>

    suspend fun updateLettering(change: (LetteringSettings) -> LetteringSettings)

    /** Always usable, see [NameTemplate]. */
    val nameTemplate: Flow<String>

    /** Ignores a template that can't be used. */
    suspend fun setNameTemplate(template: String)
}

@Singleton
class DataStorePipelineSettings
@Inject
constructor(
    private val store: DataStore<Preferences>,
) : PipelineSettingsRepository {
    private fun <T> read(value: (Preferences) -> T): Flow<T> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(value)
        .distinctUntilChanged()

    override val textRemoval: Flow<TextRemovalQuality> = read { TextRemovalQuality.of(it[TEXT_REMOVAL]) }

    override suspend fun setTextRemoval(quality: TextRemovalQuality) {
        store.edit { it[TEXT_REMOVAL] = quality.name }
    }

    override val lettering: Flow<LetteringSettings> = read(::letteringOf)

    override suspend fun updateLettering(change: (LetteringSettings) -> LetteringSettings) {
        store.edit {
            val new = change(letteringOf(it))
            it[FONT] = new.font.name
            it[SIZE] = new.size.name
            it[CAPITALS] = new.capitals
            it[SOUND_EFFECTS] = new.soundEffects.name
        }
    }

    override val nameTemplate: Flow<String> = read { NameTemplate.usable(it[NAME_TEMPLATE]) }

    override suspend fun setNameTemplate(template: String) {
        if (NameTemplate.isValid(template.trim())) store.edit { it[NAME_TEMPLATE] = template.trim() }
    }

    private fun letteringOf(p: Preferences): LetteringSettings {
        val d = LetteringSettings()
        return LetteringSettings(
            font = LetteringFont.entries.firstOrNull { it.name == p[FONT] } ?: d.font,
            size = LetteringSize.entries.firstOrNull { it.name == p[SIZE] } ?: d.size,
            capitals = p[CAPITALS] ?: d.capitals,
            soundEffects = SoundEffectMode.entries.firstOrNull { it.name == p[SOUND_EFFECTS] } ?: d.soundEffects,
        )
    }

    private companion object {
        val TEXT_REMOVAL = stringPreferencesKey("text_removal")
        val FONT = stringPreferencesKey("lettering_font")
        val SIZE = stringPreferencesKey("lettering_size")
        val CAPITALS = booleanPreferencesKey("lettering_capitals")
        val SOUND_EFFECTS = stringPreferencesKey("sound_effects")
        val NAME_TEMPLATE = stringPreferencesKey("name_template")
    }
}

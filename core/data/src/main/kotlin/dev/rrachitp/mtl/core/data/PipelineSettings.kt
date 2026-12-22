package dev.rrachitp.mtl.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Settings > Pipeline: how pages are made (M09 text removal; fonts and sound effects follow in M10). */
interface PipelineSettingsRepository {
    val textRemoval: Flow<TextRemovalQuality>

    suspend fun setTextRemoval(quality: TextRemovalQuality)
}

@Singleton
class DataStorePipelineSettings
@Inject
constructor(
    private val store: DataStore<Preferences>,
) : PipelineSettingsRepository {
    override val textRemoval: Flow<TextRemovalQuality> =
        store.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .map { TextRemovalQuality.of(it[TEXT_REMOVAL]) }
            .distinctUntilChanged()

    override suspend fun setTextRemoval(quality: TextRemovalQuality) {
        store.edit { it[TEXT_REMOVAL] = quality.name }
    }

    private companion object {
        val TEXT_REMOVAL = stringPreferencesKey("text_removal")
    }
}

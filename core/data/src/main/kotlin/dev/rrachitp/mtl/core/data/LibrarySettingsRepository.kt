package dev.rrachitp.mtl.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.rrachitp.mtl.core.data.DataStoreAppearanceRepository.Companion.enumOr
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.LibraryPrefs
import dev.rrachitp.mtl.core.model.MihonFolderSettings
import dev.rrachitp.mtl.core.model.SourceLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The Mihon folder, first-run state and Library view choices. */
interface LibrarySettingsRepository {
    val folder: Flow<MihonFolderSettings>
    val prefs: Flow<LibraryPrefs>

    suspend fun updateFolder(transform: (MihonFolderSettings) -> MihonFolderSettings)

    suspend fun updatePrefs(transform: (LibraryPrefs) -> LibraryPrefs)
}

/** Same DataStore file as the appearance settings (excluded from backups). Unknown values fall back to defaults. */
@Singleton
class DataStoreLibrarySettingsRepository
@Inject
constructor(
    private val store: DataStore<Preferences>,
) : LibrarySettingsRepository {
    private val data =
        store.data.catch { e ->
            if (e is IOException) {
                Log.w(TAG, "settings could not be read, using defaults", e)
                emit(emptyPreferences())
            } else {
                throw e
            }
        }

    override val folder: Flow<MihonFolderSettings> = data.map(::readFolder).distinctUntilChanged()
    override val prefs: Flow<LibraryPrefs> = data.map(::readPrefs).distinctUntilChanged()

    override suspend fun updateFolder(transform: (MihonFolderSettings) -> MihonFolderSettings) {
        store.edit { p ->
            val next = transform(readFolder(p))
            val tree = next.treeUri
            if (tree == null) p.remove(KEY_TREE) else p[KEY_TREE] = tree
            p[KEY_ONBOARDED] = next.onboardingDone
        }
    }

    override suspend fun updatePrefs(transform: (LibraryPrefs) -> LibraryPrefs) {
        store.edit { p ->
            val next = transform(readPrefs(p))
            p[KEY_LAYOUT] = next.layout.name
            p[KEY_SORT] = next.sort.name
            p[KEY_ASC] = next.ascending
            p[KEY_FILTER] = next.translationFilter.name
            p[KEY_LANGS] = next.languages.joinToString(",") { it.name }
        }
    }

    internal companion object {
        const val TAG = "Settings"
        val KEY_TREE = stringPreferencesKey("mihon_tree_uri")
        val KEY_ONBOARDED = booleanPreferencesKey("onboarding_done")
        val KEY_LAYOUT = stringPreferencesKey("library_layout")
        val KEY_SORT = stringPreferencesKey("library_sort")
        val KEY_ASC = booleanPreferencesKey("library_sort_ascending")
        val KEY_FILTER = stringPreferencesKey("library_translation_filter")
        val KEY_LANGS = stringPreferencesKey("library_languages")

        fun readFolder(p: Preferences) = MihonFolderSettings(treeUri = p[KEY_TREE], onboardingDone = p[KEY_ONBOARDED] ?: false)

        fun readPrefs(p: Preferences): LibraryPrefs {
            val d = LibraryPrefs()
            return LibraryPrefs(
                layout = enumOr(p[KEY_LAYOUT], d.layout),
                sort = enumOr(p[KEY_SORT], d.sort),
                ascending = p[KEY_ASC] ?: d.ascending,
                translationFilter = enumOr(p[KEY_FILTER], d.translationFilter),
                languages =
                p[KEY_LANGS]
                    ?.split(',')
                    ?.mapNotNull { n -> SourceLanguage.entries.firstOrNull { it.name == n } }
                    ?.toSet() ?: d.languages,
            )
        }
    }
}

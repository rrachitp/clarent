package dev.rrachitp.mtl.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.LibraryLayout
import dev.rrachitp.mtl.core.model.LibraryPrefs
import dev.rrachitp.mtl.core.model.LibrarySort
import dev.rrachitp.mtl.core.model.SourceLanguage
import dev.rrachitp.mtl.core.model.TranslationFilter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** M03.settings.library: folder, onboarding and Library view choices round-trip; bad values fall back. */
class LibrarySettingsRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun roundTripAndFallbacks() = runTest {
        // Several writes to one DataStore file: skipped on Windows host JVMs like AppearanceRepositoryTest (M02 fix);
        // ubuntu CI, the emulators and the phone cover it.
        assumeFalse("DataStore rename-over-existing fails on Windows host JVMs", System.getProperty("os.name").startsWith("Windows"))
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { tmp.root.resolve("s.preferences_pb") })
        val repo = DataStoreLibrarySettingsRepository(store)
        assertThat(repo.folder.first().onboardingDone).isFalse()
        repo.updateFolder { it.copy(treeUri = "content://x/tree/primary%3AMihon", onboardingDone = true) }
        assertThat(repo.folder.first().treeUri).isEqualTo("content://x/tree/primary%3AMihon")
        assertThat(repo.folder.first().onboardingDone).isTrue()

        val wanted = LibraryPrefs(LibraryLayout.LIST, LibrarySort.LATEST, false, TranslationFilter.UNTRANSLATED, setOf(SourceLanguage.CHINESE))
        repo.updatePrefs { wanted }
        assertThat(repo.prefs.first()).isEqualTo(wanted)

        store.edit { it[stringPreferencesKey("library_sort")] = "FROM_THE_FUTURE" }
        assertThat(repo.prefs.first().sort).isEqualTo(LibrarySort.TITLE)
        repo.updateFolder { it.copy(treeUri = null) }
        assertThat(repo.folder.first().treeUri).isNull()
    }
}

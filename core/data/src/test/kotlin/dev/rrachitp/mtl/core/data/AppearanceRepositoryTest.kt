package dev.rrachitp.mtl.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.ContrastLevel
import dev.rrachitp.mtl.core.model.ThemeMode
import dev.rrachitp.mtl.core.model.ThemeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppearanceRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun TestScope.repo(name: String = "settings") = PreferenceDataStoreFactory
        .create(scope = backgroundScope, produceFile = { tmp.root.resolve("$name.preferences_pb") })
        .let { it to DataStoreAppearanceRepository(it) }

    @Test
    fun defaultsWhenNothingStored() = runTest {
        val (_, repo) = repo()
        assertThat(repo.settings.first()).isEqualTo(ThemeSettings())
    }

    @Test
    fun everyFieldRoundTrips() = runTest {
        val (_, repo) = repo()
        val wanted =
            ThemeSettings(
                mode = ThemeMode.DARK,
                colorSource = ColorSource.CUSTOM,
                presetId = "matcha",
                customSeed = 0xFF00796B.toInt(),
                pureBlack = true,
                contrast = ContrastLevel.HIGH,
            )
        repo.update { wanted }
        assertThat(repo.settings.first()).isEqualTo(wanted)
    }

    @Test
    fun updateTransformsTheCurrentValue() = runTest {
        val (_, repo) = repo()
        repo.update { it.copy(pureBlack = true) }
        repo.update { it.copy(mode = ThemeMode.LIGHT) }
        val s = repo.settings.first()
        assertThat(s.pureBlack).isTrue()
        assertThat(s.mode).isEqualTo(ThemeMode.LIGHT)
    }

    @Test
    fun unknownStoredValuesFallBackToDefaults() = runTest {
        val (store, repo) = repo()
        store.edit {
            it[stringPreferencesKey("theme_mode")] = "SEPIA"
            it[stringPreferencesKey("contrast")] = "ULTRA"
        }
        val s = repo.settings.first()
        assertThat(s.mode).isEqualTo(ThemeMode.SYSTEM)
        assertThat(s.contrast).isEqualTo(ContrastLevel.STANDARD)
    }
}

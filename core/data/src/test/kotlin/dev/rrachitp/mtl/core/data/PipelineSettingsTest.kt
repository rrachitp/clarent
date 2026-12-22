package dev.rrachitp.mtl.core.data

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.model.LetteringFont
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.LetteringSize
import dev.rrachitp.mtl.core.model.NameTemplate
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** M09.setting. */
class PipelineSettingsTest {
    @Test
    fun textRemovalIsFastByDefaultAndRemembered() = runTest {
        val repo = DataStorePipelineSettings(MemoryPreferences())
        assertThat(repo.textRemoval.first()).isEqualTo(TextRemovalQuality.FAST)
        repo.setTextRemoval(TextRemovalQuality.BEST)
        assertThat(repo.textRemoval.first()).isEqualTo(TextRemovalQuality.BEST)
        assertThat(TextRemovalQuality.of("a name from a later version")).isEqualTo(TextRemovalQuality.FAST)
    }

    /** M10.setting. */
    @Test
    fun letteringSoundEffectsAndNamesAreRemembered() = runTest {
        val repo = DataStorePipelineSettings(MemoryPreferences())
        assertThat(repo.lettering.first()).isEqualTo(LetteringSettings(LetteringFont.COMIC_NEUE, LetteringSize.NORMAL, capitals = true, SoundEffectMode.NOTE))
        val mine = LetteringSettings(LetteringFont.BALSAMIQ, LetteringSize.LARGE, capitals = false, SoundEffectMode.TRANSLATE)
        repo.updateLettering { mine }
        assertThat(repo.lettering.first()).isEqualTo(mine)
        assertThat(repo.nameTemplate.first()).isEqualTo(NameTemplate.DEFAULT)
        repo.setNameTemplate("{title} (English) ")
        repo.setNameTemplate("{title}")
        assertThat(repo.nameTemplate.first()).isEqualTo("{title} (English)")
    }
}

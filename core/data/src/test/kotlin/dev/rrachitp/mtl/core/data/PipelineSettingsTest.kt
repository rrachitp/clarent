package dev.rrachitp.mtl.core.data

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** M09.setting. */
class PipelineSettingsTest {
    @Test
    fun textRemovalIsBestByDefaultAndRemembered() = runTest {
        val repo = DataStorePipelineSettings(MemoryPreferences())
        assertThat(repo.textRemoval.first()).isEqualTo(TextRemovalQuality.BEST)
        repo.setTextRemoval(TextRemovalQuality.FAST)
        assertThat(repo.textRemoval.first()).isEqualTo(TextRemovalQuality.FAST)
        assertThat(TextRemovalQuality.of("a name from a later version")).isEqualTo(TextRemovalQuality.BEST)
    }
}

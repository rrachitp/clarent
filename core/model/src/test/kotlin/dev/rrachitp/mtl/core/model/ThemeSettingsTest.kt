package dev.rrachitp.mtl.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ThemeSettingsTest {
    @Test
    fun systemModeFollowsTheSystem() {
        val s = ThemeSettings(mode = ThemeMode.SYSTEM)
        assertThat(s.isDark(systemDark = true)).isTrue()
        assertThat(s.isDark(systemDark = false)).isFalse()
    }

    @Test
    fun explicitModesIgnoreTheSystem() {
        assertThat(ThemeSettings(mode = ThemeMode.LIGHT).isDark(systemDark = true)).isFalse()
        assertThat(ThemeSettings(mode = ThemeMode.DARK).isDark(systemDark = false)).isTrue()
    }

    @Test
    fun defaultCustomSeedIsTheDocumentedBlue() {
        assertThat(ThemeSettings.DEFAULT_CUSTOM_SEED).isEqualTo(0xFF3D6FB6.toInt())
    }
}

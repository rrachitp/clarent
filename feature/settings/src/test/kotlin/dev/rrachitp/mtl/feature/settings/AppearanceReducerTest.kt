package dev.rrachitp.mtl.feature.settings

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.ContrastLevel
import dev.rrachitp.mtl.core.model.ThemeMode
import dev.rrachitp.mtl.core.model.ThemeSettings
import dev.rrachitp.mtl.feature.settings.AppearanceViewModel.Companion.reduce
import org.junit.Test

class AppearanceReducerTest {
    private val start = ThemeSettings(customSeed = 0x11223344, pureBlack = true, contrast = ContrastLevel.HIGH)

    @Test
    fun choosingAPresetKeepsTheCustomSeedForLater() {
        val s = reduce(reduce(start, AppearanceEvent.UsePreset("matcha")), AppearanceEvent.UseCustom)
        assertThat(s.colorSource).isEqualTo(ColorSource.CUSTOM)
        assertThat(s.customSeed).isEqualTo(0x11223344)
        assertThat(s.presetId).isEqualTo("matcha")
    }

    @Test
    fun pickingASwatchSwitchesToCustom() {
        val s = reduce(ThemeSettings(), AppearanceEvent.SetCustomSeed(42))
        assertThat(s.colorSource).isEqualTo(ColorSource.CUSTOM)
        assertThat(s.customSeed).isEqualTo(42)
    }

    @Test
    fun modeAndColourAreIndependent() {
        val s = reduce(reduce(start, AppearanceEvent.SetMode(ThemeMode.DARK)), AppearanceEvent.UseDynamic)
        assertThat(s.mode).isEqualTo(ThemeMode.DARK)
        assertThat(s.colorSource).isEqualTo(ColorSource.DYNAMIC)
        assertThat(s.pureBlack).isTrue()
        assertThat(s.contrast).isEqualTo(ContrastLevel.HIGH)
    }
}

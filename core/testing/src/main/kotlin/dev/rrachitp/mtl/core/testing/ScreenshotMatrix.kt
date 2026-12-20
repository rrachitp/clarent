package dev.rrachitp.mtl.core.testing

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.ThemeMode
import dev.rrachitp.mtl.core.model.ThemeSettings

/** Window sizes for screenshot tests (Robolectric qualifiers). */
enum class DeviceSize(
    val qualifiers: String,
) {
    PHONE("w411dp-h891dp-port-xhdpi"),
    FOLDABLE("w673dp-h841dp-port-xhdpi"),
    TABLET("w1280dp-h800dp-land-xhdpi"),
}

/** Theme variants. A fixed preset (not Material You) keeps the images the same on every machine. */
enum class ThemeVariant(
    val settings: ThemeSettings,
) {
    LIGHT(ThemeSettings(mode = ThemeMode.LIGHT, colorSource = ColorSource.PRESET)),
    DARK(ThemeSettings(mode = ThemeMode.DARK, colorSource = ColorSource.PRESET)),
    PURE_BLACK(ThemeSettings(mode = ThemeMode.DARK, colorSource = ColorSource.PRESET, pureBlack = true)),
}

/** One cell of the matrix: size × theme × font scale (1.0 and 2.0 = 200%). */
data class ScreenshotConfig(
    val device: DeviceSize,
    val theme: ThemeVariant,
    val fontScale: Float,
) {
    val name: String get() = "${device.name.lowercase()}_${theme.name.lowercase()}_font${(fontScale * 100).toInt()}"

    override fun toString(): String = name

    companion object {
        val FONT_SCALES = listOf(1.0f, 2.0f)

        /** All 18 combinations (3 sizes × 3 themes × 2 font scales). */
        fun all(): List<ScreenshotConfig> = DeviceSize.entries.flatMap { d ->
            ThemeVariant.entries.flatMap { t -> FONT_SCALES.map { f -> ScreenshotConfig(d, t, f) } }
        }
    }
}

/** Applies the config's theme and font scale around [content] on a themed background. */
@Composable
fun ScreenshotFrame(
    config: ScreenshotConfig,
    content: @Composable () -> Unit,
) {
    MtlTheme(settings = config.theme.settings) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, config.fontScale)) {
            Surface(color = MaterialTheme.colorScheme.background) { content() }
        }
    }
}

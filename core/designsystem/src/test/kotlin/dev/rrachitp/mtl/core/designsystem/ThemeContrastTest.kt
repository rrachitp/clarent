package dev.rrachitp.mtl.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.designsystem.theme.SchemeFactory
import dev.rrachitp.mtl.core.designsystem.theme.ThemePresets
import dev.rrachitp.mtl.core.designsystem.theme.toPureBlack
import dev.rrachitp.mtl.core.model.ContrastLevel
import dev.rrachitp.mtl.core.model.PaletteStyle
import dev.rrachitp.mtl.core.model.ThemeSettings
import org.junit.Test
import kotlin.math.pow

/**
 * WCAG 2.2 contrast for every preset and for awkward custom seeds (pure yellow, pure blue, near grey, ...),
 * in light, dark and pure black, at every contrast level: text pairs >= 4.5:1, outlines >= 3:1.
 * The contrast maths is written here from the WCAG definition, independent of the colour library.
 */
class ThemeContrastTest {
    private data class Source(
        val name: String,
        val seed: Int,
        val style: PaletteStyle,
    )

    private val sources =
        ThemePresets.all.map { Source(it.id, it.seed, it.style) } +
            listOf(
                Source("custom-default", ThemeSettings.DEFAULT_CUSTOM_SEED, PaletteStyle.TONAL_SPOT),
                Source("pure-yellow", 0xFFFFFF00.toInt(), PaletteStyle.TONAL_SPOT),
                Source("pure-blue", 0xFF0000FF.toInt(), PaletteStyle.TONAL_SPOT),
                Source("pure-red", 0xFFFF0000.toInt(), PaletteStyle.TONAL_SPOT),
                Source("pure-green", 0xFF00FF00.toInt(), PaletteStyle.TONAL_SPOT),
                Source("near-grey", 0xFF7A7D80.toInt(), PaletteStyle.TONAL_SPOT),
                Source("white", 0xFFFFFFFF.toInt(), PaletteStyle.TONAL_SPOT),
            ) + ThemePresets.customSwatches.map { Source("swatch-%08X".format(it), it, PaletteStyle.TONAL_SPOT) }

    private fun schemes(): List<Pair<String, ColorScheme>> = sources.flatMap { src ->
        ContrastLevel.entries.flatMap { level ->
            val light = SchemeFactory.colorScheme(src.seed, src.style, dark = false, contrast = level.level)
            val dark = SchemeFactory.colorScheme(src.seed, src.style, dark = true, contrast = level.level)
            listOf(
                "${src.name}/light/$level" to light,
                "${src.name}/dark/$level" to dark,
                "${src.name}/pure-black/$level" to dark.toPureBlack(),
            )
        }
    }

    @Test
    fun textPairsReachAA() {
        var checked = 0
        for ((name, s) in schemes()) {
            val pairs =
                listOf(
                    "primary" to (s.primary to s.onPrimary),
                    "primaryContainer" to (s.primaryContainer to s.onPrimaryContainer),
                    "secondary" to (s.secondary to s.onSecondary),
                    "secondaryContainer" to (s.secondaryContainer to s.onSecondaryContainer),
                    "tertiary" to (s.tertiary to s.onTertiary),
                    "tertiaryContainer" to (s.tertiaryContainer to s.onTertiaryContainer),
                    "error" to (s.error to s.onError),
                    "errorContainer" to (s.errorContainer to s.onErrorContainer),
                    "background" to (s.background to s.onBackground),
                    "inverseSurface" to (s.inverseSurface to s.inverseOnSurface),
                ) +
                    surfaces(s).flatMap { (surfaceName, bg) ->
                        listOf(
                            "$surfaceName/onSurface" to (bg to s.onSurface),
                            "$surfaceName/onSurfaceVariant" to (bg to s.onSurfaceVariant),
                            // Section headers and text buttons use primary text on surfaces.
                            "$surfaceName/primaryText" to (bg to s.primary),
                        )
                    }
            for ((pair, colors) in pairs) {
                val ratio = contrast(colors.first, colors.second)
                assertWithMessage("%s %s = %.2f".format(name, pair, ratio)).that(ratio).isAtLeast(4.5)
                checked++
            }
        }
        assertWithMessage("pairs checked").that(checked).isGreaterThan(3000)
    }

    @Test
    fun outlinesReachUiContrast() {
        for ((name, s) in schemes()) {
            for ((surfaceName, bg) in surfaces(s)) {
                val ratio = contrast(bg, s.outline)
                assertWithMessage("%s outline on %s = %.2f".format(name, surfaceName, ratio)).that(ratio).isAtLeast(3.0)
            }
        }
    }

    @Test
    fun pureBlackHasBlackBackgroundsAndDistinctCards() {
        for ((name, s) in schemes().filter { it.first.contains("pure-black") }) {
            assertWithMessage("$name background").that(s.background).isEqualTo(Color.Black)
            assertWithMessage("$name surface").that(s.surface).isEqualTo(Color.Black)
            assertWithMessage("$name cards differ from background").that(s.surfaceContainerLow).isNotEqualTo(Color.Black)
        }
    }

    @Test
    fun placeholderCoverColorsAreReadable() {
        for (i in 0 until 360) {
            val label = "Series $i"
            for (dark in listOf(false, true)) {
                val (bg, fg) = SchemeFactory.labelColors(label, dark)
                assertWithMessage("$label dark=$dark").that(contrast(bg, fg)).isAtLeast(4.5)
            }
        }
    }

    private fun surfaces(s: ColorScheme) = listOf(
        "surface" to s.surface,
        "surfaceContainerLowest" to s.surfaceContainerLowest,
        "surfaceContainerLow" to s.surfaceContainerLow,
        "surfaceContainer" to s.surfaceContainer,
        "surfaceContainerHigh" to s.surfaceContainerHigh,
        "surfaceContainerHighest" to s.surfaceContainerHighest,
    )

    companion object {
        /** WCAG 2.x contrast ratio. */
        fun contrast(
            a: Color,
            b: Color,
        ): Double {
            val la = luminance(a)
            val lb = luminance(b)
            return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
        }

        private fun luminance(c: Color): Double {
            fun ch(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
            return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
        }
    }
}

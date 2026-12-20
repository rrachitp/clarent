package dev.rrachitp.mtl.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeFidelity
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant
import dev.rrachitp.mtl.core.model.PaletteStyle

/**
 * Builds Material 3 colour schemes from a seed colour with Material Color Utilities (the Material You algorithm),
 * so contrast between each colour role and its `on` role is guaranteed by the tone system rather than hand-tuned.
 * Pure Kotlin: unit-tested on the JVM (ThemeContrastTest).
 */
object SchemeFactory {
    private val roles = MaterialDynamicColors()

    fun dynamicScheme(seed: Int, style: PaletteStyle, dark: Boolean, contrast: Double): DynamicScheme {
        val hct = Hct.fromInt(seed)
        return when (style) {
            PaletteStyle.TONAL_SPOT -> SchemeTonalSpot(hct, dark, contrast)
            PaletteStyle.VIBRANT -> SchemeVibrant(hct, dark, contrast)
            PaletteStyle.EXPRESSIVE -> SchemeExpressive(hct, dark, contrast)
            PaletteStyle.NEUTRAL -> SchemeNeutral(hct, dark, contrast)
            PaletteStyle.FIDELITY -> SchemeFidelity(hct, dark, contrast)
        }
    }

    fun colorScheme(seed: Int, style: PaletteStyle, dark: Boolean, contrast: Double): ColorScheme {
        val s = dynamicScheme(seed, style, dark, contrast)

        fun c(role: DynamicColor) = Color(role.getArgb(s))
        return with(roles) {
            lightColorScheme(
                primary = c(primary),
                onPrimary = c(onPrimary),
                primaryContainer = c(primaryContainer),
                onPrimaryContainer = c(onPrimaryContainer),
                inversePrimary = c(inversePrimary),
                secondary = c(secondary),
                onSecondary = c(onSecondary),
                secondaryContainer = c(secondaryContainer),
                onSecondaryContainer = c(onSecondaryContainer),
                tertiary = c(tertiary),
                onTertiary = c(onTertiary),
                tertiaryContainer = c(tertiaryContainer),
                onTertiaryContainer = c(onTertiaryContainer),
                background = c(background),
                onBackground = c(onBackground),
                surface = c(surface),
                onSurface = c(onSurface),
                surfaceVariant = c(surfaceVariant),
                onSurfaceVariant = c(onSurfaceVariant),
                surfaceTint = c(surfaceTint),
                inverseSurface = c(inverseSurface),
                inverseOnSurface = c(inverseOnSurface),
                error = c(error),
                onError = c(onError),
                errorContainer = c(errorContainer),
                onErrorContainer = c(onErrorContainer),
                outline = c(outline),
                outlineVariant = c(outlineVariant),
                scrim = c(scrim),
                surfaceBright = c(surfaceBright),
                surfaceContainer = c(surfaceContainer),
                surfaceContainerHigh = c(surfaceContainerHigh),
                surfaceContainerHighest = c(surfaceContainerHighest),
                surfaceContainerLow = c(surfaceContainerLow),
                surfaceContainerLowest = c(surfaceContainerLowest),
                surfaceDim = c(surfaceDim),
                primaryFixed = c(primaryFixed),
                primaryFixedDim = c(primaryFixedDim),
                onPrimaryFixed = c(onPrimaryFixed),
                onPrimaryFixedVariant = c(onPrimaryFixedVariant),
                secondaryFixed = c(secondaryFixed),
                secondaryFixedDim = c(secondaryFixedDim),
                onSecondaryFixed = c(onSecondaryFixed),
                onSecondaryFixedVariant = c(onSecondaryFixedVariant),
                tertiaryFixed = c(tertiaryFixed),
                tertiaryFixedDim = c(tertiaryFixedDim),
                onTertiaryFixed = c(onTertiaryFixed),
                onTertiaryFixedVariant = c(onTertiaryFixedVariant),
            )
        }
    }

    /** A seed colour for a hue (0..360) from the custom colour slider: clearly coloured, mid tone. */
    fun seedFromHue(hue: Float): Int = Hct.from(hue.toDouble().mod(360.0), 56.0, 50.0).toInt()

    /** The hue (0..360) of a seed colour, to place the slider. */
    fun hueOf(seed: Int): Float = Hct.fromInt(seed).hue.toFloat()

    /** Colour for a cover placeholder or avatar: hue from the label, fixed chroma and tone (always readable). */
    fun labelColors(label: String, dark: Boolean): Pair<Color, Color> {
        val hue = ((label.hashCode() % 360) + 360) % 360
        val background = Hct.from(hue.toDouble(), 36.0, if (dark) 30.0 else 88.0).toInt()
        val content = Hct.from(hue.toDouble(), 16.0, if (dark) 90.0 else 20.0).toInt()
        return Color(background) to Color(content)
    }
}

/**
 * Pure black ("AMOLED") version of a dark scheme: backgrounds become #000000 and the container surfaces are darkened
 * in steps, so cards and sheets are still told apart from the background.
 */
fun ColorScheme.toPureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = lerp(Color.Black, surfaceContainerLow, 0.45f),
    surfaceContainer = lerp(Color.Black, surfaceContainer, 0.6f),
    surfaceContainerHigh = lerp(Color.Black, surfaceContainerHigh, 0.75f),
    surfaceContainerHighest = lerp(Color.Black, surfaceContainerHighest, 0.85f),
)

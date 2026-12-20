package dev.rrachitp.mtl.core.designsystem.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.PaletteStyle
import dev.rrachitp.mtl.core.model.ThemeSettings

/** What the resolved theme is, for components that need more than colours (e.g. system bar icons). */
@Immutable
data class ThemeInfo(
    val isDark: Boolean = false,
    val pureBlack: Boolean = false,
)

val LocalThemeInfo = staticCompositionLocalOf { ThemeInfo() }

/**
 * The app theme. Resolves [settings] against the system dark setting, builds the colour scheme (Material You,
 * a preset or a custom seed, with contrast level and pure black) and provides the design tokens.
 */
@Composable
fun MtlTheme(
    settings: ThemeSettings = ThemeSettings(),
    systemDark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val dark = settings.isDark(systemDark)
    val context = LocalContext.current
    val scheme = remember(settings, dark) { resolveColorScheme(context, settings, dark) }
    CompositionLocalProvider(
        LocalSpacing provides Spacing(),
        LocalThemeInfo provides ThemeInfo(isDark = dark, pureBlack = dark && settings.pureBlack),
    ) {
        MaterialTheme(colorScheme = scheme, shapes = MtlShapes, typography = MtlTypography, content = content)
    }
}

/** The colour scheme for [settings] in light or dark. Material You needs Android 12+, which is the minSdk. */
fun resolveColorScheme(
    context: Context,
    settings: ThemeSettings,
    dark: Boolean,
): ColorScheme {
    val base =
        when (settings.colorSource) {
            ColorSource.DYNAMIC -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

            ColorSource.PRESET -> {
                val preset = ThemePresets.byId(settings.presetId)
                SchemeFactory.colorScheme(preset.seed, preset.style, dark, settings.contrast.level)
            }

            ColorSource.CUSTOM ->
                SchemeFactory.colorScheme(settings.customSeed, PaletteStyle.TONAL_SPOT, dark, settings.contrast.level)
        }
    return if (dark && settings.pureBlack) base.toPureBlack() else base
}

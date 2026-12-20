package dev.rrachitp.mtl.core.model

/** Light/dark choice. [SYSTEM] follows the phone's dark theme setting. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Where the colour scheme comes from. */
enum class ColorSource {
    /** Material You: colours from the wallpaper (Android 12+). */
    DYNAMIC,

    /** One of the built-in presets ([ThemeSettings.presetId]). */
    PRESET,

    /** A colour the user picked ([ThemeSettings.customSeed]). */
    CUSTOM,
}

/** Contrast levels from Material Color Utilities: 0.0 standard, 0.5 medium, 1.0 high. */
enum class ContrastLevel(val level: Double) {
    STANDARD(0.0),
    MEDIUM(0.5),
    HIGH(1.0),
}

/** How colourful a scheme generated from a seed is (maps to Material Color Utilities variants). */
enum class PaletteStyle { TONAL_SPOT, VIBRANT, EXPRESSIVE, NEUTRAL, FIDELITY }

/**
 * Everything the user can choose about the app's look. Stored by `:core:data`, applied by
 * `:core:designsystem`. Unknown or missing values fall back to these defaults.
 */
data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val colorSource: ColorSource = ColorSource.DYNAMIC,
    val presetId: String = DEFAULT_PRESET_ID,
    val customSeed: Int = DEFAULT_CUSTOM_SEED,
    /** Pure black backgrounds in dark theme (saves power on OLED/AMOLED screens). */
    val pureBlack: Boolean = false,
    /** Applies to presets and custom colours; Material You follows the system contrast setting. */
    val contrast: ContrastLevel = ContrastLevel.STANDARD,
) {
    /** Resolves [mode] against the system setting. */
    fun isDark(systemDark: Boolean): Boolean = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    companion object {
        const val DEFAULT_PRESET_ID = "ai"

        /** A calm blue (0xFF3D6FB6). */
        const val DEFAULT_CUSTOM_SEED: Int = -0xc2904a
    }
}

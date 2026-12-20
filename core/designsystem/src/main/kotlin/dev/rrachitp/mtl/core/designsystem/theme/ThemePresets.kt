package dev.rrachitp.mtl.core.designsystem.theme

import androidx.annotation.StringRes
import dev.rrachitp.mtl.core.designsystem.R
import dev.rrachitp.mtl.core.model.PaletteStyle
import dev.rrachitp.mtl.core.model.ThemeSettings

/** A built-in colour theme: a seed colour plus a palette style, generated with Material Color Utilities. */
data class ThemePreset(
    /** Stable id stored in settings. Never rename one; add a new preset instead. */
    val id: String,
    @param:StringRes val name: Int,
    val seed: Int,
    val style: PaletteStyle,
)

/** The 8 presets. Names are our own (ink and paint colours), not taken from other apps. */
object ThemePresets {
    val all: List<ThemePreset> =
        listOf(
            ThemePreset(ThemeSettings.DEFAULT_PRESET_ID, R.string.theme_preset_ai, 0xFF3D5A98.toInt(), PaletteStyle.TONAL_SPOT),
            ThemePreset("sakura", R.string.theme_preset_sakura, 0xFFD9779A.toInt(), PaletteStyle.TONAL_SPOT),
            ThemePreset("matcha", R.string.theme_preset_matcha, 0xFF6E8F3A.toInt(), PaletteStyle.TONAL_SPOT),
            ThemePreset("shu", R.string.theme_preset_shu, 0xFFC8402A.toInt(), PaletteStyle.VIBRANT),
            ThemePreset("nami", R.string.theme_preset_nami, 0xFF1B7A8A.toInt(), PaletteStyle.TONAL_SPOT),
            ThemePreset("kohaku", R.string.theme_preset_kohaku, 0xFFC4861A.toInt(), PaletteStyle.FIDELITY),
            ThemePreset("fuji", R.string.theme_preset_fuji, 0xFF8A6CB8.toInt(), PaletteStyle.EXPRESSIVE),
            ThemePreset("sumi", R.string.theme_preset_sumi, 0xFF5A5F68.toInt(), PaletteStyle.NEUTRAL),
        )

    fun byId(id: String): ThemePreset = all.firstOrNull { it.id == id } ?: all.first()

    /** Swatches offered for a custom colour (hues spread around the wheel). */
    val customSwatches: List<Int> =
        listOf(
            0xFFB3261E, 0xFFC2581A, 0xFFB98500, 0xFF7C8A00, 0xFF2E7D32, 0xFF00796B,
            0xFF00838F, 0xFF1565C0, 0xFF3D6FB6, 0xFF5E35B1, 0xFF8E24AA, 0xFFAD1457,
        ).map { it.toInt() }
}

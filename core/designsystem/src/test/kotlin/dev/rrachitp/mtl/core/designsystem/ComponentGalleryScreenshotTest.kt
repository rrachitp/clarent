package dev.rrachitp.mtl.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.rrachitp.mtl.core.designsystem.component.BadgeSpec
import dev.rrachitp.mtl.core.designsystem.component.BadgeTone
import dev.rrachitp.mtl.core.designsystem.component.ChoiceChips
import dev.rrachitp.mtl.core.designsystem.component.CoverCard
import dev.rrachitp.mtl.core.designsystem.component.EmptyState
import dev.rrachitp.mtl.core.designsystem.component.ErrorState
import dev.rrachitp.mtl.core.designsystem.component.LibraryDisplayMode
import dev.rrachitp.mtl.core.designsystem.component.MoreHeader
import dev.rrachitp.mtl.core.designsystem.component.ProgressItem
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroup
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.component.SettingsSwitchRow
import dev.rrachitp.mtl.core.designsystem.component.ThemePreviewCard
import dev.rrachitp.mtl.core.designsystem.component.cellWidth
import dev.rrachitp.mtl.core.designsystem.theme.ThemePresets
import dev.rrachitp.mtl.core.designsystem.theme.resolveColorScheme
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.ThemeSettings
import dev.rrachitp.mtl.core.testing.BeforeRule
import dev.rrachitp.mtl.core.testing.ScreenshotConfig
import dev.rrachitp.mtl.core.testing.ScreenshotFrame
import dev.rrachitp.mtl.core.testing.assertNoClippedText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every design-system component in the 18-cell matrix; images in core/designsystem/build/outputs/roborazzi/. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ComponentGalleryScreenshotTest(
    private val config: ScreenshotConfig,
) {
    @get:Rule(order = 0)
    val size = BeforeRule { RuntimeEnvironment.setQualifiers(config.device.qualifiers) }

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { ScreenshotFrame(config) { content() } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/M02_gallery_${name}_${config.name}.png")
        compose.assertNoClippedText("$name ($config)")
    }

    @Test
    fun covers() = capture("covers") {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            LibraryDisplayMode.entries.forEach { mode ->
                Text(mode.name, style = MaterialTheme.typography.titleSmall)
                if (mode == LibraryDisplayMode.LIST) {
                    SAMPLES.forEach { s -> CoverCard(s.title, mode, onClick = {}, subtitle = s.subtitle, badges = s.badges, progress = s.progress) }
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SAMPLES.forEach { s ->
                            CoverCard(s.title, mode, onClick = {}, badges = s.badges, progress = s.progress, modifier = Modifier.width(mode.cellWidth()))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun settings() = capture("settings") {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            MoreHeader(painterResource(R.drawable.ic_ms_collections_bookmark), "App name", "Version 0.0.1")
            SettingsRow("Appearance", subtitle = "Theme, colours, pure black", icon = painterResource(R.drawable.ic_ms_palette), onClick = {})
            SettingsRow("Disabled row", subtitle = "Coming in a later version", icon = painterResource(R.drawable.ic_ms_info), enabled = false)
            SettingsGroup("Grouped") {
                item { SettingsSwitchRow("Pure black", checked = true, onCheckedChange = {}, subtitle = "Black background in dark theme") }
                item { SettingsSwitchRow("Wi-Fi only", checked = false, onCheckedChange = {}) }
                item { SettingsRow("Storage used", subtitle = "1.2 GB of models") }
            }
            SettingsGroup("Chips") {
                item { ChoiceChips(listOf("Standard", "Medium", "High"), "Medium", { it }, {}, Modifier.padding(16.dp)) }
            }
        }
    }

    @Test
    fun statesAndProgress() = capture("states") {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            ProgressItem("Chapter 12", "Translating page 7 of 20", 0.35f, cancelLabel = "Cancel", onCancel = {})
            ProgressItem("Chapter 13", "Waiting", null)
            Snackbar(Modifier.padding(16.dp)) { Text("Chapter 12 translated") }
            Column(Modifier.fillMaxWidth().height(280.dp)) { EmptyState("No series yet", "Your downloads will show up here.") }
            Column(Modifier.fillMaxWidth().height(320.dp)) { ErrorState("Couldn't read the folder", "Permission was removed.", "Try again", {}) }
        }
    }

    @Test
    fun themePreviews() = capture("theme_previews") {
        val context = LocalContext.current
        val dark = config.theme.settings.mode != dev.rrachitp.mtl.core.model.ThemeMode.LIGHT
        FlowRow(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePresets.all.forEachIndexed { i, p ->
                val s = ThemeSettings(colorSource = ColorSource.PRESET, presetId = p.id, pureBlack = config.theme.settings.pureBlack)
                ThemePreviewCard(stringResource(p.name), resolveColorScheme(context, s, dark), selected = i == 0, onClick = {})
            }
        }
    }

    private data class Sample(
        val title: String,
        val subtitle: String,
        val badges: List<BadgeSpec>,
        val progress: Float?,
    )

    companion object {
        private val SAMPLES =
            listOf(
                Sample("Moonlit Garden", "Local · 24 chapters", listOf(BadgeSpec("EN 12", BadgeTone.PRIMARY, "12 translated"), BadgeSpec("JA 12", BadgeTone.TERTIARY, "12 not translated")), null),
                Sample("The Very Long Title Of A Manhua Series That Never Ends", "Downloads · 310 chapters", listOf(BadgeSpec("ZH 310", BadgeTone.TERTIARY, "310 not translated")), 0.4f),
                Sample("Ink", "Downloads · 3 chapters", emptyList(), null),
            )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun params(): List<Array<Any>> = ScreenshotConfig.all().map { arrayOf(it) }
    }
}

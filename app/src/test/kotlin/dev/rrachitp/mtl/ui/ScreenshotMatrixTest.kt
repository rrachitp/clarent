package dev.rrachitp.mtl.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation3.runtime.NavKey
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.rrachitp.mtl.core.data.FontImport
import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.model.BackgroundSettings
import dev.rrachitp.mtl.core.model.ColorSource
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.FolderInspection
import dev.rrachitp.mtl.core.model.LetteringFont
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.LibraryLayout
import dev.rrachitp.mtl.core.model.LibraryPrefs
import dev.rrachitp.mtl.core.model.MihonFolderKind
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.SourceLanguage
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.core.navigation.DetectionOverlayKey
import dev.rrachitp.mtl.core.navigation.GlossaryKey
import dev.rrachitp.mtl.core.navigation.LibraryKey
import dev.rrachitp.mtl.core.navigation.MihonFolderKey
import dev.rrachitp.mtl.core.navigation.MoreKey
import dev.rrachitp.mtl.core.navigation.QueueKey
import dev.rrachitp.mtl.core.navigation.SeriesKey
import dev.rrachitp.mtl.core.navigation.SettingsCategory
import dev.rrachitp.mtl.core.navigation.SettingsCategoryKey
import dev.rrachitp.mtl.core.navigation.SettingsKey
import dev.rrachitp.mtl.core.navigation.TopLevelKey
import dev.rrachitp.mtl.core.testing.BeforeRule
import dev.rrachitp.mtl.core.testing.ScreenshotConfig
import dev.rrachitp.mtl.core.testing.ScreenshotFrame
import dev.rrachitp.mtl.core.testing.assertNoClippedText
import dev.rrachitp.mtl.feature.devtools.CleaningPreview
import dev.rrachitp.mtl.feature.devtools.DetectionOverlayScreen
import dev.rrachitp.mtl.feature.devtools.LetteringPreview
import dev.rrachitp.mtl.feature.devtools.OverlaySamples
import dev.rrachitp.mtl.feature.devtools.ReadingPreview
import dev.rrachitp.mtl.feature.library.LibraryOptions
import dev.rrachitp.mtl.feature.library.ReadingOrderPreview
import dev.rrachitp.mtl.feature.models.StorageSamples
import dev.rrachitp.mtl.feature.onboarding.FolderUiState
import dev.rrachitp.mtl.feature.onboarding.OnboardingScreen
import dev.rrachitp.mtl.feature.queue.QueueSamples
import dev.rrachitp.mtl.feature.settings.AppearanceContent
import dev.rrachitp.mtl.feature.settings.PipelineScreen
import dev.rrachitp.mtl.feature.settings.PipelineUiState
import dev.rrachitp.mtl.feature.translation.ModelPickerPreview
import dev.rrachitp.mtl.feature.translation.TranslationSamples
import dev.rrachitp.mtl.feature.translation.TranslationScreen
import dev.rrachitp.mtl.feature.translation.TranslationUiState
import dev.rrachitp.mtl.ui.shell.AppShell
import dev.rrachitp.mtl.ui.shell.rememberAppNavState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshot matrix (M02, extended in M03 to M11): every screen on phone / foldable / tablet × light / dark / pure black × font 100% / 200%.
 * Each render is saved under app/build/outputs/roborazzi/ (CI artifact "screenshots") and must have no clipped text.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ScreenshotMatrixTest(
    private val config: ScreenshotConfig,
) {
    @get:Rule(order = 0)
    val size = BeforeRule { RuntimeEnvironment.setQualifiers(config.device.qualifiers) }

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private fun shell(
        screen: String,
        tab: TopLevelKey,
        stack: List<NavKey> = listOf(tab),
        screens: TestFeatureScreens = TestFeatureScreens(),
    ) {
        compose.setContent {
            ScreenshotFrame(config) {
                AppShell(
                    showCrashNotice = false,
                    onDismissCrashNotice = {},
                    navState = rememberAppNavState(initialTab = tab, initialStacks = mapOf(tab to stack)),
                    screens = screens,
                )
            }
        }
        capture(screen)
    }

    private fun capture(screen: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${prefix(screen)}_${screen}_${config.name}.png")
        compose.assertNoClippedText("$screen ($config)")
    }

    @Test fun library() = shell("library", LibraryKey)

    // ---- M03: Library, Series, Mihon folder and onboarding ----
    @Test fun libraryList() = shell("library_list", LibraryKey, screens = TestFeatureScreens(library = SampleLibrary.library(LibraryPrefs(layout = LibraryLayout.LIST))))

    @Test fun libraryCompact() = shell("library_compact", LibraryKey, screens = TestFeatureScreens(library = SampleLibrary.library(LibraryPrefs(layout = LibraryLayout.COMPACT_GRID))))

    @Test fun libraryNoFolder() = shell("library_no_folder", LibraryKey, screens = TestFeatureScreens(library = SampleLibrary.library(access = FolderAccess.NOT_SET)))

    @Test fun libraryAccessLost() = shell("library_access_lost", LibraryKey, screens = TestFeatureScreens(library = SampleLibrary.library(access = FolderAccess.LOST)))

    @Test fun series() = shell("series", LibraryKey, listOf(LibraryKey, SeriesKey(1)))

    @Test fun seriesSelecting() = shell("series_selecting", LibraryKey, listOf(LibraryKey, SeriesKey(1)), TestFeatureScreens(series = SampleLibrary.seriesState(setOf(2L, 4L))))

    @Test
    fun mihonFolderWrongChoice() = shell(
        "mihon_folder_downloads",
        LibraryKey,
        listOf(LibraryKey, MihonFolderKey),
        TestFeatureScreens(folder = FolderUiState("Mihon", FolderAccess.OK, check = FolderInspection(MihonFolderKind.DOWNLOADS_FOLDER, 3, false, false, "downloads"))),
    )

    @Test
    fun libraryOptions() {
        compose.setContent { ScreenshotFrame(config) { androidx.compose.material3.Surface { LibraryOptions(LibraryPrefs(languages = setOf(SourceLanguage.JAPANESE)), onChange = {}) } } }
        capture("library_options")
    }

    @Test
    fun onboarding() {
        compose.setContent { ScreenshotFrame(config) { OnboardingScreen(FolderUiState(), onChoose = {}, onLater = {}, onContinue = {}) } }
        capture("onboarding")
    }

    @Test
    fun onboardingFound() {
        val found = FolderUiState("Mihon", FolderAccess.OK, check = FolderInspection(MihonFolderKind.MIHON_ROOT, 4, true, false, "Mihon"))
        compose.setContent { ScreenshotFrame(config) { OnboardingScreen(found, onChoose = {}, onLater = {}, onContinue = {}) } }
        capture("onboarding_found")
    }

    // ---- M04: Settings > Storage (models in every state, check result, refusal, delete confirmation) ----
    @Test fun storage() = shell("storage", MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.STORAGE)))

    @Test
    fun storageRefusedDeleting() = shell(
        "storage_refused_delete",
        MoreKey,
        listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.STORAGE)),
        TestFeatureScreens(storage = StorageSamples.refusedAndDeleting()),
    )

    // ---- M05: Settings > Advanced and the detection overlay (result, no model, running, failed) ----
    @Test fun advanced() = shell("advanced", MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.ADVANCED)))

    @Test fun overlay() = shell("overlay", MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.ADVANCED), DetectionOverlayKey))

    @Test
    fun overlayNoModel() = shell(
        "overlay_no_model",
        MoreKey,
        listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.ADVANCED), DetectionOverlayKey),
        TestFeatureScreens(overlay = OverlaySamples.noModel()),
    )

    @Test
    fun overlayRunningAndFailed() {
        compose.setContent {
            ScreenshotFrame(config) {
                androidx.compose.foundation.layout.Column {
                    DetectionOverlayScreen(OverlaySamples.running(), onEvent = {}, onPickImage = {}, onOpenStorage = {}, onBack = {}, modifier = androidx.compose.ui.Modifier.weight(1f))
                    DetectionOverlayScreen(OverlaySamples.failed(), onEvent = {}, onPickImage = {}, onOpenStorage = {}, onBack = {}, modifier = androidx.compose.ui.Modifier.weight(1f))
                }
            }
        }
        capture("overlay_running_failed")
    }

    // ---- M06: text recognition on the overlay (read, running, no model) and the reading order choice ----
    @Test
    fun ocrRead() {
        compose.setContent { ScreenshotFrame(config) { DetectionOverlayScreen(OverlaySamples.read(), onEvent = {}, onPickImage = {}, onOpenStorage = {}, onBack = {}) } }
        compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag("overlay_page"))
        capture("ocr_read")
    }

    @Test
    fun ocrRunningAndNoModel() {
        compose.setContent {
            ScreenshotFrame(config) {
                androidx.compose.material3.Surface {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) {
                        listOf(OverlaySamples.readingRunning(), OverlaySamples.readingNoModel(), OverlaySamples.read()).forEach { ReadingPreview(it.reading) }
                    }
                }
            }
        }
        capture("ocr_states")
    }

    @Test
    fun readingOrder() {
        compose.setContent { ScreenshotFrame(config) { androidx.compose.material3.Surface { ReadingOrderPreview() } } }
        capture("reading_order")
    }

    // ---- M07: Settings > Translation (no key, ready, retired model, offline), the model picker, offline mode in More ----
    private fun translation(
        screen: String,
        state: TranslationUiState,
        scrollTo: String? = null,
    ) {
        compose.setContent { ScreenshotFrame(config) { TranslationScreen(state, onEvent = {}, onOpenStorage = {}, onBack = {}) } }
        if (scrollTo != null) compose.onNodeWithTag("translation_list").performScrollToNode(hasTestTag(scrollTo))
        capture(screen)
    }

    @Test fun translationInShell() = shell("translation", MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.TRANSLATION)))

    @Test fun translationNoKey() = translation("translation_bad_key", TranslationSamples.badKey(), scrollTo = "key_failure")

    @Test fun translationResult() = translation("translation_use", TranslationSamples.ready(), scrollTo = "use_total")

    @Test fun translationKeys() = translation("translation_keys", TranslationSamples.severalKeys(), scrollTo = "keys")

    @Test fun translationModelGone() = translation("translation_model_gone", TranslationSamples.modelGone(), scrollTo = "model_gone")

    @Test fun translationOffline() = shell("translation_offline", MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.TRANSLATION)), TestFeatureScreens(translation = TranslationSamples.offline()))

    @Test
    fun translationModels() {
        compose.setContent { ScreenshotFrame(config) { androidx.compose.material3.Surface { ModelPickerPreview(TranslationSamples.modelGone()) } } }
        capture("translation_models")
    }

    // ---- M08: the route, and the on-device model (tested on the GPU, two models with a CPU fallback, none, no memory) ----
    @Test fun deviceRoute() = translation("device_route", TranslationSamples.deviceMissing())

    @Test fun deviceMissing() = translation("device_none", TranslationSamples.deviceMissing(), scrollTo = "device_none")

    @Test fun deviceTested() = translation("device_tested", TranslationSamples.device(), scrollTo = "device_test_result")

    @Test fun deviceModels() = translation("device_models", TranslationSamples.deviceModels(), scrollTo = "device_test_result")

    @Test fun deviceNoMemory() = translation("device_no_memory", TranslationSamples.deviceNoMemory(), scrollTo = "device_test_failure")

    // ---- M09: Settings > Pipeline, and text removal on the overlay (cleaned page, every other state) ----
    @Test fun pipeline() = shell("pipeline", MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.PIPELINE)))

    @Test
    fun cleanedPage() {
        compose.setContent { ScreenshotFrame(config) { DetectionOverlayScreen(OverlaySamples.cleaned(), onEvent = {}, onPickImage = {}, onOpenStorage = {}, onBack = {}) } }
        compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag("overlay_cleaning"))
        capture("cleaning_done")
    }

    @Test
    fun cleaningStates() {
        compose.setContent {
            ScreenshotFrame(config) {
                androidx.compose.material3.Surface {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) { OverlaySamples.cleaningStates().forEach { CleaningPreview(it) } }
                }
            }
        }
        capture("cleaning_states")
    }

    // ---- M10: every group of Settings > Pipeline, and the English set on the overlay ----
    private fun pipeline(
        screen: String,
        scrollTo: String,
        state: PipelineUiState,
    ) {
        compose.setContent { ScreenshotFrame(config) { PipelineScreen(state, onEvent = {}, onPickFont = {}, onOpenStorage = {}, onBack = {}) } }
        compose.onNodeWithTag("pipeline_list").performScrollToNode(hasTestTag(scrollTo))
        capture(screen)
    }

    @Test
    fun letteringFonts() {
        val fonts = LetteringFonts(ApplicationProvider.getApplicationContext())
        val state = PipelineUiState(TextRemovalQuality.FAST, LetteringSettings(font = LetteringFont.OWN), ownFont = "My Comic Font.ttf", fontProblem = FontImport.NO_LATIN_LETTERS, typefaces = LetteringFont.entries.associateWith(fonts::typeface))
        pipeline("lettering_fonts", "font_pick", state)
    }

    @Test fun letteringOptions() = pipeline("lettering_options", "sound_effects_keep", PipelineUiState(TextRemovalQuality.FAST, LetteringSettings(soundEffects = SoundEffectMode.TRANSLATE)))

    @Test fun letteringName() = pipeline("lettering_name", "name_template", PipelineUiState(TextRemovalQuality.FAST, nameTemplate = "{title}"))

    @Test
    fun letteredPage() {
        compose.setContent { ScreenshotFrame(config) { DetectionOverlayScreen(OverlaySamples.lettered(), onEvent = {}, onPickImage = {}, onOpenStorage = {}, onBack = {}) } }
        compose.onNodeWithTag("overlay_list").performScrollToNode(hasTestTag("overlay_lettering"))
        capture("lettered_page")
    }

    @Test
    fun letteringStates() {
        compose.setContent {
            ScreenshotFrame(config) {
                androidx.compose.material3.Surface {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) { OverlaySamples.letteringStates().forEach { LetteringPreview(it) } }
                }
            }
        }
        capture("lettered_states")
    }

    @Test fun moreOffline() = shell("offline_more", MoreKey, screens = TestFeatureScreens(offline = true))

    // ---- M11: the Queue in every state, Settings > Background, and the Series screen while chapters are translated ----
    @Test fun queue() = shell("queue", QueueKey)

    @Test fun queueBusy() = shell("queue_busy", QueueKey, screens = TestFeatureScreens(queue = QueueSamples.busy()))

    @Test fun queueFailed() = shell("queue_failed", QueueKey, screens = TestFeatureScreens(queue = QueueSamples.failed()))

    @Test fun queueBlocked() = shell("queue_blocked", QueueKey, screens = TestFeatureScreens(queue = QueueSamples.blocked()))

    @Test fun background() = shell("background", MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.BACKGROUND)), TestFeatureScreens(background = BackgroundSettings(autoTranslate = true)))

    @Test
    fun translating() = shell(
        "translating_series",
        LibraryKey,
        listOf(LibraryKey, SeriesKey(1)),
        TestFeatureScreens(series = SampleLibrary.seriesState().copy(chapters = SampleLibrary.chapters.takeLast(6), jobs = SampleLibrary.jobs)),
    )

    @Test fun glossary() = shell("glossary", GlossaryKey)

    @Test fun more() = shell("more", MoreKey)

    @Test fun settings() = shell("settings", MoreKey, listOf(MoreKey, SettingsKey))

    /** Phones: the category alone; foldable and tablet: list and category side by side. */
    @Test fun settingsCategory() = shell("settings_category", MoreKey, listOf(MoreKey, SettingsKey, SettingsCategoryKey(SettingsCategory.PRIVACY)))

    @Test
    fun appearance() {
        compose.setContent { ScreenshotFrame(config) { AppearanceContent(config.theme.settings, onEvent = {}, onBack = {}, systemDark = false) } }
        capture("appearance")
    }

    @Test
    fun appearanceCustomColour() {
        val custom = config.theme.settings.copy(colorSource = ColorSource.CUSTOM)
        compose.setContent { ScreenshotFrame(config) { AppearanceContent(custom, onEvent = {}, onBack = {}, systemDark = false) } }
        capture("appearance_custom")
    }

    private fun prefix(screen: String) = if (screen.startsWith("queue_") || screen == "background" || screen.startsWith("translating")) {
        "M11"
    } else if (screen.startsWith("letter")) {
        "M10"
    } else if (screen.startsWith("pipeline") || screen.startsWith("cleaning")) {
        "M09"
    } else if (screen.startsWith("device")) {
        "M08"
    } else if (screen.startsWith("translation") || screen.startsWith("offline")) {
        "M07"
    } else if (screen.startsWith("ocr") || screen.startsWith("reading")) {
        "M06"
    } else if (screen.startsWith("advanced") || screen.startsWith("overlay")) {
        "M05"
    } else if (screen.startsWith("storage")) {
        "M04"
    } else if (screen == "library" || screen.startsWith("library_") || screen.startsWith("series") || screen.startsWith("onboarding") || screen.startsWith("mihon")) {
        "M03"
    } else {
        "M02"
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun params(): List<Array<Any>> = ScreenshotConfig.all().map { arrayOf(it) }
    }
}

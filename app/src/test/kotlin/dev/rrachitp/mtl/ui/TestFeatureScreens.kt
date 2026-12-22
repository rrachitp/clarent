package dev.rrachitp.mtl.ui

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.rrachitp.mtl.core.model.BackgroundSettings
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.LibraryChapter
import dev.rrachitp.mtl.core.model.LibraryPrefs
import dev.rrachitp.mtl.core.model.LibrarySeries
import dev.rrachitp.mtl.core.model.QueueJob
import dev.rrachitp.mtl.core.model.ScanState
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.core.navigation.DetectionOverlayKey
import dev.rrachitp.mtl.core.navigation.LibraryKey
import dev.rrachitp.mtl.core.navigation.MihonFolderKey
import dev.rrachitp.mtl.core.navigation.Navigator
import dev.rrachitp.mtl.core.navigation.QueueKey
import dev.rrachitp.mtl.core.navigation.SeriesKey
import dev.rrachitp.mtl.feature.devtools.AdvancedSettingsScreen
import dev.rrachitp.mtl.feature.devtools.DetectionOverlayScreen
import dev.rrachitp.mtl.feature.devtools.OverlaySamples
import dev.rrachitp.mtl.feature.devtools.OverlayUiState
import dev.rrachitp.mtl.feature.library.LibraryScreen
import dev.rrachitp.mtl.feature.library.LibraryUiState
import dev.rrachitp.mtl.feature.library.SeriesScreen
import dev.rrachitp.mtl.feature.library.SeriesUiState
import dev.rrachitp.mtl.feature.models.StorageSamples
import dev.rrachitp.mtl.feature.models.StorageScreen
import dev.rrachitp.mtl.feature.models.StorageUiState
import dev.rrachitp.mtl.feature.more.OfflineControl
import dev.rrachitp.mtl.feature.onboarding.FolderUiState
import dev.rrachitp.mtl.feature.onboarding.MihonFolderScreen
import dev.rrachitp.mtl.feature.queue.QueueScreen
import dev.rrachitp.mtl.feature.queue.QueueUiState
import dev.rrachitp.mtl.feature.settings.BackgroundScreen
import dev.rrachitp.mtl.feature.settings.PipelineScreen
import dev.rrachitp.mtl.feature.settings.PipelineUiState
import dev.rrachitp.mtl.feature.translation.TranslationSamples
import dev.rrachitp.mtl.feature.translation.TranslationScreen
import dev.rrachitp.mtl.feature.translation.TranslationUiState
import dev.rrachitp.mtl.ui.shell.FeatureScreens

/** Sample library for Robolectric and screenshot tests (titles chosen to be long, short, Japanese and Chinese). */
object SampleLibrary {
    val series =
        listOf(
            LibrarySeries(1, "The Apothecary Diaries", "MangaDex", "ja", 46, 12, 0, null, 30, 1),
            LibrarySeries(2, "葬送のフリーレン", "Comic Walker", "ja", 120, 0, 0, null, 50, 1),
            LibrarySeries(3, "A Very Long Series Title That Needs Two Lines Or An Ellipsis", "Manhuagui", "zh", 8, 8, 0, null, 10, 1),
            LibrarySeries(4, "天官赐福", "Bilibili", "zh-hant", 64, 3, 2, null, 70, 1),
            LibrarySeries(5, "Dandadan", "MangaDex", "ja", 19, 0, 0, null, 20, 1),
            LibrarySeries(6, "Oneshot", "MangaDex", "ja", 1, 0, 1, null, 5, 1),
        )

    fun library(
        prefs: LibraryPrefs = LibraryPrefs(),
        access: FolderAccess = FolderAccess.OK,
    ) = LibraryUiState(true, access, ScanState.Done(6, 258, 3, 0, 120, 0), prefs, false, "", if (access == FolderAccess.OK) series.size else 0, if (access == FolderAccess.OK) series else emptyList())

    val chapters =
        (1..12).map { n ->
            LibraryChapter(
                id = n.toLong(), seriesId = 1, title = if (n == 7) "Chapter 7: The Cat and the Very Long Chapter Name That Wraps" else "Chapter $n",
                number = n.toDouble(), scanlator = "Team Neko", pageCount = 20 + n, isFolder = n % 5 == 0, translated = n <= 3,
                rejection = if (n == 12) "unsafe or broken archive: UNSAFE_PATH" else null, entryName = "Team Neko_Chapter $n.cbz", lastModified = 0,
            )
        }

    /** Chapters 8 to 10 in the queue. */
    val jobs =
        listOf(JobState.RUNNING, JobState.QUEUED, JobState.FAILED).mapIndexed { i, state ->
            QueueJob(8L + i, 8L + i, 1, "The Apothecary Diaries", "Chapter ${8 + i}", state, stage = JobStage.READ, pagesDone = 14, pagesTotal = 28)
        }.associateBy { it.chapterId }

    fun seriesState(selected: Set<Long> = emptySet()) = SeriesUiState(true, series.first(), chapters, selected)
}

/** Stateless feature screens with [SampleLibrary] data instead of Hilt ViewModels. */
class TestFeatureScreens(
    private val library: LibraryUiState = SampleLibrary.library(),
    private val series: SeriesUiState = SampleLibrary.seriesState(),
    private val folder: FolderUiState = FolderUiState("Mihon", FolderAccess.OK),
    private val storage: StorageUiState = StorageSamples.all(),
    private val overlay: OverlayUiState = OverlaySamples.done(),
    private val translation: TranslationUiState = TranslationSamples.ready(),
    private val offline: Boolean = false,
    private val pipeline: PipelineUiState = PipelineUiState(TextRemovalQuality.FAST),
    private val queue: QueueUiState = QueueUiState(loaded = true),
    private val background: BackgroundSettings = BackgroundSettings(),
) : FeatureScreens {
    override fun EntryProviderScope<NavKey>.featureEntries(navigator: Navigator) {
        entry<LibraryKey> { LibraryScreen(library, onEvent = {}, onOpenSeries = { navigator.navigate(SeriesKey(it)) }, onChooseFolder = { navigator.navigate(MihonFolderKey) }) }
        entry<SeriesKey> { key -> SeriesScreen(series, onBack = { navigator.closeFrom(key) }, onToggle = {}, onSelectAll = {}, onInvert = {}, onClear = {}, onReading = {}) }
        entry<QueueKey> { QueueScreen(queue, onEvent = {}, onFix = {}) }
        entry<MihonFolderKey> { MihonFolderScreen(folder, onChoose = {}, onBack = { navigator.closeFrom(MihonFolderKey) }) }
        entry<DetectionOverlayKey> { DetectionOverlayScreen(overlay, onEvent = {}, onPickImage = {}, onOpenStorage = {}, onBack = { navigator.closeFrom(DetectionOverlayKey) }) }
    }

    @Composable
    override fun LibrarySettings(onBack: () -> Unit) = MihonFolderScreen(folder, onChoose = {}, onBack = onBack)

    @Composable
    override fun BackgroundSettings(onBack: () -> Unit) = BackgroundScreen(background, onSet = { _, _ -> }, onBack = onBack)

    @Composable
    override fun StorageSettings(onBack: () -> Unit) = StorageScreen(storage, onEvent = {}, onBack = onBack)

    @Composable
    override fun TranslationSettings(
        onOpenStorage: () -> Unit,
        onBack: () -> Unit,
    ) = TranslationScreen(translation, onEvent = {}, onOpenStorage = onOpenStorage, onBack = onBack)

    @Composable
    override fun PipelineSettings(
        onOpenStorage: () -> Unit,
        onBack: () -> Unit,
    ) = PipelineScreen(pipeline, onEvent = {}, onPickFont = {}, onOpenStorage = onOpenStorage, onBack = onBack)

    @Composable
    override fun offline() = OfflineControl(offline) {}

    @Composable
    override fun AdvancedSettings(
        onOpenOverlay: () -> Unit,
        onBack: () -> Unit,
    ) = AdvancedSettingsScreen(onOpenOverlay = onOpenOverlay, onBack = onBack)
}

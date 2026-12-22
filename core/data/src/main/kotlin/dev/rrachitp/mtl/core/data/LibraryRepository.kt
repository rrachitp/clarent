package dev.rrachitp.mtl.core.data

import androidx.room3.withWriteTransaction
import dev.rrachitp.mtl.core.database.ChapterEntity
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.database.SeriesEntity
import dev.rrachitp.mtl.core.database.SeriesSettingsEntity
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.AutoTranslateChoice
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.FolderInspection
import dev.rrachitp.mtl.core.model.LibraryChapter
import dev.rrachitp.mtl.core.model.LibrarySeries
import dev.rrachitp.mtl.core.model.MihonFolderKind
import dev.rrachitp.mtl.core.model.MihonFolderSettings
import dev.rrachitp.mtl.core.model.NameTemplate
import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.core.model.ScanFailure
import dev.rrachitp.mtl.core.model.ScanState
import dev.rrachitp.mtl.core.storage.mihon.FolderKind
import dev.rrachitp.mtl.core.storage.mihon.MihonScanner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/** The Library: the Mihon folder, its scan and the series/chapters found in it. */
interface LibraryRepository {
    val folder: Flow<MihonFolderSettings>

    /** Short name of the chosen folder ("Mihon"), or null. */
    val folderName: Flow<String?>
    val access: Flow<FolderAccess>
    val scanState: StateFlow<ScanState>
    val series: Flow<List<LibrarySeries>>

    fun series(id: Long): Flow<LibrarySeries?>

    fun chapters(seriesId: Long): Flow<List<LibraryChapter>>

    /** Sets the reading order of a series. It survives rescans, and the series being removed and downloaded again. */
    suspend fun setReading(
        seriesId: Long,
        choice: ReadingChoice,
    )

    /** Whether new downloads of a series are translated by themselves (M11). Survives rescans like the reading order. */
    suspend fun setAutoTranslate(
        seriesId: Long,
        choice: AutoTranslateChoice,
    )

    /** Reads what the folder the user just picked is, without saving it. */
    suspend fun inspect(uri: String): FolderInspection

    /** Saves [uri] as the Mihon folder (persisting its permission) and starts a scan. */
    suspend fun setFolder(uri: String)

    suspend fun finishOnboarding()

    /** Re-checks the folder permission (call when the app comes back to the foreground). */
    fun recheckAccess()

    /** Starts a scan in the background unless one is running. */
    fun requestScan()

    /** Scans now and returns the final state (single-flight: waits if a scan is running). */
    suspend fun scanNow(): ScanState

    suspend fun cover(series: LibrarySeries): File?
}

class DefaultLibraryRepository(
    private val db: MtlDatabase,
    private val settings: LibrarySettingsRepository,
    private val folders: FolderAccessProvider,
    private val covers: CoverStore,
    private val appScope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val now: () -> Long = System::currentTimeMillis,
    /** How translations are named (Settings > Pipeline). */
    private val nameTemplate: suspend () -> String = { NameTemplate.DEFAULT },
) : LibraryRepository {
    private val dao = db.library()
    private val sync = LibrarySync(db, now)
    private val mutex = Mutex()
    private val recheck = MutableStateFlow(0)
    private val scanFlow = MutableStateFlow<ScanState>(ScanState.Idle)
    override val scanState: StateFlow<ScanState> = scanFlow.asStateFlow()
    override val folder: Flow<MihonFolderSettings> = settings.folder
    override val folderName: Flow<String?> = settings.folder.map { f -> f.treeUri?.let(folders::displayName) }.distinctUntilChanged()

    override val access: Flow<FolderAccess> =
        combine(settings.folder.map { it.treeUri }.distinctUntilChanged(), recheck) { uri, _ ->
            when {
                uri == null -> FolderAccess.NOT_SET
                folders.hasAccess(uri) -> FolderAccess.OK
                else -> FolderAccess.LOST
            }
        }.distinctUntilChanged().flowOn(io)

    /** The user's choices by (source folder, series folder). */
    private val choices: Flow<Map<Pair<String, String>, SeriesSettingsEntity>> = dao.observeSettings().map { list -> list.associateBy { it.sourceDir to it.seriesDir } }

    override val series: Flow<List<LibrarySeries>> = combine(dao.observeSeries(), choices) { list, c -> list.map { it.toModel(c[it.sourceDir to it.seriesDir]) } }

    override fun series(id: Long): Flow<LibrarySeries?> = combine(dao.observeSeries(id), choices) { s, c -> s?.toModel(c[s.sourceDir to s.seriesDir]) }

    override fun chapters(seriesId: Long): Flow<List<LibraryChapter>> = dao.observeChapters(seriesId).map { list -> list.map { it.toModel() } }

    override suspend fun setReading(
        seriesId: Long,
        choice: ReadingChoice,
    ) = changeSettings(seriesId) { it.copy(readingChoice = choice.name) }

    override suspend fun setAutoTranslate(
        seriesId: Long,
        choice: AutoTranslateChoice,
    ) = changeSettings(seriesId) {
        // On again keeps the first time; on after off starts from now.
        val since = if (choice == AutoTranslateChoice.ON && it.autoTranslate != choice.name) now() else it.autoSince
        it.copy(autoTranslate = choice.name, autoSince = since)
    }

    private suspend fun changeSettings(
        seriesId: Long,
        change: (SeriesSettingsEntity) -> SeriesSettingsEntity,
    ) = withContext(io) {
        db.withWriteTransaction {
            val s = dao.seriesById(seriesId) ?: return@withWriteTransaction
            dao.saveSettings(change(dao.settings(s.sourceDir, s.seriesDir) ?: SeriesSettingsEntity(s.sourceDir, s.seriesDir, ReadingChoice.AUTO.name)))
        }
    }

    override suspend fun inspect(uri: String): FolderInspection = withContext(io) {
        val name = folders.displayName(uri)
        try {
            val check = MihonScanner(folders.open(uri)).inspect()
            val kind = when (check.kind) {
                FolderKind.MIHON_ROOT -> MihonFolderKind.MIHON_ROOT
                FolderKind.DOWNLOADS_FOLDER -> MihonFolderKind.DOWNLOADS_FOLDER
                FolderKind.LOCAL_FOLDER -> MihonFolderKind.LOCAL_FOLDER
                FolderKind.NOT_MIHON -> MihonFolderKind.NOT_MIHON
            }
            FolderInspection(kind, check.sourceCount, check.downloads != null, check.local != null, name)
        } catch (e: Exception) {
            Log.w(TAG, "picked folder could not be read: ${e.javaClass.simpleName}")
            FolderInspection(MihonFolderKind.UNREADABLE, 0, false, false, name)
        }
    }

    override suspend fun setFolder(uri: String) {
        withContext(io) {
            val old = settings.folder.first().treeUri
            folders.persist(uri)
            if (old != null && old != uri) folders.release(old)
            settings.updateFolder { it.copy(treeUri = uri) }
        }
        recheckAccess()
        requestScan()
    }

    override suspend fun finishOnboarding() = settings.updateFolder { it.copy(onboardingDone = true) }

    override fun recheckAccess() {
        recheck.value++
    }

    override fun requestScan() {
        appScope.launch(io) { if (!mutex.isLocked) scanNow() }
    }

    override suspend fun scanNow(): ScanState = withContext(io) {
        mutex.lock()
        try {
            runScan().also { scanFlow.value = it }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun runScan(): ScanState {
        val uri = settings.folder.first().treeUri ?: return ScanState.Failed(ScanFailure.NO_FOLDER)
        if (!folders.hasAccess(uri)) {
            recheckAccess()
            return ScanState.Failed(ScanFailure.ACCESS_LOST)
        }
        scanFlow.value = ScanState.Running(0, 0)
        return try {
            val scanner = MihonScanner(folders.open(uri), nowMs = now)
            val result = scanner.scan(sync.previous()) { done, total -> scanFlow.value = ScanState.Running(done, total) }
            if (!result.folder.isUsable) return ScanState.Failed(ScanFailure.NOT_MIHON_FOLDER)
            val changes = sync.apply(result, nameTemplate())
            val s = result.stats
            Log.i(TAG, "scan: ${s.series} series, ${s.chapters} chapters (${s.chaptersRead} read, ${s.chaptersReused} reused, ${s.rejected} refused) in ${s.durationMs} ms; $changes")
            ScanState.Done(s.series, s.chapters, s.rejected, s.chaptersRead, s.durationMs, now())
        } catch (e: FileNotFoundException) {
            Log.w(TAG, "scan: folder not reachable")
            recheckAccess()
            ScanState.Failed(ScanFailure.ACCESS_LOST)
        } catch (e: SecurityException) {
            Log.w(TAG, "scan: permission refused")
            recheckAccess()
            ScanState.Failed(ScanFailure.ACCESS_LOST)
        } catch (e: java.io.IOException) {
            Log.w(TAG, "scan failed: ${e.javaClass.simpleName}")
            ScanState.Failed(ScanFailure.READ_ERROR)
        }
    }

    override suspend fun cover(series: LibrarySeries): File? = withContext(io) {
        val chapterId = series.coverChapterId ?: return@withContext null
        val chapter = dao.chapter(chapterId) ?: return@withContext null
        val existing = covers.fileFor(series.id, chapter)
        if (existing.isFile) return@withContext existing
        val uri = settings.folder.first().treeUri ?: return@withContext null
        runCatching { covers.coverFor(series.id, chapter, folders.open(uri)) }.getOrNull()
    }

    private companion object {
        const val TAG = "Library"

        fun SeriesEntity.toModel(choices: SeriesSettingsEntity?) = LibrarySeries(
            id = id, title = title, sourceName = sourceName, lang = lang, chapterCount = chapterCount,
            translatedCount = translatedCount, rejectedCount = rejectedCount, coverChapterId = coverChapterId,
            latestChapterModified = latestChapterModified, firstSeen = firstSeen,
            reading = ReadingChoice.of(choices?.readingChoice), autoTranslate = AutoTranslateChoice.of(choices?.autoTranslate),
        )

        fun ChapterEntity.toModel() = LibraryChapter(
            id = id, seriesId = seriesId, title = title, number = number, scanlator = scanlator, pageCount = pageCount,
            isFolder = kind == "FOLDER", translated = translated, rejection = rejection, entryName = entryName,
            lastModified = lastModified,
        )
    }
}

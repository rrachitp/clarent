package dev.rrachitp.mtl.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.core.fixtures.MaliciousZips
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.LibraryPrefs
import dev.rrachitp.mtl.core.model.MihonFolderKind
import dev.rrachitp.mtl.core.model.MihonFolderSettings
import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.core.model.ScanFailure
import dev.rrachitp.mtl.core.model.ScanState
import dev.rrachitp.mtl.core.storage.tree.DocTree
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import dev.rrachitp.mtl.core.storage.tree.FileLocalFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** M03.data.library-sync: scan results land in the database; rescans, removals, translations and lost access. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class LibraryRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val db = MtlDatabase.build(InstrumentationRegistry.getInstrumentation().targetContext, name = null)
    private val settings = FakeSettings()
    private val folders = FakeFolders()

    private fun repo() = DefaultLibraryRepository(db, settings, folders, CoverStore(tmp.newFolder()), kotlinx.coroutines.CoroutineScope(Dispatchers.IO), Dispatchers.IO)

    @After
    fun close() = db.close()

    @Test
    fun scanFillsTheLibraryAndMarksTranslatedChapters() = runBlocking {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"))
        val repo = repo()
        repo.setFolder(root.toURI().toString())
        val done = repo.scanNow() as ScanState.Done
        assertThat(done.series).isEqualTo(4)
        assertThat(done.chapters).isEqualTo(12)

        val series = repo.series.first()
        assertThat(series.map { it.title }).containsExactly("Series 00", "Series 01", "Series 02", "Series 03").inOrder()
        val first = series.first()
        assertThat(first.translatedCount).isEqualTo(1)
        assertThat(first.untranslatedCount).isEqualTo(2)
        assertThat(first.coverChapterId).isNotNull()
        val chapters = repo.chapters(first.id).first()
        assertThat(chapters.map { it.translated }).containsExactly(true, false, false).inOrder()
        assertThat(chapters.map { it.pageCount }).containsExactly(4, 4, 4)
        assertThat(db.library().pageCount()).isEqualTo(48)
    }

    @Test
    fun rescanReadsNothingUnchangedAndDropsDeletedChaptersAndSeries() = runBlocking {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"))
        val repo = repo()
        repo.setFolder(root.toURI().toString())
        repo.scanNow()
        val again = repo.scanNow() as ScanState.Done
        assertThat(again.chaptersRead).isEqualTo(0)

        File(root, "downloads/MangaDex (JA)/Series 00/${FakeMihonLibrary.SCANLATOR}_Chapter 2.cbz").delete()
        File(root, "downloads/Manhuagui (ZH)/Series 03").deleteRecursively()
        val third = repo.scanNow() as ScanState.Done
        assertThat(third.series).isEqualTo(3)
        assertThat(third.chapters).isEqualTo(8)
        assertThat(db.library().chapterCount()).isEqualTo(8)
        assertThat(repo.series.first().first().chapterCount).isEqualTo(2)
    }

    /** M06: the override is per series and outlives rescans, even when the series was gone in between. */
    @Test
    fun readingOrderIsKeptPerSeriesAcrossRescans() = runBlocking {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"))
        val repo = repo()
        repo.setFolder(root.toURI().toString())
        repo.scanNow()
        val first = repo.series.first().first()
        assertThat(first.reading).isEqualTo(ReadingChoice.AUTO)
        repo.setReading(first.id, ReadingChoice.LEFT_TO_RIGHT)
        repo.scanNow()
        assertThat(repo.series.first().map { it.reading }).containsExactly(ReadingChoice.LEFT_TO_RIGHT, ReadingChoice.AUTO, ReadingChoice.AUTO, ReadingChoice.AUTO).inOrder()
        assertThat(repo.series(first.id).first()?.reading).isEqualTo(ReadingChoice.LEFT_TO_RIGHT)

        val dir = File(root, "downloads/MangaDex (JA)/Series 00")
        val away = File(tmp.root, "away")
        assertThat(dir.renameTo(away)).isTrue()
        repo.scanNow()
        assertThat(repo.series.first()).hasSize(3)
        assertThat(away.renameTo(dir)).isTrue()
        repo.scanNow()
        assertThat(repo.series.first().first { it.title == first.title }.reading).isEqualTo(ReadingChoice.LEFT_TO_RIGHT)
    }

    @Test
    fun refusedArchivesAreKeptAsRejectedChapters() = runBlocking {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"))
        File(root, "downloads/MangaDex (JA)/Series 00/Bad_Chapter 50.cbz").writeBytes(MaliciousZips.cases.first().bytes())
        val repo = repo()
        repo.setFolder(root.toURI().toString())
        assertThat((repo.scanNow() as ScanState.Done).rejected).isEqualTo(1)
        val s = repo.series.first().first()
        assertThat(s.rejectedCount).isEqualTo(1)
        assertThat(repo.chapters(s.id).first().last().rejection).contains("UNSAFE_PATH")
    }

    @Test
    fun accessStatesAndScanFailures() = runBlocking {
        val repo = repo()
        assertThat(repo.access.first()).isEqualTo(FolderAccess.NOT_SET)
        assertThat((repo.scanNow() as ScanState.Failed).reason).isEqualTo(ScanFailure.NO_FOLDER)

        val pictures = tmp.newFolder("Pictures")
        assertThat(repo.inspect(pictures.toURI().toString()).kind).isEqualTo(MihonFolderKind.NOT_MIHON)
        repo.setFolder(pictures.toURI().toString())
        assertThat(repo.access.first()).isEqualTo(FolderAccess.OK)
        assertThat((repo.scanNow() as ScanState.Failed).reason).isEqualTo(ScanFailure.NOT_MIHON_FOLDER)

        folders.revoked = true
        repo.recheckAccess()
        assertThat(repo.access.first { it == FolderAccess.LOST }).isEqualTo(FolderAccess.LOST)
        assertThat((repo.scanNow() as ScanState.Failed).reason).isEqualTo(ScanFailure.ACCESS_LOST)
    }

    @Test
    fun inspectRecognisesTheMihonFolder() = runBlocking {
        val root = FakeMihonLibrary.create(tmp.newFolder("Mihon"))
        val i = repo().inspect(root.toURI().toString())
        assertThat(i.kind).isEqualTo(MihonFolderKind.MIHON_ROOT)
        assertThat(i.sourceCount).isEqualTo(2)
        assertThat(i.hasLocal).isTrue()
        assertThat(repo().inspect(File(root, "downloads").toURI().toString()).kind).isEqualTo(MihonFolderKind.DOWNLOADS_FOLDER)
    }

    internal class FakeSettings : LibrarySettingsRepository {
        val f = MutableStateFlow(MihonFolderSettings())
        val p = MutableStateFlow(LibraryPrefs())
        override val folder: Flow<MihonFolderSettings> = f
        override val prefs: Flow<LibraryPrefs> = p

        override suspend fun updateFolder(transform: (MihonFolderSettings) -> MihonFolderSettings) {
            f.value = transform(f.value)
        }

        override suspend fun updatePrefs(transform: (LibraryPrefs) -> LibraryPrefs) {
            p.value = transform(p.value)
        }
    }

    internal class FakeFolders : FolderAccessProvider {
        var revoked = false

        override fun hasAccess(uri: String) = !revoked

        override fun persist(uri: String) = Unit

        override fun release(uri: String) = Unit

        override fun open(uri: String): DocTree {
            if (revoked) throw SecurityException("revoked")
            return FileDocTree(File(java.net.URI(uri)))
        }

        var readOnly = false

        override fun canWrite(uri: String) = !revoked && !readOnly

        override fun local(uri: String) = FileLocalFolder(File(java.net.URI(uri)))

        override fun displayName(uri: String) = File(java.net.URI(uri)).name
    }
}

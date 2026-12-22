package dev.rrachitp.mtl.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.storage.export.ExportFailure
import dev.rrachitp.mtl.core.storage.export.ExportOutcome
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** M10.export.library: from a chapter of the library to `local/`, and back into the library as translated. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ChapterExporterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val db = MtlDatabase.build(InstrumentationRegistry.getInstrumentation().targetContext, name = null)
    private val settings = LibraryRepositoryTest.FakeSettings()
    private val folders = LibraryRepositoryTest.FakeFolders()
    private val pipeline = DataStorePipelineSettings(MemoryPreferences())
    private lateinit var root: File
    private lateinit var library: DefaultLibraryRepository
    private lateinit var exporter: ChapterExporter

    @Before
    fun setUp() = runBlocking {
        root = FakeMihonLibrary.create(tmp.newFolder("Mihon"), FakeMihonLibrary.Spec(translatedSeries = emptySet(), pageWidth = 400, pageHeight = 600))
        library = DefaultLibraryRepository(db, settings, folders, CoverStore(tmp.newFolder()), CoroutineScope(Dispatchers.IO), Dispatchers.IO) { pipeline.nameTemplate.first() }
        exporter = ChapterExporter(db, library, settings, pipeline, folders, ExportCredit("App (machine translation)"))
        library.setFolder(root.toURI().toString())
        library.scanNow()
        Unit
    }

    @After
    fun close() = db.close()

    private suspend fun chapters(series: Int) = library.chapters(library.series.first()[series].id).first()

    private suspend fun copy(chapterId: Long) = exporter.export(chapterId) { original -> original.pages.forEach { p -> page("png") { out -> original.open(p).use { it.copyTo(out) } } } }

    @Test
    fun anExportedChapterIsTranslatedInTheLibrary() = runBlocking {
        val downloads = File(root, "downloads").walkTopDown().map { it.path to it.lastModified() }.toList()
        // A CBZ and an image folder.
        for (c in listOf(chapters(0)[0], chapters(0)[2])) assertThat(copy(c.id)).isInstanceOf(ExportOutcome.Done::class.java)
        assertThat(chapters(0).map { it.translated }).containsExactly(true, false, true).inOrder()
        val dir = File(root, "local/Series 00 [EN]")
        assertThat(dir.list()!!.toList()).containsAtLeast("Team Neko_Chapter 1.cbz", "Team Neko_Chapter 3.cbz", "cover.jpg", "ComicInfo.xml")
        assertThat(File(dir, "cover.jpg").length()).isGreaterThan(500)
        val tree = FileDocTree(dir)
        ChapterArchive.openCbz(tree, tree.children(tree.root).first { it.name == "Team Neko_Chapter 1.cbz" }).use { a ->
            assertThat(a.pages).hasSize(4)
            val info = a.comicInfo!!
            assertThat(listOf(info.title, info.series, info.number, info.translator, info.languageIso, info.manga)).containsExactly("Chapter 1", "Series 00 [EN]", "1", "App (machine translation)", "en", "YesAndRightToLeft").inOrder()
        }
        assertThat(File(root, "downloads").walkTopDown().map { it.path to it.lastModified() }.toList()).isEqualTo(downloads)
    }

    @Test
    fun aNewNameTemplateDoesNotSplitASeries() = runBlocking {
        copy(chapters(0)[0].id)
        pipeline.setNameTemplate("{title} (English)")
        library.scanNow()
        assertThat(chapters(0)[0].translated).isTrue()
        copy(chapters(0)[1].id)
        copy(chapters(1)[0].id)
        assertThat(File(root, "local").list()!!.toList()).containsExactly("Series 00 [EN]", "Series 01 (English)")
        assertThat(chapters(0).count { it.translated }).isEqualTo(2)
        assertThat(chapters(1).count { it.translated }).isEqualTo(1)
    }

    @Test
    fun withoutPermissionOrOriginalNothingIsWritten() = runBlocking {
        val c = chapters(0)[0]
        folders.readOnly = true
        assertThat((copy(c.id) as ExportOutcome.Failed).reason).isEqualTo(ExportFailure.NO_WRITE_ACCESS)
        folders.readOnly = false
        assertThat((copy(-1) as ExportOutcome.Failed).reason).isEqualTo(ExportFailure.NOT_WRITTEN)
        File(root, "downloads").deleteRecursively()
        assertThat(copy(c.id)).isInstanceOf(ExportOutcome.Failed::class.java)
        assertThat(File(root, "local").list()!!.toList()).isEmpty()
    }
}

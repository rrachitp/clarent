package dev.rrachitp.mtl.pipeline

import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.data.ChapterExporter
import dev.rrachitp.mtl.core.data.ChapterSource
import dev.rrachitp.mtl.core.data.CoverStore
import dev.rrachitp.mtl.core.data.DataStoreLibrarySettingsRepository
import dev.rrachitp.mtl.core.data.DataStorePipelineSettings
import dev.rrachitp.mtl.core.data.DataStoreTranslationSettings
import dev.rrachitp.mtl.core.data.DefaultLibraryRepository
import dev.rrachitp.mtl.core.data.ExportCredit
import dev.rrachitp.mtl.core.data.FolderAccessProvider
import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.data.QueueStore
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.fixtures.FakeProvider
import dev.rrachitp.mtl.core.fixtures.FixtureEnglish
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import dev.rrachitp.mtl.core.storage.tree.FileLocalFolder
import dev.rrachitp.mtl.ml.detect.DetectionService
import dev.rrachitp.mtl.ml.inpaint.InpaintService
import dev.rrachitp.mtl.ml.ocr.OcrService
import dev.rrachitp.mtl.ml.runtime.CheckResult
import dev.rrachitp.mtl.ml.runtime.ModelEntry
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.ml.runtime.manifest.ManifestSource
import dev.rrachitp.mtl.ml.runtime.manifest.ModelManifestParser
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.memory.MemorySnapshot
import dev.rrachitp.mtl.ml.runtime.session.ModelRuntime
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ml.runtime.session.OrtInferenceEngine
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import dev.rrachitp.mtl.ml.runtime.store.ModelDiskUsage
import dev.rrachitp.mtl.translate.ProviderChain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.URI

/**
 * M11.real-chapter: the whole job as the app does it, with the app's own services, the real detector and recogniser, and all 14 fixture
 * pages as one chapter; only the translation is given. Afterwards the job's saved texts are compared with what is on the pages.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class RealChapterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private object Folders : FolderAccessProvider {
        override fun hasAccess(uri: String) = true

        override fun persist(uri: String) = Unit

        override fun release(uri: String) = Unit

        override fun open(uri: String) = FileDocTree(File(URI(uri)))

        override fun canWrite(uri: String) = true

        override fun local(uri: String) = FileLocalFolder(File(URI(uri)))

        override fun displayName(uri: String) = "Mihon"
    }

    private object Roomy : MemoryBudget {
        override fun snapshot() = MemorySnapshot(12L shl 30, 8L shl 30, 0, false)
    }

    /** The bundled model list with the files that CI downloaded. */
    private class Models(
        files: Map<String, File>,
    ) : ModelManager {
        private val list = ModelManifestParser.parse(File("../ml/runtime/src/main/assets/models/manifest.json").readText(), "https://example.com").filter { it.id in files }
        private val runtime = ModelRuntime(OrtInferenceEngine(), Roomy, threads = 2)
        private val installed = list.associate { it.id to InstalledModel(it.id, it.version, it.sha256, it.sizeBytes, files.getValue(it.id), 0) }
        override val entries = flowOf(list.map { ModelEntry(it, installed[it.id], DownloadState.None) })
        override val manifestSource = flowOf(ManifestSource.Bundled)

        override suspend fun open(id: String): OpenResult? = list.firstOrNull { it.id == id }?.let { runtime.open(it, installed.getValue(id)) }

        val stillOpen get() = runtime.openSessions.value

        override suspend fun download(id: String) = Unit

        override suspend fun cancel(id: String) = Unit

        override suspend fun delete(id: String) = Unit

        override suspend fun check(id: String): CheckResult = CheckResult.NotInstalled

        override suspend fun diskUsage() = ModelDiskUsage(0, 0, emptyMap())

        override suspend fun applyWifiOnly(wifiOnly: Boolean) = Unit
    }

    private fun model(property: String): File? {
        val file = System.getProperty(property)?.let(::File)?.takeIf { it.isFile }
        if (file == null && System.getProperty("mtl.requireOcr") == "1") throw AssertionError("MTL_REQUIRE_OCR=1 but no model for $property")
        return file
    }

    @Test
    fun fourteenPagesFromMihonToMihon() = runBlocking<Unit> {
        val detector = model("mtl.detectorModel")
        val ocr = model("mtl.ocrModel")
        assumeTrue("no model files", detector != null && ocr != null)
        val pages = FixturePage.inpaint + FixturePage.ocr
        val root = tmp.newFolder("Mihon")
        val chapter = File(root, "downloads/MangaDex (JA)/Test/Chapter 1").apply { mkdirs() }
        File(root, "local").mkdirs()
        pages.forEachIndexed { i, p -> File(chapter, "%03d.%s".format(i, p.file.substringAfterLast('.'))).outputStream().use { out -> p.open().use { it.copyTo(out) } } }

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = MtlDatabase.build(context, name = null)
        val preferences = MemoryPreferences()
        val settings = DataStoreLibrarySettingsRepository(preferences)
        val pipeline = DataStorePipelineSettings(preferences)
        val library = DefaultLibraryRepository(db, settings, Folders, CoverStore(tmp.newFolder()), CoroutineScope(Dispatchers.IO), Dispatchers.IO)
        library.setFolder(root.toURI().toString())
        library.scanNow()
        val store = QueueStore(db)
        store.add(listOf(library.chapters(library.series.first().single().id).first().single().id))
        val job = store.take()!!

        val models = Models(mapOf("comic-detector-v4s" to detector!!, "ppocr-v6s-manga" to ocr!!))
        val fonts = LetteringFonts(context)
        val finisher = PageFinisher(InpaintService(models, Roomy), pipeline, fonts, Roomy)
        val stages = DefaultPageStages(models, DetectionService(models, Roomy), OcrService(models, Roomy), finisher, pipeline, fonts)
        // A sentence the recogniser got wrong still gets an answer, as from a real translator.
        val provider = FakeProvider { _, _, text -> runCatching { FixtureEnglish.of(text) }.getOrDefault("Read: something else") }
        val source = ChapterSource(db, settings, Folders)
        val folder = JobFolder(tmp.newFolder())
        val exporter = ChapterExporter(db, library, settings, pipeline, Folders, ExportCredit("App"))
        val work = ChapterJob(store, source, stages, ProviderChain(listOf(provider)), exporter, pipeline, DataStoreTranslationSettings(preferences), folder)

        assertThat(work.run(job) { null }).isEqualTo(JobResult.Done(0))
        assertThat(models.stillOpen).isEmpty()
        assertThat(folder.bytes()).isEqualTo(0)

        val version = source.facts(job.chapterId).version
        val saved = store.pages(job.copy(version = version), version, pages.size)
        val read = saved.map { PageRecord.fromJson(it.read!!)!! }
        val english = saved.sumOf { p -> PageRecord.texts(p.texts!!)!!.texts.values.count { !it.startsWith("Read:") } }
        println("real chapter: ${read.sumOf { it.blocks.size }} texts read, $english of them exactly, ${provider.requests.size} requests, ${saved.sumOf { it.read!!.length + it.texts!!.length } / saved.size} characters saved per page")
        assertWithMessage("texts read without a mistake").that(english).isAtLeast(120)
        assertThat(provider.requests.size).isAtMost(8)

        val dir = File(root, "local/Test [EN]")
        val tree = FileDocTree(dir)
        ChapterArchive.openCbz(tree, tree.children(tree.root).first { it.name == "Chapter 1.cbz" }).use { a ->
            assertThat(a.pages.size).isAtLeast(pages.size)
            assertThat(a.pages.sumOf { a.probe(it).height }).isEqualTo(pages.sumOf { it.height })
            assertThat(a.open(a.pages[0]).use { BitmapFactory.decodeStream(it) }.width).isEqualTo(pages[0].width)
        }
        db.close()
    }
}

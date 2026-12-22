package dev.rrachitp.mtl.pipeline

import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.data.DataStorePipelineSettings
import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfo
import dev.rrachitp.mtl.core.storage.export.ChapterExport
import dev.rrachitp.mtl.core.storage.export.ChapterWriter
import dev.rrachitp.mtl.core.storage.export.ExportOutcome
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.core.storage.mihon.ChapterArchive
import dev.rrachitp.mtl.core.storage.tree.FileDocTree
import dev.rrachitp.mtl.core.storage.tree.FileLocalFolder
import dev.rrachitp.mtl.ml.inpaint.InpaintService
import dev.rrachitp.mtl.ml.ocr.OcrStats
import dev.rrachitp.mtl.ml.ocr.PageText
import dev.rrachitp.mtl.ml.ocr.ScriptCounts
import dev.rrachitp.mtl.ml.runtime.CheckResult
import dev.rrachitp.mtl.ml.runtime.ModelEntry
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.manifest.ManifestSource
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.memory.MemorySnapshot
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ml.runtime.store.ModelDiskUsage
import dev.rrachitp.mtl.ml.typeset.TextRole
import dev.rrachitp.mtl.translate.BubbleKind
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/** M10.finish: from a translated page to the picture in the archive. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PageFinisherTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val settings = DataStorePipelineSettings(MemoryPreferences())
    private var free = 4096 * MB

    private val finisher by lazy {
        val budget =
            object : MemoryBudget {
                override fun snapshot() = MemorySnapshot(12288 * MB, free, 0, false)
            }
        PageFinisher(InpaintService(NoModels, budget), settings, LetteringFonts(ApplicationProvider.getApplicationContext<Context>()), budget)
    }

    internal object NoModels : ModelManager {
        override val entries = flowOf(emptyList<ModelEntry>())
        override val manifestSource = flowOf(ManifestSource.Bundled)

        override suspend fun open(id: String): OpenResult? = null

        override suspend fun download(id: String) = Unit

        override suspend fun cancel(id: String) = Unit

        override suspend fun delete(id: String) = Unit

        override suspend fun check(id: String): CheckResult = CheckResult.NotInstalled

        override suspend fun diskUsage() = ModelDiskUsage(0, 0, emptyMap())

        override suspend fun applyWifiOnly(wifiOnly: Boolean) = Unit
    }

    private fun text(p: FixturePage) = PageText(p.width, p.height, p.blocks, TextLanguage.JAPANESE, ReadingDirection.RIGHT_TO_LEFT, ScriptCounts(0, 0, 0, 0), OcrStats(0, 0, 0, 0, 0, 0, 0))

    private fun file(p: FixturePage) = File(tmp.root, p.file).also { f -> if (!f.exists()) p.open().use { i -> f.outputStream().use { i.copyTo(it) } } }

    private class Pictures : PageSink {
        val out = ArrayList<Pair<String, ByteArray>>()

        override suspend fun page(
            extension: String,
            write: (java.io.OutputStream) -> Unit,
        ) {
            out += extension to ByteArrayOutputStream().also(write).toByteArray()
        }
    }

    private fun finish(
        p: FixturePage,
        texts: Map<Int, String>,
        sink: PageSink,
    ) = runBlocking { finisher.finish(file(p), p.bubbles, text(p), texts, sink) }

    @Test
    fun aPageWithoutTranslationsIsCopiedBitForBit() {
        for (p in listOf(FixturePage.inpaint[0], FixturePage.inpaint[1])) {
            val sink = Pictures()
            val r = finish(p, mapOf(0 to " "), sink) as FinishOutcome.Done
            assertThat(r.page.composed.copied).isTrue()
            assertThat(sink.out.single().first).isEqualTo(p.file.substringAfterLast('.'))
            assertThat(sink.out.single().second).isEqualTo(file(p).readBytes())
        }
    }

    /** M11.fix.page-closed: the job deletes the page's file next, and Windows deletes no file that is still open (CI run 51064966760). */
    @Test
    fun thePageFileIsClosedAfterwards() {
        for (p in FixturePage.inpaint) {
            val file = file(p)
            finish(p, p.english, Pictures())
            val open = File("/proc/self/fd").listFiles().orEmpty().count { runCatching { it.canonicalPath }.getOrNull() == file.canonicalPath }
            assertWithMessage("${p.file} is still open").that(open).isEqualTo(0)
            assertWithMessage("${p.file} can be deleted").that(file.delete()).isTrue()
        }
    }

    @Test
    fun withoutEnoughMemoryNothingIsWritten() {
        free = 20 * MB
        val sink = Pictures()
        assertThat(finish(FixturePage.inpaint[0], FixturePage.inpaint[0].english, sink)).isInstanceOf(FinishOutcome.Refused::class.java)
        assertThat(sink.out).isEmpty()
    }

    @Test
    fun soundEffectsWithANoteStayInTheArtwork() {
        val p = FixturePage.inpaint[0]
        val r = finish(p, p.english, Pictures()) as FinishOutcome.Done
        val effects = r.page.lettering.items.filter { it.role == TextRole.SOUND_EFFECT }.map { it.order }
        assertThat(effects).isNotEmpty()
        assertThat(r.page.removal!!.page.stats.methods.keys).containsNoneIn(effects)
        runBlocking { settings.updateLettering { it.copy(soundEffects = SoundEffectMode.TRANSLATE) } }
        assertThat((finish(p, p.english, Pictures()) as FinishOutcome.Done).page.removal!!.page.stats.methods.keys).containsAtLeastElementsIn(effects)
    }

    @Test
    fun theTranslatorGetsWhatTheSettingAsksFor() {
        val p = FixturePage.inpaint[0]
        val all = PageScript.of("7", text(p), p.bubbles, SoundEffectMode.NOTE)
        assertThat(all.id).isEqualTo("7")
        assertThat(all.bubbles.map { it.id }).isEqualTo(p.blocks.map { it.order })
        assertThat(all.bubbles.all { it.maxChars!! >= 8 }).isTrue()
        val kept = PageScript.of("7", text(p), p.bubbles, SoundEffectMode.KEEP).bubbles
        assertThat(kept.map { it.text }).doesNotContain("ドン")
        // Captions are always translated.
        assertThat(kept.filter { it.kind == BubbleKind.FREE }.map { it.text }).containsExactly("同じ頃、北の森では")
    }

    /** All four pages into one archive, the strip in several parts, read back as Mihon would. */
    @Test
    fun aChapterGoesFromPagesToTheArchive() {
        val pages = FixturePage.inpaint
        val outcome =
            runBlocking {
                ChapterWriter(FileLocalFolder(tmp.root)).export(ChapterExport("Test [EN]", "Chapter 1", ComicInfo(title = "Chapter 1"), ComicInfo(series = "Test [EN]"))) {
                    for (p in pages) assertThat(finisher.finish(file(p), p.bubbles, text(p), p.english, this)).isInstanceOf(FinishOutcome.Done::class.java)
                }
            } as ExportOutcome.Done
        val tree = FileDocTree(File(tmp.root, "local/Test [EN]"))
        ChapterArchive.openCbz(tree, tree.children(tree.root).first { it.name == outcome.fileName }).use { a ->
            assertThat(a.pages).hasSize(outcome.pages)
            val sizes = a.pages.map { p -> a.probe(p).let { it.width to it.height } }
            assertThat(sizes.take(3)).isEqualTo(pages.take(3).map { it.width to it.height })
            assertThat(sizes.drop(3).sumOf { it.second }).isEqualTo(pages[3].height)
            assertThat(a.open(a.pages[0]).use { BitmapFactory.decodeStream(it) }.width).isEqualTo(1080)
        }
    }

    private companion object {
        const val MB = 1024L * 1024
    }
}

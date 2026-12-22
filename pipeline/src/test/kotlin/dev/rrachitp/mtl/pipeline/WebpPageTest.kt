package dev.rrachitp.mtl.pipeline

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.data.DataStorePipelineSettings
import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.inpaint.InpaintService
import dev.rrachitp.mtl.ml.ocr.OcrStats
import dev.rrachitp.mtl.ml.ocr.PageText
import dev.rrachitp.mtl.ml.ocr.ScriptCounts
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.memory.MemorySnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * M11.fix.webp-region: Android decodes parts of WebP pictures from an even row and column on, so it returns a column or a row more
 * than asked for. The user's first real chapter stopped at "94 x 173 pixels for PixelRect(x=625, y=116, width=93, height=173)".
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class WebpPageTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun webp(
        bitmap: Bitmap,
        format: Bitmap.CompressFormat,
    ) = tmp.newFile().also { f -> f.outputStream().use { bitmap.compress(format, 90, it) } }

    @Test
    fun everyPartIsExactlyWhatWasAskedFor() {
        val w = 120
        val h = 90
        // Every pixel says where it is.
        val pixels = IntArray(w * h) { (0xFF shl 24) or ((it % w) shl 16) or ((it / w) shl 8) or 7 }
        val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        for (format in listOf(Bitmap.CompressFormat.WEBP_LOSSLESS, Bitmap.CompressFormat.PNG)) {
            BitmapPageSource.open(webp(bitmap, format)).use { page ->
                for (x in 20..21) {
                    for (y in 30..31) {
                        for ((width, height) in listOf(33 to 40, 34 to 41, 1 to 1, w - x to h - y)) {
                            val r = PixelRect(x, y, width, height)
                            val part = page.decode(r, 1)
                            assertWithMessage("$format $r").that(part.width to part.height).isEqualTo(width to height)
                            assertWithMessage("$format $r").that(part.argb).isEqualTo(IntArray(width * height) { pixels[(y + it / width) * w + x + it % width] })
                        }
                    }
                }
            }
        }
    }

    @Test
    fun aChapterOfWebpPagesIsFinished() = runBlocking<Unit> {
        val budget =
            object : MemoryBudget {
                override fun snapshot() = MemorySnapshot(12288 * MB, 4096 * MB, 0, false)
            }
        val finisher = PageFinisher(InpaintService(PageFinisherTest.NoModels, budget), DataStorePipelineSettings(MemoryPreferences()), LetteringFonts(ApplicationProvider.getApplicationContext()), budget)
        for (p in FixturePage.inpaint) {
            val file: File = p.open().use { webp(BitmapFactory.decodeStream(it), Bitmap.CompressFormat.WEBP_LOSSY) }
            val text = PageText(p.width, p.height, p.blocks, TextLanguage.JAPANESE, ReadingDirection.RIGHT_TO_LEFT, ScriptCounts(0, 0, 0, 0), OcrStats(0, 0, 0, 0, 0, 0, 0))
            val heights = ArrayList<Int>()
            val sink = PageSink { _, write -> heights += ByteArrayOutputStream().also(write).toByteArray().let { BitmapFactory.decodeByteArray(it, 0, it.size).height } }
            assertWithMessage(p.file).that(finisher.finish(file, p.bubbles, text, p.english, sink)).isInstanceOf(FinishOutcome.Done::class.java)
            // A strip is cut into parts: no row twice, none missing.
            assertWithMessage(p.file).that(heights.sum()).isEqualTo(p.height)
        }
    }

    private companion object {
        const val MB = 1024L * 1024
    }
}

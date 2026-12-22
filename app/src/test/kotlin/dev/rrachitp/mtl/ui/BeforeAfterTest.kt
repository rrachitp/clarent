package dev.rrachitp.mtl.ui

import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.fixtures.InpaintFixtures
import dev.rrachitp.mtl.feature.devtools.DetectionOverlayViewModel
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.inpaint.PageCleaner
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.ocr.TextLine
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * M09.before-after: every fixture page before and after text removal, side by side, through Android's own decoder and drawing
 * (Fast setting; the CI artifact inpaint-metrics has the model's pages). Saved as M09_before_after_*.png.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BeforeAfterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun everyFixturePageBeforeAndAfter() {
        for (p in InpaintFixtures.pages) {
            val file = tmp.newFile(p.file)
            InpaintFixtures.stream(p.file).use { i -> file.outputStream().use { i.copyTo(it) } }
            val before = BitmapFactory.decodeFile(file.path)
            val texts =
                p.objects.mapIndexed { i, o ->
                    fun box(b: List<Float>) = Box(b[0], b[1], b[2], b[3])
                    TextBlock(i, i, null, TextKind.DIALOGUE, box(o.box), o.vertical, o.lineBoxes.map { TextLine(box(it), "", 1f) }, 1f)
                }
            val cleaned = BitmapPageSource.open(file).use { src -> runBlocking { PageCleaner().clean(src, texts) } }
            val after = DetectionOverlayViewModel.withoutText(before.asImageBitmap(), cleaned).asAndroidBitmap()

            // Every dialogue on plain ground is the clean page again.
            val truth = InpaintFixtures.stream(p.clean).use { BitmapFactory.decodeStream(it) }
            for (o in p.objects.filter { it.kind == "dialogue" && it.fill != "tone" }) {
                val x = ((o.box[0] + o.box[2]) / 2).toInt()
                val worst = (o.box[1].toInt() until o.box[3].toInt()).maxOf { y -> abs((after.getPixel(x, y) and 0xFF) - (truth.getPixel(x, y) and 0xFF)) }
                assertWithMessage("${p.file} ${o.text}").that(worst).isLessThan(32)
            }
            val both = android.graphics.Bitmap.createBitmap(2 * before.width + 20, before.height, android.graphics.Bitmap.Config.ARGB_8888)
            Canvas(both).run {
                drawBitmap(before, 0f, 0f, null)
                drawBitmap(after, before.width + 20f, 0f, null)
            }
            assertThat(cleaned.stats.methods).hasSize(p.objects.size)
            both.captureRoboImage("build/outputs/roborazzi/M09_before_after_${p.file.substringBeforeLast('.')}.png")
        }
    }
}

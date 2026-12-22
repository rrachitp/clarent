package dev.rrachitp.mtl.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.model.LetteringFont
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.inpaint.PageCleaner
import dev.rrachitp.mtl.ml.typeset.LetteringRenderer
import dev.rrachitp.mtl.ml.typeset.LetteringStatus
import dev.rrachitp.mtl.ml.typeset.PageComposer
import dev.rrachitp.mtl.ml.typeset.PageLetterer
import dev.rrachitp.mtl.ml.typeset.PageLettering
import dev.rrachitp.mtl.ml.typeset.PaintMeasurer
import dev.rrachitp.mtl.ml.typeset.TextRole
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

/**
 * M10.typeset.fixtures: English on all 14 fixture pages (132 texts), drawn with Android's own text engine. Nothing may leave its
 * bubble, no word may be lost, and the size must stay readable. Before/after pictures: build/reports/lettering.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class FixtureLetteringTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val report = File("build/reports/lettering").apply { mkdirs() }
    private val fonts = LetteringFonts(ApplicationProvider.getApplicationContext<Context>())

    private class Made(
        val lettering: PageLettering,
        val before: Bitmap,
        val after: Bitmap,
        val parts: Int,
    )

    private fun make(
        p: FixturePage,
        style: LetteringSettings,
    ): Made = runBlocking {
        val file = File(tmp.root, p.file).also { f -> p.open().use { i -> f.outputStream().use { i.copyTo(it) } } }
        val dialogue = fonts.typeface(style.font)
        val effects = fonts.soundEffects()
        BitmapPageSource.open(file).use { src ->
            val clean = PageCleaner().clean(src, p.blocks.filter { PageScript.isRemoved(it, style.soundEffects) })
            val english = p.english.filterKeys { o -> PageScript.isTranslated(p.blocks[o], style.soundEffects) }
            val lettering = PageLetterer(PaintMeasurer(dialogue, style.capitals), PaintMeasurer(effects, style.capitals), style).letter(src, p.bubbles, p.blocks, english, clean)
            val parts = ArrayList<Bitmap>()
            PageComposer(LetteringRenderer(dialogue, effects)).compose(
                file,
                clean,
                lettering,
                PageSink { ext, write ->
                    assertThat(ext).isEqualTo("jpg")
                    val bytes = ByteArrayOutputStream().also(write).toByteArray()
                    parts += BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                },
            )
            val after = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
            var y = 0f
            for (b in parts) {
                Canvas(after).drawBitmap(b, 0f, y, null)
                y += b.height
            }
            assertThat(y.toInt()).isEqualTo(p.height)
            Made(lettering, BitmapFactory.decodeFile(file.path), after, parts.size)
        }
    }

    private fun save(
        name: String,
        m: Made,
    ) {
        val both = Bitmap.createBitmap(2 * m.before.width + 20, m.before.height, Bitmap.Config.ARGB_8888)
        Canvas(both).run {
            drawBitmap(m.before, 0f, 0f, null)
            drawBitmap(m.after, m.before.width + 20f, 0f, null)
        }
        File(report, "$name.jpg").outputStream().use { both.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }

    private fun letters(s: String) = s.filter { it.isLetterOrDigit() }.uppercase()

    /** Pixels of the bubble's outline and beyond that lettering touched. */
    private fun spill(
        p: FixturePage,
        m: Made,
        order: Int,
    ): Int {
        val b = p.bubbleOf(order)!!.box
        val item = m.lettering.items.first { it.order == order }.bounds
        var n = 0
        for (y in item.top.toInt().coerceAtLeast(0) until item.bottom.toInt().coerceAtMost(p.height)) {
            for (x in item.left.toInt().coerceAtLeast(0) until item.right.toInt().coerceAtMost(p.width)) {
                val inside = x >= b.left && x < b.right && y >= b.top && y < b.bottom
                if (!inside && abs((m.before.getPixel(x, y) shr 8 and 0xFF) - (m.after.getPixel(x, y) shr 8 and 0xFF)) > 60) n++
            }
        }
        return n
    }

    private fun check(
        name: String,
        pages: List<FixturePage>,
        style: LetteringSettings,
    ): String {
        val log = StringBuilder()
        var divided = 0
        var texts = 0
        for (p in pages) {
            val m = make(p, style)
            save("$name-${p.file.substringBeforeLast('.')}", m)
            for (item in m.lettering.items) {
                texts++
                val drawn = item.lines.joinToString("") { it.text }
                log.appendLine("$name ${p.file} ${item.role} ${item.status} ${"%.1f".format(item.size)} px${if (item.turned) " turned" else ""}: ${item.lines.joinToString(" / ") { it.text }}")
                assertWithMessage("${p.file}: every word is there").that(letters(drawn)).isEqualTo(letters(p.english.getValue(item.order)))
                if (item.status == LetteringStatus.DIVIDED) divided++
                assertWithMessage("${p.file} $drawn").that(item.status).isAnyOf(LetteringStatus.FITS, LetteringStatus.DIVIDED)
                if (item.role == TextRole.DIALOGUE) assertWithMessage("${p.file} '$drawn' leaves its bubble").that(spill(p, m, item.order)).isEqualTo(0)
            }
        }
        log.appendLine("$name: $texts texts, $divided with a divided word")
        File(report, "$name.txt").writeText(log.toString())
        println(log)
        assertWithMessage("divided words\n$log").that(divided).isAtMost(texts / 10)
        return log.toString()
    }

    @Test
    fun everyFixturePage() {
        check("lettering", FixturePage.inpaint + FixturePage.ocr, LetteringSettings())
    }

    @Test
    fun soundEffectsReplaced() {
        check("effects", FixturePage.inpaint, LetteringSettings(soundEffects = SoundEffectMode.TRANSLATE))
    }

    @Test
    fun soundEffectsKeptAndLowerCase() {
        val log = check("kept", FixturePage.inpaint.take(1), LetteringSettings(font = LetteringFont.PATRICK_HAND, capitals = false, soundEffects = SoundEffectMode.KEEP))
        assertThat(log).doesNotContain("SOUND_EFFECT")
        assertThat(log).contains("Hey, do")
    }
}

package dev.rrachitp.mtl

import dev.rrachitp.mtl.core.fixtures.FixtureEnglish
import dev.rrachitp.mtl.core.fixtures.InpaintFixtures
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.Bubble
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.ocr.OcrStats
import dev.rrachitp.mtl.ml.ocr.PageText
import dev.rrachitp.mtl.ml.ocr.ScriptCounts
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.ocr.TextLine
import java.io.File

/** The text removal fixture pages as if they had been detected, read and translated: M10's tests need no model for that. */
class EnglishPage(
    private val page: InpaintFixtures.Page,
) {
    val name: String get() = page.file

    val bubbles: List<Bubble> = page.objects.mapIndexedNotNull { i, o -> o.bubble?.let { Bubble(i, box(it), 1f) } }

    private val blocks =
        page.objects.mapIndexed { i, o ->
            TextBlock(i, i, if (o.bubble == null) null else i, if (o.kind == "dialogue") TextKind.DIALOGUE else TextKind.FREE, box(o.box), o.vertical, o.lineBoxes.mapIndexed { n, l -> TextLine(box(l), if (n == 0) o.text else "", 1f) }, 1f)
        }

    val text = PageText(page.width, page.height, blocks, TextLanguage.JAPANESE, ReadingDirection.RIGHT_TO_LEFT, ScriptCounts(), OcrStats(blocks.size, 0, blocks.size, 0, 0, 0, 0))

    val english: Map<Int, String> = page.objects.mapIndexed { i, o -> i to FixtureEnglish.of(o.text) }.toMap()

    fun copyTo(dir: File): File = File(dir, page.file).also { f -> if (!f.exists()) InpaintFixtures.stream(page.file).use { i -> f.outputStream().use { i.copyTo(it) } } }

    companion object {
        private fun box(b: List<Float>) = Box(b[0], b[1], b[2], b[3])

        val all: List<EnglishPage> by lazy { InpaintFixtures.pages.map(::EnglishPage) }
    }
}

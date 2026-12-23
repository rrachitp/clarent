package dev.rrachitp.mtl.pipeline

import dev.rrachitp.mtl.core.fixtures.FixtureEnglish
import dev.rrachitp.mtl.core.fixtures.InpaintFixtures
import dev.rrachitp.mtl.core.fixtures.OcrFixtures
import dev.rrachitp.mtl.core.fixtures.QualityFixtures
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.Bubble
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.ocr.TextLine
import dev.rrachitp.mtl.ml.typeset.Lettering
import dev.rrachitp.mtl.ml.typeset.LetteringStatus
import java.io.InputStream

/** A fixture page with its true boxes and texts, as if detected and read, and its English. */
internal class FixturePage(
    val file: String,
    val width: Int,
    val height: Int,
    val bubbles: List<Bubble>,
    val blocks: List<TextBlock>,
    val open: () -> InputStream,
) {
    val english: Map<Int, String> = blocks.associate { it.order to FixtureEnglish.of(it.text) }

    fun bubbleOf(order: Int): Bubble? = blocks.first { it.order == order }.bubbleId?.let { id -> bubbles.first { it.id == id } }

    companion object {
        private fun box(b: List<Float>) = Box(b[0], b[1], b[2], b[3])

        private fun page(
            file: String,
            width: Int,
            height: Int,
            objects: List<Triple<String, List<Float>?, TextBlock>>,
            open: () -> InputStream,
        ): FixturePage {
            val bubbles = objects.mapIndexedNotNull { i, (_, b, _) -> b?.let { Bubble(i, box(it), 1f) } }
            val blocks = objects.mapIndexed { i, (kind, b, t) -> t.copy(order = i, regionId = i, bubbleId = if (b == null) null else i, kind = if (kind == "dialogue") TextKind.DIALOGUE else TextKind.FREE) }
            return FixturePage(file, width, height, bubbles, blocks, open)
        }

        private fun block(
            text: String,
            box: List<Float>,
            vertical: Boolean,
            lines: List<List<Float>>,
        ) = TextBlock(0, 0, null, TextKind.FREE, box(box), vertical, lines.mapIndexed { i, l -> TextLine(box(l), if (i == 0) text else "", 1f) }, 1f)

        val inpaint: List<FixturePage> by lazy {
            InpaintFixtures.pages.map { p ->
                page(p.file, p.width, p.height, p.objects.map { Triple(it.kind, it.bubble, block(it.text, it.box, it.vertical, it.lineBoxes)) }) { InpaintFixtures.stream(p.file) }
            }
        }

        val quality: List<FixturePage> by lazy {
            QualityFixtures.pages.map { p ->
                page(p.file, p.width, p.height, p.objects.map { Triple(it.kind, it.bubble, block(it.text, it.box, it.vertical, it.lineBoxes)) }) { QualityFixtures.stream(p.file) }
            }
        }

        val drawings: List<FixturePage> by lazy {
            QualityFixtures.drawings.map { p ->
                page(p.file, p.width, p.height, p.objects.map { Triple(it.kind, it.bubble, block(it.text, it.box, it.vertical, it.lineBoxes)) }) { QualityFixtures.drawing(p.file) }
            }
        }

        val ocr: List<FixturePage> by lazy {
            OcrFixtures.pages.map { p ->
                page(p.file, p.width, p.height, p.objects.map { Triple(it.kind, it.bubble, block(it.text, it.box, p.vertical, it.lineBoxes)) }) { OcrFixtures.stream(p.file) }
            }
        }
    }
}

/**
 * Placed well: at a comfortable size, or with whole words a little below it (M11.fix.whole-words: before a word is divided, the text may
 * get down to 0.8 of the smallest comfortable size, 13.4 px on a page 1080 px wide).
 */
internal fun Lettering.isReadable(p: FixturePage) = status == LetteringStatus.FITS || status == LetteringStatus.DIVIDED || (status == LetteringStatus.SMALL && size >= 0.0123f * p.width && lines.none { it.text.endsWith("-") })

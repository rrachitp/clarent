package dev.rrachitp.mtl.ml.ocr

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.Bubble
import dev.rrachitp.mtl.ml.detect.DecodeBudget
import dev.rrachitp.mtl.ml.detect.DetectionRefusedException
import dev.rrachitp.mtl.ml.detect.DetectionStats
import dev.rrachitp.mtl.ml.detect.PageDetection
import dev.rrachitp.mtl.ml.detect.PageSource
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.detect.TextRegion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test

/** M06.page-reader: regions to ordered blocks with a fake recogniser (letters are squares, texts are scripted). */
class PageReaderTest {
    /** 1000 x 1400, white, with columns of 20 px squares. */
    private class Page : PageSource {
        override val width = 1000
        override val height = 1400
        val argb = IntArray(width * height) { -1 }
        val decoded = ArrayList<PixelRect>()

        fun square(
            x: Int,
            y: Int,
        ) {
            for (yy in y until y + 20) for (xx in x until x + 20) argb[yy * width + xx] = 0xFF shl 24
        }

        fun columns(
            x: Int,
            y: Int,
            lines: Int,
            n: Int,
        ) = apply { for (l in 0 until lines) for (k in 0 until n) square(x + l * 30, y + k * 22) }

        override fun decode(
            rect: PixelRect,
            sampleSize: Int,
        ): Pixels {
            decoded += rect
            val w = (rect.width + sampleSize - 1) / sampleSize
            val h = (rect.height + sampleSize - 1) / sampleSize
            return Pixels(w, h, IntArray(w * h) { argb[(rect.y + it / w * sampleSize) * width + rect.x + it % w * sampleSize] })
        }
    }

    private val stats = DetectionStats(1, 1, 0, 0, 0, 0, 0, 0)

    private fun region(
        id: Int,
        x: Int,
        y: Int,
        lines: Int,
        n: Int,
        kind: TextKind = TextKind.DIALOGUE,
        bubble: Int? = null,
    ) = TextRegion(id, Box(x - 4f, y - 4f, x + lines * 30f - 6, y + n * 22f + 2), 0.9f, kind, bubble)

    private fun page() = Page().columns(100, 100, 2, 6).columns(700, 120, 2, 6).columns(400, 900, 2, 6)

    private fun detection(vararg extra: TextRegion) = PageDetection(
        1000,
        1400,
        listOf(Bubble(0, Box(80f, 80f, 180f, 260f), 0.9f)),
        listOf(region(0, 100, 100, 2, 6, bubble = 0), region(1, 700, 120, 2, 6), region(2, 400, 900, 2, 6)) + extra,
        stats,
    )

    private fun scripted(vararg texts: LineText): LineRecognizer {
        val left = ArrayDeque(texts.toList())
        return LineRecognizer { left.removeFirst() }
    }

    private fun t(
        s: String,
        c: Float = 0.95f,
    ) = LineText(s, c)

    @Test
    fun blocksComeInReadingOrderWithLinesJoined() = runBlocking {
        val r = PageReader(scripted(t("左の"), t("吹き出し"), t("右の"), t("ふきだし"), t("下の"), t("せりふ"))).read(page(), detection())
        assertThat(r.language).isEqualTo(TextLanguage.JAPANESE)
        assertThat(r.direction).isEqualTo(ReadingDirection.RIGHT_TO_LEFT)
        assertThat(r.blocks.map { it.text }).containsExactly("右のふきだし", "左の吹き出し", "下のせりふ").inOrder()
        assertThat(r.blocks.map { it.order }).containsExactly(0, 1, 2).inOrder()
        assertThat(r.blocks[1].bubbleId).isEqualTo(0)
        assertThat(r.blocks[1].vertical).isTrue()
        // the first line is the right column, in page pixels
        assertThat(r.blocks[1].lines.map { it.box.left.toInt() + 3 }).containsExactly(130, 100).inOrder()
        assertThat(r.stats.dropped).isEqualTo(0)
    }

    @Test
    fun theSeriesOverrideChangesTheOrder() = runBlocking {
        val r = PageReader(scripted(t("左の"), t("a"), t("右の"), t("b"), t("下の"), t("c"))).read(page(), detection(), ReadingHints(ReadingChoice.LEFT_TO_RIGHT))
        assertThat(r.direction).isEqualTo(ReadingDirection.LEFT_TO_RIGHT)
        assertThat(r.blocks.map { it.regionId }).containsExactly(0, 1, 2).inOrder()
    }

    /** The detector's false alarms outside bubbles (M05 on the phone): empty, unsure or textured regions disappear. */
    @Test
    fun unreadableRegionsAreDropped() = runBlocking {
        val p = page().columns(100, 700, 1, 6).columns(200, 1100, 1, 6).columns(800, 700, 1, 6)
        val d =
            detection(
                region(3, 100, 700, 1, 6, TextKind.FREE),
                region(4, 200, 1100, 1, 6, TextKind.FREE),
                region(5, 600, 1200, 1, 6, TextKind.FREE),
                region(6, 800, 700, 1, 6, TextKind.FREE),
            )
        // A doubtful region is read several times, so the answer goes by the place.
        val reader =
            PageReader(
                LineRecognizer {
                    val at = p.decoded.last()
                    when {
                        at.x < 150 && at.y > 600 -> t("ト", 0.55f)
                        at.x < 250 && at.y > 1000 -> t("十十十十十十十十十十", 0.8f)
                        at.x > 750 && at.y > 600 -> t("…!", 0.9f)
                        else -> t("の")
                    }
                },
            )
        val r = reader.read(p, d)
        assertThat(r.blocks.map { it.regionId }).containsExactly(0, 1, 2)
        assertThat(r.stats.dropped).isEqualTo(4)
        assertThat(r.stats.regions).isEqualTo(7)
    }

    /** M11.fix.skipped-text: the detector's box ended in the first column, and the other one stayed on the page unread. */
    @Test
    fun aBoxThatCutsTheTextIsLookedBeyond() = runBlocking<Unit> {
        val p = Page().columns(300, 300, 2, 6)
        // Every column answers with its position; only the whole text has both.
        val reader = PageReader(LineRecognizer { line -> if (line.height > line.width) t("横") else t("縦書きの列") })
        val part = TextRegion(0, Box(296f, 296f, 338f, 400f), 0.9f, TextKind.DIALOGUE, 0)
        val r = reader.read(p, PageDetection(1000, 1400, listOf(Bubble(0, Box(270f, 270f, 380f, 470f), 0.9f)), listOf(part), stats))
        val block = r.blocks.single()
        assertThat(block.lines).hasSize(2)
        assertThat(block.box.right).isAtLeast(350f)
        assertThat(block.box.bottom).isAtLeast(430f)
    }

    /** What the detector was unsure of counts only if it reads clearly; artwork must stay artwork. */
    @Test
    fun unsureRegionsMustReadClearly() = runBlocking<Unit> {
        val p = Page().columns(100, 100, 1, 6).columns(400, 100, 1, 6).columns(700, 100, 1, 6)
        val d = PageDetection(1000, 1400, emptyList(), emptyList(), stats, unsure = listOf(region(0, 100, 100, 1, 6), region(1, 400, 100, 1, 6), region(2, 700, 100, 1, 6)).map { it.copy(score = 0.3f) })
        // Each is read once to see whether it looks like text at all, and then properly.
        val r = PageReader(scripted(t("これで終わり", 0.97f), t("これで終わり", 0.97f), t("これで終わり", 0.8f), t("これで終わり", 0.8f), t("十", 0.99f))).read(p, d)
        assertThat(r.blocks.map { it.regionId }).containsExactly(0)
    }

    /** M11.fix.text-on-drawings: what the closer look is sure of need not read quite as clearly as a mere guess. */
    @Test
    fun whatTheCloserLookFoundMayReadALittleWorse() = runBlocking<Unit> {
        fun read(score: Float) = runBlocking {
            val found = PageDetection(1000, 1400, emptyList(), emptyList(), stats, unsure = listOf(region(0, 100, 100, 1, 6).copy(score = score)))
            PageReader(LineRecognizer { t("これで終わり", 0.8f) }).read(Page().columns(100, 100, 1, 6), found).blocks.size
        }
        assertThat(read(0.7f)).isEqualTo(1)
        assertThat(read(0.3f)).isEqualTo(0)
    }

    /** M11.fix.text-on-drawings: lines drawn right through the text leave no gaps between its columns. */
    @Test
    fun textOnADrawingIsDividedEvenly() = runBlocking<Unit> {
        val p = Page().columns(300, 300, 3, 8)
        for (y in 280..480 step 9) for (x in 250..420) p.argb[y * 1000 + x] = 0xFF shl 24
        val asked = ArrayList<Pair<Int, Int>>()
        // Only a crop about one letter wide reads as text.
        val reader =
            PageReader(
                LineRecognizer { line ->
                    asked += line.width to line.height
                    if (line.height in 24..32 && line.width > 150) t("縦書きの列") else t("ノ", 0.3f)
                },
            )
        val block = reader.read(p, PageDetection(1000, 1400, emptyList(), listOf(region(0, 300, 300, 3, 8, TextKind.FREE)), stats)).blocks.single()
        assertThat(block.vertical).isTrue()
        assertThat(block.lines).hasSize(3)
        assertThat(block.lines.map { it.box.left }).isInOrder(reverseOrder<Float>())
        assertThat(asked.size).isAtMost(60)
    }

    @Test
    fun memoryRefusalAndCancellationStopThePage() {
        assertThrows(DetectionRefusedException::class.java) { runBlocking { PageReader(scripted()).read(page(), detection(), budget = DecodeBudget { "full" }) } }
        val p = page()
        assertThrows(CancellationException::class.java) {
            runBlocking {
                val scope = currentCoroutineContext()
                PageReader(scripted(t("の"), t("の"))).read(p, detection(), onProgress = { _, _ -> scope.cancel() })
            }
        }
        assertThat(p.decoded).hasSize(1)
    }

    @Test
    fun aPageWithoutTextIsEmptyNotAnError() = runBlocking {
        val r = PageReader(scripted()).read(page(), PageDetection(1000, 1400, emptyList(), emptyList(), stats))
        assertThat(r.blocks).isEmpty()
        assertThat(r.language).isEqualTo(TextLanguage.UNKNOWN)
    }
}

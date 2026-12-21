package dev.rrachitp.mtl.feature.devtools

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.Bubble
import dev.rrachitp.mtl.ml.detect.DetectionStats
import dev.rrachitp.mtl.ml.detect.PageDetection
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.detect.TextRegion
import dev.rrachitp.mtl.ml.ocr.OcrOutcome
import dev.rrachitp.mtl.ml.ocr.OcrStats
import dev.rrachitp.mtl.ml.ocr.PageText
import dev.rrachitp.mtl.ml.ocr.ScriptCounts
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.ocr.TextLine
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class OverlayTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun labelsTieDialogueToItsBubble() {
        val d =
            PageDetection(
                1000,
                1400,
                bubbles = listOf(Bubble(0, Box(0f, 0f, 100f, 100f), 0.9f), Bubble(1, Box(0f, 200f, 100f, 300f), 0.9f)),
                texts =
                listOf(
                    TextRegion(0, Box(10f, 10f, 90f, 90f), 0.9f, TextKind.DIALOGUE, 0),
                    TextRegion(1, Box(500f, 100f, 600f, 150f), 0.8f, TextKind.FREE, null),
                    TextRegion(2, Box(10f, 210f, 90f, 290f), 0.9f, TextKind.DIALOGUE, 1),
                    TextRegion(3, Box(700f, 700f, 800f, 800f), 0.7f, TextKind.DIALOGUE, null),
                    TextRegion(4, Box(500f, 900f, 600f, 950f), 0.8f, TextKind.FREE, null),
                ),
                stats = DetectionStats(1, 1, 5, 300, 1, 310, 1000, 12),
            )
        val r = OverlayResult.from(d, "m on CPU")
        assertThat(r.boxes.map { it.label }).containsExactly("B1", "B2", "D1", "F1", "D2", "D?", "F2").inOrder()
        assertThat(r.count(OverlayKind.BUBBLE)).isEqualTo(2)
        assertThat(r.count(OverlayKind.DIALOGUE)).isEqualTo(3)
        assertThat(r.count(OverlayKind.FREE)).isEqualTo(2)
        assertThat(r.totalMs).isEqualTo(310)
    }

    @Test
    fun readTextIsNumberedInReadingOrder() {
        val block = TextBlock(0, 4, 1, TextKind.DIALOGUE, Box(0f, 0f, 10f, 10f), true, listOf(TextLine(Box(5f, 0f, 10f, 10f), "昨日の", 0.99f), TextLine(Box(0f, 0f, 5f, 10f), "約束", 0.97f)), 0.982f)
        val page = PageText(100, 140, listOf(block, block.copy(order = 1)), TextLanguage.JAPANESE, ReadingDirection.RIGHT_TO_LEFT, ScriptCounts(kana = 2), OcrStats(2, 0, 4, 1, 2, 3, 400))
        val r = OverlayReading.Done.from(OcrOutcome.Done(page, "m", Accelerator.CPU, 5))
        assertThat(r.texts.map { it.number }).containsExactly(1, 2).inOrder()
        assertThat(r.texts.first().text).isEqualTo("昨日の約束")
        assertThat(r.texts.first().confidence).isEqualTo(98)
        assertThat(r.ranOn).isEqualTo("m on CPU")
    }

    @Test
    fun pagesAreCopiedWholeOrNotAtAll() {
        val to = tmp.newFolder().resolve("page")
        DetectionOverlayViewModel.copyCapped({ ByteArray(100_000) { 7 }.inputStream() }, to)
        assertThat(to.length()).isEqualTo(100_000)
        val huge =
            object : java.io.InputStream() {
                override fun read(): Int = 1

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int = len
            }
        assertThrows(IOException::class.java) { DetectionOverlayViewModel.copyCapped({ huge }, tmp.newFolder().resolve("big")) }
        // the earlier copy is untouched
        assertThat(to.length()).isEqualTo(100_000)
    }
}

package dev.rrachitp.mtl.feature.devtools

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.Bubble
import dev.rrachitp.mtl.ml.detect.DetectionStats
import dev.rrachitp.mtl.ml.detect.PageDetection
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.detect.TextRegion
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

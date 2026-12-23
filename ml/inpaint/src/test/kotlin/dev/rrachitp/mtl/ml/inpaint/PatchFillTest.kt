package dev.rrachitp.mtl.ml.inpaint

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** M11.fix.blur: a drawing under the text was replaced by a soft smear. */
class PatchFillTest {
    /** Long strokes at uneven distances: repeats nowhere, soft nowhere. */
    private val strokes: (Int, Int) -> Int = { x, y -> if ((x * 7 + y * 2 + (x / 23) * (x / 23) * 5) % 61 < 12) BLACK else WHITE }

    @Test
    fun aLineIsContinuedThroughTheHole() {
        val page = Canvas(200, 120) { x, y ->
            if (y in 58..62) {
                BLACK
            } else if ((x + y * 3) % 50 == 0) {
                rgb(120, 120, 120)
            } else {
                WHITE
            }
        }
        val hole = Mask(200, 120).apply { fill(85, 45, 115, 75) }
        val out = page.argb.copyOf().also { a -> for (i in a.indices) if (hole.on[i]) a[i] = rgb(255, 0, 0) }
        assertThat(PatchFill.fill(out, hole, hole, hole)).isTrue()
        for (x in 85 until 115) assertThat(out[60 * 200 + x]).isEqualTo(BLACK)
        assertThat((85 until 115).count { out[50 * 200 + it] == BLACK }).isEqualTo(0)
    }

    @Test
    fun everythingPaintedIsACopyAndNothingComesFromForbiddenPlaces() {
        val page = Canvas(220, 160, strokes)
        val hole = Mask(220, 160).apply { fill(80, 60, 140, 100) }
        val secret = rgb(10, 200, 10)
        page.rect(20, 60, 20, 20, secret)
        val unusable = Mask(220, 160, hole.on.copyOf()).apply { fill(20, 60, 40, 80) }
        val out = page.argb.copyOf()
        assertThat(PatchFill.fill(out, hole, hole, unusable)).isTrue()
        assertThat(hole.on.indices.filter { hole.on[it] }.map { out[it] }.toSet()).isEqualTo(setOf(BLACK, WHITE))
        assertThat(out.indices.all { hole.on[it] || out[it] == page.argb[it] }).isTrue()
    }

    @Test
    fun withNothingToCopyFromItSaysSoAndChangesNothing() {
        val page = Canvas(60, 40, strokes)
        val hole = Mask(60, 40).apply { fill(5, 5, 55, 35) }
        val out = page.argb.copyOf()
        assertThat(PatchFill.fill(out, hole, hole, hole)).isFalse()
        assertThat(out).isEqualTo(page.argb)
    }

    @Test
    fun aDrawingUnderTheTextIsNotBlurred() {
        val page = Canvas(300, 240, strokes).letters(80, 100, 5, rgb(200, 0, 0))
        val out = page.cleaned(runBlocking { PageCleaner().clean(page, listOf(text(0, line(80, 100, 5)))) })
        val truth = Canvas(300, 240, strokes).argb
        // Grey is what a blur of black and white is made of.
        assertThat(out.count { it != BLACK && it != WHITE }).isAtMost(30)
        assertThat(InpaintMetrics.score(page.argb, truth, out, 300).drawnPct).isAtLeast(60.0)
    }
}

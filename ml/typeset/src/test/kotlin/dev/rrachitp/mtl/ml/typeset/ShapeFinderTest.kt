package dev.rrachitp.mtl.ml.typeset

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.PixelRect
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** M10.shape: the free room of a bubble, read from the page. */
class ShapeFinderTest {
    private val w = 400
    private val h = 300

    /** An ellipse with a 3 px outline on hatched artwork. */
    private fun page(draw: (x: Int, y: Int) -> Int? = { _, _ -> null }) = IntArray(w * h) {
        val x = it % w
        val y = it / w
        val d = hypot((x - 200) / 150.0, (y - 130) / 100.0)
        draw(x, y) ?: if (d < 0.97) {
            WHITE
        } else if (d < 1.0) {
            BLACK
        } else if ((x + y) % 7 < 3) {
            BLACK
        } else {
            GREY
        }
    }

    private val rect = PixelRect(1000, 500, w, h)
    private val bubble = Box(1050f, 530f, 1350f, 730f)
    private val text = Box(1160f, 590f, 1240f, 670f)

    private fun Shape.widthAt(y: Float) = 2 * halfWidth(1200f, y, y + 1)

    @Test
    fun theOutlineIsTheLimit() {
        val s = ShapeFinder.find(page(), rect, bubble, text)!!
        assertThat(s.centerX).isWithin(3f).of(1200f)
        assertThat(s.centerY).isWithin(3f).of(630f)
        assertThat(s.widthAt(630f)).isWithin(8f).of(290f)
        assertThat(s.widthAt(560f)).isWithin(12f).of(200f)
    }

    @Test
    fun aTailIsNoRoomForText() {
        val s = ShapeFinder.find(page { x, y -> if (y in 220..280 && abs(x - 230) < 12) WHITE else null }, rect, bubble, text)!!
        assertThat(s.bottom).isLessThan(735f)
        assertThat(s.centerY).isWithin(6f).of(630f)
    }

    @Test
    fun aDrawingInTheBubbleIsLeftOut() {
        val s = ShapeFinder.find(page { x, y -> if (x in 260..340 && y in 100..160) BLACK else null }, rect, bubble, text)!!
        assertThat(s.halfWidth(1200f, 610f, 650f)).isAtMost(60f)
        assertThat(s.halfWidth(1200f, 680f, 690f)).isGreaterThan(80f)
    }

    @Test
    fun anotherTextKeepsItsPlace() {
        val other = Box(1080f, 600f, 1130f, 660f)
        val s = ShapeFinder.find(page(), rect, bubble, text, listOf(other))!!
        assertThat(s.halfWidth(1200f, 610f, 650f)).isAtMost(70f)
    }

    @Test
    fun anOpenBubbleEndsAtItsUsualForm() {
        // No outline at all, white everywhere: the text must not run across the page.
        val s = ShapeFinder.find(IntArray(w * h) { WHITE }, rect, bubble, text)!!
        assertThat(s.widthAt(630f)).isAtMost(301f)
        assertThat(s.widthAt(540f)).isLessThan(220f)
    }

    @Test
    fun screentoneSaysNothingAboutTheForm() {
        assertThat(ShapeFinder.find(IntArray(w * h) { if ((it % w + it / w) % 4 < 2) BLACK else WHITE }, rect, bubble, text)).isNull()
    }

    @Test
    fun blackBubblesWorkTheSameWay() {
        val s = ShapeFinder.find(page().map { it xor 0xFFFFFF }.toIntArray(), rect, bubble, text)!!
        assertThat(s.widthAt(630f)).isWithin(8f).of(290f)
    }

    private companion object {
        const val WHITE = -1
        const val BLACK = 0xFF shl 24
        const val GREY = BLACK or 0x808080
    }
}

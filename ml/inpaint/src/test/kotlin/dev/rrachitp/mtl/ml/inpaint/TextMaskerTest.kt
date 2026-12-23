package dev.rrachitp.mtl.ml.inpaint

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.ocr.TextBlock
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.math.abs

/** M09.mask and M09.fill.flat: which pixels are lettering, when the ground counts as plain, and that plain ground comes back exactly. */
class TextMaskerTest {
    private fun clean(
        page: Canvas,
        vararg texts: TextBlock,
    ): CleanPage = runBlocking { PageCleaner().clean(page, texts.toList()) }

    private fun assertRestored(
        name: String,
        ground: (Int, Int) -> Int,
        ink: Int = BLACK,
        tolerance: Int = 0,
    ) {
        val page = Canvas(300, 200, ground).letters(60, 80, 5, ink)
        val r = clean(page, text(0, line(60, 80, 5)))
        assertWithMessage(name).that(r.stats.methods[0]).isEqualTo(FillMethod.FLAT)
        val out = page.cleaned(r)
        val worst = out.indices.maxOf { i -> listOf(16, 8, 0).maxOf { s -> abs(((out[i] shr s) and 0xFF) - ((ground(i % 300, i / 300) shr s) and 0xFF)) } }
        assertWithMessage("$name: worst difference").that(worst).isAtMost(tolerance)
    }

    @Test
    fun plainGroundComesBackExactly() {
        assertRestored("white", { _, _ -> WHITE })
        assertRestored("grey", { _, _ -> rgb(200, 200, 200) })
        assertRestored("white on black", { _, _ -> rgb(12, 12, 12) }, ink = WHITE)
        assertRestored("tinted", { _, _ -> rgb(253, 243, 205) })
        assertRestored("evenly shaded", { x, y -> rgb(255 - y / 3, 255 - y / 4, 255 - x / 20) }, tolerance = 1)
    }

    @Test
    fun paperGrainIsStillPlain() {
        val r = java.util.Random(1)
        val grain = IntArray(300 * 200) { 225 + (r.nextGaussian() * 4).toInt() }
        assertRestored("grain", { x, y -> grain[y * 300 + x].let { rgb(it, it, it) } }, tolerance = 24)
    }

    @Test
    fun theBubbleOutlineStaysEvenWhenTheLettersNearlyTouchIt() {
        val page = Canvas(400, 200).frame(50, 60, 172, 64).letters(60, 80, 5)
        val out = page.cleaned(clean(page, text(0, line(60, 80, 5))))
        assertThat(out).isEqualTo(Canvas(400, 200).frame(50, 60, 172, 64).argb)
    }

    /** M10.fix.outline: found with the real recogniser's boxes on a round bubble. */
    @Test
    fun anOutlineInTheEmptyEndOfALineBoxStays() {
        // A slanted outline cuts the corner of a line box that reaches 40 px past its last letter.
        val outline = Canvas(400, 260).apply { for (i in 60 until 400) rect(i, i * 2 / 3 - 27, 1, 4) }
        val page = Canvas(400, 260).apply { outline.argb.copyInto(argb) }.letters(60, 140, 5)
        val clean = clean(page, text(0, line(60, 140, 5).copy(right = 330f)))
        assertThat(clean.stats.methods[0]).isEqualTo(FillMethod.FLAT)
        assertThat(page.cleaned(clean)).isEqualTo(outline.argb)
    }

    /** M11.fix.smears: a round outline through several corners of the line boxes made a plain bubble count as artwork. */
    @Test
    fun anOutlineThroughTwoCornersStays() {
        val outline = Canvas(400, 260).apply { for (i in 0 until 100) rect(i, 170 - i, 1, 4).rect(200 + i, 70 + i, 1, 4) }.rect(98, 70, 104, 4)
        val page = Canvas(400, 260).apply { outline.argb.copyInto(argb) }.letters(75, 118, 5)
        val clean = clean(page, text(0, line(75, 118, 5).copy(left = 44f, right = 250f, top = 100f)))
        assertThat(clean.stats.methods[0]).isEqualTo(FillMethod.FLAT)
        assertThat(page.cleaned(clean)).isEqualTo(outline.argb)
    }

    /** A letter that touches its bubble's outline goes; the outline stays, but for a small gap, and nothing is copied around. */
    @Test
    fun aLetterThatTouchesTheOutlineIsTakenOffIt() {
        val bubble = Canvas(400, 260).frame(55, 90, 200, 80)
        val page = Canvas(400, 260).apply { bubble.argb.copyInto(argb) }.letters(57, 118, 5)
        val found = text(0, line(57, 118, 5)).copy(bubbleId = 0)
        val clean = clean(page, found)
        assertThat(clean.stats.methods[0]).isEqualTo(FillMethod.FLAT)
        val out = page.cleaned(clean)
        // Every letter pixel is gone, and nothing appeared that was not there.
        for (i in out.indices) if (page.argb[i] == BLACK && bubble.argb[i] == WHITE) assertThat(out[i]).isEqualTo(WHITE)
        assertThat(out.indices.count { out[it] != bubble.argb[it] }).isAtMost(3 * 40)
        assertThat(out.indices.none { out[it] != WHITE && page.argb[it] == WHITE }).isTrue()
    }

    @Test
    fun cloudsGetASmoothTransition() {
        val cloud: (Int, Int) -> Int = { x, y -> (60 + 9 * kotlin.math.sin(x / 19.0) * kotlin.math.cos(y / 16.0)).toInt().let { rgb(it, it, it) } }
        assertRestored("clouds", cloud, ink = WHITE, tolerance = 7)
    }

    @Test
    fun furiganaBesideTheLinesGoesToo() {
        // Small marks above the line: inside the detector's box, not in the recogniser's line.
        val page = Canvas(300, 200).letters(60, 80, 5).rect(70, 66, 6, 6).rect(100, 66, 6, 6)
        val line = line(60, 80, 5)
        val out = page.cleaned(clean(page, text(0, line, box = line.copy(top = 64f))))
        assertThat(out.all { it == WHITE }).isTrue()
    }

    @Test
    fun screentoneLinesAndTwoColoursAreArtwork() {
        val grounds =
            mapOf<String, (Int, Int) -> Int>(
                "screentone" to { x, y -> if (x % 8 < 3 && y % 8 < 3) BLACK else WHITE },
                "hatching" to { x, y -> if ((x + y) % 14 < 2) BLACK else WHITE },
                "two greens" to { x, _ -> if (x < 140) rgb(112, 158, 120) else rgb(70, 116, 84) },
            )
        for ((name, ground) in grounds) {
            val r = clean(Canvas(300, 200, ground).letters(60, 80, 5), text(0, line(60, 80, 5)))
            assertWithMessage(name).that(r.stats.methods[0]).isEqualTo(FillMethod.PATTERN)
        }
    }

    @Test
    fun aLineOfArtworkThroughTheTextIsNotErasedAsText() {
        val page = Canvas(300, 200).rect(0, 90, 300, 4).letters(60, 80, 5)
        assertThat(clean(page, text(0, line(60, 80, 5))).stats.methods[0]).isEqualTo(FillMethod.PATTERN)
    }

    /** M11.fix.blur: an edge was assumed around every letter, so the artwork between the letters went too. */
    @Test
    fun onlyLettersWithAnEdgeAreErasedWithIt() {
        val ground: (Int, Int) -> Int = { x, y -> if ((x * 5 + y * 3 + (x / 17) * (x / 17) * 7) % 23 < 9) rgb(180, 180, 180) else WHITE }

        /** How far beside the last letter the mask reaches. */
        fun reach(edge: Int): Int {
            val page = Canvas(320, 200, ground)
            for (k in 0 until 4) {
                if (edge > 0) page.rect(60 + k * 50 - edge, 70 - edge, 34 + 2 * edge, 44 + 2 * edge, rgb(250, 250, 250))
                page.rect(60 + k * 50, 70, 34, 44, BLACK)
            }
            val b = Box(58f, 68f, 246f, 116f)
            val r = TextMasker.rectOf(b, listOf(b), 320, 200)
            val mask = runBlocking { TextMasker.find(page.decode(r, 1), r, b, listOf(b), 320, 200) }.mask
            return (0 until 40).last { mask.on[(92 - r.y) * r.width + 243 - r.x + it] }
        }
        assertThat(reach(edge = 0)).isAtMost(4)
        assertThat(reach(edge = 6)).isAtLeast(6)
    }

    @Test
    fun masksGrowEvenlyInEveryDirection() {
        val m = Mask(21, 21)
        m.on[10 * 21 + 10] = true
        val r = m.dilate(4)
        for (y in 0 until 21) for (x in 0 until 21) assertThat(r.on[y * 21 + x]).isEqualTo((x - 10) * (x - 10) + (y - 10) * (y - 10) <= 16)
    }
}

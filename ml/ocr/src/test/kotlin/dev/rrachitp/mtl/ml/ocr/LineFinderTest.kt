package dev.rrachitp.mtl.ml.ocr

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.detect.PixelRect
import org.junit.Test

/** M06.lines: lines, writing direction, furigana, outlines and screentone, on drawn blocks (a "letter" is a square). */
class LineFinderTest {
    private class Canvas(
        val w: Int,
        val h: Int,
        paper: Int = 255,
    ) {
        val data = ByteArray(w * h) { paper.toByte() }

        fun box(
            x: Int,
            y: Int,
            bw: Int,
            bh: Int,
            ink: Int = 0,
        ) = apply { for (yy in y until y + bh) for (xx in x until x + bw) data[yy * w + xx] = ink.toByte() }

        /** Lines of [n] letters of 20 px: tight inside a line (2 px), 8 px between lines. */
        fun text(
            x: Int,
            y: Int,
            lines: Int,
            n: Int,
            vertical: Boolean,
            ink: Int = 0,
        ) = apply {
            for (l in 0 until lines) for (k in 0 until n) if (vertical) box(x + l * 28, y + k * 22, 20, 20, ink) else box(x + k * 22, y + l * 28, 20, 20, ink)
        }

        fun image() = GrayImage(w, h, data)
    }

    @Test
    fun verticalTextGivesColumnsFromRightToLeft() {
        val r = LineFinder.find(Canvas(120, 200).text(20, 20, lines = 3, n = 7, vertical = true).image())!!
        assertThat(r.isVertical).isTrue()
        assertThat(r.vertical.lines.map { it.x + 3 }).containsExactly(76, 48, 20).inOrder()
        assertThat(r.lightOnDark).isFalse()
    }

    @Test
    fun horizontalTextGivesRowsFromTopToBottom() {
        val r = LineFinder.find(Canvas(200, 120).text(20, 20, lines = 3, n = 7, vertical = false).image())!!
        assertThat(r.isVertical).isFalse()
        assertThat(r.horizontal.lines.map { it.y + 3 }).containsExactly(20, 48, 76).inOrder()
    }

    @Test
    fun singleLinesFollowTheirShape() {
        assertThat(LineFinder.find(Canvas(60, 200).text(20, 20, 1, 6, vertical = true).image())!!.isVertical).isTrue()
        assertThat(LineFinder.find(Canvas(200, 60).text(20, 20, 1, 6, vertical = false).image())!!.isVertical).isFalse()
    }

    /** An evenly spaced block gives no clue: both ways are offered, and the reader compares them. */
    @Test
    fun anEvenGridIsLeftOpen() {
        val c = Canvas(120, 120)
        for (i in 0..2) for (k in 0..2) c.box(20 + i * 26, 20 + k * 26, 20, 20)
        val r = LineFinder.find(c.image())!!
        assertThat(r.isVertical).isNull()
        assertThat(r.vertical.lines).hasSize(3)
        assertThat(r.horizontal.lines).hasSize(3)
    }

    @Test
    fun furiganaIsLeftOut() {
        val c = Canvas(140, 200)
        for (l in 0..1) for (k in 0..6) c.box(20 + l * 36, 20 + k * 22, 20, 20)
        // readings beside two letters of the right column, and run together beside the left one
        for (k in 0..3) c.box(80, 22 + k * 10, 8, 8)
        c.box(44, 60, 8, 40)
        val r = LineFinder.find(c.image())!!
        assertThat(r.vertical.lines.map { it.x + 3 }).containsExactly(56, 20).inOrder()
        assertThat(r.vertical.lines.first().right).isAtMost(80)
    }

    @Test
    fun outlinesArtworkAndScreentoneAreIgnored() {
        val c = Canvas(160, 200).text(40, 30, lines = 2, n = 6, vertical = true)
        // bubble outline along the crop's edge, a line reaching in, and a patch of dots
        c.box(0, 0, 160, 3).box(0, 0, 3, 200).box(157, 0, 3, 200).box(0, 197, 160, 3).box(120, 150, 40, 2)
        for (y in 0 until 8) for (x in 0 until 5) c.box(112 + x * 8, 20 + y * 8, 3, 3)
        val r = LineFinder.find(c.image(), PixelRect(34, 24, 62, 150))!!
        assertThat(r.vertical.lines.map { it.x + 3 }).containsExactly(68, 40).inOrder()
    }

    @Test
    fun lightTextOnDarkIsRecognised() {
        val r = LineFinder.find(Canvas(120, 200, paper = 10).text(20, 20, 2, 7, vertical = true, ink = 245).image())!!
        assertThat(r.lightOnDark).isTrue()
        assertThat(r.vertical.lines).hasSize(2)
    }

    @Test
    fun textureAndBlankRegionsGiveNothing() {
        val dots = Canvas(120, 120)
        for (y in 0 until 12) for (x in 0 until 12) dots.box(8 + x * 9, 8 + y * 9, 3, 3)
        assertThat(LineFinder.find(dots.image())).isNull()
        assertThat(LineFinder.find(Canvas(50, 50).image())).isNull()
    }

    /** M11.fix.skipped-text: dots of all sizes between the lines joined them, and a narrow line beside a joined one was taken for furigana. */
    @Test
    fun splatterDoesNotJoinLines() {
        val c = Canvas(160, 220).text(30, 30, lines = 3, n = 7, vertical = true)
        // Two in every gap (x 50..58 and 78..86), the others around the text.
        for (k in 0 until 4) c.box(if (k % 2 == 0) 51 else 79, 40 + k * 31, 5, 5)
        for (k in 0 until 18) c.box((if (k % 2 == 0) 6 else 124) + k * 5 % 13, 8 + k * 11, 3 + k % 5, 3 + k % 5)
        val found = LineFinder.find(c.image())!!
        assertThat(found.specks).isNotNull()
        assertThat(found.vertical.lines).hasSize(3)
        assertThat(found.isVertical).isTrue()
    }

    /** A torn black bubble: the white page beyond its edge is no lettering. */
    @Test
    fun artworkBeyondATornEdgeIsLeftOut() {
        val c = Canvas(140, 220, paper = 10).text(40, 40, 2, 6, vertical = true, ink = 245)
        c.box(0, 60, 16, 90, 245).box(124, 20, 16, 120, 245).box(60, 206, 80, 14, 245)
        val found = LineFinder.find(c.image(), PixelRect(4, 4, 132, 212), complete = true)!!
        assertThat(found.lightOnDark).isTrue()
        assertThat(found.isVertical).isTrue()
        assertThat(found.vertical.lines.map { it.x + 3 }).containsExactly(68, 40).inOrder()
    }

    @Test
    fun aCropThatCutsLettersSaysWhere() {
        // The third line starts just above the lower edge.
        val cut = LineFinder.find(Canvas(200, 90).text(20, 20, lines = 2, n = 7, vertical = false).apply { for (k in 0 until 7) box(20 + k * 22, 78, 20, 12) }.image(), PixelRect(14, 14, 160, 56))!!.cut
        assertThat(cut).isEqualTo(Cut(bottom = true))
        assertThat(LineFinder.find(Canvas(200, 120).text(20, 20, lines = 3, n = 7, vertical = false).image())!!.cut.any).isFalse()
    }

    /** "……" on its own line keeps a full line height, or it would be scaled up into something else. */
    @Test
    fun thinLinesKeepTheLineHeight() {
        val c = Canvas(200, 90).text(20, 10, lines = 2, n = 6, vertical = false)
        for (k in 0..5) c.box(22 + k * 8, 74, 3, 3)
        val rows = LineFinder.find(c.image())!!.horizontal.lines
        assertThat(rows).hasSize(3)
        assertThat(rows.last().height).isAtLeast(14)
    }
}

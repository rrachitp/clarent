package dev.rrachitp.mtl.ml.typeset

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.detect.Box
import org.junit.Test

/** Every letter 0.6 wide, capitals 0.7 high, lines 1 apart: layouts can be checked by hand. */
internal object Grid : TextMeasurer {
    override fun width(text: String) = text.length * 0.6f

    override val capHeight = 0.7f
    override val descent = 0.2f
    override val lineHeight = 1f
}

/** M10.fit: line breaking, font size, minimum size, narrow bubbles. */
class TextFitterTest {
    private val fitter = TextFitter(Grid, capitals = true)

    private fun rect(
        w: Float,
        h: Float,
    ) = Shape.rectangle(Box(0f, 0f, w, h))

    private fun Fitted.texts() = lines.map { it.text }

    private fun assertInside(
        f: Fitted,
        shape: Shape,
    ) {
        for (l in f.lines) assertThat(shape.halfWidth(l.centerX, l.baseline - 0.7f * f.size, l.baseline) * 2).isAtLeast(l.width - 0.01f)
    }

    @Test
    fun aShortTextGetsTheLargestAllowedSizeOnOneLine() {
        val f = fitter.fit("OH NO", rect(300f, 100f), 10f, 30f)!!
        assertThat(f.size).isEqualTo(30f)
        assertThat(f.texts()).containsExactly("OH NO")
        assertThat(f.lines.single().centerX).isEqualTo(150f)
        // The capitals stand in the middle of the height.
        assertThat(f.lines.single().baseline).isWithin(0.1f).of(50f + 0.35f * 30f)
    }

    @Test
    fun linesAreOfEvenLength() {
        val f = fitter.fit("AAAA BBBB CCCC DDDD", rect(140f, 200f), 10f, 20f)!!
        // Greedy breaking would do as well here, but not for this one: three words, then a single short one.
        assertThat(f.texts()).containsExactly("AAAA BBBB", "CCCC DDDD").inOrder()
        assertThat(fitter.fit("AAA BBB CCC DDD EE", rect(140f, 200f), 20f, 20f)!!.texts().minOf { it.length }).isAtLeast(6)
    }

    @Test
    fun theTextShrinksToItsRoomAndNeverBelowTheMinimum() {
        val text = "THE QUICK BROWN FOX JUMPS OVER THE LAZY DOG"
        val small = rect(120f, 80f)
        val f = fitter.fit(text, small, 6f, 30f)!!
        assertThat(f.size).isLessThan(20f)
        assertInside(f, small)
        assertThat(f.texts().joinToString(" ")).isEqualTo(text)
        assertThat(fitter.fit(text, small, 25f, 30f)).isNull()
    }

    @Test
    fun aRoundBubbleHasShortLinesAtTheTopAndBottom() {
        val bubble = Shape.bubble(Box(0f, 0f, 300f, 260f))
        val f = fitter.fit("I NEVER THOUGHT THAT YOU OF ALL PEOPLE WOULD COME BACK TO THIS PLACE", bubble, 8f, 40f)!!
        assertThat(f.lines.size).isAtLeast(3)
        assertInside(f, bubble)
        assertThat(f.lines[f.lines.size / 2].width).isGreaterThan(f.lines.first().width)
    }

    @Test
    fun aNarrowBubbleDividesALongWordOnlyWhenItMust() {
        // UNBELIEVABLE needs 7.2 times the size: 12.5 px in 90 px, which is less than comfortable.
        val divided = fitter.fit("UNBELIEVABLE", rect(90f, 300f), 8f, 30f, comfortable = 20f)!!
        assertThat(divided.hyphenated).isTrue()
        assertThat(divided.size).isGreaterThan(15f)
        assertThat(divided.texts().joinToString("") { it.removeSuffix("-") }).isEqualTo("UNBELIEVABLE")
        assertThat(divided.texts().dropLast(1).all { it.endsWith("-") }).isTrue()
        // Comfortable enough: it stays whole although it could be larger in parts.
        val whole = fitter.fit("UNBELIEVABLE", rect(90f, 300f), 8f, 30f, comfortable = 11f)!!
        assertThat(whole.texts()).containsExactly("UNBELIEVABLE")
    }

    @Test
    fun hyphensAndDotsAreBreaksAsTheyAre() {
        val f = fitter.fit("WELL-KNOWN...WAIT", rect(100f, 200f), 20f, 20f)!!
        assertThat(f.texts()).containsExactly("WELL-", "KNOWN...", "WAIT").inOrder()
        assertThat(fitter.fit("3.5 U.S.A.", rect(200f, 100f), 20f, 20f)!!.texts()).containsExactly("3.5 U.S.A.")
    }

    @Test
    fun syllablesKeepSoundsTogether() {
        assertThat(Hyphenator.divide("LETTERING")).containsExactly("LET", "TERING").inOrder()
        assertThat(Hyphenator.divide("father's")).containsExactly("father's")
        assertThat(Hyphenator.divide("another").none { it.endsWith("t") }).isTrue()
        assertThat(Hyphenator.divide("short")).containsExactly("short")
        for (w in listOf("extraordinary", "\"Unbelievable!\"", "RIDICULOUS")) {
            val parts = Hyphenator.divide(w)
            assertThat(parts.joinToString("")).isEqualTo(w)
            assertThat(parts.size).isGreaterThan(1)
            assertThat(parts.all { p -> p.count { it.isLetter() } >= 3 }).isTrue()
        }
    }
}

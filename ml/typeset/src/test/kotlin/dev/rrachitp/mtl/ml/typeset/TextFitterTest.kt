package dev.rrachitp.mtl.ml.typeset

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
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

    /** M11.fix.whole-words: before, words were divided as soon as the text would have been a little small. */
    @Test
    fun wordsAreDividedOnlyWhenAskedTo() {
        // UNBELIEVABLE needs 7.2 times the size: 12.5 px in 90 px.
        val whole = fitter.fit("UNBELIEVABLE", rect(90f, 300f), 8f, 30f)!!
        assertThat(whole.texts()).containsExactly("UNBELIEVABLE")
        assertThat(whole.hyphenated).isFalse()
        assertThat(fitter.fit("UNBELIEVABLE", rect(90f, 300f), 15f, 30f)).isNull()

        val divided = fitter.fit("UNBELIEVABLE", rect(90f, 300f), 15f, 30f, divide = true)!!
        assertThat(divided.hyphenated).isTrue()
        assertThat(divided.texts().joinToString("") { it.removeSuffix("-") }).isEqualTo("UNBELIEVABLE")
        assertThat(divided.texts().dropLast(1).all { it.endsWith("-") }).isTrue()
        // Allowed is not needed: a word that fits stays whole.
        assertThat(fitter.fit("OH NO, BESIDES", rect(120f, 300f), 8f, 15f, divide = true)!!.hyphenated).isFalse()
    }

    @Test
    fun hyphensAndDotsAreBreaksAsTheyAre() {
        val f = fitter.fit("WELL-KNOWN...WAIT", rect(100f, 200f), 20f, 20f)!!
        assertThat(f.texts()).containsExactly("WELL-", "KNOWN...", "WAIT").inOrder()
        assertThat(fitter.fit("3.5 U.S.A.", rect(200f, 100f), 20f, 20f)!!.texts()).containsExactly("3.5 U.S.A.")
    }

    /** The patterns' divisions as a dictionary has them. The first one is the word the user saw as "besi-des". */
    @Test
    fun wordsAreDividedWhereADictionaryWould() {
        val expected =
            mapOf(
                "besides" to "be-sides", "impossible" to "im-pos-si-ble", "suddenly" to "sud-denly", "disappeared" to "dis-ap-peared", "together" to "to-gether",
                "understand" to "un-der-stand", "nobody" to "no-body", "everything" to "every-thing", "important" to "im-por-tant", "another" to "an-other", "associate" to "as-so-ciate",
            )
        for ((word, parts) in expected) {
            assertWithMessage(word).that(Hyphenator.divide(word).joinToString("-")).isEqualTo(parts)
            assertWithMessage(word).that(Hyphenator.divide("\"${word.uppercase()}!\"").joinToString("-")).isEqualTo("\"${parts.uppercase()}!\"")
        }
        for (word in listOf("father's", "short", "through", "strength", "X-RAY", "...", "", "12345678")) assertWithMessage(word).that(Hyphenator.divide(word)).containsExactly(word)
    }
}

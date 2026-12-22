package dev.rrachitp.mtl.ml.typeset

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.LetteringSize
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.Bubble
import dev.rrachitp.mtl.ml.detect.PageSource
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.ocr.TextLine
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** M10.page: sizes, colours, captions, sound effects and texts that are too long. */
class PageLettererTest {
    /** A white page with one bubble drawn in [fill]. */
    private class Page(
        override val width: Int = 1000,
        override val height: Int = 1400,
        val bubble: Box = Box(200f, 200f, 500f, 500f),
        val fill: Int = WHITE,
        val ground: Int = WHITE,
    ) : PageSource {
        override fun decode(
            rect: PixelRect,
            sampleSize: Int,
        ) = Pixels(
            rect.width,
            rect.height,
            IntArray(rect.width * rect.height) {
                val x = rect.x + it % rect.width
                val y = rect.y + it / rect.width
                val inX = x >= bubble.left && x < bubble.right
                val inY = y >= bubble.top && y < bubble.bottom
                val edge = inX && inY && (x < bubble.left + 3 || x >= bubble.right - 3 || y < bubble.top + 3 || y >= bubble.bottom - 3)
                if (edge) {
                    0xFF shl 24 or 0x404040
                } else if (inX && inY) {
                    fill
                } else {
                    ground
                }
            },
        )
    }

    private fun block(
        order: Int,
        box: Box,
        text: String = "漢字",
        bubble: Int? = 0,
    ) = TextBlock(order, order, bubble, if (bubble == null) TextKind.FREE else TextKind.DIALOGUE, box, true, listOf(TextLine(box, text, 1f)), 1f)

    private fun letter(
        page: Page,
        blocks: List<TextBlock>,
        texts: Map<Int, String>,
        settings: LetteringSettings = LetteringSettings(),
    ) = runBlocking { PageLetterer(Grid, Grid, settings).letter(page, listOf(Bubble(0, page.bubble, 1f)), blocks, texts, null) }

    private val inBubble = Box(300f, 250f, 400f, 450f)

    private fun words(l: Lettering) = l.lines.joinToString(" ") { it.text }

    @Test
    fun dialogueStandsInItsBubbleInTheColourOfTheGround() {
        for ((fill, ink) in listOf(WHITE to BLACK, BLACK to WHITE)) {
            val page = Page(fill = fill)
            val l = letter(page, listOf(block(0, inBubble)), mapOf(0 to "Who's there？　Answer me！")).items.single()
            assertThat(words(l)).isEqualTo("WHO'S THERE? ANSWER ME!")
            assertThat(l.color).isEqualTo(ink)
            assertThat(l.outline).isNull()
            assertThat(l.status).isEqualTo(LetteringStatus.FITS)
            assertThat(l.bounds.fractionInside(page.bubble)).isEqualTo(1f)
        }
    }

    @Test
    fun aTextWithoutTranslationIsLeftAlone() {
        val r = letter(Page(), listOf(block(0, inBubble), block(1, Box(600f, 200f, 650f, 400f), bubble = null)), mapOf(1 to "  "))
        assertThat(r.items).isEmpty()
    }

    @Test
    fun aMuchTooLongTextLosesNoWord() {
        val long = (1..150).joinToString(" ") { "word$it" }
        val page = Page(bubble = Box(200f, 200f, 320f, 320f))
        val l = letter(page, listOf(block(0, Box(230f, 230f, 290f, 290f))), mapOf(0 to long)).items.single()
        assertThat(l.status).isEqualTo(LetteringStatus.OVERFLOWS)
        assertThat(words(l)).isEqualTo(long.uppercase())
        // It runs over its bubble, but not off the page, and gets an outline there.
        assertThat(l.box.left).isAtLeast(0f)
        assertThat(l.box.right).isAtMost(1000f)
        assertThat(l.outline).isNotNull()
        // A bit too long: smaller, still inside.
        val some = letter(Page(bubble = Box(200f, 200f, 360f, 360f)), listOf(block(0, Box(240f, 240f, 320f, 320f))), mapOf(0 to "I told you a hundred times not to open that old door again today or tomorrow or ever, and what did you do the very moment that I turned my back on you?")).items.single()
        assertThat(some.status).isEqualTo(LetteringStatus.SMALL)
        assertThat(some.bounds.fractionInside(Box(195f, 195f, 365f, 365f))).isEqualTo(1f)
    }

    /** M11.fix.bad-page: found by trying thousands of odd pages; it stopped the whole chapter. */
    @Test
    fun aPageNarrowerThanAHundredPixels() {
        val page = Page(width = 60, height = 90, bubble = Box(5f, 5f, 55f, 80f))
        assertThat(words(letter(page, listOf(block(0, Box(15f, 15f, 45f, 70f))), mapOf(0 to "Oh no")).items.single())).isEqualTo("OH NO")
    }

    @Test
    fun evenAWordWiderThanThePageEnds() {
        val l = letter(Page(), listOf(block(0, inBubble)), mapOf(0 to "A".repeat(400))).items.single()
        assertThat(l.lines.joinToString("") { it.text.removeSuffix("-") }).isEqualTo("A".repeat(400))
    }

    @Test
    fun doublePagesAndTheSizeSettingAreRespected() {
        val blocks = listOf(block(0, inBubble))
        val normal = letter(Page(), blocks, mapOf(0 to "Yes")).items.single().size
        assertThat(letter(Page(width = 2000), blocks, mapOf(0 to "Yes")).items.single().size).isWithin(0.1f).of(normal)
        assertThat(letter(Page(), blocks, mapOf(0 to "Yes"), LetteringSettings(size = LetteringSize.LARGE)).items.single().size).isGreaterThan(normal * 1.1f)
        assertThat(letter(Page(), blocks, mapOf(0 to "Yes"), LetteringSettings(size = LetteringSize.SMALL)).items.single().size).isLessThan(normal * 0.9f)
    }

    @Test
    fun twoTextsInOneBubbleDoNotTouch() {
        val a = block(0, Box(400f, 240f, 470f, 330f))
        val b = block(1, Box(230f, 370f, 300f, 460f))
        val r = letter(Page(), listOf(a, b), mapOf(0 to "Did you hear that?", 1 to "Hear what now?")).items
        assertThat(r[0].box.intersection(r[1].box)).isEqualTo(0f)
    }

    @Test
    fun aTallNarrowCaptionIsWidenedOrTurned() {
        // Room beside it: lines across. Bubble on the left, page edge on the right: turned.
        val free = letter(Page(), listOf(block(0, Box(700f, 300f, 740f, 700f), "同じ頃", null)), mapOf(0 to "Meanwhile, in the northern forest")).items.single()
        assertThat(free.turned).isFalse()
        assertThat(free.box.width).isGreaterThan(80f)
        val tight = letter(Page(bubble = Box(500f, 100f, 950f, 800f)), listOf(block(0, Box(955f, 200f, 995f, 700f), "同じ頃", null)), mapOf(0 to "Meanwhile, in the northern forest")).items.single()
        assertThat(tight.turned).isTrue()
        assertThat(tight.bounds.height).isGreaterThan(tight.bounds.width)
    }

    @Test
    fun aCaptionStaysInsideTheBoxDrawnAroundIt() {
        val frame = Box(560f, 900f, 900f, 960f)
        val l = letter(Page(bubble = frame), listOf(block(0, Box(580f, 912f, 880f, 940f), "同じ頃、北の森では", null)), mapOf(0 to "Meanwhile, somewhere in the dark northern forest")).items.single()
        assertThat(l.box.fractionInside(Box(563f, 903f, 897f, 957f))).isEqualTo(1f)
    }

    @Test
    fun soundEffectsFollowTheSetting() {
        val sfx = block(0, Box(600f, 700f, 760f, 780f), "ドン", null)
        val note = letter(Page(), listOf(sfx), mapOf(0 to "Boom")).items.single()
        assertWithMessage("$note").that(note.box.intersection(sfx.box)).isEqualTo(0f)
        assertThat(note.size).isLessThan(30f)
        assertThat(note.outline).isNotNull()
        val instead = letter(Page(), listOf(sfx), mapOf(0 to "Boom"), LetteringSettings(soundEffects = SoundEffectMode.TRANSLATE)).items.single()
        assertThat(instead.box.fractionInside(sfx.box)).isEqualTo(1f)
        assertThat(instead.size).isGreaterThan(50f)
        // At the edge of the page the note moves inside.
        val corner = letter(Page(), listOf(block(0, Box(940f, 1330f, 999f, 1399f), "ドン", null)), mapOf(0 to "Kaboom kaboom")).items.single()
        assertThat(corner.bounds.right).isAtMost(1010f)
        assertThat(corner.box.bottom).isAtMost(1400f)
    }

    @Test
    fun soundEffectsAreToldFromCaptionsByTheirWords() {
        for (s in listOf("ドン", "ドドドド", "ゴゴゴゴ", "ザーッ", "がらっ", "バキッ！！", "砰", "轟隆", "哗啦啦", "咔嚓！")) assertThat(SoundEffects.isSoundEffect(s)).isTrue()
        for (s in listOf("翌日の放課後", "同じ頃、北の森では", "第二天放学后", "そうです", "わからない", "そのころわたしたちは", "東京", "……", "", "BGM")) assertThat(SoundEffects.isSoundEffect(s)).isFalse()
        assertThat(SoundEffects.roleOf(block(0, inBubble, "ドン", bubble = 0))).isEqualTo(TextRole.DIALOGUE)
    }

    @Test
    fun aStripIsCutBetweenTexts() {
        fun at(y: Float) = Lettering(0, TextRole.DIALOGUE, FontRole.DIALOGUE, 20f, listOf(SetLine("A", 100f, y, 10f)), BLACK, null, false, Box(50f, y - 60, 150f, y + 60), LetteringStatus.FITS)
        val lettering = PageLettering(listOf(at(5550f), at(11000f)))
        val plan = ComposePlan.of(1080, 20000, lettering)
        assertThat(plan.sampleSize).isEqualTo(1)
        assertThat(plan.parts.first().first).isEqualTo(0)
        assertThat(plan.parts.last().last).isEqualTo(19999)
        plan.parts.zipWithNext { a, b -> assertThat(b.first).isEqualTo(a.last + 1) }
        for (p in plan.parts) assertThat((p.last - p.first + 1) * 1080L).isAtMost(ComposePlan.PART_PIXELS)
        for (cut in plan.parts.drop(1).map { it.first }) for (i in lettering.items) assertThat(cut > i.bounds.top && cut < i.bounds.bottom).isFalse()
        // Ordinary pages stay whole; a gigantic one is reduced.
        assertThat(ComposePlan.of(1500, 2200, lettering)).isEqualTo(ComposePlan(listOf(0 until 2200), 1))
        assertThat(ComposePlan.of(8000, 11000, lettering).sampleSize).isEqualTo(2)
    }

    private companion object {
        const val WHITE = -1
        const val BLACK = 0xFF shl 24
    }
}

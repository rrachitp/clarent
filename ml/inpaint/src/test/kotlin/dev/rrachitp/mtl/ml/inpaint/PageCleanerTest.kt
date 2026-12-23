package dev.rrachitp.mtl.ml.inpaint

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.ml.detect.DetectionRefusedException
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test

/** M09.fill.pattern, M09.windows and M09.cleaner: artwork with and without a model, windows, limits, cancellation. */
class PageCleanerTest {
    private companion object {
        /** What [Painter]'s colour becomes on a black and white page. */
        val PAINTED = rgb(80, 80, 80)
    }

    /** Grey blotches that never repeat: only the model can do these. */
    private val art: (Int, Int) -> Int = { x, y -> (((x / 7) * 73856093 xor (y / 5) * 19349663) ushr 4 and 0xFF).let { rgb(it, it, it) } }

    private val tone: (Int, Int) -> Int = { x, y -> if (x % 8 < 3 && y % 8 < 3) BLACK else WHITE }

    /** Paints every hole in one colour and remembers what it was shown. */
    private class Painter(
        private val colour: Int = rgb(10, 200, 30),
        override val size: Int = 512,
    ) : Inpainter {
        val shown = ArrayList<Pair<IntArray, BooleanArray>>()

        override fun paint(
            argb: IntArray,
            hole: BooleanArray,
        ): IntArray {
            shown += argb.copyOf() to hole.copyOf()
            return IntArray(argb.size) { if (hole[it]) colour else 0 }
        }
    }

    @Test
    fun aRepeatingPatternIsContinuedExactly() {
        val hatch: (Int, Int) -> Int = { x, y -> if ((x + y) % 14 < 2) BLACK else WHITE }
        for ((name, ground) in mapOf("screentone" to tone, "hatching" to hatch)) {
            val page = Canvas(400, 300, ground).letters(100, 140, 5, rgb(200, 0, 0))
            val r = runBlocking { PageCleaner().clean(page, listOf(text(0, line(100, 140, 5)))) }
            assertWithMessage(name).that(r.stats.methods[0]).isEqualTo(FillMethod.PATTERN)
            assertWithMessage(name).that(page.cleaned(r)).isEqualTo(Canvas(400, 300, ground).argb)
        }
    }

    /** M11.fix.smears: text that stays, or that nobody read, was copied into the holes as if it were artwork. */
    @Test
    fun nothingIsCopiedFromOtherText() {
        val red = rgb(200, 0, 0)
        // A motif that comes again every 40 px, so what fills the hole lies there, unseen by the comparison of the rims.
        val page = Canvas(200, 200) { x, y -> art(x % 40, y % 40) }
        val hole = Mask(200, 200).apply { fill(80, 80, 104, 104) }
        val marks = (-1..1).flatMap { dx -> (-1..1).map { dy -> 90 + 40 * dx to 90 + 40 * dy } } - (90 to 90)
        for ((x, y) in marks) page.rect(x, y, 4, 4, red)
        val staying = Mask(200, 200).apply { for ((x, y) in marks) fill(x - 1, y - 1, x + 5, y + 5) }

        fun reds(out: IntArray) = hole.on.indices.count { hole.on[it] && out[it] == red }
        assertThat(reds(PatternFill.fill(page.argb, hole).argb)).isGreaterThan(0)
        assertThat(reds(PatternFill.fill(page.argb, hole, staying = staying).argb)).isEqualTo(0)
    }

    /** Found on a caption in a box on screentone: the side of the box was copied along the hole, over and over. */
    @Test
    fun aFrameAroundAHoleDoesNotBecomeAComb() {
        val page = Canvas(300, 120).frame(40, 30, 200, 50)
        for (y in 6 until 114 step 9) for (x in 6 until 120 step 8) if (x !in 36..244 || y !in 26..84) page.rect(x, y, 2, 2, rgb(70, 70, 70))
        val mask = Mask(300, 120).apply { fill(46, 36, 232, 72) }
        val out = PatternFill.fill(page.argb, mask).argb
        assertThat(mask.on.indices.count { mask.on[it] && (out[it] and 0xFF) < 200 }).isEqualTo(0)
    }

    @Test
    fun starsDoNotSmudgeASmoothTransition() {
        val stars = (0 until 40).map { (it * 37 % 190 + 5) to (it * 53 % 90 + 5) }.filterNot { (x, y) -> x in 56..144 && y in 26..74 }
        val page = Canvas(200, 100) { x, y -> if (stars.any { (sx, sy) -> x in sx..sx + 2 && y in sy..sy + 2 }) WHITE else rgb(40, 40, 40) }
        for ((x, y) in listOf(57 to 40, 100 to 22, 140 to 60, 80 to 72)) page.rect(x, y, 3, 3, WHITE)
        val mask = Mask(200, 100).apply { fill(60, 25, 140, 72) }
        val out = PatternFill.fill(page.argb, mask).argb
        // The night sky or a whole star, but nothing in between.
        for (i in out.indices) if (mask.on[i] && out[i] != WHITE) assertThat(out[i] and 0xFF).isAtMost(48)
    }

    /** M09.best: a true repeat is not sent to the model; everything else is. */
    @Test
    fun exactRepeatsNeedNoModel() = runBlocking<Unit> {
        val page = Canvas(700, 900) { x, y -> if (y > 400) art(x, y) else tone(x, y) }.letters(100, 140, 5).letters(100, 640, 5)
        val r = PageCleaner().clean(page, listOf(text(0, line(100, 140, 5)), text(1, line(100, 640, 5)))) { Painter() }
        assertThat(r.stats.methods).containsExactly(0, FillMethod.PATTERN, 1, FillMethod.MODEL)
        val out = page.cleaned(r)
        for (i in 0 until 700 * 400) assertThat(out[i]).isEqualTo(tone(i % 700, i / 700))
    }

    @Test
    fun withoutAPatternTheFillIsASmoothTransition() {
        val mask = Mask(60, 60).apply { fill(20, 20, 40, 40) }
        val argb = IntArray(3600) { rgb(4 * (it % 60), 100, 0) }
        val out = PatternFill.smooth(argb, mask)
        for (i in out.indices) assertThat(kotlin.math.abs(((out[i] shr 16) and 0xFF) - 4 * (i % 60))).isAtMost(12)
        assertThat(out.map { (it shr 8) and 0xFF }.toSet()).containsExactly(100)
    }

    @Test
    fun theModelIsAskedOnlyWhenThereIsArtwork() = runBlocking<Unit> {
        var asked = 0
        val plain = Canvas(700, 900).letters(100, 140, 5)
        PageCleaner().clean(plain, listOf(text(0, line(100, 140, 5)))) {
            asked++
            null
        }
        assertThat(asked).isEqualTo(0)

        val painter = Painter()
        val page = Canvas(700, 900) { x, y -> if (y > 400) art(x, y) else WHITE }.letters(100, 140, 5).letters(100, 640, 5)
        val r =
            PageCleaner().clean(page, listOf(text(0, line(100, 140, 5)), text(1, line(100, 640, 5)))) {
                asked++
                painter
            }
        assertThat(asked).isEqualTo(1)
        assertThat(r.stats.methods).containsExactly(0, FillMethod.FLAT, 1, FillMethod.MODEL)
        assertThat(r.stats.windows).isEqualTo(1)
        val out = page.cleaned(r)
        // every stroke is gone, and nothing far from the text changed
        assertThat(out[652 * 700 + 112]).isNotEqualTo(BLACK)
        for (i in out.indices) if (i / 700 !in 625..680 && i / 700 !in 130..170) assertThat(out[i]).isEqualTo(page.argb[i])
    }

    @Test
    fun aGreyPageStaysGrey() = runBlocking<Unit> {
        val page = Canvas(600, 600, art).letters(100, 140, 5)
        val out = page.cleaned(PageCleaner().clean(page, listOf(text(0, line(100, 140, 5)))) { Painter(rgb(180, 100, 80)) })
        assertThat(out.all { (it and 0xFF) == ((it shr 8) and 0xFF) && (it and 0xFF) == ((it shr 16) and 0xFF) }).isTrue()
        assertThat(out[152 * 600 + 112] and 0xFF).isEqualTo(120)
    }

    @Test
    fun largePagesAreShownAtHalfSizeAndSmallOnesMirrored() = runBlocking<Unit> {
        val big = Painter()
        val page = Canvas(2000, 2400, art).letters(1000, 1200, 6)
        val r = PageCleaner().clean(page, listOf(text(0, line(1000, 1200, 6)))) { big }
        assertThat(page.decoded.last().width).isEqualTo(1024)
        assertThat(big.shown.single().first.size).isEqualTo(512 * 512)
        assertThat(r.stats.methods[0]).isEqualTo(FillMethod.MODEL)

        val small = Painter()
        val tiny = Canvas(240, 200, art).letters(50, 80, 4)
        val out = tiny.cleaned(PageCleaner().clean(tiny, listOf(text(0, line(50, 80, 4)))) { small })
        assertThat(small.shown.single().first.size).isEqualTo(512 * 512)
        assertThat(out.count { it == PAINTED }).isGreaterThan(500)
    }

    @Test
    fun windowsCoverEveryHoleWithContextAndShareWhenTheyCan() {
        val near = WindowPlanner.plan(listOf(PixelRect(300, 300, 80, 40), PixelRect(420, 380, 60, 60)), 512, 64, 1080, 1528)
        assertThat(near).hasSize(1)
        val far = WindowPlanner.plan(listOf(PixelRect(100, 300, 80, 40), PixelRect(900, 1300, 60, 60)), 512, 64, 1080, 1528)
        assertThat(far).hasSize(2)
        val hole = PixelRect(40, 100, 1000, 700)
        val tiles = WindowPlanner.plan(listOf(hole), 512, 64, 1080, 1528)
        for (y in hole.y until hole.bottom step 7) for (x in hole.x until hole.right step 7) assertThat(tiles.any { x in it.x until it.right && y in it.y until it.bottom }).isTrue()
        for (w in near + far + tiles) assertThat(w.x >= 0 && w.y >= 0 && w.right <= 1080 && w.bottom <= 1528).isTrue()
    }

    /** A second window sees what the first one painted, not the letters. */
    @Test
    fun laterWindowsBuildOnEarlierOnes() = runBlocking<Unit> {
        val painter = Painter()
        val page = Canvas(1080, 700, art).letters(60, 300, 32)
        val r = PageCleaner().clean(page, listOf(text(0, line(60, 300, 32)))) { painter }
        assertThat(r.stats.windows).isAtLeast(3)
        val (shown, holes) = painter.shown[1]
        val painted = shown.indices.count { !holes[it] && shown[it] == PAINTED }
        assertThat(painted).isGreaterThan(0)
    }

    @Test
    fun aTallStripIsNeverDecodedWhole() = runBlocking<Unit> {
        val page = Canvas(800, 12000, art)
        val ys = listOf(500, 4000, 11800)
        ys.forEach { page.letters(200, it, 6) }
        val r = PageCleaner().clean(page, ys.mapIndexed { i, y -> text(i, line(200, y, 6)) }) { Painter() }
        assertThat(r.stats.count(FillMethod.MODEL)).isEqualTo(3)
        assertThat(page.decoded.maxOf { it.width.toLong() * it.height }).isAtMost(512L * 512)
        // The result is applied part by part as well.
        val rect = PixelRect(0, 3900, 800, 300)
        val part = page.decode(rect, 1)
        r.applyTo(part, rect)
        assertThat(part.argb.count { it == PAINTED }).isGreaterThan(500)
    }

    @Test
    fun memoryCancellationAndHugeTexts() {
        val page = Canvas(600, 600, art).letters(100, 140, 5).letters(100, 440, 5)
        val texts = listOf(text(0, line(100, 140, 5)), text(1, line(100, 440, 5)))
        assertThrows(DetectionRefusedException::class.java) { runBlocking { PageCleaner().clean(page, texts, budget = { "full" }) } }

        page.decoded.clear()
        assertThrows(CancellationException::class.java) {
            runBlocking {
                PageCleaner().clean(page, texts) {
                    currentCoroutineContext().cancel()
                    Painter()
                }
            }
        }
        // two regions to find the letters, two to look for a pattern, no window
        assertThat(page.decoded).hasSize(4)

        val r = runBlocking { PageCleaner(InpaintConfig(maxRegionPixels = 1000)).clean(page, texts) }
        assertThat(r.stats.methods.values.toSet()).containsExactly(FillMethod.SKIPPED)
        assertThat(r.patches).isEmpty()
    }

    @Test
    fun lamaGetsColoursThenHolesAndBrokenAnswersAreNamed() {
        val n = 4
        var seen: Tensor.Floats? = null
        val lama =
            LamaInpainter(n) { t ->
                seen = t
                Tensor.Floats(
                    longArrayOf(1, 3, 4, 4),
                    FloatArray(48) {
                        if (it < 16) {
                            1f
                        } else if (it < 32) {
                            0.5f
                        } else {
                            -0.2f
                        }
                    },
                )
            }
        val hole = BooleanArray(16) { it == 5 }
        val out = lama.paint(IntArray(16) { rgb(255, 0, 51) }, hole)
        checkNotNull(seen)
        assertThat(seen.shape.toList()).containsExactly(1L, 4L, 4L, 4L).inOrder()
        assertThat(seen.data[0]).isEqualTo(1f)
        assertThat(seen.data[5]).isEqualTo(0f)
        assertThat(seen.data[32]).isWithin(1e-6f).of(0.2f)
        assertThat(seen.data.slice(48..63).count { it == 1f }).isEqualTo(1)
        assertThat(out[5]).isEqualTo(rgb(255, 128, 0))

        val broken = LamaInpainter(n) { Tensor.Floats(longArrayOf(1, 3, 4, 4), FloatArray(48) { Float.NaN }) }
        assertThrows(EngineException::class.java) { broken.paint(IntArray(16), hole) }
        val wrong = LamaInpainter(n) { Tensor.Floats(longArrayOf(1), FloatArray(1)) }
        assertThrows(EngineException::class.java) { wrong.paint(IntArray(16), hole) }
    }

    @Test
    fun theMetricTellsGoodFromBad() {
        val clean = Canvas(200, 60)
        val page = Canvas(200, 60).letters(20, 20, 5)
        val same = InpaintMetrics.score(page.argb, clean.argb, page.argb, 200)
        assertThat(same.leftPct).isEqualTo(100.0)
        val perfect = InpaintMetrics.score(page.argb, clean.argb, clean.argb, 200)
        assertThat(perfect.leftPct).isEqualTo(0.0)
        assertThat(perfect.error).isEqualTo(0.0)
        val overdone = InpaintMetrics.score(page.argb, clean.argb, Canvas(200, 60).rect(185, 0, 10, 60).argb, 200)
        assertThat(overdone.damagePct).isGreaterThan(20.0)
        assertThat((perfect + overdone).texts).isEqualTo(2)
        assertThat(Pixels(200, 60, clean.argb).bytes).isEqualTo(48_000)
    }
}

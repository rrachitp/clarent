package dev.rrachitp.mtl.ml.detect

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PostProcessorTest {
    private val post = PostProcessor()
    private val page = Tile(0, PixelRect(0, 0, 1000, 1400), vertical = true, cutBefore = false, cutAfter = false)

    private fun d(
        cls: RegionClass,
        l: Number,
        t: Number,
        r: Number,
        b: Number,
        score: Float = 0.9f,
    ) = RawDetection(Box(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat()), cls, score)

    private fun one(vararg ds: RawDetection) = post.process(1000, 1400, listOf(TileDetections(page, ds.toList())))

    @Test
    fun lowScoresAreDropped() {
        val (bubbles, texts) = one(d(RegionClass.BUBBLE, 0, 0, 100, 100, 0.3f), d(RegionClass.FREE_TEXT, 200, 200, 260, 300, 0.49f))
        assertThat(bubbles).isEmpty()
        assertThat(texts).isEmpty()
    }

    /** M11.fix.skipped-text: a black, torn bubble was found with 0.88, the text in it with 0.07, and the text was skipped. */
    @Test
    fun emptyBubblesAndWeakTextAreWorthALook() {
        val tiles =
            listOf(
                TileDetections(
                    page,
                    listOf(
                        d(RegionClass.BUBBLE, 100, 100, 300, 300, 0.88f),
                        d(RegionClass.TEXT_IN_BUBBLE, 140, 140, 260, 260, 0.07f),
                        d(RegionClass.BUBBLE, 500, 100, 700, 300),
                        d(RegionClass.TEXT_IN_BUBBLE, 540, 140, 660, 260),
                        d(RegionClass.TEXT_IN_BUBBLE, 100, 800, 200, 900, 0.12f),
                        d(RegionClass.FREE_TEXT, 500, 800, 600, 900, 0.3f),
                        // mostly artwork, and a second opinion about a text that is there already
                        d(RegionClass.FREE_TEXT, 800, 800, 900, 900, 0.15f),
                        d(RegionClass.FREE_TEXT, 545, 145, 655, 255, 0.4f),
                    ),
                ),
            )
        val (bubbles, texts) = post.process(1000, 1400, tiles)
        assertThat(texts).hasSize(1)
        val unsure = post.unsure(1000, 1400, tiles, bubbles, texts)
        assertThat(unsure.map { it.box }).containsExactly(Box(120f, 120f, 280f, 280f), Box(500f, 800f, 600f, 900f), Box(100f, 800f, 200f, 900f)).inOrder()
        assertThat(unsure.first().bubbleId).isEqualTo(bubbles.first { it.box.left == 100f }.id)
        assertThat((texts + unsure).map { it.id }.toSet()).hasSize(4)
    }

    @Test
    fun duplicatesKeepTheStrongerBox() {
        val (bubbles, _) = one(d(RegionClass.BUBBLE, 0, 0, 100, 100, 0.7f), d(RegionClass.BUBBLE, 2, 2, 101, 99, 0.95f))
        assertThat(bubbles).hasSize(1)
        assertThat(bubbles.single().score).isEqualTo(0.95f)
    }

    @Test
    fun textIsGroupedIntoItsBubble() {
        val (bubbles, texts) =
            one(
                d(RegionClass.BUBBLE, 100, 100, 400, 500),
                d(RegionClass.TEXT_IN_BUBBLE, 150, 150, 350, 300),
                d(RegionClass.TEXT_IN_BUBBLE, 150, 320, 350, 450, 0.8f),
                d(RegionClass.FREE_TEXT, 600, 600, 800, 700),
                // free text that really sits in the bubble becomes its dialogue
                d(RegionClass.BUBBLE, 500, 900, 900, 1300),
                d(RegionClass.FREE_TEXT, 550, 950, 850, 1250),
            )
        assertThat(bubbles).hasSize(2)
        val dialogue = texts.filter { it.kind == TextKind.DIALOGUE }
        assertThat(dialogue).hasSize(2)
        // two pieces in the first bubble became one region
        assertThat(dialogue.first { it.bubbleId == bubbles[0].id }.box).isEqualTo(Box(150f, 150f, 350f, 450f))
        assertThat(dialogue.first { it.bubbleId == bubbles[1].id }.box).isEqualTo(Box(550f, 950f, 850f, 1250f))
        assertThat(texts.single { it.kind == TextKind.FREE }.bubbleId).isNull()
        // ordered top to bottom with ids in that order
        assertThat(texts.map { it.id }).isEqualTo(texts.indices.toList())
        assertThat(texts.map { it.box.top }).isInOrder()
    }

    @Test
    fun cutPiecesSeenWholeInTheNextTileAreDropped() {
        val t0 = Tile(0, PixelRect(0, 0, 1000, 1400), true, cutBefore = false, cutAfter = true)
        val t1 = Tile(1, PixelRect(0, 980, 1000, 1400), true, cutBefore = true, cutAfter = false)
        val (bubbles, _) =
            post.process(
                1000,
                2380,
                listOf(
                    // bubble 1200..1500 is cut by tile 0's bottom edge, whole in tile 1
                    TileDetections(t0, listOf(d(RegionClass.BUBBLE, 100, 1200, 400, 1400, 0.95f))),
                    TileDetections(t1, listOf(d(RegionClass.BUBBLE, 100, 1200, 400, 1500, 0.9f))),
                ),
            )
        assertThat(bubbles.map { it.box }).containsExactly(Box(100f, 1200f, 400f, 1500f))
    }

    @Test
    fun anObjectTallerThanTheOverlapIsJoinedFromItsPieces() {
        val t0 = Tile(0, PixelRect(0, 0, 1000, 1400), true, cutBefore = false, cutAfter = true)
        val t1 = Tile(1, PixelRect(0, 980, 1000, 1400), true, cutBefore = true, cutAfter = false)
        val (bubbles, _) =
            post.process(
                1000,
                2380,
                listOf(
                    TileDetections(t0, listOf(d(RegionClass.BUBBLE, 300, 700, 600, 1400))),
                    TileDetections(t1, listOf(d(RegionClass.BUBBLE, 305, 980, 598, 1900))),
                ),
            )
        assertThat(bubbles.map { it.box }).containsExactly(Box(300f, 700f, 600f, 1900f))
    }

    @Test
    fun boxesOutsideThePageAreClamped() {
        val (bubbles, _) = one(d(RegionClass.BUBBLE, -20, -10, 1100, 300))
        assertThat(bubbles.single().box).isEqualTo(Box(0f, 0f, 1000f, 300f))
    }

    @Test
    fun decodeSkipsUnknownLabelsAndBrokenBoxes() {
        val raw =
            RtDetrDetector.decode(
                longArrayOf(0, 1, 2, 7, 0),
                floatArrayOf(0f, 0f, 10f, 10f, 1f, 1f, 5f, 5f, 2f, 2f, 3f, 9f, 0f, 0f, 1f, 1f, 5f, 5f, 4f, 4f),
                floatArrayOf(0.9f, 0.8f, 0.7f, 0.99f, 0.9f),
            )
        assertThat(raw.map { it.cls }).containsExactly(RegionClass.BUBBLE, RegionClass.TEXT_IN_BUBBLE, RegionClass.FREE_TEXT).inOrder()
    }

    @Test
    fun metricsUseIouForBubblesAndCoverageForText() {
        val truth =
            listOf(
                DetectionMetrics.Truth(RegionClass.BUBBLE, Box(0f, 0f, 100f, 100f)),
                DetectionMetrics.Truth(RegionClass.TEXT_IN_BUBBLE, Box(30f, 30f, 60f, 70f)),
                DetectionMetrics.Truth(RegionClass.FREE_TEXT, Box(300f, 300f, 340f, 320f)),
            )
        val found =
            listOf(
                d(RegionClass.BUBBLE, 5, 5, 100, 100),
                // padded text box: low IoU with the tight truth but covers all of it, and under 4x its area
                d(RegionClass.TEXT_IN_BUBBLE, 20, 25, 70, 80),
                // a huge box "covering" the free text is too big to count
                d(RegionClass.FREE_TEXT, 0, 0, 900, 900),
            )
        val report = DetectionMetrics.evaluate(truth, found)
        assertThat(report.byClass.getValue(RegionClass.BUBBLE)).isEqualTo(DetectionMetrics.Counts(1, 0, 0))
        assertThat(report.byClass.getValue(RegionClass.TEXT_IN_BUBBLE)).isEqualTo(DetectionMetrics.Counts(1, 0, 0))
        assertThat(report.byClass.getValue(RegionClass.FREE_TEXT)).isEqualTo(DetectionMetrics.Counts(0, 1, 1))
        assertThat(report.all.precision).isWithin(1e-9).of(2.0 / 3)
        assertThat(report.all.recall).isWithin(1e-9).of(2.0 / 3)
    }
}

package dev.rrachitp.mtl.ml.detect

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test

class TextDetectorTest {
    /** A page that exists only as a size: tiles are made on request, so a 20000 px strip costs one tile of memory. */
    private class SyntheticPage(
        override val width: Int,
        override val height: Int,
    ) : PageSource {
        val decoded = mutableListOf<PixelRect>()
        var maxLiveBytes = 0L

        override fun decode(
            rect: PixelRect,
            sampleSize: Int,
        ): Pixels {
            decoded += rect
            val w = (rect.width + sampleSize - 1) / sampleSize
            val h = (rect.height + sampleSize - 1) / sampleSize
            maxLiveBytes = maxOf(maxLiveBytes, 4L * w * h)
            // Encode the tile's page offset in the pixels so the fake model can find "its" objects.
            return Pixels(w, h, IntArray(w * h)).also {
                it.argb[0] = rect.y
                it.argb[1] = rect.x
                it.argb[2] = sampleSize
            }
        }
    }

    /** Pretends to see every object of [objects] that is at least partly inside the tile, clipped like a real crop. */
    private class FakeModel(
        private val objects: List<RawDetection>,
    ) : DetectorModel {
        override val inputSize = 640
        var calls = 0

        override fun detect(pixels: Pixels): List<RawDetection> {
            calls++
            val y0 = pixels.argb[0].toFloat()
            val x0 = pixels.argb[1].toFloat()
            val s = pixels.argb[2].toFloat()
            val tile = Box(x0, y0, x0 + pixels.width * s, y0 + pixels.height * s)
            return objects.filter { it.box.intersection(tile) > 0f }.map { o ->
                val b = o.box
                val clipped = Box(maxOf(b.left, tile.left), maxOf(b.top, tile.top), minOf(b.right, tile.right), minOf(b.bottom, tile.bottom))
                o.copy(box = clipped.offset(-x0, -y0).scale(1 / s))
            }
        }
    }

    private fun bubbleColumn(height: Int): List<RawDetection> = // A bubble every 700 px with text inside, plus one 1600 px tall bubble (taller than the overlap).
        (0 until height / 700 - 1).flatMap { i ->
            val top = 100f + i * 700
            listOf(
                RawDetection(Box(200f, top, 600f, top + 420), RegionClass.BUBBLE, 0.95f),
                RawDetection(Box(300f, top + 80, 500f, top + 340), RegionClass.TEXT_IN_BUBBLE, 0.9f),
            )
        } + RawDetection(Box(700f, 5000f, 1000f, 6600f), RegionClass.BUBBLE, 0.9f)

    @Test
    fun aTwentyThousandPixelStripIsDetectedTileByTile() = runTest {
        val page = SyntheticPage(1080, 20000)
        val objects = bubbleColumn(20000)
        val model = FakeModel(objects)
        val result = TextDetector().detect(page, model)

        val plan = TilePlanner.plan(1080, 20000)
        assertThat(result.stats.tiles).isEqualTo(plan.tiles.size)
        assertThat(model.calls).isEqualTo(plan.tiles.size)
        // Never more than one tile of pixels: 1080 x 1512 ARGB, far below the 86 MB of the whole strip.
        assertThat(page.maxLiveBytes).isEqualTo(4L * 1080 * 1512)
        assertThat(result.stats.peakTileBytes).isEqualTo(page.maxLiveBytes)
        // Every object found exactly once, in the right place, despite the overlaps and cuts.
        val report = DetectionMetrics.evaluate(objects.map { DetectionMetrics.Truth(it.cls, it.box) }, result.asRaw())
        assertThat(report.all.falsePositives).isEqualTo(0)
        assertThat(report.all.falseNegatives).isEqualTo(0)
        assertThat(result.bubbles.map { it.box }).contains(Box(700f, 5000f, 1000f, 6600f))
        assertThat(result.dialogue.all { it.bubbleId != null }).isTrue()
    }

    /** M11.fix.closer-look: a burst bubble that is overlooked on the whole page is found when a part of the page fills the model's view. */
    @Test
    fun theCloserLookFindsWhatTheWholePageHides() = runTest {
        val page = SyntheticPage(1080, 1528)
        val seen = FakeModel(listOf(RawDetection(Box(700f, 100f, 1000f, 500f), RegionClass.BUBBLE, 0.9f), RawDetection(Box(750f, 150f, 950f, 450f), RegionClass.TEXT_IN_BUBBLE, 0.9f)))
        // The second bubble is cut by the parts beginning at the right and at the bottom, and whole in the first one.
        val hidden = FakeModel(listOf(RawDetection(Box(300f, 500f, 600f, 850f), RegionClass.BUBBLE, 0.8f), RawDetection(Box(350f, 550f, 550f, 800f), RegionClass.TEXT_IN_BUBBLE, 0.7f)))
        val model =
            object : DetectorModel {
                override val inputSize = 640

                override fun detect(pixels: Pixels) = seen.detect(pixels) + if (pixels.width < 1080) hidden.detect(pixels) else emptyList()
            }
        val result = TextDetector().detect(page, model)
        assertThat(page.decoded).hasSize(5)
        assertThat(result.stats.tiles).isEqualTo(1)
        // Nothing twice, and the find is left to the reader to confirm.
        assertThat(result.bubbles.map { it.box }).containsExactly(Box(700f, 100f, 1000f, 500f), Box(300f, 500f, 600f, 850f))
        assertThat(result.texts).hasSize(1)
        val found = result.unsure.single()
        assertThat(found.box).isEqualTo(Box(350f, 550f, 550f, 800f))
        assertThat(found.score).isEqualTo(0.7f)
        assertThat(result.bubbles.single { it.id == found.bubbleId }.box).isEqualTo(Box(300f, 500f, 600f, 850f))
        assertThat(found.id).isNotEqualTo(result.texts.single().id)
        assertThat(TextDetector(DetectorConfig(closerLook = false)).detect(page, model).unsure).isEmpty()
    }

    @Test
    fun aSubsampledPageIsScaledBack() = runTest {
        val objects = listOf(RawDetection(Box(400f, 600f, 1200f, 1600f), RegionClass.BUBBLE, 0.9f))
        val result = TextDetector().detect(SyntheticPage(2000, 2828), FakeModel(objects))
        assertThat(result.stats.sampleSize).isEqualTo(2)
        assertThat(result.bubbles.single().box).isEqualTo(Box(400f, 600f, 1200f, 1600f))
    }

    @Test
    fun theBudgetCanRefuseATile() = runTest {
        val err =
            runCatching { TextDetector().detect(SyntheticPage(1080, 1500), FakeModel(emptyList()), DecodeBudget { "no room for $it bytes" }) }.exceptionOrNull()
        assertThat(err).isInstanceOf(DetectionRefusedException::class.java)
        assertThat(err!!.message).contains("no room")
    }

    @Test
    fun cancellationStopsBetweenTiles() {
        val page = SyntheticPage(1080, 20000)
        val job = Job()
        val model =
            object : DetectorModel {
                override val inputSize = 640

                override fun detect(pixels: Pixels): List<RawDetection> {
                    if (page.decoded.size == 3) job.cancel()
                    return emptyList()
                }
            }
        assertThrows(CancellationException::class.java) {
            runBlocking(job) { TextDetector().detect(page, model) }
        }
        assertThat(page.decoded).hasSize(3)
    }
}

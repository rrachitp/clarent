package dev.rrachitp.mtl.ml.detect

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GeometryAndTilesTest {
    @Test
    fun boxMaths() {
        val a = Box(0f, 0f, 10f, 10f)
        val b = Box(5f, 0f, 15f, 10f)
        assertThat(a.intersection(b)).isEqualTo(50f)
        assertThat(a.iou(b)).isWithin(1e-6f).of(50f / 150f)
        assertThat(Box(2f, 2f, 4f, 4f).fractionInside(a)).isEqualTo(1f)
        assertThat(a.fractionInside(Box(2f, 2f, 4f, 4f))).isWithin(1e-6f).of(0.04f)
        assertThat(a.union(b)).isEqualTo(Box(0f, 0f, 15f, 10f))
        assertThat(Box(5f, 5f, 3f, 3f).area).isEqualTo(0f)
        assertThat(a.overlapX(b)).isWithin(1e-6f).of(0.5f)
        assertThat(Box(-5f, -5f, 50f, 50f).clampTo(20f, 30f)).isEqualTo(Box(0f, 0f, 20f, 30f))
    }

    @Test
    fun ordinaryPagesAreOneTile() {
        val plan = TilePlanner.plan(1080, 1528)
        assertThat(plan.tiles).hasSize(1)
        assertThat(plan.tiles.single().rect).isEqualTo(PixelRect(0, 0, 1080, 1528))
        assertThat(plan.tiles.single().cutBefore || plan.tiles.single().cutAfter).isFalse()
        assertThat(plan.sampleSize).isEqualTo(1)
        // A big scan is decoded at half size (short side 1000 still >= 640).
        assertThat(TilePlanner.plan(2000, 2828).sampleSize).isEqualTo(2)
    }

    @Test
    fun tallStripTilesCoverEverythingWithTheOverlap() {
        val config = DetectorConfig()
        val plan = TilePlanner.plan(1080, 20000, config)
        val tiles = plan.tiles
        val length = (1080 * config.tileAspect).toInt()
        assertThat(tiles.size).isEqualTo(19)
        assertThat(tiles.first().rect.y).isEqualTo(0)
        assertThat(tiles.last().rect.bottom).isEqualTo(20000)
        assertThat(tiles.all { it.vertical && it.rect.width == 1080 && it.rect.height == length }).isTrue()
        assertThat(tiles.first().cutBefore).isFalse()
        assertThat(tiles.last().cutAfter).isFalse()
        assertThat(tiles.drop(1).dropLast(1).all { it.cutBefore && it.cutAfter }).isTrue()
        tiles.zipWithNext().forEach { (a, b) ->
            val shared = a.rect.bottom - b.rect.y
            assertThat(shared.toFloat()).isAtLeast(length * config.overlap - 1)
        }
    }

    @Test
    fun wideSpreadsTileSideways() {
        val plan = TilePlanner.plan(5000, 1500)
        assertThat(plan.tiles.size).isGreaterThan(1)
        assertThat(plan.tiles.none { it.vertical }).isTrue()
        assertThat(plan.tiles.last().rect.right).isEqualTo(5000)
        assertThat(plan.tiles.all { it.rect.height == 1500 }).isTrue()
    }

    @Test
    fun sampleSizeKeepsTheShortSideAboveTheInput() {
        assertThat(TilePlanner.sampleSize(1080, 640)).isEqualTo(1)
        assertThat(TilePlanner.sampleSize(1280, 640)).isEqualTo(2)
        assertThat(TilePlanner.sampleSize(5200, 640)).isEqualTo(8)
        assertThat(TilePlanner.sampleSize(300, 640)).isEqualTo(1)
    }

    @Test
    fun preprocessGivesPlanarRgbInZeroToOne() {
        val red = Pixels(1000, 1400, IntArray(1000 * 1400) { 0xFFFF0000.toInt() })
        val input = Preprocess.toModelInput(red, 64)
        assertThat(input.size).isEqualTo(3 * 64 * 64)
        assertThat(input.take(64 * 64).all { it > 0.999f }).isTrue()
        assertThat(input.drop(64 * 64).all { it < 0.001f }).isTrue()
    }

    @Test
    fun preprocessAveragesWhenShrinking() {
        // 1-pixel black/white stripes average to mid grey instead of aliasing to one colour.
        val w = 1280
        val stripes = Pixels(w, 64, IntArray(w * 64) { i -> if ((i % w) % 2 == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() })
        val input = Preprocess.toModelInput(stripes, 64)
        val mean = input.average()
        assertThat(mean).isWithin(0.02).of(0.5)
        assertThat(input.maxOrNull()!! - input.minOrNull()!!).isLessThan(0.1f)
    }
}

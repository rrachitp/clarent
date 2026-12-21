package dev.rrachitp.mtl.ml.ocr

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.fixtures.OcrFixtures
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.ReadingDirection.LEFT_TO_RIGHT
import dev.rrachitp.mtl.core.model.ReadingDirection.RIGHT_TO_LEFT
import dev.rrachitp.mtl.core.model.ReadingDirection.TOP_TO_BOTTOM
import dev.rrachitp.mtl.ml.detect.Box
import org.junit.Test

/** M06.reading-order (ROADMAP AC "reading-order tests pass"): panels from gutters, and bubbles inside them. */
class ReadingOrderTest {
    private fun b(
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
    ) = Box(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat())

    @Test
    fun sideBySideBubblesFollowTheDirection() {
        val boxes = listOf(b(10, 20, 100, 200), b(150, 60, 250, 240), b(300, 10, 400, 180))
        assertThat(ReadingOrder.order(boxes, RIGHT_TO_LEFT)).containsExactly(2, 1, 0).inOrder()
        assertThat(ReadingOrder.order(boxes, LEFT_TO_RIGHT)).containsExactly(0, 1, 2).inOrder()
    }

    @Test
    fun aColumnOfBubblesIsFinishedBeforeTheNext() {
        // two stacked bubbles on the right, one tall one on the left
        val boxes = listOf(b(10, 20, 150, 400), b(200, 10, 350, 180), b(210, 210, 360, 410))
        assertThat(ReadingOrder.order(boxes, RIGHT_TO_LEFT)).containsExactly(1, 2, 0).inOrder()
        assertThat(ReadingOrder.order(boxes, LEFT_TO_RIGHT)).containsExactly(0, 1, 2).inOrder()
    }

    @Test
    fun stripsReadDownwards() {
        val boxes = listOf(b(400, 900, 700, 1000), b(50, 100, 300, 200), b(420, 420, 700, 520), b(40, 400, 300, 500))
        assertThat(ReadingOrder.order(boxes, TOP_TO_BOTTOM)).containsExactly(1, 3, 2, 0).inOrder()
    }

    /** Without the panels, the tall right panel's lower bubble would be read after both left panels. */
    @Test
    fun panelsKeepTheirBubblesTogether() {
        val panels = listOf(b(600, 0, 1000, 900), b(0, 0, 580, 400), b(0, 420, 580, 900))
        val boxes = listOf(b(50, 50, 200, 300), b(700, 600, 900, 850), b(700, 50, 900, 300), b(50, 500, 200, 800))
        assertThat(ReadingOrder.order(boxes, RIGHT_TO_LEFT, panels)).containsExactly(2, 1, 0, 3).inOrder()
    }

    @Test
    fun interlockedAndEmptyInputsStillGiveEveryBoxOnce() {
        val pinwheel = listOf(b(0, 0, 60, 30), b(70, 0, 100, 60), b(40, 70, 100, 100), b(0, 40, 30, 100))
        for (d in ReadingDirection.entries) assertThat(ReadingOrder.order(pinwheel, d)).containsExactly(0, 1, 2, 3)
        assertThat(ReadingOrder.order(pinwheel, LEFT_TO_RIGHT).first()).isEqualTo(0)
        assertThat(ReadingOrder.order(pinwheel, RIGHT_TO_LEFT).first()).isEqualTo(1)
        assertThat(ReadingOrder.order(emptyList(), LEFT_TO_RIGHT)).isEmpty()
        val same = List(3) { b(0, 0, 10, 10) }
        assertThat(ReadingOrder.order(same, RIGHT_TO_LEFT)).containsExactly(0, 1, 2)
    }

    /** Every fixture layout, from the true panels and bubbles (no model involved). */
    @Test
    fun everyFixturePageIsOrderedRight() {
        for (page in OcrFixtures.pages) {
            val direction = if (page.layout == "strip") {
                TOP_TO_BOTTOM
            } else if (page.rtl) {
                RIGHT_TO_LEFT
            } else {
                LEFT_TO_RIGHT
            }
            val bubbles = page.dialogue.map { o -> o.bubble!!.let { Box(it[0], it[1], it[2], it[3]) } }
            val panels = page.panels.map { Box(it[0], it[1], it[2], it[3]) }
            // Shuffled in a fixed way, so the input order cannot help.
            val mixed = bubbles.indices.sortedBy { (it * 7 + 3) % bubbles.size }
            val order = ReadingOrder.order(mixed.map { bubbles[it] }, direction, panels).map { mixed[it] }
            assertWithMessage(page.file).that(order).isEqualTo(bubbles.indices.toList())
        }
    }

    /** Panels are found in the drawn pages, in reading order, including the blurred and noisy ones. */
    @Test
    fun panelsAreFoundFromTheGutters() {
        for (page in OcrFixtures.pages.filter { it.layout != "strip" }) {
            val image = OcrFixtures.stream(page.file).use { javax.imageio.ImageIO.read(it) }
            val w = page.width / 2
            val h = page.height / 2
            val gray = GrayImage(w, h, ByteArray(w * h) { i -> (image.getRGB(i % w * 2, i / w * 2) and 0xFF).toByte() })
            val found = PanelFinder.find(gray, if (page.rtl) RIGHT_TO_LEFT else LEFT_TO_RIGHT).map { Box(it.x * 2f, it.y * 2f, it.right * 2f, it.bottom * 2f) }
            assertWithMessage("${page.file}: found $found, true ${page.panels}").that(found.size).isEqualTo(page.panels.size)
            found.zip(page.panels).forEach { (f, p) -> assertWithMessage(page.file).that(f.iou(Box(p[0], p[1], p[2], p[3]))).isAtLeast(0.95f) }
        }
    }
}

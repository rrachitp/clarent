package dev.rrachitp.mtl.ml.inpaint

import dev.rrachitp.mtl.core.fixtures.InpaintFixtures
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.PageSource
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.detect.Pixels
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.ocr.TextLine
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

internal const val WHITE = -1
internal const val BLACK = 0xFF shl 24

internal fun rgb(
    r: Int,
    g: Int,
    b: Int,
) = BLACK or (r shl 16) or (g shl 8) or b

/** A page in memory that tests draw on; remembers what was decoded. */
internal class Canvas(
    override val width: Int,
    override val height: Int,
    ground: (x: Int, y: Int) -> Int = { _, _ -> WHITE },
) : PageSource {
    val argb = IntArray(width * height) { ground(it % width, it / width) }
    val decoded = ArrayList<PixelRect>()

    fun rect(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        colour: Int = BLACK,
    ) = apply { for (yy in y until y + h) for (xx in x until x + w) argb[yy * width + xx] = colour }

    fun frame(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        colour: Int = BLACK,
    ) = rect(x, y, w, 3, colour).rect(x, y + h - 3, w, 3, colour).rect(x, y, 3, h, colour).rect(x + w - 3, y, 3, h, colour)

    /** "Letters": 24 px crosses, 30 px apart, [n] in a line. */
    fun letters(
        x: Int,
        y: Int,
        n: Int,
        colour: Int = BLACK,
    ) = apply {
        repeat(n) { k ->
            rect(x + 30 * k + 10, y, 5, 24, colour)
            rect(x + 30 * k, y + 10, 24, 5, colour)
        }
    }

    override fun decode(
        rect: PixelRect,
        sampleSize: Int,
    ): Pixels {
        decoded += rect
        val w = (rect.width + sampleSize - 1) / sampleSize
        val h = (rect.height + sampleSize - 1) / sampleSize
        return Pixels(w, h, IntArray(w * h) { argb[(rect.y + it / w * sampleSize) * width + rect.x + it % w * sampleSize] })
    }

    fun cleaned(page: CleanPage): IntArray = argb.copyOf().also { page.applyTo(Pixels(width, height, it), PixelRect(0, 0, width, height)) }

    companion object {
        /** getRGB() brightens grey images (it treats them as linear light); Android gives the stored values. */
        fun read(file: String): Canvas {
            val image: BufferedImage = InpaintFixtures.stream(file).use { ImageIO.read(it) }
            val grey = image.raster.numBands == 1
            return Canvas(image.width, image.height) { x, y -> if (grey) image.raster.getSample(x, y, 0) * 0x010101 or BLACK else image.getRGB(x, y) }
        }
    }
}

internal fun text(
    order: Int,
    vararg lines: Box,
    box: Box = lines.reduce(Box::union),
    kind: TextKind = TextKind.DIALOGUE,
) = TextBlock(order, order, null, kind, box, false, lines.map { TextLine(it, "文", 0.9f) }, 0.9f)

/** The line of [Canvas.letters] with the recogniser's usual 3 px of air. */
internal fun line(
    x: Int,
    y: Int,
    n: Int,
) = Box(x - 3f, y - 3f, x + 30f * n - 3, y + 27f)

/** The true text of a fixture page as if the recogniser had read it. */
internal fun InpaintFixtures.Page.blocks(): List<TextBlock> = objects.mapIndexed { i, o ->
    fun box(b: List<Float>) = Box(b[0], b[1], b[2], b[3])
    TextBlock(i, i, null, if (o.kind == "free") TextKind.FREE else TextKind.DIALOGUE, box(o.box), o.vertical, o.lineBoxes.map { TextLine(box(it), "", 1f) }, 1f)
}

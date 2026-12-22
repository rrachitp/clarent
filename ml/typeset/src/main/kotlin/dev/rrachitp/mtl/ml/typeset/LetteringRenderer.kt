package dev.rrachitp.mtl.ml.typeset

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import dev.rrachitp.mtl.ml.inpaint.CleanPage

private const val REFERENCE = 100f

private fun paint(typeface: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).also {
    it.typeface = typeface
    it.hinting = Paint.HINTING_OFF
}

/** [TextMeasurer] over an Android font. Not thread-safe. */
class PaintMeasurer(
    typeface: Typeface,
    capitals: Boolean,
) : TextMeasurer {
    private val paint = paint(typeface).apply { textSize = REFERENCE }
    private val widths = HashMap<String, Float>()

    override fun width(text: String): Float = widths.getOrPut(text) { paint.measureText(text) / REFERENCE }

    override val capHeight: Float = bounds("H").let { -it.top / REFERENCE }
    override val descent: Float = bounds("gpqy").let { it.bottom / REFERENCE }
    override val lineHeight: Float = if (capitals) capHeight * 1.42f else (capHeight + descent) * 1.22f

    private fun bounds(text: String) = Rect().also { paint.getTextBounds(text, 0, text.length, it) }
}

/** Lays the cleaned parts and the lettering of a page onto a canvas whose units are page pixels. */
class LetteringRenderer(
    dialogue: Typeface,
    soundEffects: Typeface,
) {
    private val paints = mapOf(FontRole.DIALOGUE to paint(dialogue), FontRole.SOUND_EFFECT to paint(soundEffects)).onEach { it.value.textAlign = Paint.Align.CENTER }

    fun draw(
        canvas: Canvas,
        item: Lettering,
    ) {
        val p = paints.getValue(item.font)
        p.textSize = item.size
        canvas.save()
        if (item.turned) canvas.rotate(90f, item.box.centerX, item.box.centerY)
        if (item.outline != null) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = item.outlineWidth * 2
            p.strokeJoin = Paint.Join.ROUND
            p.color = item.outline
            for (l in item.lines) canvas.drawText(l.text, l.centerX, l.baseline, p)
        }
        p.style = Paint.Style.FILL
        p.color = item.color
        for (l in item.lines) canvas.drawText(l.text, l.centerX, l.baseline, p)
        canvas.restore()
    }

    companion object {
        /** The repainted parts that touch the rows [top] to [bottom]. */
        fun drawPatches(
            canvas: Canvas,
            page: CleanPage,
            top: Int,
            bottom: Int,
        ) {
            val filter = Paint(Paint.FILTER_BITMAP_FLAG)
            for (patch in page.patches) {
                val r = patch.rect
                if (r.bottom <= top || r.y >= bottom) continue
                val part = Bitmap.createBitmap(patch.argb, r.width, r.height, Bitmap.Config.ARGB_8888)
                canvas.drawBitmap(part, r.x.toFloat(), r.y.toFloat(), filter)
                part.recycle()
            }
        }
    }
}

package dev.rrachitp.mtl.ml.typeset

import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.Bubble
import dev.rrachitp.mtl.ml.detect.PageSource
import dev.rrachitp.mtl.ml.detect.PixelRect
import dev.rrachitp.mtl.ml.inpaint.CleanPage
import dev.rrachitp.mtl.ml.ocr.TextBlock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.text.Normalizer
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class FontRole { DIALOGUE, SOUND_EFFECT }

/** How well a text went into its place; the review editor (M12) shows everything but [FITS]. */
enum class LetteringStatus {
    FITS,

    /** A word is divided. */
    DIVIDED,

    /** Smaller than comfortable to read. */
    SMALL,

    /** Larger than its bubble: it runs over the edge rather than losing words. */
    OVERFLOWS,
}

/** One translated text, ready to draw. All positions are page pixels. */
data class Lettering(
    /** [TextBlock.order]. */
    val order: Int,
    val role: TextRole,
    val font: FontRole,
    val size: Float,
    val lines: List<SetLine>,
    val color: Int,
    /** Drawn around the letters where the ground is not plain. */
    val outline: Int?,
    /** Turned clockwise by a quarter around the middle of [box] (tall, narrow captions). */
    val turned: Boolean,
    /** What the lines cover, before turning. */
    val box: Box,
    val status: LetteringStatus,
) {
    val outlineWidth: Float get() = if (outline == null) 0f else size * OUTLINE

    /** The part of the page the drawn text touches. */
    val bounds: Box
        get() {
            val m = outlineWidth + size * 0.1f
            val b = if (turned) turn(box) else box
            return Box(b.left - m, b.top - m, b.right + m, b.bottom + m)
        }

    companion object {
        private const val OUTLINE = 0.13f

        internal fun turn(b: Box) = Box(b.centerX - b.height / 2, b.centerY - b.width / 2, b.centerX + b.height / 2, b.centerY + b.width / 2)
    }
}

data class PageLettering(
    val items: List<Lettering>,
) {
    fun count(status: LetteringStatus) = items.count { it.status == status }
}

/**
 * Puts the translations of a page into place: dialogue into the free room of its bubble, captions where the original stood, sound
 * effects as the user wants them. All dialogue of a page ends up at about the same size, as in a printed comic. No text is ever
 * cut: one that is too long gets smaller, and at last runs over its bubble ([LetteringStatus]).
 */
class PageLetterer(
    private val dialogue: TextMeasurer,
    private val soundEffects: TextMeasurer,
    private val settings: LetteringSettings,
) {
    private class Placed(
        val block: TextBlock,
        val role: TextRole,
        val text: String,
        val shape: Shape,
        /** [shape] with hardly any margin, for long words in thin bubbles. */
        val tight: Shape,
        /** The room without a margin, for texts that do not fit. */
        val outer: Box,
        val fitted: Fitted?,
        val ground: Ground,
    )

    private class Ground(
        val luminance: Int,
        val plain: Boolean,
    )

    /**
     * [translations] by [TextBlock.order]; blocks without one are left alone. [clean] is the page's text removal: shapes and colours
     * are read from the page as it will look.
     */
    suspend fun letter(
        page: PageSource,
        bubbles: List<Bubble>,
        blocks: List<TextBlock>,
        translations: Map<Int, String>,
        clean: CleanPage?,
    ): PageLettering {
        // A double page is read at the size of its halves.
        val width = if (page.width > page.height * 1.1f) page.width / 2f else page.width.toFloat()
        val usual = width * USUAL * settings.size.scale
        val least = width * LEAST
        val floor = width * FLOOR
        val work = blocks.mapNotNull { b -> translations[b.order]?.let { tidy(it) }?.takeIf { it.isNotEmpty() }?.let { b to it } }
        val fitter = TextFitter(dialogue, settings.capitals)
        val boxes = bubbles.associateBy { it.id }

        val placed = ArrayList<Placed>()
        for ((b, text) in work) {
            currentCoroutineContext().ensureActive()
            if (SoundEffects.roleOf(b) != TextRole.DIALOGUE) continue
            val bubble = b.bubbleId?.let { boxes[it]?.box }?.union(b.box) ?: grow(b.box, 1.15f, page)
            val others = blocks.filter { it.order != b.order && it.box.intersection(bubble) > 0f }.map { it.box }
            val margin = (min(bubble.width, bubble.height) * MARGIN).coerceIn(2f, max(2f, width * 0.02f))
            val rect = pixels(Box(bubble.left - 6, bubble.top - 6, bubble.right + 6, bubble.bottom + 6), page)
            val argb = if (rect.width.toLong() * rect.height <= MAX_REGION) page.decode(rect, 1).also { clean?.applyTo(it, rect) }.argb else null
            val found = argb?.let { ShapeFinder.find(it, rect, bubble, b.box, others) }
            val room = found ?: if (b.bubbleId != null) Shape.bubble(bubble) else Shape.rectangle(bubble)
            val ground = argb?.let { ground(it, rect, b.box) } ?: Ground(255, plain = false)
            // Texts that share a bubble must not run into each other when one of them is too long.
            val outer = if (others.isEmpty()) bubble else grow(b.box, 1.3f, page)
            placed += Placed(b, TextRole.DIALOGUE, text, room.inset(margin), room.inset(min(margin, edge(least))), outer, fitter.fit(text, room.inset(margin), least, usual * LARGEST), ground)
        }
        val sizes = placed.mapNotNull { it.fitted?.size }.sorted()
        val cap = if (sizes.isEmpty()) usual else max(least, min(usual * LARGEST, sizes[sizes.size / 2] * EVEN))
        val items = ArrayList<Lettering>()
        for (p in placed) {
            val f = p.fitted
            items +=
                if (f != null && f.size <= cap) {
                    lettering(p, f, LetteringStatus.FITS)
                } else if (f != null) {
                    lettering(p, fitter.fit(p.text, p.shape, least, cap) ?: f, LetteringStatus.FITS)
                } else {
                    squeeze(p, fitter, least, floor, page)
                }
        }

        for ((b, text) in work) {
            currentCoroutineContext().ensureActive()
            val role = SoundEffects.roleOf(b)
            // Everything already on the page, so that captions and notes keep clear of it.
            val taken = bubbles.map { it.box } + blocks.filter { it.order != b.order }.map { it.box } + items.map { it.bounds }
            when {
                role == TextRole.CAPTION -> items += caption(b, text, fitter, usual, least, floor, page, clean, taken)
                role == TextRole.SOUND_EFFECT && settings.soundEffects == SoundEffectMode.NOTE -> items += note(b, text, usual, floor, page, taken)
                role == TextRole.SOUND_EFFECT && settings.soundEffects == SoundEffectMode.TRANSLATE -> items += effect(b, text, width, least, floor, page, clean)
            }
        }
        return PageLettering(items.sortedBy { it.order })
    }

    private fun tidy(text: String): String {
        val s = Normalizer.normalize(text, Normalizer.Form.NFKC).map { WESTERN[it] ?: it.toString() }.joinToString("").replace(Regex("""\s+"""), " ").trim()
        return if (settings.capitals) s.uppercase(Locale.ENGLISH) else s
    }

    // ---- dialogue ----

    private fun lettering(
        p: Placed,
        f: Fitted,
        status: LetteringStatus,
    ) = lettering(p.block, p.role, FontRole.DIALOGUE, f, status, p.ground)

    /**
     * Too long for its bubble at a comfortable size. Whole words come first: closer to the outline, then smaller. Only then are words
     * divided, then the text gets smaller still, and at last it runs over the edge.
     */
    private fun squeeze(
        p: Placed,
        fitter: TextFitter,
        least: Float,
        floor: Float,
        page: PageSource,
    ): Lettering {
        fitter.fit(p.text, p.tight, least, least)?.let { return lettering(p, it, LetteringStatus.FITS) }
        fitter.fit(p.text, p.tight, least * SMALLER, least)?.let { return lettering(p, it, LetteringStatus.SMALL) }
        fitter.fit(p.text, p.tight, least * SMALLER, least * 1.1f, divide = true)?.let { return lettering(p, it, if (it.hyphenated) LetteringStatus.DIVIDED else LetteringStatus.SMALL) }
        val edge = edge(least)
        for (shape in listOf(p.tight, Shape.bubble(p.outer, exponent = 4f).inset(edge), Shape.rectangle(p.outer).inset(edge))) {
            fitter.fit(p.text, shape, floor, least, divide = true)?.let { return lettering(p, it, LetteringStatus.SMALL) }
        }
        val f = overflow(p.text, p.outer, fitter, floor, page)
        return lettering(p.block, p.role, FontRole.DIALOGUE, f, LetteringStatus.OVERFLOWS, Ground(p.ground.luminance, plain = false))
    }

    /** The least that stays free between letters and outline. */
    private fun edge(least: Float) = max(2f, least * 0.2f)

    /** Grows the box around its middle, inside the page, until the text fits. The last way out, and one that always ends. */
    private fun overflow(
        text: String,
        box: Box,
        fitter: TextFitter,
        floor: Float,
        page: PageSource,
    ): Fitted {
        var size = floor
        while (true) {
            var b = box
            for (i in 0 until 12) {
                fitter.fit(text, Shape.rectangle(b), size, size)?.let { return it }
                b = grow(b, 1.2f, page)
            }
            size *= 0.8f
        }
    }

    // ---- captions ----

    private fun caption(
        b: TextBlock,
        text: String,
        fitter: TextFitter,
        usual: Float,
        least: Float,
        floor: Float,
        page: PageSource,
        clean: CleanPage?,
        taken: List<Box>,
    ): Lettering {
        val ground = groundAt(b.box, page, clean)
        val good = max(least, usual * GOOD)
        val inPlace = fitter.fit(text, Shape.rectangle(b.box), least, usual)
        var best: Pair<Fitted, Boolean>? = inPlace?.let { it to false }
        var roomy = Shape.rectangle(b.box)
        if (inPlace == null || inPlace.size < good) {
            roomy = framed(b, widened(b.box, dialogue.width(text) * usual * dialogue.lineHeight * usual, page, taken), page, clean)
            val f = fitter.fit(text, roomy, least, usual)
            if (f != null && (best == null || f.size > best.first.size)) best = f to false
            // Japanese captions often stand in a narrow column between two panels: turn the line instead of dividing every word.
            if (b.box.height > b.box.width * 2.5f && (best == null || best.first.size < good)) {
                val t = fitter.fit(text, Shape.rectangle(Lettering.turn(b.box)), least, usual)
                if (t != null && (best == null || t.size > best.first.size)) best = t to true
            }
        }
        best?.let { (f, turned) -> return lettering(b, TextRole.CAPTION, FontRole.DIALOGUE, f, LetteringStatus.FITS, ground, turned) }
        fitter.fit(text, roomy, least * SMALLER, least)?.let { return lettering(b, TextRole.CAPTION, FontRole.DIALOGUE, it, LetteringStatus.SMALL, ground) }
        fitter.fit(text, roomy, floor, least, divide = true)?.let { return lettering(b, TextRole.CAPTION, FontRole.DIALOGUE, it, if (it.hyphenated) LetteringStatus.DIVIDED else LetteringStatus.SMALL, ground) }
        return lettering(b, TextRole.CAPTION, FontRole.DIALOGUE, overflow(text, b.box, fitter, floor, page), LetteringStatus.OVERFLOWS, Ground(ground.luminance, plain = false))
    }

    /** The part of [room] inside the caption's own box, if one is drawn around it. */
    private fun framed(
        b: TextBlock,
        room: Box,
        page: PageSource,
        clean: CleanPage?,
    ): Shape {
        val open = Shape.rectangle(room)
        val rect = pixels(Box(room.left - 6, room.top - 6, room.right + 6, room.bottom + 6), page)
        if (rect.width.toLong() * rect.height > MAX_REGION) return open
        val argb = page.decode(rect, 1).also { clean?.applyTo(it, rect) }.argb
        return ShapeFinder.find(argb, rect, room, b.box, open = open)?.inset(FRAME) ?: open
    }

    /** Room for [need] square pixels of text around [b], wider than high, without touching what is [taken]. */
    private fun widened(
        b: Box,
        need: Float,
        page: PageSource,
        taken: List<Box>,
    ): Box {
        val beside = taken.filter { it.bottom > b.top && it.top < b.bottom && it.intersection(b) <= 0f }
        val left = beside.filter { it.centerX < b.centerX }.maxOfOrNull { it.right } ?: 0f
        val right = beside.filter { it.centerX >= b.centerX }.minOfOrNull { it.left } ?: page.width.toFloat()
        val target = max(b.width, sqrt(need * ROOM * 1.6f))
        val reach = min(target / 2, max(b.width / 2, min(b.centerX - left, right - b.centerX) - 4f))
        val x0 = b.centerX - reach
        val x1 = b.centerX + reach
        // One line of Japanese is seldom one line of English: grow in height too, as far as nothing is in the way.
        val across = taken.filter { it.right > x0 && it.left < x1 && it.intersection(b) <= 0f }
        val above = across.filter { it.centerY < b.centerY }.maxOfOrNull { it.bottom } ?: 0f
        val below = across.filter { it.centerY >= b.centerY }.minOfOrNull { it.top } ?: page.height.toFloat()
        val height = max(b.height, need * ROOM * 1.25f / (x1 - x0))
        val tall = min(height / 2, max(b.height / 2, min(b.centerY - above, below - b.centerY) - 4f))
        return Box(x0, b.centerY - tall, x1, b.centerY + tall)
    }

    // ---- sound effects ----

    /** A small translation beside the original, where it covers the least. */
    private fun note(
        b: TextBlock,
        text: String,
        usual: Float,
        floor: Float,
        page: PageSource,
        taken: List<Box>,
    ): Lettering {
        val fitter = TextFitter(soundEffects, settings.capitals)
        var size = usual * NOTE
        while (true) {
            val w = min(soundEffects.width(text) * size * 1.02f + 1, max(b.box.width * 1.4f, usual * 8))
            val lines = max(1, ceil(soundEffects.width(text) * size / w).toInt())
            // One line more than calculated: words do not fill lines evenly.
            for (n in lines..lines + 2) {
                val h = (soundEffects.lineHeight * (n - 1) + soundEffects.capHeight + soundEffects.descent) * size * 1.02f + 1
                val gap = size * 0.35f
                val places =
                    listOf(
                        Box(b.box.centerX - w / 2, b.box.bottom + gap, b.box.centerX + w / 2, b.box.bottom + gap + h),
                        Box(b.box.centerX - w / 2, b.box.top - gap - h, b.box.centerX + w / 2, b.box.top - gap),
                        Box(b.box.right + gap, b.box.centerY - h / 2, b.box.right + gap + w, b.box.centerY + h / 2),
                        Box(b.box.left - gap - w, b.box.centerY - h / 2, b.box.left - gap, b.box.centerY + h / 2),
                    ).map { shifted(it, page) }
                val place = places.minBy { p -> taken.sumOf { it.intersection(p).toDouble() } + p.intersection(b.box) * 0.7 }
                fitter.fit(text, Shape.rectangle(place), size, size)?.let {
                    return lettering(b, TextRole.SOUND_EFFECT, FontRole.SOUND_EFFECT, it, LetteringStatus.FITS, Ground(255, plain = false))
                }
            }
            size *= 0.8f
            if (size < floor) return lettering(b, TextRole.SOUND_EFFECT, FontRole.SOUND_EFFECT, overflow(text, b.box, fitter, floor, page), LetteringStatus.OVERFLOWS, Ground(255, plain = false))
        }
    }

    /** In place of the original, as large as it was. */
    private fun effect(
        b: TextBlock,
        text: String,
        width: Float,
        least: Float,
        floor: Float,
        page: PageSource,
        clean: CleanPage?,
    ): Lettering {
        val fitter = TextFitter(soundEffects, settings.capitals)
        val ground = Ground(groundAt(b.box, page, clean).luminance, plain = false)
        val upright = fitter.fit(text, Shape.rectangle(b.box), least, width * LARGEST_EFFECT)
        val turned = if (b.box.height > b.box.width * 1.6f) fitter.fit(text, Shape.rectangle(Lettering.turn(b.box)), least, width * LARGEST_EFFECT) else null
        val f = listOfNotNull(upright, turned).maxByOrNull { it.size } ?: fitter.fit(text, Shape.rectangle(b.box), least, width * LARGEST_EFFECT, divide = true)
        if (f != null) return lettering(b, TextRole.SOUND_EFFECT, FontRole.SOUND_EFFECT, f, if (f.hyphenated) LetteringStatus.DIVIDED else LetteringStatus.FITS, ground, f === turned)
        return lettering(b, TextRole.SOUND_EFFECT, FontRole.SOUND_EFFECT, overflow(text, b.box, fitter, floor, page), LetteringStatus.OVERFLOWS, ground)
    }

    // ---- shared ----

    private fun lettering(
        b: TextBlock,
        role: TextRole,
        font: FontRole,
        f: Fitted,
        status: LetteringStatus,
        ground: Ground,
        turned: Boolean = false,
    ): Lettering {
        val m = if (font == FontRole.DIALOGUE) dialogue else soundEffects
        val half = f.lines.maxOf { it.width } / 2
        val x = f.lines.first().centerX
        val box = Box(x - half, f.lines.first().baseline - m.capHeight * f.size, x + half, f.lines.last().baseline + (if (settings.capitals) 0f else m.descent * f.size))
        val dark = ground.luminance >= 128
        return Lettering(
            b.order, role, font, f.size, f.lines, if (dark) BLACK else WHITE,
            if (ground.plain) {
                null
            } else if (dark) {
                WHITE
            } else {
                BLACK
            },
            turned, box, status,
        )
    }

    private fun groundAt(
        box: Box,
        page: PageSource,
        clean: CleanPage?,
    ): Ground {
        val r = pixels(box, page)
        // Only the brightness is needed: the middle of a very large region is enough.
        val h = min(r.height, (MAX_REGION / r.width).toInt().coerceAtLeast(1))
        val part = PixelRect(r.x, r.y + (r.height - h) / 2, r.width, h)
        return ground(page.decode(part, 1).also { clean?.applyTo(it, part) }.argb, part, box)
    }

    /** Average brightness under a text, and whether it is even enough to read letters without an outline. */
    private fun ground(
        argb: IntArray,
        rect: PixelRect,
        box: Box,
    ): Ground {
        var n = 0
        var sum = 0L
        var squares = 0L
        val x0 = max(0, box.left.toInt() - rect.x)
        val x1 = min(rect.width, box.right.toInt() - rect.x)
        for (y in max(0, box.top.toInt() - rect.y) until min(rect.height, box.bottom.toInt() - rect.y) step 2) {
            for (x in x0 until x1 step 2) {
                val c = argb[y * rect.width + x]
                val l = ((c shr 16 and 0xFF) * 77 + (c shr 8 and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
                n++
                sum += l
                squares += l * l
            }
        }
        if (n == 0) return Ground(255, plain = false)
        val mean = sum.toDouble() / n
        val deviation = sqrt(max(0.0, squares.toDouble() / n - mean * mean))
        return Ground(mean.toInt(), plain = deviation < PLAIN && (mean < 90 || mean > 165))
    }

    private fun pixels(
        b: Box,
        page: PageSource,
    ): PixelRect {
        val x = b.left.toInt().coerceIn(0, page.width - 1)
        val y = b.top.toInt().coerceIn(0, page.height - 1)
        return PixelRect(x, y, b.right.toInt().coerceIn(x + 1, page.width) - x, b.bottom.toInt().coerceIn(y + 1, page.height) - y)
    }

    private fun grow(
        b: Box,
        factor: Float,
        page: PageSource,
    ): Box = shifted(Box(b.centerX - b.width * factor / 2, b.centerY - b.height * factor / 2, b.centerX + b.width * factor / 2, b.centerY + b.height * factor / 2), page)

    /** Moved, and only if it is larger than the page cut, to lie on the page. */
    private fun shifted(
        b: Box,
        page: PageSource,
    ): Box {
        val dx = if (b.left < 0) -b.left else min(0f, page.width - b.right)
        val dy = if (b.top < 0) -b.top else min(0f, page.height - b.bottom)
        return b.offset(dx, dy).clampTo(page.width.toFloat(), page.height.toFloat())
    }

    private companion object {
        const val BLACK = 0xFF shl 24
        const val WHITE = -1

        /** Font sizes as shares of the page's width: usual comic lettering, the smallest that reads well on a phone, and the end. */
        const val USUAL = 0.0245f
        const val LEAST = 0.0155f
        const val FLOOR = 0.0105f

        /** A short shout may be this much larger than usual, but not more than [EVEN] times the page's typical size. */
        const val LARGEST = 1.3f
        const val EVEN = 1.15f
        const val LARGEST_EFFECT = 0.13f
        const val NOTE = 1f
        const val GOOD = 0.8f

        /** Whole words may get this much smaller than the smallest comfortable size before one is divided. */
        const val SMALLER = 0.8f
        const val MARGIN = 0.07f

        /** Lines never fill their room completely. */
        const val ROOM = 1.35f
        const val PLAIN = 14.0

        /** Between a caption and the box around it. */
        const val FRAME = 3f
        const val MAX_REGION = 6_000_000L

        /** East Asian punctuation that Western comic fonts do not have. */
        val WESTERN = mapOf('、' to ", ", '。' to ". ", '「' to "\"", '」' to "\"", '『' to "\"", '』' to "\"", '〜' to "~", '・' to " ", '【' to "[", '】' to "]", '’' to "'", '‘' to "'", '“' to "\"", '”' to "\"")
    }
}

package dev.rrachitp.mtl.ml.ocr

import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.PixelRect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds a page's panels from its gutters: strips of plain background that run right across the page (or across a part
 * already cut out). Cutting again and again, rows first and then columns, gives the panels in reading order. Pages
 * without clear gutters simply stay in fewer, larger parts, and [ReadingOrder] falls back to the text boxes.
 */
object PanelFinder {
    private const val MAX_DEPTH = 6

    /** Share of a gutter line that may be off (noise, JPEG artefacts). */
    private const val NOISE = 0.006f

    /** [page] is a small grey copy (about 300 to 800 px wide). Boxes come back in its pixels. */
    fun find(
        page: GrayImage,
        direction: ReadingDirection,
    ): List<PixelRect> {
        val threshold = page.otsu()
        val dark = BooleanArray(page.data.size) { (page.data[it].toInt() and 0xFF) <= threshold }
        val out = ArrayList<PixelRect>()
        Cutter(dark, page.width, max(2, min(page.width, page.height) / 150), max(12, min(page.width, page.height) / 12), direction)
            .cut(PixelRect(0, 0, page.width, page.height), 0, out)
        return out
    }

    private class Cutter(
        private val dark: BooleanArray,
        private val stride: Int,
        private val minGutter: Int,
        private val minPanel: Int,
        private val direction: ReadingDirection,
    ) {
        fun cut(
            r: PixelRect,
            depth: Int,
            out: MutableList<PixelRect>,
        ) {
            val rows = parts(r, byRows = true)
            if (rows.isEmpty()) return
            if (depth < MAX_DEPTH) {
                if (rows.size > 1) return rows.forEach { cut(it, depth + 1, out) }
                val columns = parts(rows[0], byRows = false)
                if (columns.size > 1) {
                    val ordered = if (direction == ReadingDirection.RIGHT_TO_LEFT) columns.reversed() else columns
                    return ordered.forEach { cut(it, depth + 1, out) }
                }
                if (columns.isEmpty()) return
                out += columns[0]
            } else {
                out += rows[0]
            }
        }

        /** The non-gutter stretches of [r] along one axis, margins trimmed. Slivers (page numbers, specks) are dropped. */
        private fun parts(
            r: PixelRect,
            byRows: Boolean,
        ): List<PixelRect> {
            val length = if (byRows) r.height else r.width
            val across = if (byRows) r.width else r.height
            // 1 = background, 2 = solid black, 0 = drawing.
            val kind =
                IntArray(length) { i ->
                    var n = 0
                    for (k in 0 until across) if (if (byRows) dark[(r.y + i) * stride + r.x + k] else dark[(r.y + k) * stride + r.x + i]) n++
                    if (n <= across * NOISE) {
                        1
                    } else if (n >= across * (1 - NOISE)) {
                        2
                    } else {
                        0
                    }
                }
            // White stretches separate panels when wide enough, and are trimmed at the ends. A black stretch is a panel's
            // own border unless it is much wider: cutting a border away would open the panel's white inside to cutting.
            val spans = ArrayList<IntArray>()
            var i = 0
            var start = 0
            while (i < length) {
                var j = i + 1
                while (j < length && kind[j] == kind[i]) j++
                val gutter = if (kind[i] == 1) j - i >= minGutter || i == 0 || j == length else kind[i] == 2 && j - i >= minGutter * 3
                if (gutter) {
                    if (i > start) spans += intArrayOf(start, i)
                    start = j
                }
                i = j
            }
            if (start < length) spans += intArrayOf(start, length)
            val big = spans.filter { it[1] - it[0] >= minPanel }.ifEmpty { spans.takeIf { it.size == 1 }.orEmpty() }
            return big.map { (a, b) -> if (byRows) PixelRect(r.x, r.y + a, r.width, b - a) else PixelRect(r.x + a, r.y, b - a, r.height) }
        }
    }
}

/** Puts boxes (bubbles or free text) in the order a reader meets them (ROADMAP M06). */
object ReadingOrder {
    /**
     * Returns the indices of [boxes] in reading order. [panels] (page pixels, already in reading order, may be empty)
     * come first: every box belongs to the panel it overlaps most. Inside a panel the boxes are cut into rows, then
     * columns, wherever a straight line separates them; boxes that no line separates are ordered by position.
     */
    fun order(
        boxes: List<Box>,
        direction: ReadingDirection,
        panels: List<Box> = emptyList(),
    ): List<Int> {
        if (panels.size < 2 || direction == ReadingDirection.TOP_TO_BOTTOM) return cut(boxes.indices.toList(), boxes, direction)
        return boxes.indices
            .groupBy { i -> panelOf(boxes[i], panels) }
            .toSortedMap()
            .values
            .flatMap { cut(it, boxes, direction) }
    }

    private fun panelOf(
        box: Box,
        panels: List<Box>,
    ): Int {
        val best = panels.indices.maxBy { box.intersection(panels[it]) }
        if (box.intersection(panels[best]) > 0f) return best
        return panels.indices.minBy { i ->
            val dx = max(0f, max(panels[i].left - box.centerX, box.centerX - panels[i].right))
            val dy = max(0f, max(panels[i].top - box.centerY, box.centerY - panels[i].bottom))
            dx * dx + dy * dy
        }
    }

    private fun cut(
        ids: List<Int>,
        boxes: List<Box>,
        direction: ReadingDirection,
    ): List<Int> {
        if (ids.size < 2) return ids
        val rows = split(ids, { boxes[it].top }, { boxes[it].bottom })
        if (rows.size > 1) return rows.flatMap { cut(it, boxes, direction) }
        val columns = split(ids, { boxes[it].left }, { boxes[it].right })
        if (columns.size > 1) return (if (direction == ReadingDirection.RIGHT_TO_LEFT) columns.reversed() else columns).flatMap { cut(it, boxes, direction) }
        // Interlocked boxes: take the one nearest the starting corner, then look again (the rest may separate now).
        val first =
            ids.minBy { i ->
                val b = boxes[i]
                b.centerY + if (direction == ReadingDirection.RIGHT_TO_LEFT) -b.centerX else b.centerX
            }
        return listOf(first) + cut(ids - first, boxes, direction)
    }

    /** Groups whose spans do not overlap, ascending. Spans may touch or overlap by a tenth (loose boxes). */
    private fun split(
        ids: List<Int>,
        from: (Int) -> Float,
        to: (Int) -> Float,
    ): List<List<Int>> {
        val groups = ArrayList<MutableList<Int>>()
        var end = Float.NEGATIVE_INFINITY
        for (i in ids.sortedBy(from)) {
            val slack = abs(to(i) - from(i)) * 0.1f
            if (groups.isEmpty() || from(i) + slack < end) {
                if (groups.isEmpty()) groups += mutableListOf(i) else groups.last() += i
            } else {
                groups += mutableListOf(i)
            }
            end = max(end, to(i) - slack)
        }
        return groups
    }
}

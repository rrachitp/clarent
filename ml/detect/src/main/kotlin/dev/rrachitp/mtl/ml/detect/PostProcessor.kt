package dev.rrachitp.mtl.ml.detect

import kotlin.math.max
import kotlin.math.min

/** One tile's boxes, already moved into page pixels. */
data class TileDetections(
    val tile: Tile,
    val detections: List<RawDetection>,
)

/**
 * Turns per-tile model boxes into one clean page result (ROADMAP M05):
 * 1. drops boxes under the score threshold;
 * 2. a box touching a tile's inner (cut) edge may be incomplete: it is dropped when a neighbouring tile saw the same
 *    object whole, and joined with its other pieces when the object was taller than the overlap;
 * 3. non-maximum suppression per class (duplicates from overlapping tiles), plus text boxes lying inside a stronger
 *    text box of the same class;
 * 4. groups text into bubbles: dialogue gets its bubble's id, free text that sits inside a bubble becomes dialogue,
 *    and (by default) all text of one bubble becomes one region.
 */
class PostProcessor(
    private val config: DetectorConfig = DetectorConfig(),
) {
    private data class Candidate(
        val d: RawDetection,
        val cut: Boolean,
    )

    fun process(
        pageWidth: Int,
        pageHeight: Int,
        tiles: List<TileDetections>,
    ): Pair<List<Bubble>, List<TextRegion>> {
        val w = pageWidth.toFloat()
        val h = pageHeight.toFloat()
        val candidates =
            tiles.flatMap { td ->
                td.detections
                    .filter { it.score >= config.scoreThreshold && it.box.area > 0f }
                    .map { d ->
                        val box = d.box.clampTo(w, h)
                        Candidate(d.copy(box = box), isCut(box, td.tile))
                    }.filter { it.d.box.area > 0f }
            }
        val merged = resolveCuts(candidates)
        val kept = suppress(merged)
        return group(kept)
    }

    /**
     * What only the closer look at the [parts] of the page found: texts, and the bubbles around them. Ids go on from the lists given.
     * Boxes at the inner edge of a part may be cut and do not count.
     */
    fun closer(
        pageWidth: Int,
        pageHeight: Int,
        parts: List<Pair<PixelRect, List<RawDetection>>>,
        bubbles: List<Bubble>,
        texts: List<TextRegion>,
    ): Pair<List<Bubble>, List<TextRegion>> {
        val found =
            parts.flatMap { (r, all) ->
                val margin = max(3f, max(r.width, r.height) * config.cutEdgeFraction)
                all.filter {
                    val b = it.box
                    it.score >= config.scoreThreshold && b.area > 0f && (r.x == 0 || b.left > r.x + margin) && (r.y == 0 || b.top > r.y + margin) &&
                        (r.right >= pageWidth || b.right < r.right - margin) && (r.bottom >= pageHeight || b.bottom < r.bottom - margin)
                }.map { it.copy(box = it.box.clampTo(pageWidth.toFloat(), pageHeight.toFloat())) }
            }.filter { it.box.area > 0f }

        fun isNew(
            b: Box,
            known: List<Box>,
        ) = known.none { it.intersection(b) > 0.1f * min(it.area, b.area) }
        val newTexts = suppress(found.filter { it.cls != RegionClass.BUBBLE && isNew(it.box, texts.map(TextRegion::box)) })
        val newBubbles = suppress(found.filter { it.cls == RegionClass.BUBBLE && isNew(it.box, bubbles.map(Bubble::box)) }).filter { b -> newTexts.any { it.box.fractionInside(b.box) >= FREE_IN_BUBBLE } }
        val (_, grouped) = group(newTexts + bubbles.map { RawDetection(it.box, RegionClass.BUBBLE, it.score) } + newBubbles)
        val added = newBubbles.mapIndexed { i, d -> Bubble(bubbles.size + i, d.box, d.score) }
        val all = bubbles + added
        // [group] numbers the bubbles itself, so they are found again by their boxes.
        val order = all.sortedWith(compareBy({ it.box.top }, { it.box.left }))
        return added to grouped.mapIndexed { i, t -> t.copy(id = texts.size + i, bubbleId = t.bubbleId?.let { order[it].id }) }
    }

    /** See [PageDetection.unsure]. At most [MAX_UNSURE], the likeliest first: each one costs the reader time. */
    fun unsure(
        pageWidth: Int,
        pageHeight: Int,
        tiles: List<TileDetections>,
        bubbles: List<Bubble>,
        texts: List<TextRegion>,
    ): List<TextRegion> {
        val out = ArrayList<TextRegion>()

        fun isNew(b: Box) = texts.none { it.box.intersection(b) > 0.1f * min(it.box.area, b.area) } && out.none { it.box.intersection(b) > 0.1f * min(it.box.area, b.area) }

        // A bubble is there for its text, whatever the text itself was scored.
        for (b in bubbles) {
            if (texts.any { it.box.intersection(b.box) > 0.3f * min(it.box.area, b.box.area) }) continue
            val dx = b.box.width * BUBBLE_EDGE
            val dy = b.box.height * BUBBLE_EDGE
            val inner = Box(b.box.left + dx, b.box.top + dy, b.box.right - dx, b.box.bottom - dy)
            if (isNew(inner)) out += TextRegion(texts.size + out.size, inner, min(b.score, config.scoreThreshold / 2), TextKind.DIALOGUE, b.id)
        }
        val weak =
            tiles.flatMap { td ->
                td.detections
                    .filter { it.cls != RegionClass.BUBBLE && it.score >= (if (it.cls == RegionClass.FREE_TEXT) config.unsureFreeThreshold else config.unsureThreshold) && it.score < config.scoreThreshold && it.box.area > 0f && !isCut(it.box, td.tile) }
                    .map { it.copy(box = it.box.clampTo(pageWidth.toFloat(), pageHeight.toFloat())) }
            }
        for (d in weak.sortedByDescending { it.score }) {
            if (out.size >= MAX_UNSURE) break
            if (d.box.area > 0f && isNew(d.box)) out += TextRegion(texts.size + out.size, d.box, d.score, if (d.cls == RegionClass.TEXT_IN_BUBBLE) TextKind.DIALOGUE else TextKind.FREE, null)
        }
        return out
    }

    private fun isCut(
        box: Box,
        tile: Tile,
    ): Boolean {
        val r = tile.rect
        val length = if (tile.vertical) r.height else r.width
        val margin = max(3f, length * config.cutEdgeFraction)
        return if (tile.vertical) {
            (tile.cutBefore && box.top <= r.y + margin) || (tile.cutAfter && box.bottom >= r.bottom - margin)
        } else {
            (tile.cutBefore && box.left <= r.x + margin) || (tile.cutAfter && box.right >= r.right - margin)
        }
    }

    /** Whole boxes stay; cut pieces seen whole elsewhere go; remaining pieces of one object are joined. */
    private fun resolveCuts(all: List<Candidate>): List<RawDetection> {
        val whole = all.filterNot { it.cut }.map { it.d }
        val pieces =
            all
                .filter { it.cut }
                .map { it.d }
                .filterNot { p -> whole.any { it.cls == p.cls && p.box.fractionInside(it.box) >= COVERED } }
                .toMutableList()
        // Join pieces of the same object: same class, same column (or row), and overlapping each other.
        var changed = true
        while (changed) {
            changed = false
            loop@ for (i in pieces.indices) {
                for (j in i + 1 until pieces.size) {
                    val a = pieces[i]
                    val b = pieces[j]
                    if (a.cls != b.cls) continue
                    val sameColumn = a.box.overlapX(b.box) >= SAME_LINE && a.box.overlapY(b.box) > 0f
                    val sameRow = a.box.overlapY(b.box) >= SAME_LINE && a.box.overlapX(b.box) > 0f
                    val sameLine = sameColumn || sameRow
                    if (!sameLine) continue
                    pieces[i] = RawDetection(a.box.union(b.box), a.cls, max(a.score, b.score))
                    pieces.removeAt(j)
                    changed = true
                    break@loop
                }
            }
        }
        return whole + pieces
    }

    private fun suppress(all: List<RawDetection>): List<RawDetection> {
        val kept = ArrayList<RawDetection>()
        for (d in all.sortedByDescending { it.score }) {
            val dup =
                kept.any { k ->
                    k.cls == d.cls &&
                        (k.box.iou(d.box) > config.nmsIou || (d.cls != RegionClass.BUBBLE && d.box.fractionInside(k.box) >= NESTED))
                }
            if (!dup) kept += d
        }
        return kept
    }

    private fun group(all: List<RawDetection>): Pair<List<Bubble>, List<TextRegion>> {
        val bubbles =
            all
                .filter { it.cls == RegionClass.BUBBLE }
                .sortedWith(compareBy({ it.box.top }, { it.box.left }))
                .mapIndexed { i, d -> Bubble(i, d.box, d.score) }

        data class Placed(
            val box: Box,
            val score: Float,
            val kind: TextKind,
            val bubbleId: Int?,
        )
        val placed =
            all.filter { it.cls != RegionClass.BUBBLE }.map { t ->
                val best = bubbles.maxByOrNull { t.box.fractionInside(it.box) }
                val inside = best?.let { t.box.fractionInside(it.box) } ?: 0f
                when {
                    t.cls == RegionClass.TEXT_IN_BUBBLE -> Placed(t.box, t.score, TextKind.DIALOGUE, best?.id?.takeIf { inside >= IN_BUBBLE })
                    inside >= FREE_IN_BUBBLE -> Placed(t.box, t.score, TextKind.DIALOGUE, best!!.id)
                    else -> Placed(t.box, t.score, TextKind.FREE, null)
                }
            }
        val joined =
            if (!config.mergeTextPerBubble) {
                placed
            } else {
                val (inBubble, other) = placed.partition { it.bubbleId != null }
                inBubble.groupBy { it.bubbleId }.values.map { group ->
                    group.reduce { a, b -> Placed(a.box.union(b.box), max(a.score, b.score), TextKind.DIALOGUE, a.bubbleId) }
                } + other
            }
        val texts =
            joined
                .sortedWith(compareBy({ it.box.top }, { it.box.left }))
                .mapIndexed { i, p -> TextRegion(i, p.box, p.score, p.kind, p.bubbleId) }
        return bubbles to texts
    }

    private companion object {
        /** A cut piece this much inside a whole box of the same class is that box. */
        const val COVERED = 0.6f

        /** Two cut pieces share a column/row when their spans overlap this much. */
        const val SAME_LINE = 0.6f

        /** A text box this much inside a stronger one of the same class is a duplicate. */
        const val NESTED = 0.85f

        /** Dialogue belongs to the bubble it lies at least this much inside. */
        const val IN_BUBBLE = 0.5f

        /** Free text lying this much inside a bubble is really dialogue. */
        const val FREE_IN_BUBBLE = 0.7f

        /** Outline and empty rim of a bubble, on every side. */
        const val BUBBLE_EDGE = 0.1f
        const val MAX_UNSURE = 8
    }
}

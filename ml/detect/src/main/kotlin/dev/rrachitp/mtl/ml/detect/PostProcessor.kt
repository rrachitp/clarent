package dev.rrachitp.mtl.ml.detect

import kotlin.math.max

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
    }
}

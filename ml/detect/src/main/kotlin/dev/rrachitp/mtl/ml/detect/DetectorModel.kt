package dev.rrachitp.mtl.ml.detect

import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.ModelSession
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import dev.rrachitp.mtl.ml.runtime.session.floats
import dev.rrachitp.mtl.ml.runtime.session.longs

/** Finds boxes in one tile. [RtDetrDetector] is the real one; tests use fakes. */
interface DetectorModel {
    val inputSize: Int

    /** Boxes in tile pixels (0..pixels.width, 0..pixels.height), all scores (the post-processor filters). */
    fun detect(pixels: Pixels): List<RawDetection>
}

/**
 * The comic text and bubble detector (RT-DETR-v2, ADR 0009) through a [ModelSession]. The exported model takes
 * `images` (1 x 3 x 640 x 640, RGB 0..1) and `orig_target_sizes` (1 x 2, width and height as int64), and returns its
 * top 300 queries as `labels` (int64), `boxes` (x0, y0, x1, y1 already scaled to the given size) and `scores`.
 * Passing the tile's own size means the boxes come back in tile pixels.
 */
class RtDetrDetector(
    private val session: ModelSession,
    override val inputSize: Int = 640,
) : DetectorModel {
    init {
        val missing = listOf(IMAGES, SIZES).filterNot { it in session.inputNames }
        if (missing.isNotEmpty()) throw EngineException("not a supported detector: inputs ${session.inputNames.sorted()} lack $missing")
    }

    override fun detect(pixels: Pixels): List<RawDetection> {
        val input = Preprocess.toModelInput(pixels, inputSize)
        val out =
            session.run(
                mapOf(
                    IMAGES to Tensor.Floats(longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong()), input),
                    SIZES to Tensor.Longs(longArrayOf(1, 2), longArrayOf(pixels.width.toLong(), pixels.height.toLong())),
                ),
            )
        return decode(out.longs(LABELS).data, out.floats(BOXES).data, out.floats(SCORES).data)
    }

    companion object {
        const val IMAGES = "images"
        const val SIZES = "orig_target_sizes"
        const val LABELS = "labels"
        const val BOXES = "boxes"
        const val SCORES = "scores"

        /** Unknown labels and broken boxes are skipped, never thrown: one odd query must not lose a page. */
        fun decode(
            labels: LongArray,
            boxes: FloatArray,
            scores: FloatArray,
        ): List<RawDetection> {
            if (boxes.size != labels.size * 4 || scores.size != labels.size) {
                throw EngineException("detector output sizes disagree: ${labels.size} labels, ${boxes.size / 4} boxes, ${scores.size} scores")
            }
            return labels.indices.mapNotNull { i ->
                val cls = RegionClass.fromLabel(labels[i]) ?: return@mapNotNull null
                val b = Box(boxes[4 * i], boxes[4 * i + 1], boxes[4 * i + 2], boxes[4 * i + 3])
                if (!b.left.isFinite() || !b.bottom.isFinite() || b.area <= 0f || !scores[i].isFinite()) return@mapNotNull null
                RawDetection(b, cls, scores[i])
            }
        }
    }
}

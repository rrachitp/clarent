package dev.rrachitp.mtl.ml.detect

/**
 * Precision and recall against hand-placed boxes (ROADMAP M05, TESTING.md). Matching rules (ADR 0009):
 * - bubbles: same class and IoU >= 0.5 (the usual detection rule);
 * - text: same class, the detection covers >= 90% of the true text's ink box, and is at most 4x its area. The model
 *   draws text boxes with padding while fixture boxes are tight to the ink, so IoU would punish a box that OCR
 *   can use perfectly well; the area cap stops one huge box from "covering" everything.
 * Each true box matches at most one detection (greedy, best first). Unmatched detections are false positives.
 */
object DetectionMetrics {
    const val BUBBLE_IOU = 0.5f
    const val TEXT_COVERAGE = 0.9f
    const val TEXT_MAX_AREA_RATIO = 4f

    data class Truth(
        val cls: RegionClass,
        val box: Box,
    )

    data class Counts(
        val truePositives: Int,
        val falsePositives: Int,
        val falseNegatives: Int,
    ) {
        val precision: Double get() = if (truePositives + falsePositives == 0) 1.0 else truePositives.toDouble() / (truePositives + falsePositives)
        val recall: Double get() = if (truePositives + falseNegatives == 0) 1.0 else truePositives.toDouble() / (truePositives + falseNegatives)

        operator fun plus(o: Counts) = Counts(truePositives + o.truePositives, falsePositives + o.falsePositives, falseNegatives + o.falseNegatives)

        companion object {
            val ZERO = Counts(0, 0, 0)
        }
    }

    data class Report(
        val byClass: Map<RegionClass, Counts>,
    ) {
        val all: Counts get() = byClass.values.fold(Counts.ZERO) { a, b -> a + b }

        operator fun plus(o: Report) = Report(RegionClass.entries.associateWith { (byClass[it] ?: Counts.ZERO) + (o.byClass[it] ?: Counts.ZERO) })

        fun summary(): String = RegionClass.entries.joinToString("; ") { c ->
            val k = byClass[c] ?: Counts.ZERO
            "%s P=%.3f R=%.3f (tp %d fp %d fn %d)".format(c.name.lowercase(), k.precision, k.recall, k.truePositives, k.falsePositives, k.falseNegatives)
        } + "; all P=%.3f R=%.3f".format(all.precision, all.recall)

        companion object {
            val EMPTY = Report(emptyMap())
        }
    }

    fun matches(
        truth: Truth,
        found: RawDetection,
    ): Float? {
        if (truth.cls != found.cls) return null
        return if (truth.cls == RegionClass.BUBBLE) {
            truth.box.iou(found.box).takeIf { it >= BUBBLE_IOU }
        } else {
            val coverage = truth.box.fractionInside(found.box)
            coverage.takeIf { it >= TEXT_COVERAGE && found.box.area <= TEXT_MAX_AREA_RATIO * truth.box.area }
        }
    }

    fun evaluate(
        truths: List<Truth>,
        found: List<RawDetection>,
    ): Report {
        val pairs =
            truths.indices
                .flatMap { t -> found.indices.mapNotNull { f -> matches(truths[t], found[f])?.let { Triple(t, f, it) } } }
                .sortedByDescending { it.third }
        val usedT = HashSet<Int>()
        val usedF = HashSet<Int>()
        for ((t, f, _) in pairs) {
            if (t in usedT || f in usedF) continue
            usedT += t
            usedF += f
        }
        return Report(
            RegionClass.entries.associateWith { c ->
                val tp = usedT.count { truths[it].cls == c }
                val fn = truths.indices.count { truths[it].cls == c && it !in usedT }
                val fp = found.indices.count { found[it].cls == c && it !in usedF }
                Counts(tp, fp, fn)
            },
        )
    }
}

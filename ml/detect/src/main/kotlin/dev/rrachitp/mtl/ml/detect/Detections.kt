package dev.rrachitp.mtl.ml.detect

/**
 * What the detector finds (ADR 0009). The model knows three classes: speech bubbles, text inside a bubble, and text
 * outside any bubble. Text outside bubbles is where sound effects and captions/narration live; the model does not
 * tell those two apart, so they share [TextKind.FREE] until OCR (M06) and translation (M07) look at the words.
 */
enum class RegionClass(
    /** The model's class index. */
    val label: Int,
) {
    BUBBLE(0),
    TEXT_IN_BUBBLE(1),
    FREE_TEXT(2),
    ;

    companion object {
        fun fromLabel(label: Long): RegionClass? = entries.firstOrNull { it.label.toLong() == label }
    }
}

/** One box straight from the model (tile or page coordinates). */
data class RawDetection(
    val box: Box,
    val cls: RegionClass,
    val score: Float,
)

enum class TextKind {
    /** Dialogue: text inside a speech bubble. */
    DIALOGUE,

    /** Text outside bubbles: sound effects, captions, narration, signs. */
    FREE,
}

data class Bubble(
    val id: Int,
    val box: Box,
    val score: Float,
)

data class TextRegion(
    val id: Int,
    val box: Box,
    val score: Float,
    val kind: TextKind,
    /** The bubble this text sits in, or null (free text, or dialogue whose bubble outline was not found). */
    val bubbleId: Int?,
)

/** Time and memory spent on one page (logged at DEBUG, shown by the overlay, read by the checker). */
data class DetectionStats(
    val tiles: Int,
    val sampleSize: Int,
    val decodeMs: Long,
    val inferMs: Long,
    val postMs: Long,
    val totalMs: Long,
    /** Largest decoded tile (ARGB bytes) held at one time. */
    val peakTileBytes: Long,
    val rawDetections: Int,
)

/** Everything found on one page, in page pixels, ordered top to bottom (reading order comes in M06). */
data class PageDetection(
    val width: Int,
    val height: Int,
    val bubbles: List<Bubble>,
    val texts: List<TextRegion>,
    val stats: DetectionStats,
    /**
     * Places that may hold text: what only the closer look found (with its score), what the model gave a low score, and bubbles
     * it found no text in. Not part of [texts] or the
     * metrics; the reader looks at them and keeps what reads clearly (ADR 0016).
     */
    val unsure: List<TextRegion> = emptyList(),
) {
    val dialogue: List<TextRegion> get() = texts.filter { it.kind == TextKind.DIALOGUE }
    val freeText: List<TextRegion> get() = texts.filter { it.kind == TextKind.FREE }

    /** Flattened back into classed boxes (metrics, overlay). */
    fun asRaw(): List<RawDetection> = bubbles.map { RawDetection(it.box, RegionClass.BUBBLE, it.score) } +
        texts.map { RawDetection(it.box, if (it.kind == TextKind.DIALOGUE) RegionClass.TEXT_IN_BUBBLE else RegionClass.FREE_TEXT, it.score) }
}

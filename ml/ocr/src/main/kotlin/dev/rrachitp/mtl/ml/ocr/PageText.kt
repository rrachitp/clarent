package dev.rrachitp.mtl.ml.ocr

import dev.rrachitp.mtl.core.model.ReadingChoice
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.SourceLanguage
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.TextKind

/** The text of one bubble (or one free text), read and placed in the page's reading order. */
data class TextBlock(
    /** 0, 1, 2 … in reading order. */
    val order: Int,
    /** The detector's text region id. */
    val regionId: Int,
    val bubbleId: Int?,
    val kind: TextKind,
    val box: Box,
    val vertical: Boolean,
    /** The lines as written (vertical: right to left), page pixels. Text removal (M09) uses the boxes. */
    val lines: List<TextLine>,
    val confidence: Float,
) {
    /** The lines joined without breaks: Japanese and Chinese do not put spaces at line ends. */
    val text: String get() = lines.joinToString("") { it.text }
}

data class TextLine(
    val box: Box,
    val text: String,
    val confidence: Float,
)

data class OcrStats(
    val regions: Int,
    /** Regions dropped because nothing readable was in them (detector false alarms, artwork). */
    val dropped: Int,
    val lines: Int,
    val decodeMs: Long,
    val inferMs: Long,
    val totalMs: Long,
    /** Largest decoded region (ARGB bytes) held at one time. */
    val peakRegionBytes: Long,
)

/** Everything read on one page, [blocks] in reading order. */
data class PageText(
    val width: Int,
    val height: Int,
    val blocks: List<TextBlock>,
    val language: TextLanguage,
    val direction: ReadingDirection,
    val scripts: ScriptCounts,
    val stats: OcrStats,
)

/** What is known about the page's series before reading it. */
data class ReadingHints(
    val choice: ReadingChoice = ReadingChoice.AUTO,
    val source: SourceLanguage = SourceLanguage.OTHER,
)

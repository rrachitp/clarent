package dev.rrachitp.mtl.pipeline

import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.Bubble
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.ocr.OcrStats
import dev.rrachitp.mtl.ml.ocr.PageText
import dev.rrachitp.mtl.ml.ocr.ScriptCounts
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.ocr.TextLine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * What was found and read on a page, as it is saved (M11): the part of [PageText] and the bubbles that the later stages and the
 * review editor (M12) need. Short names, because there is one for every page of every translated chapter.
 */
@Serializable
data class PageRecord(
    @SerialName("w") val width: Int,
    @SerialName("h") val height: Int,
    @SerialName("lang") val language: TextLanguage = TextLanguage.UNKNOWN,
    @SerialName("dir") val direction: ReadingDirection = ReadingDirection.RIGHT_TO_LEFT,
    val bubbles: List<SavedBubble> = emptyList(),
    val blocks: List<SavedBlock> = emptyList(),
    /** The reading order asked for: a page read with another one is read again. */
    val hint: String = "",
    /** The picture has a valid header, but Android can't open it: it goes into the translation as it is. */
    val unreadable: Boolean = false,
    /** Which reader wrote it, only in the saved text ([READER]). */
    @SerialName("by") internal val reader: Int = 0,
) {
    fun bubbles(): List<Bubble> = bubbles.map { Bubble(it.id, box(it.box), it.score) }

    fun text(): PageText = PageText(
        width,
        height,
        blocks.map { b -> TextBlock(b.order, b.region, b.bubble, if (b.free) TextKind.FREE else TextKind.DIALOGUE, box(b.box), b.vertical, b.lines.map { TextLine(box(it.box), it.text, it.confidence) }, b.confidence) },
        language,
        direction,
        ScriptCounts(),
        OcrStats(blocks.size, 0, blocks.sumOf { it.lines.size }, 0, 0, 0, 0),
    )

    fun toJson(): String = JSON.encodeToString(copy(reader = READER))

    companion object {
        /** Counted up when pages are found or read clearly better than before, so that a chapter translated again profits (1: M11.fix.skipped-text, 2: M11.fix.closer-look). */
        private const val READER = 2

        private val JSON =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = false
            }

        fun of(
            page: PageText,
            bubbles: List<Bubble>,
            hint: String,
        ) = PageRecord(
            page.width,
            page.height,
            page.language,
            page.direction,
            bubbles.map { SavedBubble(it.id, list(it.box), it.score) },
            page.blocks.map { b -> SavedBlock(b.order, b.regionId, b.bubbleId, b.kind == TextKind.FREE, list(b.box), b.vertical, b.lines.map { SavedLine(list(it.box), it.text, it.confidence) }, b.confidence) },
            hint,
        )

        /** Null if the text was written by an earlier reader or a version that is not understood: the page is then read again. */
        fun fromJson(json: String): PageRecord? = decode { JSON.decodeFromString<PageRecord>(json) }?.takeIf { it.reader == READER }?.copy(reader = 0)

        internal fun texts(json: String): PageTexts? = decode { JSON.decodeFromString<PageTexts>(json) }

        /** A page's English by the order of its texts, as it is saved. */
        fun json(texts: Map<Int, String>) = json(PageTexts(texts))

        internal fun json(texts: PageTexts) = JSON.encodeToString(texts)

        private fun <T> decode(block: () -> T): T? = try {
            block()
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun box(b: List<Float>) = Box(b[0], b[1], b[2], b[3])

        private fun list(b: Box) = listOf(b.left, b.top, b.right, b.bottom)
    }
}

@Serializable
data class SavedBubble(
    val id: Int,
    @SerialName("b") val box: List<Float>,
    @SerialName("s") val score: Float,
) {
    init {
        require(box.size == 4)
    }
}

@Serializable
data class SavedBlock(
    @SerialName("o") val order: Int,
    @SerialName("r") val region: Int,
    @SerialName("bubble") val bubble: Int? = null,
    val free: Boolean = false,
    @SerialName("b") val box: List<Float>,
    @SerialName("v") val vertical: Boolean = false,
    val lines: List<SavedLine>,
    @SerialName("c") val confidence: Float,
) {
    init {
        require(box.size == 4)
    }
}

@Serializable
data class SavedLine(
    @SerialName("b") val box: List<Float>,
    @SerialName("t") val text: String,
    @SerialName("c") val confidence: Float,
) {
    init {
        require(box.size == 4)
    }
}

/** The English of a page by [TextBlock.order]. */
@Serializable
data class PageTexts(
    val texts: Map<Int, String> = emptyMap(),
    /** No engine could translate (all of) this page: the rest keeps its original text, and it is not asked for again. */
    val gaveUp: Boolean = false,
)

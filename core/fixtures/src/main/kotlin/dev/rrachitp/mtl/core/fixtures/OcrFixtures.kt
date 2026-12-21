package dev.rrachitp.mtl.core.fixtures

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The M06 OCR fixture set (resources/ocr): synthetic pages drawn by tools/fixtures/ocr_pages.py with their exact text,
 * line boxes, panels and reading order. Own work (MIT); set in OFL fonts, which puts no licence on the pictures.
 */
object OcrFixtures {
    @Serializable
    data class Obj(
        /** "dialogue", "caption" or "sfx". */
        val kind: String,
        /** Reading order among the page's dialogue, or -1 for captions and sound effects. */
        val order: Int,
        val panel: Int,
        /** x0, y0, x1, y1 in page pixels; null for text outside bubbles. */
        val bubble: List<Float>? = null,
        /** Ink of the text, furigana included. */
        val box: List<Float>,
        val lines: List<String>,
        val lineBoxes: List<List<Float>>,
        val text: String,
        val font: String,
        val size: Int,
        /** Drawn with furigana (which is not part of [text]). */
        val ruby: Boolean,
    )

    @Serializable
    data class Page(
        val file: String,
        val width: Int,
        val height: Int,
        /** "ja", "zh-Hans" or "zh-Hant". */
        val lang: String,
        val vertical: Boolean,
        /** Read from right to left. */
        val rtl: Boolean,
        /** "rows", "tall", "steps", "last-tall" or "strip". */
        val layout: String,
        /** In reading order. */
        val panels: List<List<Float>>,
        val objects: List<Obj>,
    ) {
        val dialogue: List<Obj> get() = objects.filter { it.kind == "dialogue" }.sortedBy { it.order }
    }

    @Serializable
    private data class Index(
        val schema: Int,
        val pages: List<Page>,
    )

    private val json = Json { ignoreUnknownKeys = true }

    val pages: List<Page> by lazy { json.decodeFromString<Index>(stream("annotations.json").use { it.readBytes().decodeToString() }).pages }

    fun stream(file: String) = requireNotNull(OcrFixtures::class.java.getResourceAsStream("/ocr/$file")) { "fixture ocr/$file missing" }
}

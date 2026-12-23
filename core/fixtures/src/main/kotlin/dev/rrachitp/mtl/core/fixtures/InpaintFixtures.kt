package dev.rrachitp.mtl.core.fixtures

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream

/**
 * The M09 text removal fixture set (resources/inpaint): pages drawn by tools/fixtures/inpaint_pages.py with and without
 * their lettering, so a result can be compared with the truth. Own work (MIT).
 */
object InpaintFixtures {
    @Serializable
    data class Obj(
        /** "dialogue" or "free". */
        val kind: String,
        /** The bubble's fill (white, grey, black, tint, shade, tone) or the artwork under free text (sky, hatch, ...). */
        val fill: String,
        /** The letters have a contrasting edge. */
        val edge: Boolean,
        val bubble: List<Float>? = null,
        /** Ink of the text, furigana included, without the edge. */
        val box: List<Float>,
        val lineBoxes: List<List<Float>>,
        val text: String,
        val vertical: Boolean,
    )

    @Serializable
    data class Page(
        val file: String,
        /** The same page without lettering. */
        val clean: String,
        val width: Int,
        val height: Int,
        val lang: String,
        val objects: List<Obj>,
    )

    @Serializable
    private data class Index(
        val schema: Int,
        val pages: List<Page>,
    )

    private val json = Json { ignoreUnknownKeys = true }

    val pages: List<Page> by lazy { parse(stream("annotations.json")) }

    internal fun parse(index: InputStream): List<Page> = json.decodeFromString<Index>(index.use { it.readBytes().decodeToString() }).pages

    fun stream(file: String) = requireNotNull(InpaintFixtures::class.java.getResourceAsStream("/inpaint/$file")) { "fixture inpaint/$file missing" }
}

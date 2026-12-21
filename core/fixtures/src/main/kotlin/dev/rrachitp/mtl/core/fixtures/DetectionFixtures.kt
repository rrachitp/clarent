package dev.rrachitp.mtl.core.fixtures

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The M05 detection fixture set (resources/detect): synthetic manga and manhua pages drawn by
 * tools/fixtures/detect_pages.py, with the box of every bubble and text block the script drew. Own work (MIT); the
 * text is set in Noto CJK fonts (OFL), which puts no licence on the pictures.
 */
object DetectionFixtures {
    /** Classes in the detector's order (ADR 0009). */
    val CLASSES = listOf("bubble", "text_bubble", "text_free")

    @Serializable
    data class Obj(
        val cls: String,
        /** x0, y0, x1, y1 in page pixels. */
        val box: List<Float>,
        val text: String? = null,
        val lang: String? = null,
        val kind: String? = null,
    )

    @Serializable
    data class Page(
        val file: String,
        val width: Int,
        val height: Int,
        val lang: String,
        val vertical: Boolean,
        val objects: List<Obj>,
    )

    @Serializable
    private data class Index(
        val schema: Int,
        val classes: List<String>,
        val pages: List<Page>,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** The accuracy set: 8 pages (Japanese, simplified and traditional Chinese) and one 800 x 6000 strip. */
    val pages: List<Page> by lazy { json.decodeFromString<Index>(text("annotations.json")).pages }

    /** The 1080 x 20000 acceptance strip (memory and tiling checks; not part of the accuracy numbers). */
    val tallStrip: Page by lazy { json.decodeFromString<Page>(text("tall-strip.json")) }

    fun bytes(file: String): ByteArray = stream(file).use { it.readBytes() }

    fun stream(file: String) = requireNotNull(DetectionFixtures::class.java.getResourceAsStream("/detect/$file")) { "fixture detect/$file missing" }

    private fun text(file: String) = bytes(file).decodeToString()
}

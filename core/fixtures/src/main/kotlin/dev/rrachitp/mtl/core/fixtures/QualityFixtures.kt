package dev.rrachitp.mtl.core.fixtures

import java.io.File
import java.io.InputStream

/**
 * The quality fixture set (resources/quality, tools/fixtures/quality_pages.py): ragged and hazy black bubbles, light text on dark
 * artwork, text without a bubble on speckled and shaded ground, thin bubbles. With and without lettering, PNG, JPEG and WebP. Own work (MIT).
 *
 * The system property `mtl.qualityDir` names a folder with other pages of the same kind: the held-out sets of ADR 0016.
 */
object QualityFixtures {
    private val folder: File? = System.getProperty("mtl.qualityDir")?.let(::File)

    val pages: List<InpaintFixtures.Page> by lazy { InpaintFixtures.parse(stream("annotations.json")) }

    /** Text straight on dense drawings (resources/drawing, tools/fixtures/drawing_pages.py), where a blur is seen at once (ADR 0017). */
    val drawings: List<InpaintFixtures.Page> by lazy { InpaintFixtures.parse(resource("drawing/annotations.json")) }

    fun drawing(file: String): InputStream = resource("drawing/$file")

    fun stream(file: String): InputStream = folder?.let { File(it, file).inputStream() }
        ?: resource("quality/$file")

    private fun resource(path: String): InputStream = requireNotNull(QualityFixtures::class.java.getResourceAsStream("/$path")) { "fixture $path missing" }
}

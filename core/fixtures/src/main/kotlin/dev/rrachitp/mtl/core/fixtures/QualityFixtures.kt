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

    fun stream(file: String): InputStream = folder?.let { File(it, file).inputStream() }
        ?: requireNotNull(QualityFixtures::class.java.getResourceAsStream("/quality/$file")) { "fixture quality/$file missing" }
}

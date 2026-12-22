package dev.rrachitp.mtl.core.model

/**
 * How artwork behind lettering is repainted (Settings > Pipeline). Plain bubbles are the same, and exact, with both. [FAST] is
 * the default since M10: on the S25 the model takes 5.8 s for each piece of artwork, about 16 s a page (ADR 0014).
 */
enum class TextRemovalQuality {
    /** The inpainting model; falls back to [FAST] when it is not downloaded or does not fit in memory. */
    BEST,

    /** Continues the pattern around the letters, without a model. */
    FAST,
    ;

    companion object {
        fun of(name: String?): TextRemovalQuality = entries.firstOrNull { it.name == name } ?: FAST
    }
}

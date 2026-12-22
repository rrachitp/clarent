package dev.rrachitp.mtl.core.model

/** How artwork behind lettering is repainted (Settings > Pipeline). Plain bubbles are the same, and exact, with both. */
enum class TextRemovalQuality {
    /** The inpainting model; falls back to [FAST] when it is not downloaded or does not fit in memory. */
    BEST,

    /** Continues the pattern around the letters, without a model. */
    FAST,
    ;

    companion object {
        fun of(name: String?): TextRemovalQuality = entries.firstOrNull { it.name == name } ?: BEST
    }
}

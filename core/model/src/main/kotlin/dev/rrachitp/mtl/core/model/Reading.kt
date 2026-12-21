package dev.rrachitp.mtl.core.model

/** The order a page's bubbles are read in (ROADMAP M06). */
enum class ReadingDirection {
    /** Manga, and Chinese comics set vertically: panels and bubbles from right to left. */
    RIGHT_TO_LEFT,

    /** Most mainland manhua and western layouts. */
    LEFT_TO_RIGHT,

    /** Long strips: simply downwards (left to right where two texts share a row). */
    TOP_TO_BOTTOM,
}

/** What the user chose for a series. [AUTO] decides from the pages and the source's language. */
enum class ReadingChoice(
    val direction: ReadingDirection?,
) {
    AUTO(null),
    RIGHT_TO_LEFT(ReadingDirection.RIGHT_TO_LEFT),
    LEFT_TO_RIGHT(ReadingDirection.LEFT_TO_RIGHT),
    TOP_TO_BOTTOM(ReadingDirection.TOP_TO_BOTTOM),
    ;

    companion object {
        /** Unknown stored names (an older or newer app version) fall back to [AUTO]. */
        fun of(name: String?): ReadingChoice = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** Languages the recogniser's text is sorted into. */
enum class TextLanguage {
    JAPANESE,
    CHINESE_SIMPLIFIED,
    CHINESE_TRADITIONAL,

    /** Too little text, or only characters shared by all three. */
    UNKNOWN,
    ;

    val isChinese: Boolean get() = this == CHINESE_SIMPLIFIED || this == CHINESE_TRADITIONAL
}

/** The one place that decides a reading direction (pure, unit-tested). */
object ReadingRules {
    /** Pages longer than this (height / width) are strips. */
    const val STRIP_ASPECT = 2.5f

    /**
     * [choice] always wins. Otherwise: a strip reads downwards; Japanese reads right to left (even when a page's text
     * is horizontal); for Chinese, vertical text means right to left and horizontal text left to right.
     * [verticalShare] is the share of dialogue characters set vertically (null when the page has none).
     */
    fun direction(
        choice: ReadingChoice,
        pageWidth: Int,
        pageHeight: Int,
        language: SourceLanguage,
        verticalShare: Float?,
    ): ReadingDirection {
        choice.direction?.let { return it }
        if (pageHeight > pageWidth * STRIP_ASPECT) return ReadingDirection.TOP_TO_BOTTOM
        return when (language) {
            SourceLanguage.JAPANESE -> ReadingDirection.RIGHT_TO_LEFT
            else -> if ((verticalShare ?: 0f) >= 0.5f) ReadingDirection.RIGHT_TO_LEFT else ReadingDirection.LEFT_TO_RIGHT
        }
    }
}

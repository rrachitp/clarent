package dev.rrachitp.mtl.translate

/** How much English fits in a bubble, so the translation can be kept short enough to set (M10 does the real fitting). */
object LengthHints {
    /** Comic lettering on a page is about this share of the page's width high. */
    private const val FONT_SHARE = 0.018f

    /** Width of an average letter, and line height, in font sizes. */
    private const val LETTER = 0.55f
    private const val LINE = 1.25f

    /** An ellipse and word breaks leave about this share of the box usable. */
    private const val USABLE = 0.65f
    private const val MIN = 8
    private const val MAX = 400

    /** All sizes in page pixels; the box is the bubble's if there is one, else the text's. */
    fun maxChars(
        boxWidth: Float,
        boxHeight: Float,
        pageWidth: Int,
    ): Int {
        val font = (pageWidth * FONT_SHARE).coerceAtLeast(1f)
        val perLine = boxWidth / (font * LETTER)
        val lines = boxHeight / (font * LINE)
        return (perLine * lines * USABLE).toInt().coerceIn(MIN, MAX)
    }
}

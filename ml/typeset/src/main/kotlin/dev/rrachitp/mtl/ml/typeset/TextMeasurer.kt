package dev.rrachitp.mtl.ml.typeset

/** Sizes of one font at 1 px, so that every larger size is a multiplication. */
interface TextMeasurer {
    fun width(text: String): Float

    /** Height of a capital letter above the baseline. */
    val capHeight: Float

    /** How far letters such as "g" hang below the baseline. */
    val descent: Float

    /** From one baseline to the next. */
    val lineHeight: Float
}

package dev.rrachitp.mtl.ml.detect

import kotlin.math.max
import kotlin.math.min

/** An axis-aligned box in page pixels: [left], [top] inclusive, [right], [bottom] exclusive. */
data class Box(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = max(0f, right - left)
    val height: Float get() = max(0f, bottom - top)
    val area: Float get() = width * height
    val centerX: Float get() = (left + right) / 2
    val centerY: Float get() = (top + bottom) / 2

    fun intersection(other: Box): Float {
        val w = min(right, other.right) - max(left, other.left)
        val h = min(bottom, other.bottom) - max(top, other.top)
        return if (w <= 0f || h <= 0f) 0f else w * h
    }

    /** Intersection over union, 0..1. */
    fun iou(other: Box): Float {
        val i = intersection(other)
        val u = area + other.area - i
        return if (u <= 0f) 0f else i / u
    }

    /** How much of this box lies inside [other], 0..1 (intersection over this box's area). */
    fun fractionInside(other: Box): Float = if (area <= 0f) 0f else intersection(other) / area

    fun union(other: Box): Box = Box(min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom))

    fun offset(
        dx: Float,
        dy: Float,
    ): Box = Box(left + dx, top + dy, right + dx, bottom + dy)

    fun scale(factor: Float): Box = Box(left * factor, top * factor, right * factor, bottom * factor)

    fun clampTo(
        width: Float,
        height: Float,
    ): Box = Box(left.coerceIn(0f, width), top.coerceIn(0f, height), right.coerceIn(0f, width), bottom.coerceIn(0f, height))

    /** Overlap of the two boxes' spans along x, as a fraction of the shorter span (0..1). */
    fun overlapX(other: Box): Float = spanOverlap(left, right, other.left, other.right)

    /** Overlap of the two boxes' spans along y, as a fraction of the shorter span (0..1). */
    fun overlapY(other: Box): Float = spanOverlap(top, bottom, other.top, other.bottom)

    override fun toString(): String = "[%.0f,%.0f,%.0f,%.0f]".format(left, top, right, bottom)

    private fun spanOverlap(
        a0: Float,
        a1: Float,
        b0: Float,
        b1: Float,
    ): Float {
        val shorter = min(a1 - a0, b1 - b0)
        if (shorter <= 0f) return 0f
        return max(0f, min(a1, b1) - max(a0, b0)) / shorter
    }
}

/** A whole-pixel rectangle of the page (tile regions, decode regions). */
data class PixelRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    init {
        require(width > 0 && height > 0) { "empty rect $width x $height" }
    }

    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

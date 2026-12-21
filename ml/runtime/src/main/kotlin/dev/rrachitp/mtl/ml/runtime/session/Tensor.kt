package dev.rrachitp.mtl.ml.runtime.session

/**
 * A model input or output (M05): a shape plus its values. Only the element types the app's models use are here:
 * 32-bit floats (images, boxes, scores) and 64-bit integers (sizes, class labels).
 */
sealed interface Tensor {
    val shape: LongArray

    /** Number of values the shape describes. */
    val count: Long get() = shape.fold(1L) { a, d -> a * d }

    class Floats(
        override val shape: LongArray,
        val data: FloatArray,
    ) : Tensor {
        init {
            require(count == data.size.toLong()) { "shape ${shape.contentToString()} does not match ${data.size} floats" }
        }
    }

    class Longs(
        override val shape: LongArray,
        val data: LongArray,
    ) : Tensor {
        init {
            require(count == data.size.toLong()) { "shape ${shape.contentToString()} does not match ${data.size} longs" }
        }
    }
}

/** The named output as floats, or an [EngineException] naming what was there instead. */
fun Map<String, Tensor>.floats(name: String): Tensor.Floats = this[name] as? Tensor.Floats ?: throw EngineException("output '$name' is missing or not float (have ${keys.sorted()})")

/** The named output as 64-bit integers, or an [EngineException]. */
fun Map<String, Tensor>.longs(name: String): Tensor.Longs = this[name] as? Tensor.Longs ?: throw EngineException("output '$name' is missing or not int64 (have ${keys.sorted()})")

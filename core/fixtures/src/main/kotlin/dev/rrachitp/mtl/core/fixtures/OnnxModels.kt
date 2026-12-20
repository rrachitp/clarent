package dev.rrachitp.mtl.core.fixtures

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Tiny, valid ONNX models written byte by byte (no onnx library needed), for the model manager and ML runtime tests.
 *
 * The model is one MatMul: `y[1, n] = x[1, n] · W[n, n]` with a fixed weight pattern, so its size grows with n² and its
 * answer can be checked exactly. `n = 256` (256 KB) is the downloadable self-test model in `models/selftest/`;
 * `n = 2048` (16 MB) is the load/unload leak test, where a leaked session would show up clearly in native memory.
 *
 * Encoding follows onnx.proto3 (IR version 8, opset 13); checked against the onnx checker and onnxruntime when the
 * generator was written (M04).
 */
object OnnxModels {
    const val INPUT = "x"
    const val OUTPUT = "y"

    /** The self-test model published in the repo (models/selftest/selftest-matmul-v1.onnx). */
    const val SELFTEST_N = 256

    /** The weight at row [i], column [j]: small exact binary fractions, so float sums are reproducible. */
    fun weight(
        i: Int,
        j: Int,
    ): Float = (((i * 31 + j * 17) % 97) - 48) / 64f

    /** The correct output for an input of all ones: column sums of W. */
    fun expectedForOnes(n: Int): FloatArray = FloatArray(n) { j -> (0 until n).sumOf { i -> weight(i, j).toDouble() }.toFloat() }

    /** A MatMul model with an n x n float weight (4·n² bytes). */
    fun matMul(
        n: Int,
        producer: String = "mtl-fixtures",
    ): ByteArray {
        require(n in 1..8192) { "n out of range: $n" }
        val raw = ByteBuffer.allocate(n * n * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) for (j in 0 until n) raw.putFloat(weight(i, j))
        val weights =
            Proto()
                .int64(1, n.toLong())
                .int64(1, n.toLong())
                .int32(2, FLOAT)
                .string(8, "W")
                .bytes(9, raw.array())
        val node =
            Proto()
                .string(1, INPUT)
                .string(1, "W")
                .string(2, OUTPUT)
                .string(3, "matmul")
                .string(4, "MatMul")
        val graph =
            Proto()
                .message(1, node)
                .string(2, "selftest")
                .message(5, weights)
                .message(11, valueInfo(INPUT, n))
                .message(12, valueInfo(OUTPUT, n))
        val opset = Proto().string(1, "").int64(2, OPSET)
        return Proto()
            .int64(1, IR_VERSION)
            .string(2, producer)
            .string(3, "1")
            .int64(5, 1)
            .message(7, graph)
            .message(8, opset)
            .toByteArray()
    }

    /** Bytes that are not an ONNX model (a broken download that somehow kept its name). */
    fun garbage(size: Int = 4096): ByteArray = ByteArray(size) { ((it * 73) xor 0x5A).toByte() }

    private fun valueInfo(
        name: String,
        n: Int,
    ): Proto {
        val shape = Proto().message(1, Proto().int64(1, 1)).message(1, Proto().int64(1, n.toLong()))
        val tensor = Proto().int32(1, FLOAT).message(2, shape)
        return Proto().string(1, name).message(2, Proto().message(1, tensor))
    }

    private const val IR_VERSION = 8L
    private const val OPSET = 13L
    private const val FLOAT = 1

    /** Minimal protobuf writer: varint and length-delimited fields only (all that ONNX needs here). */
    private class Proto {
        private val out = ByteArrayOutputStream()

        fun int64(
            field: Int,
            value: Long,
        ) = apply {
            varint((field shl 3).toLong())
            varint(value)
        }

        fun int32(
            field: Int,
            value: Int,
        ) = int64(field, value.toLong())

        fun string(
            field: Int,
            value: String,
        ) = bytes(field, value.toByteArray(Charsets.UTF_8))

        fun message(
            field: Int,
            value: Proto,
        ) = bytes(field, value.toByteArray())

        fun bytes(
            field: Int,
            value: ByteArray,
        ) = apply {
            varint(((field shl 3) or 2).toLong())
            varint(value.size.toLong())
            out.write(value)
        }

        fun toByteArray(): ByteArray = out.toByteArray()

        private fun varint(value: Long) {
            var v = value
            while (v and 0x7FL.inv() != 0L) {
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }
    }
}

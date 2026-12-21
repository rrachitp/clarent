package dev.rrachitp.mtl.ml.runtime

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.memory.MemorySnapshot
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.EngineException
import dev.rrachitp.mtl.ml.runtime.session.EngineSession
import dev.rrachitp.mtl.ml.runtime.session.InferenceEngine
import dev.rrachitp.mtl.ml.runtime.session.ModelRuntime
import dev.rrachitp.mtl.ml.runtime.session.OpenResult
import dev.rrachitp.mtl.ml.runtime.session.Tensor
import dev.rrachitp.mtl.ml.runtime.session.floats
import dev.rrachitp.mtl.ml.runtime.session.longs
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

/** M05.runtime.tensors: named inputs/outputs of several types through ModelSession.run (the detector needs them). */
class TensorTest {
    private val bytes = ByteArray(10)
    private val s = spec(bytes)
    private val installed = InstalledModel(s.id, s.version, s.sha256, s.sizeBytes, File("model.onnx"), 0)
    private val roomy =
        object : MemoryBudget {
            override fun snapshot() = MemorySnapshot(11_000L shl 20, 6000L shl 20, 500L shl 20, false)
        }

    /** Doubles "images", echoes "sizes" as int64 "labels"; or, with [multi] false, only knows runFloat. */
    private fun engine(multi: Boolean) = object : InferenceEngine {
        override val version = "fake"

        override fun open(
            file: File,
            accelerator: Accelerator,
            threads: Int,
        ): EngineSession = if (multi) {
            object : EngineSession {
                override val inputNames = setOf("images", "sizes")
                override val outputNames = setOf("boxes", "labels")

                override fun runFloat(
                    input: String,
                    shape: LongArray,
                    data: FloatArray,
                ) = data

                override fun run(inputs: Map<String, Tensor>): Map<String, Tensor> {
                    val img = inputs.getValue("images") as Tensor.Floats
                    val sizes = inputs.getValue("sizes") as Tensor.Longs
                    return mapOf(
                        "boxes" to Tensor.Floats(img.shape, img.data.map { it * 2 }.toFloatArray()),
                        "labels" to Tensor.Longs(sizes.shape, sizes.data),
                    )
                }

                override fun close() {}
            }
        } else {
            object : EngineSession {
                override val inputNames = setOf("x")
                override val outputNames = setOf("y")

                override fun runFloat(
                    input: String,
                    shape: LongArray,
                    data: FloatArray,
                ) = data

                override fun close() {}
            }
        }
    }

    @Test
    fun shapesMustMatchTheData() {
        assertThat(Tensor.Floats(longArrayOf(1, 2, 3), FloatArray(6)).count).isEqualTo(6)
        assertThrows(IllegalArgumentException::class.java) { Tensor.Floats(longArrayOf(2, 2), FloatArray(3)) }
        assertThrows(IllegalArgumentException::class.java) { Tensor.Longs(longArrayOf(1, 2), LongArray(1)) }
    }

    @Test
    fun namedInputsAndOutputsOfBothTypes() {
        val opened = ModelRuntime(engine(multi = true), roomy).open(s, installed) as OpenResult.Opened
        val session = opened.session
        val out =
            session.run(
                mapOf(
                    "images" to Tensor.Floats(longArrayOf(1, 3), floatArrayOf(1f, 2f, 3f)),
                    "sizes" to Tensor.Longs(longArrayOf(1, 2), longArrayOf(1080, 20000)),
                ),
            )
        assertThat(out.floats("boxes").data).isEqualTo(floatArrayOf(2f, 4f, 6f))
        assertThat(out.longs("labels").data).isEqualTo(longArrayOf(1080, 20000))
        assertThat(session.outputNames).containsExactly("boxes", "labels")
        // asking for the wrong type or a missing output says what is there
        val wrong = assertThrows(EngineException::class.java) { out.longs("boxes") }
        assertThat(wrong.message).contains("[boxes, labels]")
        assertThrows(EngineException::class.java) { out.floats("scores") }
        session.close()
        assertThrows(IllegalStateException::class.java) { session.run(emptyMap()) }
    }

    @Test
    fun enginesWithoutNamedRunsSaySo() {
        val opened = ModelRuntime(engine(multi = false), roomy).open(s, installed) as OpenResult.Opened
        opened.session.use { session ->
            val e = assertThrows(EngineException::class.java) { session.run(mapOf("x" to Tensor.Floats(longArrayOf(1), floatArrayOf(1f)))) }
            assertThat(e.message).contains("single float")
        }
    }
}

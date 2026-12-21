package dev.rrachitp.mtl.ml.runtime.session

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import dev.rrachitp.mtl.core.logging.Log
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * ONNX Runtime for Android (ADR 0008). The environment is created once per process, on first use (never on the main
 * thread at start-up), with telemetry switched off: the app sends nothing anywhere (DESIGN.md §2), and the
 * library's own start-up telemetry provider is removed in the app manifest.
 */
class OrtInferenceEngine(
    /** Extra XNNPACK provider options (tests pass a broken one to exercise the CPU fallback). */
    private val xnnpackOptions: Map<String, String> = emptyMap(),
) : InferenceEngine {
    private val env: OrtEnvironment by lazy {
        OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_WARNING, "mtl").also { e ->
            try {
                e.setTelemetry(false)
            } catch (t: OrtException) {
                Log.w(TAG, "could not switch ONNX Runtime telemetry off", t)
            }
            Log.i(TAG, "ONNX Runtime ${e.version} ready")
        }
    }

    override val version: String get() = env.version

    override fun open(
        file: File,
        accelerator: Accelerator,
        threads: Int,
    ): EngineSession {
        if (accelerator == Accelerator.GPU || accelerator == Accelerator.NPU) throw EngineException("${accelerator.name}: not available in ONNX Runtime")
        val options = OrtSession.SessionOptions()
        try {
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            when (accelerator) {
                Accelerator.XNNPACK -> {
                    // XNNPACK has its own thread pool; ONNX Runtime's intra-op pool is kept at 1 so the two don't
                    // fight over cores (ONNX Runtime's XNNPACK guidance).
                    options.setIntraOpNumThreads(1)
                    options.addConfigEntry("session.intra_op.allow_spinning", "0")
                    options.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()) + xnnpackOptions)
                }

                else -> {
                    options.setIntraOpNumThreads(threads)
                    options.addConfigEntry("session.intra_op.allow_spinning", "0")
                }
            }
            val session = env.createSession(file.absolutePath, options)
            return OrtEngineSession(env, session, options)
        } catch (e: OrtException) {
            options.close()
            throw EngineException("${accelerator.name}: ${e.message}", e)
        } catch (e: RuntimeException) {
            options.close()
            throw EngineException("${accelerator.name}: ${e.message}", e)
        }
    }

    private class OrtEngineSession(
        private val env: OrtEnvironment,
        private val session: OrtSession,
        private val options: OrtSession.SessionOptions,
    ) : EngineSession {
        override val inputNames: Set<String> = session.inputNames
        override val outputNames: Set<String> = session.outputNames

        override fun runFloat(
            input: String,
            shape: LongArray,
            data: FloatArray,
        ): FloatArray {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { tensor ->
                session.run(mapOf(input to tensor)).use { result ->
                    val out = result.get(0) as? OnnxTensor ?: throw EngineException("first output is not a tensor")
                    val buf = out.floatBuffer
                    return FloatArray(buf.remaining()).also { buf.get(it) }
                }
            }
        }

        override fun run(inputs: Map<String, Tensor>): Map<String, Tensor> {
            val created = ArrayList<OnnxTensor>(inputs.size)
            try {
                val feed =
                    inputs.mapValues { (_, t) ->
                        when (t) {
                            is Tensor.Floats -> OnnxTensor.createTensor(env, FloatBuffer.wrap(t.data), t.shape)
                            is Tensor.Longs -> OnnxTensor.createTensor(env, LongBuffer.wrap(t.data), t.shape)
                        }.also { created += it }
                    }
                session.run(feed).use { result ->
                    return result.associate { (name, value) -> name to toTensor(name, value) }
                }
            } finally {
                created.forEach { it.close() }
            }
        }

        private fun toTensor(
            name: String,
            value: OnnxValue,
        ): Tensor {
            val t = value as? OnnxTensor ?: throw EngineException("output '$name' is not a tensor")
            val shape = t.info.shape
            return when (t.info.type) {
                OnnxJavaType.FLOAT -> t.floatBuffer.let { b -> Tensor.Floats(shape, FloatArray(b.remaining()).also { b.get(it) }) }
                OnnxJavaType.INT64 -> t.longBuffer.let { b -> Tensor.Longs(shape, LongArray(b.remaining()).also { b.get(it) }) }
                OnnxJavaType.INT32 -> t.intBuffer.let { b -> Tensor.Longs(shape, LongArray(b.remaining()) { b.get(it).toLong() }) }
                else -> throw EngineException("output '$name' has unsupported type ${t.info.type}")
            }
        }

        override fun close() {
            try {
                session.close()
            } finally {
                options.close()
            }
        }
    }

    private companion object {
        const val TAG = "Runtime"
    }
}

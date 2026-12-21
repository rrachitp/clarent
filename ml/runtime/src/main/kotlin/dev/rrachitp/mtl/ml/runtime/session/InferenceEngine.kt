package dev.rrachitp.mtl.ml.runtime.session

import java.io.File

/**
 * Where a model runs. NNAPI is left out on purpose: Android deprecated it in Android 15 (ADR 0008). Qualcomm's QNN
 * (NPU) is evaluated in M05 with real models.
 */
enum class Accelerator {
    /** ONNX Runtime's XNNPACK provider: optimised ARM/x86 kernels, falls back to CPU per operator. */
    XNNPACK,

    /** ONNX Runtime's default CPU provider. */
    CPU,
}

/** The user's choice (Settings > Storage): try XNNPACK first, or plain CPU only. */
enum class AcceleratorPreference(
    val chain: List<Accelerator>,
) {
    AUTO(listOf(Accelerator.XNNPACK, Accelerator.CPU)),
    CPU_ONLY(listOf(Accelerator.CPU)),
}

class EngineException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** A loaded model inside an inference engine. Closing frees its native memory; it must be closed exactly once. */
interface EngineSession : AutoCloseable {
    val inputNames: Set<String>
    val outputNames: Set<String>

    /** Runs the model on one float tensor and returns the first output as floats. */
    fun runFloat(
        input: String,
        shape: LongArray,
        data: FloatArray,
    ): FloatArray

    /**
     * Runs the model on several named inputs and returns every output by name (M05: the detector takes the image and
     * its size, and returns labels, boxes and scores). Engines that only know [runFloat] say so.
     */
    fun run(inputs: Map<String, Tensor>): Map<String, Tensor> = throw EngineException("this engine runs single float inputs only")
}

/** Creates sessions. [OrtInferenceEngine] is the real one; tests use a fake. */
interface InferenceEngine {
    /** Throws [EngineException] if this accelerator can't load the model (unsupported op, bad file, missing provider). */
    fun open(
        file: File,
        accelerator: Accelerator,
        threads: Int,
    ): EngineSession

    val version: String
}

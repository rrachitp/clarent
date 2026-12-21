package dev.rrachitp.mtl.translate.ondevice

import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.translate.ModelPrompt
import java.io.File

/** One answer of a language model, with what it cost. */
data class LlmAnswer(
    val text: String,
    val tokensIn: Int,
    val tokensOut: Int,
    /** Tokens written per second, without reading the prompt. */
    val tokensPerSecond: Double,
    /** Tokens of the prompt read per second. */
    val promptTokensPerSecond: Double,
    /** The answer ended because it was too long, not because it was finished. */
    val cutOff: Boolean = false,
)

/** A loaded language model. Holds up to gigabytes of native memory, so its one owner must close it. */
interface LlmSession : AutoCloseable {
    /**
     * Answers one prompt without remembering earlier ones. Blocks; [cancel] from another thread ends it early.
     * Throws [LlmException] when the backend fails, which some GPU drivers only do here and not while loading.
     */
    fun answer(
        prompt: ModelPrompt,
        maxTokens: Int,
    ): LlmAnswer

    fun cancel()
}

/** Loads language models. [LiteRtLmEngine] is the real one; tests use a fake. */
interface LlmEngine {
    /** Changes when the library does: what failed with an old version is tried again with a new one. */
    val version: String

    /** Blocks for seconds. Throws [LlmException] if this backend can't load the model. */
    fun open(
        model: File,
        backend: Accelerator,
        contextTokens: Int,
        /** Name of the model's own cache folder. */
        cacheName: String,
    ): LlmSession
}

class LlmException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

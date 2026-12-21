package dev.rrachitp.mtl.translate.ondevice

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.translate.ModelPrompt
import java.io.File

/**
 * LiteRT-LM (ADR 0012). Every prompt gets a conversation of its own, an answer that must follow the JSON schema, no
 * thinking, and always the most likely word, so the same page gives the same translation.
 */
class LiteRtLmEngine(
    /** Compiled GPU programs and prepared weights, so the next load is faster. Null turns this off. */
    private val cacheDir: File?,
    /** Where a chip vendor's NPU libraries would be (none are shipped, ADR 0012). */
    private val nativeLibraryDir: String = "",
    private val threads: Int = defaultThreads(),
) : LlmEngine {
    override val version: String get() = VERSION

    @OptIn(ExperimentalApi::class)
    override fun open(
        model: File,
        backend: Accelerator,
        contextTokens: Int,
        cacheName: String,
    ): LlmSession {
        val b =
            when (backend) {
                Accelerator.GPU -> Backend.GPU()
                Accelerator.NPU -> Backend.NPU(nativeLibraryDir)
                Accelerator.CPU -> Backend.CPU(threads)
                Accelerator.XNNPACK -> throw LlmException("XNNPACK is not a backend of LiteRT-LM")
            }
        // The library loads its native code in a static initialiser, so a missing library is an Error, not an Exception.
        var engine: Engine? = null
        try {
            val cache = cacheDir?.let { LlmCache(it).folder(cacheName) }
            Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
            // Only adds the token counts and speeds that getBenchmarkInfo returns.
            ExperimentalFlags.enableBenchmark = true
            engine = Engine(EngineConfig(modelPath = model.absolutePath, backend = b, maxNumTokens = contextTokens, cacheDir = cache?.absolutePath))
            engine.initialize()
            return Session(engine)
        } catch (e: Exception) {
            engine?.closeQuietly()
            throw LlmException("${backend.name}: ${reason(e)}", e)
        } catch (e: LinkageError) {
            throw LlmException("${backend.name}: ${reason(e)}", e)
        }
    }

    private class Session(
        private val engine: Engine,
    ) : LlmSession {
        @Volatile private var running: Conversation? = null

        @OptIn(ExperimentalApi::class)
        override fun answer(
            prompt: ModelPrompt,
            maxTokens: Int,
        ): LlmAnswer {
            val config =
                ConversationConfig(
                    systemInstruction = Contents.of(prompt.instructions),
                    samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0),
                    maxOutputToken = maxTokens,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                    enableResponseFormat = true,
                )
            try {
                engine.createConversation(config).use { c ->
                    running = c
                    try {
                        val m = c.sendMessage(prompt.input, responseFormat = ResponseFormat.json(prompt.schema.toString()))
                        val info = c.getBenchmarkInfo()
                        return LlmAnswer(
                            text = m.contents.toString(),
                            tokensIn = info.lastPrefillTokenCount,
                            tokensOut = info.lastDecodeTokenCount,
                            tokensPerSecond = info.lastDecodeTokensPerSecond,
                            promptTokensPerSecond = info.lastPrefillTokensPerSecond,
                            cutOff = m.finishReason == "max_tokens",
                        )
                    } finally {
                        running = null
                    }
                }
            } catch (e: RuntimeException) {
                throw LlmException(reason(e), e)
            }
        }

        override fun cancel() {
            running?.cancelProcess()
        }

        override fun close() = engine.closeQuietly()
    }

    companion object {
        /** Kept equal to the version catalog by LiteRtLmVersionTest. */
        const val VERSION = "0.21.0"

        /** More than four threads only heat the phone: the extra cores are the slow ones. */
        private fun defaultThreads() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

        /** The first words of the library's message: no paths, nothing quoted and only ASCII, so page text can't be in it. */
        internal fun reason(e: Throwable): String = e.message
            ?.lineSequence()
            ?.firstOrNull()
            ?.replace(Regex("(/[^\\s:]+)+/"), "")
            ?.takeWhile { it.code in 32..126 && it !in "\"'`{" }
            ?.trim()
            ?.take(120)
            ?.ifEmpty { null } ?: e.javaClass.simpleName

        /** Closing an engine whose start failed throws. */
        private fun Engine.closeQuietly() {
            try {
                close()
            } catch (_: IllegalStateException) {
                // Nothing was open.
            }
        }
    }
}

/**
 * Prepared weights and compiled GPU programs on disk: 0.8 GB for Gemma 4 E2B and 2.1 GB for E4B on the CPU. They make loading faster and
 * keep the prepared weights out of the app's own memory. Only the newest model's folder stays, and one that keeps growing
 * (LiteRT-LM #4178) is emptied.
 */
internal class LlmCache(
    private val root: File,
    private val maxBytes: Long = 3L * 1024 * 1024 * 1024,
) {
    fun folder(name: String): File {
        root.listFiles()?.filter { it.name != name }?.forEach { it.deleteRecursively() }
        val own = File(root, name)
        if (own.walkTopDown().filter { it.isFile }.sumOf { it.length() } > maxBytes) own.deleteRecursively()
        own.mkdirs()
        return own
    }
}

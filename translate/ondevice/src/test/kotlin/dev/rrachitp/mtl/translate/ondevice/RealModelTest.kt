package dev.rrachitp.mtl.translate.ondevice

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.fixtures.TranslationEval
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.translate.Generation
import dev.rrachitp.mtl.translate.ModelPrompt
import dev.rrachitp.mtl.translate.PromptBuilder
import dev.rrachitp.mtl.translate.TextModel
import dev.rrachitp.mtl.translate.TokenUsage
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * M08.quality.ci: the real library and the real model through the app's own prompt, checks and splitting (CPU, JVM).
 * Needs MTL_LLM_MODEL (a .litertlm file) and Java 25; CI's own job for it sets MTL_REQUIRE_LLM=1, so it can't be skipped there.
 */
class RealModelTest {
    private class Real(
        val runs: MutableList<LlmAnswer> = ArrayList(),
    ) : TextModel {
        override val id = "real"

        override suspend fun generate(prompt: ModelPrompt): Generation {
            val a = session!!.answer(prompt, OnDeviceModel.answerTokens(prompt))
            runs += a
            return Generation.Text(a.text, id, TokenUsage(a.tokensIn.toLong(), a.tokensOut.toLong(), 1))
        }
    }

    @Test
    fun theModelTranslatesTheEvaluationSet() {
        val real = Real()
        val r = runBlocking { TranslationEval.run(OnDeviceProvider(real)) }
        val f = { v: Double -> "%.1f".format(Locale.ROOT, v) }
        val report =
            buildString {
                appendLine("model ${file!!.name}, ${r.pages} pages, ${r.lines.size} lines, load $loadMs ms, ${r.ms} ms in all")
                appendLine("chrF ${f(r.chrf)}, meaning ${f(r.meaning)}%, failed ${r.failures.mapValues { it.value.reason }}, repaired ${r.repaired}, missed ${r.missed}")
                appendLine("tokens ${r.usage.input} in, ${r.usage.output} out; median ${f(real.runs.map { it.tokensPerSecond }.sorted()[real.runs.size / 2])} tokens/s")
                r.lines.forEach { (s, t) -> appendLine("  $s => $t") }
            }
        println(report)
        System.getProperty("mtl.reportDir")?.let { File(it).apply { mkdirs() }.resolve("evaluation.txt").writeText(report) }
        assertThat(r.failures).isEmpty()
        assertWithMessage("chrF").that(r.chrf).isAtLeast(MIN_CHRF)
        assertWithMessage("meaning").that(r.meaning).isAtLeast(MIN_MEANING)
    }

    /** Nothing of an earlier page may change a later one (a known problem of other models on this library). */
    @Test
    fun earlierAnswersLeaveNoTrace() {
        val (a, b) = TranslationEval.pages.take(2).map { PromptBuilder.build(it.request()) }
        val first = session!!.answer(a, 800).text
        session!!.answer(b, 800)
        assertThat(session!!.answer(a, 800).text).isEqualTo(first)
    }

    @Test(timeout = 120_000)
    fun aRunningAnswerCanBeStoppedAndTheModelStaysUsable() {
        val p = PromptBuilder.build(TranslationEval.pages.first().request())
        val whole = session!!.answer(p, 800)
        val t0 = System.nanoTime()
        val stopper =
            thread {
                Thread.sleep(1_500)
                session!!.cancel()
            }
        val stopped = runCatching { session!!.answer(p, 800) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        stopper.join()
        println("stopped after $ms ms: ${stopped.exceptionOrNull() ?: stopped.getOrNull()?.tokensOut}")
        stopped.onSuccess { assertThat(it.text.length).isLessThan(whole.text.length) }
        assertThat(session!!.answer(p, 800).text).isEqualTo(whole.text)
    }

    companion object {
        // Measured with Gemma 4 E2B on 2026-12-21: 67.9 and 97 to 100% (ADR 0012).
        private const val MIN_CHRF = 60.0
        private const val MIN_MEANING = 90.0
        private var file: File? = null
        private var session: LlmSession? = null
        private var loadMs = 0L

        @JvmStatic
        @BeforeClass
        fun load() {
            file = System.getProperty("mtl.llmModel")?.let(::File)?.takeIf { it.isFile }
            check(file != null || System.getProperty("mtl.requireLlm") != "1") { "MTL_REQUIRE_LLM is set but MTL_LLM_MODEL is not a file" }
            assumeTrue("no MTL_LLM_MODEL", file != null)
            val t0 = System.nanoTime()
            session = LiteRtLmEngine(File(System.getProperty("java.io.tmpdir"), "mtl-llm")).open(file!!, Accelerator.CPU, System.getProperty("mtl.context")?.toInt() ?: OnDeviceModel.CONTEXT_TOKENS, file!!.nameWithoutExtension)
            loadMs = (System.nanoTime() - t0) / 1_000_000
        }

        @JvmStatic
        @AfterClass
        fun close() {
            session?.close()
            File("/proc/self/status").takeIf { it.isFile }?.useLines { l -> println(l.filter { it.startsWith("VmHWM") || it.startsWith("RssAnon") }.joinToString()) }
        }
    }
}

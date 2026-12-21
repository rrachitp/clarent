package dev.rrachitp.mtl.translate.gemini

import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.translate.BubbleRef
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.SAMPLE_LINE
import dev.rrachitp.mtl.translate.SourceBubble
import dev.rrachitp.mtl.translate.SourcePage
import dev.rrachitp.mtl.translate.TokenUsage
import dev.rrachitp.mtl.translate.TranslationContext
import dev.rrachitp.mtl.translate.TranslationProvider
import dev.rrachitp.mtl.translate.TranslationRequest
import dev.rrachitp.mtl.translate.TranslationResult

sealed interface CheckOutcome {
    data class Works(
        val source: String,
        val english: String,
        val model: String,
        val ms: Long,
        val usage: TokenUsage,
    ) : CheckOutcome

    data class Fails(
        val failure: ProviderFailure,
    ) : CheckOutcome
}

/** "Test" in the Translation settings: one real line through the same prompt, checks and model as a chapter. */
class GeminiCheck(
    private val provider: TranslationProvider,
    /** The user may just have added credit: a test asks every key again. */
    private val before: suspend () -> Unit = {},
    private val nanoTime: () -> Long = System::nanoTime,
) {
    suspend fun run(honorifics: HonorificPolicy): CheckOutcome {
        val page = SourcePage("check", listOf(SourceBubble(0, SAMPLE, maxChars = 60)))
        before()
        val t0 = nanoTime()
        return when (val r = provider.translate(TranslationRequest(listOf(page), TranslationContext(TextLanguage.JAPANESE, honorifics = honorifics)))) {
            is TranslationResult.Failed -> CheckOutcome.Fails(r.failure)
            is TranslationResult.Success -> CheckOutcome.Works(SAMPLE, r.translation.texts.getValue(BubbleRef("check", 0)), r.model, (nanoTime() - t0) / 1_000_000, r.usage)
        }
    }

    companion object {
        const val SAMPLE = SAMPLE_LINE
    }
}

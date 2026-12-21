package dev.rrachitp.mtl.translate

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.translate.ProviderFailure.Reason

sealed interface Generation {
    val usage: TokenUsage

    data class Text(
        val text: String,
        val model: String,
        override val usage: TokenUsage,
    ) : Generation

    data class Failed(
        val failure: ProviderFailure,
        override val usage: TokenUsage = TokenUsage(),
    ) : Generation
}

/** A language model that answers one prompt. Retries on a busy service belong in here; checking the answer does not. */
interface TextModel {
    val id: String

    /** See [TranslationProvider.managesPauses]. */
    val managesPauses: Boolean get() = false

    suspend fun generate(prompt: ModelPrompt): Generation

    /** See [TranslationProvider.release]. */
    suspend fun release() = Unit
}

/** Turns any [TextModel] into a [TranslationProvider]: prompt, check, one repair request, then give up. */
class PromptedProvider(
    private val model: TextModel,
) : TranslationProvider {
    override val id: String get() = model.id
    override val managesPauses: Boolean get() = model.managesPauses

    override suspend fun release() = model.release()

    override suspend fun translate(request: TranslationRequest): TranslationResult {
        if (request.bubbles == 0) return TranslationResult.Success(Translation(emptyMap()), id, TokenUsage())
        val first =
            when (val g = model.generate(PromptBuilder.build(request))) {
                is Generation.Failed -> return TranslationResult.Failed(g.failure, g.usage)
                is Generation.Text -> g
            }
        val bad =
            when (val c = AnswerCheck.check(request, first.text)) {
                is AnswerCheck.Outcome.Good -> return TranslationResult.Success(c.translation, first.model, first.usage)
                is AnswerCheck.Outcome.Bad -> c
            }
        Log.w(TAG, "$id: unusable answer, asking once more: ${bad.problems.joinToString(" ").take(300)}")
        val second =
            when (val g = model.generate(PromptBuilder.repair(request, first.text, bad.problems))) {
                is Generation.Failed -> return TranslationResult.Failed(g.failure, first.usage + g.usage)
                is Generation.Text -> g
            }
        val usage = first.usage + second.usage
        return when (val c = AnswerCheck.check(request, second.text)) {
            is AnswerCheck.Outcome.Good -> TranslationResult.Success(c.translation, second.model, usage, repaired = true)
            is AnswerCheck.Outcome.Bad -> TranslationResult.Failed(ProviderFailure(Reason.INVALID_OUTPUT, detail = c.problems.first().take(120)), usage)
        }
    }

    private companion object {
        const val TAG = "Translate"
    }
}

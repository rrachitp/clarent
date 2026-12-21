package dev.rrachitp.mtl.translate.ondevice

import dev.rrachitp.mtl.translate.BubbleKind
import dev.rrachitp.mtl.translate.BubbleRef
import dev.rrachitp.mtl.translate.GlossaryTerm
import dev.rrachitp.mtl.translate.PageBatcher
import dev.rrachitp.mtl.translate.PromptedProvider
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import dev.rrachitp.mtl.translate.SourcePage
import dev.rrachitp.mtl.translate.TextModel
import dev.rrachitp.mtl.translate.TokenUsage
import dev.rrachitp.mtl.translate.Translation
import dev.rrachitp.mtl.translate.TranslationProvider
import dev.rrachitp.mtl.translate.TranslationRequest
import dev.rrachitp.mtl.translate.TranslationResult
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Pages for a small model with a small memory: a request made for Gemini is cut into parts of at most [MAX_BUBBLES]
 * bubbles, each part knows the lines before it, and a part that fails twice is tried again in halves.
 */
class OnDeviceProvider(
    private val model: TextModel,
) : TranslationProvider {
    private val prompted = PromptedProvider(model)

    override val id: String get() = model.id

    /** A phone without a usable GPU needs minutes for a full page. */
    override val timeout: Duration get() = 15.minutes

    override suspend fun release() = model.release()

    override suspend fun translate(request: TranslationRequest): TranslationResult {
        var context = request.context
        val texts = LinkedHashMap<BubbleRef, String>()
        val suggestions = ArrayList<GlossaryTerm>()
        var usage = TokenUsage()
        var used = id
        var repaired = false
        val parts = ArrayDeque(PageBatcher.batches(request.pages, MAX_BUBBLES, MAX_CHARACTERS))
        while (parts.isNotEmpty()) {
            val part = parts.removeFirst()
            val r = prompted.translate(TranslationRequest(part, context, request.task))
            usage += r.usage
            when (r) {
                is TranslationResult.Failed -> {
                    val halves = halves(part)
                    if (r.failure.reason != Reason.INVALID_OUTPUT || halves == null) return TranslationResult.Failed(r.failure, usage)
                    parts.addFirst(halves.second)
                    parts.addFirst(halves.first)
                    repaired = true
                }

                is TranslationResult.Success -> {
                    val t = r.translation
                    texts += t.texts
                    suggestions += t.glossarySuggestions
                    used = r.model
                    repaired = repaired || r.repaired
                    val lines = part.flatMap { p -> p.bubbles.filter { it.kind == BubbleKind.SPEECH }.mapNotNull { t.texts[BubbleRef(p.id, it.id)] } }
                    context = context.copy(previousSummary = t.summary ?: context.previousSummary, previousLines = (context.previousLines + lines).takeLast(CARRIED_LINES))
                }
            }
        }
        return TranslationResult.Success(Translation(texts, suggestions.distinctBy { it.source }, context.previousSummary), used, usage, repaired)
    }

    private fun halves(part: List<SourcePage>): Pair<List<SourcePage>, List<SourcePage>>? {
        if (part.size > 1) return part.take(part.size / 2) to part.drop(part.size / 2)
        val page = part.single()
        val n = page.bubbles.size
        if (n < 2) return null
        return listOf(page.copy(bubbles = page.bubbles.take(n / 2))) to listOf(page.copy(bubbles = page.bubbles.drop(n / 2)))
    }

    internal companion object {
        const val MAX_BUBBLES = 12
        const val MAX_CHARACTERS = 600
        const val CARRIED_LINES = 6
    }
}

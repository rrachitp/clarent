package dev.rrachitp.mtl.core.fixtures

import dev.rrachitp.mtl.translate.BubbleRef
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.TokenUsage
import dev.rrachitp.mtl.translate.Translation
import dev.rrachitp.mtl.translate.TranslationProvider
import dev.rrachitp.mtl.translate.TranslationRequest
import dev.rrachitp.mtl.translate.TranslationResult

/**
 * A translator without a model, for tests: every bubble becomes "EN <page>/<id>". [failures] are given out first, one per
 * request, so a test can play a rate limit, a dead network or an unusable answer.
 */
class FakeProvider(
    override val id: String = "fake",
    failures: List<ProviderFailure> = emptyList(),
    private val answer: (page: String, bubble: Int, text: String) -> String = { page, bubble, _ -> "EN $page/$bubble" },
) : TranslationProvider {
    private val pending = ArrayDeque(failures)
    val requests = ArrayList<TranslationRequest>()

    override suspend fun translate(request: TranslationRequest): TranslationResult {
        requests += request
        pending.removeFirstOrNull()?.let { return TranslationResult.Failed(it) }
        val texts = request.pages.flatMap { p -> p.bubbles.map { b -> BubbleRef(p.id, b.id) to answer(p.id, b.id, b.text) } }.toMap()
        return TranslationResult.Success(Translation(texts, summary = "Summary ${requests.size}."), id, TokenUsage(10, 5, 1))
    }
}

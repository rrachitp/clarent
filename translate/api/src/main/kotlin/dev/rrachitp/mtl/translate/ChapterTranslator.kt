package dev.rrachitp.mtl.translate

/** Splits pages into requests that a model answers reliably: several short pages together, a long strip in parts. */
object PageBatcher {
    const val MAX_BUBBLES = 40
    const val MAX_CHARACTERS = 3_000

    fun batches(
        pages: List<SourcePage>,
        maxBubbles: Int = MAX_BUBBLES,
        maxCharacters: Int = MAX_CHARACTERS,
    ): List<List<SourcePage>> {
        val out = ArrayList<List<SourcePage>>()
        var batch = ArrayList<SourcePage>()
        var bubbles = 0
        var characters = 0

        fun flush() {
            if (batch.isNotEmpty()) out += batch
            batch = ArrayList()
            bubbles = 0
            characters = 0
        }
        for (page in pages.filter { it.bubbles.isNotEmpty() }) {
            val size = page.bubbles.sumOf { it.text.length }
            if (bubbles + page.bubbles.size > maxBubbles || characters + size > maxCharacters) flush()
            if (page.bubbles.size <= maxBubbles && size <= maxCharacters) {
                batch += page
                bubbles += page.bubbles.size
                characters += size
                continue
            }
            // A page too long for one request (a manhua strip): cut between bubbles, never inside one.
            var part = ArrayList<SourceBubble>()
            for (b in page.bubbles) {
                if (part.isNotEmpty() && (part.size >= maxBubbles || part.sumOf { it.text.length } + b.text.length > maxCharacters)) {
                    out += listOf(page.copy(bubbles = part))
                    part = ArrayList()
                }
                part += b
            }
            out += listOf(page.copy(bubbles = part))
        }
        flush()
        return out
    }
}

/** The result of one request of a chapter. */
data class BatchResult(
    val pages: List<SourcePage>,
    val result: ChainResult,
)

/**
 * Translates pages in order and hands each request what the one before it learned: the summary and the last lines. The
 * pipeline (M11) saves every batch as it arrives, so stopping halfway loses nothing.
 */
class ChapterTranslator(
    private val chain: ProviderChain,
) {
    suspend fun translate(
        pages: List<SourcePage>,
        context: TranslationContext,
        onBatch: suspend (BatchResult) -> Unit,
    ) {
        try {
            translateAll(pages, context, onBatch)
        } finally {
            // Also after a cancellation: a loaded on-device model must not outlive its job.
            chain.release()
        }
    }

    private suspend fun translateAll(
        pages: List<SourcePage>,
        context: TranslationContext,
        onBatch: suspend (BatchResult) -> Unit,
    ) {
        var c = context
        for (batch in PageBatcher.batches(pages)) {
            val r = chain.translate(TranslationRequest(batch, c))
            onBatch(BatchResult(batch, r))
            val t = r.success?.translation ?: continue
            val lines = batch.flatMap { p -> p.bubbles.filter { it.kind == BubbleKind.SPEECH }.mapNotNull { t.texts[BubbleRef(p.id, it.id)] } }
            c = c.copy(previousSummary = t.summary ?: c.previousSummary, previousLines = (c.previousLines + lines).takeLast(CARRIED_LINES))
        }
    }

    private companion object {
        const val CARRIED_LINES = 8
    }
}

package dev.rrachitp.mtl.translate

import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.core.model.TextLanguage

enum class BubbleKind {
    SPEECH,

    /** Text outside bubbles: captions and sound effects (the detector can't tell them apart). */
    FREE,
}

/** One text to translate, as the recogniser read it. */
data class SourceBubble(
    /** Unique within its page. */
    val id: Int,
    val text: String,
    val kind: BubbleKind = BubbleKind.SPEECH,
    /** About how many letters fit in the bubble ([LengthHints]); null when unknown. */
    val maxChars: Int? = null,
)

/** A page's texts in reading order. */
data class SourcePage(
    val id: String,
    val bubbles: List<SourceBubble>,
)

data class GlossaryTerm(
    val source: String,
    val target: String,
    val note: String? = null,
)

/** What a translation should know besides the page itself. */
data class TranslationContext(
    val language: TextLanguage = TextLanguage.UNKNOWN,
    val seriesTitle: String? = null,
    val honorifics: HonorificPolicy = HonorificPolicy.KEEP,
    val glossary: List<GlossaryTerm> = emptyList(),
    /** The story so far, in a few English sentences (from the previous request, or M13's series summary). */
    val previousSummary: String? = null,
    /** The last English lines before this page, so a sentence can run across pages. */
    val previousLines: List<String> = emptyList(),
)

/** What the translation is for. The user's route can send short tasks to the phone and pages to Gemini (ROADMAP M08). */
enum class TranslationTask {
    /** Pages of a chapter. */
    PAGES,

    /** Something short that somebody is waiting for: one bubble again (M12), a test line. */
    QUICK,
}

data class TranslationRequest(
    val pages: List<SourcePage>,
    val context: TranslationContext = TranslationContext(),
    val task: TranslationTask = TranslationTask.PAGES,
) {
    val bubbles: Int get() = pages.sumOf { it.bubbles.size }
}

data class BubbleRef(
    val pageId: String,
    val bubbleId: Int,
)

/** A checked translation: every requested bubble has a text. */
data class Translation(
    val texts: Map<BubbleRef, String>,
    /** Names and terms the model noticed; the user approves them (M13). */
    val glossarySuggestions: List<GlossaryTerm> = emptyList(),
    val summary: String? = null,
)

data class TokenUsage(
    val input: Long = 0,
    /** Answer and thinking tokens together, which is how they are billed. */
    val output: Long = 0,
    val requests: Int = 0,
) {
    operator fun plus(o: TokenUsage) = TokenUsage(input + o.input, output + o.output, requests + o.requests)
}

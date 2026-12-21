package dev.rrachitp.mtl.core.fixtures

import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.translate.BubbleKind
import dev.rrachitp.mtl.translate.BubbleRef
import dev.rrachitp.mtl.translate.GlossaryTerm
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.SourceBubble
import dev.rrachitp.mtl.translate.SourcePage
import dev.rrachitp.mtl.translate.TokenUsage
import dev.rrachitp.mtl.translate.TranslationContext
import dev.rrachitp.mtl.translate.TranslationProvider
import dev.rrachitp.mtl.translate.TranslationRequest
import dev.rrachitp.mtl.translate.TranslationResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The M08 translation set (resources/translate/eval.json): invented manga and manhua lines with two reference translations
 * each. Own work (MIT). Small on purpose: it compares engines on the same lines; the public test set comes in M15.
 */
object TranslationEval {
    @Serializable
    data class Line(
        val id: Int,
        /** "speech" or "free". */
        val kind: String,
        val text: String,
        val refs: List<String>,
        /** Words that show the meaning arrived: one of every inner list, in any case. */
        val must: List<List<String>>,
    )

    @Serializable
    data class Term(
        val source: String,
        val target: String,
    )

    @Serializable
    data class Page(
        val id: String,
        /** "ja", "zh-Hans" or "zh-Hant". */
        val lang: String,
        val title: String? = null,
        val glossary: List<Term> = emptyList(),
        val bubbles: List<Line>,
    ) {
        fun request() = TranslationRequest(
            listOf(SourcePage(id, bubbles.map { SourceBubble(it.id, it.text, if (it.kind == "free") BubbleKind.FREE else BubbleKind.SPEECH) })),
            TranslationContext(
                language =
                when (lang) {
                    "ja" -> TextLanguage.JAPANESE
                    "zh-Hans" -> TextLanguage.CHINESE_SIMPLIFIED
                    else -> TextLanguage.CHINESE_TRADITIONAL
                },
                seriesTitle = title,
                glossary = glossary.map { GlossaryTerm(it.source, it.target) },
            ),
        )
    }

    @Serializable
    private data class Index(
        val schema: Int,
        val note: String,
        val pages: List<Page>,
    )

    val pages: List<Page> by lazy {
        val text = requireNotNull(TranslationEval::class.java.getResourceAsStream("/translate/eval.json")) { "fixture translate/eval.json missing" }.use { it.readBytes().decodeToString() }
        Json.decodeFromString<Index>(text).pages
    }

    data class Score(
        /** Character n-gram F-score (chrF2) against the closer reference, 0 to 100. A page without an answer counts as empty lines. */
        val chrf: Double,
        /** Share of the lines with words to check that have all of them, in percent. */
        val meaning: Double,
        val pages: Int,
        val failures: Map<String, ProviderFailure>,
        val repaired: Int,
        val usage: TokenUsage,
        val ms: Long,
        /** Source, answer: invented text, so it may be shown. */
        val lines: List<Pair<String, String>>,
        val missed: List<String>,
    )

    suspend fun run(
        provider: TranslationProvider,
        only: List<Page> = pages,
    ): Score {
        val t0 = System.nanoTime()
        val failures = LinkedHashMap<String, ProviderFailure>()
        var repaired = 0
        var usage = TokenUsage()
        val chrf = ChrF()
        val lines = ArrayList<Pair<String, String>>()
        val missed = ArrayList<String>()
        var checked = 0
        for (page in only) {
            val r = provider.translate(page.request())
            usage += r.usage
            val texts =
                when (r) {
                    is TranslationResult.Failed -> emptyMap<BubbleRef, String>().also { failures[page.id] = r.failure }
                    is TranslationResult.Success -> r.translation.texts.also { if (r.repaired) repaired++ }
                }
            for (b in page.bubbles) {
                val answer = texts[BubbleRef(page.id, b.id)].orEmpty()
                chrf.add(answer, b.refs)
                lines += b.text to answer
                if (b.must.isEmpty()) continue
                checked++
                val plain = answer.lowercase().replace('’', '\'')
                if (!b.must.all { any -> any.any { it in plain } }) missed += "${page.id}/${b.id}"
            }
        }
        return Score(chrf.score(), 100.0 * (checked - missed.size) / checked, only.size, failures, repaired, usage, (System.nanoTime() - t0) / 1_000_000, lines, missed)
    }
}

/** chrF2 over a set of lines (Popović 2015): character n-grams of 1 to 6 without spaces, recall counted twice as much as precision. */
class ChrF {
    private val matched = LongArray(ORDER)
    private val inAnswer = LongArray(ORDER)
    private val inReference = LongArray(ORDER)

    fun add(
        answer: String,
        references: List<String>,
    ) {
        val best = references.map { count(answer, it) }.maxBy { f(it[0], it[1], it[2]) }
        for (n in 0 until ORDER) {
            matched[n] += best[0][n]
            inAnswer[n] += best[1][n]
            inReference[n] += best[2][n]
        }
    }

    fun score(): Double = f(matched, inAnswer, inReference)

    private fun count(
        answer: String,
        reference: String,
    ): List<LongArray> {
        val out = List(3) { LongArray(ORDER) }
        for (n in 1..ORDER) {
            val a = grams(answer, n)
            val r = grams(reference, n)
            out[0][n - 1] = a.entries.sumOf { (g, c) -> minOf(c, r[g] ?: 0).toLong() }
            out[1][n - 1] = a.values.sum().toLong()
            out[2][n - 1] = r.values.sum().toLong()
        }
        return out
    }

    private fun grams(
        text: String,
        n: Int,
    ): Map<String, Int> = text.filterNot(Char::isWhitespace).windowed(n).groupingBy { it }.eachCount()

    private fun f(
        m: LongArray,
        a: LongArray,
        r: LongArray,
    ): Double {
        val used = (0 until ORDER).filter { a[it] > 0 && r[it] > 0 }
        if (used.isEmpty()) return 0.0
        val p = used.sumOf { m[it].toDouble() / a[it] } / used.size
        val c = used.sumOf { m[it].toDouble() / r[it] } / used.size
        return if (p + c == 0.0) 0.0 else 100 * (1 + BETA2) * p * c / (BETA2 * p + c)
    }

    private companion object {
        const val ORDER = 6
        const val BETA2 = 4.0
    }
}

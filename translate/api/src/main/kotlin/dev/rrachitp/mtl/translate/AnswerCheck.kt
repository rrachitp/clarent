package dev.rrachitp.mtl.translate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Checks a model's answer against the request before anything uses it. A model is asked for JSON of a given shape, but
 * that is a request, not a guarantee: ids go missing, a line stays in Japanese, an answer is cut off.
 */
object AnswerCheck {
    sealed interface Outcome {
        data class Good(
            val translation: Translation,
        ) : Outcome

        /** [problems] go to the model in the repair request. They name ids, never page text. */
        data class Bad(
            val problems: List<String>,
        ) : Outcome
    }

    private const val MAX_SUGGESTIONS = 20
    private const val MAX_TERM = 60
    private const val MAX_SUMMARY = 1_200

    /** An English line may hold a name or a ♥, but not mostly source script. */
    private const val MAX_SOURCE_SHARE = 0.3

    fun check(
        request: TranslationRequest,
        answer: String,
    ): Outcome {
        val root = parse(answer) ?: return Outcome.Bad(listOf("The answer is not one JSON object."))
        val items = root["bubbles"] as? JsonArray ?: return Outcome.Bad(listOf("The field bubbles is missing or not a list."))
        val ids = PromptBuilder.ids(request)
        val sources = request.pages.flatMap { p -> p.bubbles.map { BubbleRef(p.id, it.id) to it.text } }.toMap()
        val texts = LinkedHashMap<BubbleRef, String>()
        val twice = LinkedHashSet<String>()
        val empty = LinkedHashSet<String>()
        val untranslated = LinkedHashSet<String>()
        val unknown = LinkedHashSet<String>()
        for (item in items) {
            val o = item as? JsonObject ?: continue
            val id = o["id"].string()?.trim() ?: continue
            val ref = ids[id]
            if (ref == null) {
                unknown += id.take(12)
                continue
            }
            val text = o["text"].string()?.trim().orEmpty()
            if (ref in texts) twice += id
            val source = sources.getValue(ref)
            if (text.isEmpty() && source.any { it.isLetterOrDigit() }) empty += id
            if (sourceShare(text) > MAX_SOURCE_SHARE) untranslated += id
            texts[ref] = text.ifEmpty { source }
        }
        val missing = ids.filterValues { it !in texts }.keys
        val problems =
            buildList {
                if (missing.isNotEmpty()) add("Missing ids: ${missing.joinToString()}.")
                if (twice.isNotEmpty()) add("Ids given more than once: ${twice.joinToString()}.")
                if (unknown.isNotEmpty()) add("Ids that are not in the input: ${unknown.take(20).joinToString()}.")
                if (empty.isNotEmpty()) add("Empty text for ids: ${empty.joinToString()}.")
                if (untranslated.isNotEmpty()) add("Text not in English for ids: ${untranslated.joinToString()}.")
            }
        if (problems.isNotEmpty()) return Outcome.Bad(problems)
        return Outcome.Good(Translation(texts, suggestions(root, request), root["summary"].string()?.trim()?.take(MAX_SUMMARY)?.ifEmpty { null }))
    }

    /** Suggestions are optional extras: bad ones are dropped, they never fail an answer. */
    private fun suggestions(
        root: JsonObject,
        request: TranslationRequest,
    ): List<GlossaryTerm> {
        val all = request.pages.flatMap { p -> p.bubbles.map { it.text } }
        val known = request.context.glossary.mapTo(HashSet()) { it.source }
        return (root["glossary_suggestions"] as? JsonArray)
            .orEmpty()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { o ->
                val s = o["source"].string()?.trim().orEmpty()
                val t = o["target"].string()?.trim().orEmpty()
                GlossaryTerm(s, t).takeIf { s.length in 1..MAX_TERM && t.length in 1..MAX_TERM && s !in known && all.any { s in it } && sourceShare(t) == 0.0 }
            }.distinctBy { it.source }
            .take(MAX_SUGGESTIONS)
    }

    /** Small models like to wrap JSON in a Markdown fence or add a sentence; take the outermost object. */
    private fun parse(answer: String): JsonObject? {
        val from = answer.indexOf('{')
        val to = answer.lastIndexOf('}')
        if (from < 0 || to <= from) return null
        return try {
            Json.parseToJsonElement(answer.substring(from, to + 1)) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Share of the letters that are kana, Han or Hangul. */
    internal fun sourceShare(text: String): Double {
        var letters = 0
        var source = 0
        text.codePoints().filter(Character::isLetter).forEach { cp ->
            letters++
            when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HAN, Character.UnicodeScript.HANGUL -> source++
                else -> Unit
            }
        }
        return if (letters == 0) 0.0 else source.toDouble() / letters
    }
}

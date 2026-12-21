package dev.rrachitp.mtl.translate

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** M07.answer-check and M07.repair: an answer is only used when every bubble is there and in English. */
class AnswerCheckTest {
    private val request =
        TranslationRequest(
            listOf(SourcePage("a", listOf(SourceBubble(0, "太郎、おはよう"), SourceBubble(1, "……"))), SourcePage("b", listOf(SourceBubble(0, "行くぞ")))),
            TranslationContext(glossary = listOf(GlossaryTerm("行", "go"))),
        )

    private fun answer(vararg b: Pair<String, String>) = b.joinToString(",", "{\"bubbles\":[", "],\"glossary_suggestions\":[],\"summary\":\"S\"}") { "{\"id\":\"${it.first}\",\"text\":\"${it.second}\"}" }

    private fun problems(s: String) = (AnswerCheck.check(request, s) as AnswerCheck.Outcome.Bad).problems.joinToString(" ")

    private val good = answer("1-0" to "Morning, Taro.", "1-1" to "...", "2-0" to "Let's go!")

    @Test
    fun aCompleteAnswerIsAccepted() {
        val t = (AnswerCheck.check(request, good) as AnswerCheck.Outcome.Good).translation
        assertThat(t.texts).containsExactly(BubbleRef("a", 0), "Morning, Taro.", BubbleRef("a", 1), "...", BubbleRef("b", 0), "Let's go!")
        assertThat(t.summary).isEqualTo("S")
    }

    @Test
    fun fencesAndChatterAroundTheJsonAreIgnored() {
        assertThat(AnswerCheck.check(request, "Here you go:\n```json\n$good\n```")).isInstanceOf(AnswerCheck.Outcome.Good::class.java)
    }

    @Test
    fun everyKindOfBadAnswerIsNamed() {
        assertThat(problems("sorry")).contains("not one JSON object")
        assertThat(problems(good.dropLast(20))).contains("not one JSON object")
        assertThat(problems("{\"text\":\"x\"}")).contains("bubbles is missing")
        assertThat(problems(answer("1-0" to "Hi", "1-1" to "..."))).contains("Missing ids: 2-0.")
        assertThat(problems(answer("1-0" to "Hi", "1-0" to "Hi", "1-1" to "...", "2-0" to "Go"))).contains("more than once: 1-0")
        assertThat(problems(answer("1-0" to "Hi", "1-1" to "...", "2-0" to "Go", "9-9" to "?"))).contains("not in the input: 9-9")
        assertThat(problems(answer("1-0" to " ", "1-1" to "...", "2-0" to "Go"))).contains("Empty text for ids: 1-0")
        assertThat(problems(answer("1-0" to "太郎、おはよう", "1-1" to "...", "2-0" to "Go"))).contains("not in English for ids: 1-0")
    }

    @Test
    fun punctuationOnlyBubblesMayComeBackEmpty() {
        val t = (AnswerCheck.check(request, answer("1-0" to "Hi", "1-1" to "", "2-0" to "Go")) as AnswerCheck.Outcome.Good).translation
        assertThat(t.texts[BubbleRef("a", 1)]).isEqualTo("……")
    }

    @Test
    fun uselessGlossarySuggestionsAreDropped() {
        val s = good.replace("\"glossary_suggestions\":[]", """"glossary_suggestions":[{"source":"太郎","target":"Taro"},{"source":"花子","target":"Hanako"},{"source":"太郎","target":"太郎"},{"source":"行","target":"go"},{"target":"x"},3]""")
        val t = (AnswerCheck.check(request, s) as AnswerCheck.Outcome.Good).translation
        assertThat(t.glossarySuggestions).containsExactly(GlossaryTerm("太郎", "Taro"))
    }

    private class Scripted(
        vararg answers: Generation,
    ) : TextModel {
        override val id = "scripted"
        val prompts = ArrayList<ModelPrompt>()
        private val left = ArrayDeque(answers.toList())

        override suspend fun generate(prompt: ModelPrompt): Generation {
            prompts += prompt
            return left.removeFirst()
        }
    }

    private fun text(s: String) = Generation.Text(s, "m", TokenUsage(100, 20, 1))

    @Test
    fun oneRepairRequestFixesABadAnswer() = runTest {
        val m = Scripted(text("nope"), text(good))
        val r = PromptedProvider(m).translate(request) as TranslationResult.Success
        assertThat(r.repaired).isTrue()
        assertThat(r.usage).isEqualTo(TokenUsage(200, 40, 2))
        assertThat(m.prompts[1].input).contains("problems_with_previous_answer")
    }

    @Test
    fun aSecondBadAnswerIsAFailureNotAThirdRequest() = runTest {
        val m = Scripted(text("nope"), text("still nope"))
        val r = PromptedProvider(m).translate(request) as TranslationResult.Failed
        assertThat(r.failure.reason).isEqualTo(ProviderFailure.Reason.INVALID_OUTPUT)
        assertThat(r.usage.requests).isEqualTo(2)
        assertThat(m.prompts).hasSize(2)
    }

    @Test
    fun anEmptyPageCostsNothing() = runTest {
        val m = Scripted()
        val r = PromptedProvider(m).translate(TranslationRequest(listOf(SourcePage("a", emptyList())))) as TranslationResult.Success
        assertThat(r.translation.texts).isEmpty()
        assertThat(m.prompts).isEmpty()
    }
}

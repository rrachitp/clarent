package dev.rrachitp.mtl.translate.ondevice

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.ChrF
import dev.rrachitp.mtl.core.fixtures.FakeProvider
import dev.rrachitp.mtl.core.fixtures.TranslationEval
import dev.rrachitp.mtl.translate.BubbleRef
import dev.rrachitp.mtl.translate.Generation
import dev.rrachitp.mtl.translate.ModelPrompt
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import dev.rrachitp.mtl.translate.SourceBubble
import dev.rrachitp.mtl.translate.SourcePage
import dev.rrachitp.mtl.translate.TextModel
import dev.rrachitp.mtl.translate.TokenUsage
import dev.rrachitp.mtl.translate.TranslationRequest
import dev.rrachitp.mtl.translate.TranslationResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** M08.split + M08.eval: pages cut for a small model, stuck answers halved, scores, cache limits, no page text in errors. */
class OnDeviceProviderTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Answers like a model would; fails for requests with more bubbles than [canDo]. */
    private class Small(
        private val canDo: Int = 100,
        private val failure: Reason? = null,
    ) : TextModel {
        override val id = "small"
        val sizes = ArrayList<Int>()
        val lines = ArrayList<Int>()
        var released = 0

        override suspend fun generate(prompt: ModelPrompt): Generation {
            val o = Json.parseToJsonElement(prompt.input).jsonObject
            val ids = o.getValue("pages").jsonArray.flatMap { p -> p.jsonObject.getValue("bubbles").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content } }
            sizes += ids.size
            lines += o["previous_english_lines"]?.jsonArray?.size ?: 0
            if (failure != null) return Generation.Failed(ProviderFailure(failure))
            val use = TokenUsage(10, 5, 1)
            if (ids.size > canDo) return Generation.Text("""{"bubbles":[{"id":"1-0","text":"and and and and""", id, use)
            return Generation.Text(ids.joinToString(",", """{"bubbles":[""", """],"summary":"S${sizes.size}"}""") { """{"id":"$it","text":"line $it"}""" }, id, use)
        }

        override suspend fun release() {
            released++
        }
    }

    private fun page(
        id: String,
        n: Int,
    ) = SourcePage(id, List(n) { SourceBubble(it, "あいう") })

    @Test
    fun bigRequestsAreCutAndPutTogetherAgain() = runBlocking {
        val m = Small()
        val request = TranslationRequest(listOf(page("p1", 5), page("p2", 5), page("p3", 27)))
        val r = OnDeviceProvider(m).translate(request) as TranslationResult.Success
        assertThat(m.sizes.max()).isAtMost(OnDeviceProvider.MAX_BUBBLES)
        assertThat(m.sizes.sum()).isEqualTo(37)
        assertThat(r.translation.texts.keys).containsExactlyElementsIn(request.pages.flatMap { p -> p.bubbles.map { BubbleRef(p.id, it.id) } })
        assertThat(m.lines.first()).isEqualTo(0)
        assertThat(m.lines.drop(1).toSet()).containsExactly(OnDeviceProvider.CARRIED_LINES)
        assertThat(r.usage.requests).isEqualTo(m.sizes.size)
        assertThat(r.translation.summary).isEqualTo("S${m.sizes.size}")
    }

    @Test
    fun aStuckModelGetsSmallerPieces() = runBlocking {
        val m = Small(canDo = 3)
        val r = OnDeviceProvider(m).translate(TranslationRequest(listOf(page("p", 10)))) as TranslationResult.Success
        assertThat(r.translation.texts).hasSize(10)
        assertThat(r.repaired).isTrue()
        val never = OnDeviceProvider(Small(canDo = 0)).translate(TranslationRequest(listOf(page("p", 2)))) as TranslationResult.Failed
        assertThat(never.failure.reason).isEqualTo(Reason.INVALID_OUTPUT)
        assertThat(never.usage.requests).isGreaterThan(0)
    }

    @Test
    fun otherFailuresGoToTheChainAtOnce() = runBlocking {
        val m = Small(failure = Reason.NOT_ENOUGH_MEMORY)
        val p = OnDeviceProvider(m)
        assertThat((p.translate(TranslationRequest(listOf(page("p", 30)))) as TranslationResult.Failed).failure.reason).isEqualTo(Reason.NOT_ENOUGH_MEMORY)
        assertThat(m.sizes).hasSize(1)
        p.release()
        assertThat(m.released).isEqualTo(1)
    }

    @Test
    fun theAnswerIsLimitedByTheRequest() {
        fun prompt(n: Int) = ModelPrompt("", "x".repeat(n), kotlinx.serialization.json.JsonObject(emptyMap()))
        assertThat(OnDeviceModel.answerTokens(prompt(500))).isEqualTo(800)
        assertThat(OnDeviceModel.answerTokens(prompt(50_000))).isEqualTo(OnDeviceModel.MAX_ANSWER_TOKENS)
    }

    @Test
    fun theScoresTellGoodFromBad() = runBlocking {
        assertThat(TranslationEval.pages.map { it.lang }.toSet()).containsExactly("ja", "zh-Hans", "zh-Hant")
        val refs = TranslationEval.pages.flatMap { p -> p.bubbles.map { (p.id to it.id) to it.refs } }.toMap()
        val perfect = TranslationEval.run(FakeProvider { page, bubble, _ -> refs.getValue(page to bubble).first() })
        assertThat(perfect.chrf).isWithin(0.01).of(100.0)
        // The word lists have to accept the references, or they would punish good answers.
        assertThat(perfect.missed).isEmpty()
        assertThat(TranslationEval.run(FakeProvider { page, bubble, _ -> refs.getValue(page to bubble).last() }).missed).isEmpty()
        val bad = TranslationEval.run(FakeProvider())
        assertThat(bad.chrf).isLessThan(20.0)
        assertThat(bad.meaning).isLessThan(5.0)
    }

    /** Checked against sacrebleu 2.6.0: chrF2 of these three lines. */
    @Test
    fun chrFMatchesTheReferenceImplementation() {
        val c = ChrF()
        c.add("The cat sat on the mat.", listOf("The cat is on the mat.", "There is a cat on the mat."))
        c.add("I will go home now.", listOf("I'm going home now."))
        c.add("Bang!", listOf("Boom!"))
        assertThat(c.score()).isWithin(0.05).of(SACREBLEU)
    }

    @Test
    fun theCacheKeepsOneModelAndDoesNotGrowForever() {
        val root = tmp.newFolder("cache")
        val cache = LlmCache(root, maxBytes = 1_000)
        File(cache.folder("a-1"), "weights").writeBytes(ByteArray(900))
        assertThat(File(cache.folder("a-1"), "weights").exists()).isTrue()
        File(cache.folder("a-1"), "programs").writeBytes(ByteArray(200))
        assertThat(cache.folder("a-1").list()).isEmpty()
        cache.folder("a-2")
        assertThat(root.list()).asList().containsExactly("a-2")
    }

    private companion object {
        const val SACREBLEU = 52.906
    }
}

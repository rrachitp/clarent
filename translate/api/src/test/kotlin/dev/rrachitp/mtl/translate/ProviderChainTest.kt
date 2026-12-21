package dev.rrachitp.mtl.translate

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.common.Clock
import dev.rrachitp.mtl.core.fixtures.FakeProvider
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/** M07.chain: fallback on every kind of failure, pauses after rate limits, cancellation, and context across pages. */
class ProviderChainTest {
    private var now = Instant.parse("2026-12-21T10:00:00Z")
    private val clock = Clock { now }
    private val request = TranslationRequest(listOf(SourcePage("p", listOf(SourceBubble(0, "あ")))))

    @Test
    fun everyFailureFallsBackToTheNextProvider() = runTest {
        for (reason in Reason.entries) {
            val second = FakeProvider("second")
            val r = ProviderChain(listOf(FakeProvider("first", listOf(ProviderFailure(reason))), second), clock = clock).translate(request)
            assertThat(r.success).isNotNull()
            assertThat(r.providerId).isEqualTo("second")
            assertThat(r.attempts.map { it.providerId to it.failure?.reason }).containsExactly("first" to reason, "second" to null).inOrder()
        }
    }

    @Test
    fun whenAllFailEveryReasonIsReported() = runTest {
        val r = ProviderChain(listOf(FakeProvider("a", listOf(ProviderFailure(Reason.OFFLINE))), FakeProvider("b", listOf(ProviderFailure(Reason.INVALID_OUTPUT))))).translate(request)
        assertThat(r.success).isNull()
        assertThat(r.providerId).isNull()
        assertThat(r.attempts.map { it.failure?.reason }).containsExactly(Reason.OFFLINE, Reason.INVALID_OUTPUT).inOrder()
        assertThat(ProviderChain(emptyList()).translate(request).attempts).isEmpty()
    }

    @Test
    fun aRateLimitedProviderRestsUntilItsPauseIsOver() = runTest {
        val first = FakeProvider("first", listOf(ProviderFailure(Reason.RATE_LIMITED, retryAfter = 45.seconds)))
        val chain = ProviderChain(listOf(first, FakeProvider("second")), clock = clock)
        assertThat(chain.translate(request).providerId).isEqualTo("second")
        now = now.plusSeconds(44)
        val during = chain.translate(request)
        assertThat(during.attempts.first().skipped).isTrue()
        assertThat(first.requests).hasSize(1)
        now = now.plusSeconds(2)
        assertThat(chain.translate(request).providerId).isEqualTo("first")
    }

    @Test
    fun aHangingOrCrashingProviderDoesNotStopTheChain() = runTest {
        val hangs =
            object : TranslationProvider {
                override val id = "hangs"

                override suspend fun translate(request: TranslationRequest): TranslationResult = awaitCancellation()
            }
        val crashes =
            object : TranslationProvider {
                override val id = "crashes"

                override suspend fun translate(request: TranslationRequest): TranslationResult = error("page text あ")
            }
        val r = ProviderChain(listOf(hangs, crashes, FakeProvider("ok")), timeout = 5.seconds).translate(request)
        assertThat(r.attempts.map { it.failure?.reason }).containsExactly(Reason.TIMEOUT, Reason.INTERNAL, null).inOrder()
        assertThat(r.attempts[1].failure?.detail).isEqualTo("IllegalStateException")
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun cancellingTheJobStopsTheChain() = runTest {
        val next = FakeProvider("next")
        val hangs =
            object : TranslationProvider {
                override val id = "hangs"

                override suspend fun translate(request: TranslationRequest): TranslationResult = awaitCancellation()
            }
        val job = launch { ProviderChain(listOf(hangs, next)).translate(request) }
        runCurrent()
        job.cancel()
        job.join()
        assertThat(next.requests).isEmpty()
    }

    @Test
    fun shortPagesShareARequestAndLongStripsAreCutBetweenBubbles() {
        fun page(
            id: String,
            n: Int,
            length: Int = 5,
        ) = SourcePage(id, (0 until n).map { SourceBubble(it, "あ".repeat(length)) })
        assertThat(PageBatcher.batches(listOf(page("a", 10), page("b", 0), page("c", 12), page("d", 30))).map { b -> b.map { it.id } })
            .containsExactly(listOf("a", "c"), listOf("d"))
            .inOrder()
        val strip = PageBatcher.batches(listOf(page("s", 95), page("t", 3)))
        assertThat(strip.map { b -> b.sumOf { it.bubbles.size } }).containsExactly(40, 40, 15, 3).inOrder()
        assertThat(strip.flatten().filter { it.id == "s" }.flatMap { it.bubbles }.map { it.id }).isEqualTo((0 until 95).toList())
        assertThat(PageBatcher.batches(listOf(page("x", 4, 1_400))).map { b -> b.single().bubbles.size }).containsExactly(2, 2)
        assertThat(PageBatcher.batches(emptyList())).isEmpty()
    }

    @Test
    fun eachRequestGetsTheSummaryAndLastLinesOfTheOneBefore() = runTest {
        val p = FakeProvider()
        val pages = (1..3).map { n -> SourcePage("p$n", (0 until 30).map { SourceBubble(it, "あ") }) }
        val done = ArrayList<String>()
        ChapterTranslator(ProviderChain(listOf(p))).translate(pages, TranslationContext(previousSummary = "Before.")) { b -> done += b.pages.map { it.id } }
        assertThat(done).containsExactly("p1", "p2", "p3").inOrder()
        assertThat(p.requests.map { it.context.previousSummary }).containsExactly("Before.", "Summary 1.", "Summary 2.").inOrder()
        assertThat(p.requests[1].context.previousLines).hasSize(8)
        assertThat(p.requests[1].context.previousLines.last()).isEqualTo("EN p1/29")
    }
}

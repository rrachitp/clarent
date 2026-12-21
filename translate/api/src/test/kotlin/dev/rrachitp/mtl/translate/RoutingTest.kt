package dev.rrachitp.mtl.translate

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.fixtures.FakeProvider
import dev.rrachitp.mtl.core.model.TranslationRoute
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** M08.route + M08.release: which engine is asked first, and that a loaded model is given back after every job. */
class RoutingTest {
    private val gemini = FakeProvider("gemini")
    private val device = FakeProvider("ondevice")

    private fun request(task: TranslationTask) = TranslationRequest(listOf(SourcePage("p", listOf(SourceBubble(0, "あ")))), task = task)

    private suspend fun order(
        route: TranslationRoute,
        task: TranslationTask,
        online: Boolean,
    ) = TranslationRouter(gemini, device, { route }, { online }).order(request(task)).joinToString(" ") { it.id }

    @Test
    fun everyRoute() = runTest {
        val g = "gemini ondevice"
        val d = "ondevice gemini"
        val expected =
            mapOf(
                // route to (pages online, quick online, pages without a connection, quick without a connection)
                TranslationRoute.AUTOMATIC to listOf(g, d, d, d),
                TranslationRoute.GEMINI_FIRST to listOf(g, g, d, d),
                TranslationRoute.DEVICE_FIRST to listOf(d, d, d, d),
                TranslationRoute.DEVICE_ONLY to List(4) { "ondevice" },
            )
        assertThat(expected.keys).containsExactlyElementsIn(TranslationRoute.entries)
        for ((route, want) in expected) {
            val got = listOf(true, false).flatMap { online -> listOf(TranslationTask.PAGES, TranslationTask.QUICK).map { order(route, it, online) } }
            assertWithMessage(route.name).that(got).isEqualTo(want)
        }
    }

    @Test
    fun theChainFollowsTheRouteOfTheMoment() = runTest {
        var route = TranslationRoute.AUTOMATIC
        val router = TranslationRouter(FakeProvider("gemini", listOf(ProviderFailure(Reason.QUOTA_USED_UP))), device, { route }, { true })
        val chain = ProviderChain(router::order)
        assertThat(chain.translate(request(TranslationTask.PAGES)).providerId).isEqualTo("ondevice")
        assertThat(chain.translate(request(TranslationTask.QUICK)).attempts.map { it.providerId }).containsExactly("ondevice")
        route = TranslationRoute.DEVICE_ONLY
        assertThat(chain.translate(request(TranslationTask.PAGES)).attempts.map { it.providerId }).containsExactly("ondevice")
    }

    private class Heavy(
        private val work: suspend () -> Unit = {},
    ) : TranslationProvider {
        override val id = "heavy"
        override val timeout = 15.minutes
        var released = 0

        override suspend fun translate(request: TranslationRequest): TranslationResult {
            work()
            return FakeProvider().translate(request)
        }

        override suspend fun release() {
            delay(10)
            released++
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aJobGivesTheModelBackWhenItEndsFailsOrIsCancelled() = runTest {
        val pages = List(3) { SourcePage("p$it", List(30) { i -> SourceBubble(i, "あ") }) }
        val ends = Heavy()
        ChapterTranslator(ProviderChain(listOf(ends))).translate(pages, TranslationContext()) { assertThat(ends.released).isEqualTo(0) }
        assertThat(ends.released).isEqualTo(1)

        val fails = Heavy()
        runCatching { ChapterTranslator(ProviderChain(listOf(fails))).translate(pages, TranslationContext()) { error("disk full") } }.onSuccess { error("should fail") }
        assertThat(fails.released).isEqualTo(1)

        val cancelled = Heavy { awaitCancellation() }
        val unused = Heavy()
        val job = launch { ChapterTranslator(ProviderChain(listOf(cancelled, unused))).translate(pages, TranslationContext()) {} }
        runCurrent()
        job.cancel()
        job.join()
        assertThat(cancelled.released).isEqualTo(1)
        assertThat(unused.released).isEqualTo(0)
    }

    @Test
    fun aSlowProviderHasItsOwnTimeLimit() = runTest {
        val r = ProviderChain(listOf(Heavy { delay(10.minutes) }), timeout = 5.seconds).translate(request(TranslationTask.PAGES))
        assertThat(r.success).isNotNull()
    }
}

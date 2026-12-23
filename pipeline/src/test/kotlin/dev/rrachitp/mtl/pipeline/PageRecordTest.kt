package dev.rrachitp.mtl.pipeline

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.ocr.OcrStats
import dev.rrachitp.mtl.ml.ocr.PageText
import dev.rrachitp.mtl.ml.ocr.ScriptCounts
import dev.rrachitp.mtl.translate.Attempt
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** M11.record: what is saved of a page is enough to finish it, and M11.verdict: what a failed request means for the chapter. */
class PageRecordTest {
    @Test
    fun aSavedPageComesBackAsItWas() {
        for (p in FixturePage.inpaint + FixturePage.ocr) {
            val text = PageText(p.width, p.height, p.blocks, TextLanguage.JAPANESE, ReadingDirection.RIGHT_TO_LEFT, ScriptCounts(), OcrStats(0, 0, 0, 0, 0, 0, 0))
            val back = PageRecord.fromJson(PageRecord.of(text, p.bubbles, "AUTO").toJson())!!
            assertThat(back.text().blocks).isEqualTo(p.blocks)
            assertThat(back.bubbles()).isEqualTo(p.bubbles)
            assertThat(back.text().run { listOf(width, height, language, direction) }).isEqualTo(text.run { listOf(width, height, language, direction) })
        }
    }

    @Test
    fun anUnreadableRecordIsReadAgain() {
        for (bad in listOf("", "{", "[]", "{\"w\":1}", "{\"w\":1,\"h\":1,\"bubbles\":[{\"id\":1,\"b\":[1],\"s\":1}]}")) assertThat(PageRecord.fromJson(bad)).isNull()
        // Written by a later version with more fields.
        val saved = PageRecord(1, 2).toJson()
        assertThat(PageRecord.fromJson(saved.replaceFirst("{", "{\"new\":3,"))!!.height).isEqualTo(2)
    }

    /** M11.fix.skipped-text: without this, a chapter translated again would keep the texts the earlier reader had missed. */
    @Test
    fun pagesOfAnEarlierReaderAreReadAgain() {
        assertThat(PageRecord.fromJson("{\"w\":1,\"h\":2}")).isNull()
        assertThat(PageRecord.fromJson(PageRecord(1, 2, hint = "AUTO").toJson())).isEqualTo(PageRecord(1, 2, hint = "AUTO"))
    }

    private fun verdict(vararg reasons: Reason) = TranslationVerdict.of(reasons.mapIndexed { i, r -> Attempt("p$i", ProviderFailure(r)) })

    @Test
    fun everyFailureHasAMeaning() {
        assertThat(verdict(Reason.INVALID_OUTPUT, Reason.NO_DEVICE_MODEL)).isEqualTo(TranslationVerdict.Content)
        assertThat(verdict(Reason.NETWORK, Reason.INVALID_OUTPUT)).isEqualTo(TranslationVerdict.Content)
        fun problem(vararg reasons: Reason) = (verdict(*reasons) as TranslationVerdict.Stop).problem
        assertThat(problem(Reason.RATE_LIMITED, Reason.NO_DEVICE_MODEL)).isEqualTo(JobProblem.SERVICE_BUSY)
        assertThat(problem(Reason.OFFLINE, Reason.NO_DEVICE_MODEL)).isEqualTo(JobProblem.NO_CONNECTION)
        assertThat(problem(Reason.NO_KEY, Reason.NO_DEVICE_MODEL)).isEqualTo(JobProblem.NO_TRANSLATOR)
        assertThat(problem(Reason.NO_KEY, Reason.NOT_ENOUGH_MEMORY)).isEqualTo(JobProblem.NOT_ENOUGH_MEMORY)
        assertThat(problem(Reason.BAD_KEY, Reason.NO_DEVICE_MODEL)).isEqualTo(JobProblem.KEY_REFUSED)
        assertThat(problem(Reason.MODEL_GONE, Reason.NO_DEVICE_MODEL)).isEqualTo(JobProblem.TRANSLATION_FAILED)
        for (r in Reason.entries) verdict(r)
    }

    @Test
    fun pausesGrowAndRespectTheService() {
        fun delay(
            p: JobProblem,
            n: Int,
            asked: kotlin.time.Duration? = null,
        ) = ChapterJob.delay(p, n, asked)
        assertThat((0..7).map { delay(JobProblem.SERVICE_BUSY, it).inWholeMinutes }).containsExactly(1L, 2L, 4L, 8L, 16L, 32L, 60L, 60L).inOrder()
        assertThat(delay(JobProblem.SERVICE_BUSY, 0, 5.minutes)).isEqualTo(5.minutes)
        assertThat(delay(JobProblem.SERVICE_BUSY, 0, 9.hours)).isEqualTo(1.hours)
        assertThat(delay(JobProblem.NO_CONNECTION, 9)).isEqualTo(15.minutes)
    }
}

package dev.rrachitp.mtl.ml.ocr

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.fixtures.OcrFixtures
import dev.rrachitp.mtl.core.model.SourceLanguage
import dev.rrachitp.mtl.core.model.TextLanguage
import org.junit.Test

/** M06.language: Japanese, simplified and traditional Chinese, short texts and stray characters. */
class LanguageDetectorTest {
    @Test
    fun tellsTheThreeApart() {
        assertThat(LanguageDetector.detect("もう一度だけチャンスをください")).isEqualTo(TextLanguage.JAPANESE)
        assertThat(LanguageDetector.detect("你这么说我也很为难")).isEqualTo(TextLanguage.CHINESE_SIMPLIFIED)
        assertThat(LanguageDetector.detect("你這麼說我也很為難")).isEqualTo(TextLanguage.CHINESE_TRADITIONAL)
        assertThat(LanguageDetector.detect("……！？ OK 123")).isEqualTo(TextLanguage.UNKNOWN)
    }

    @Test
    fun sharedCharactersNeedTheSource() {
        assertThat(LanguageDetector.detect("大丈夫")).isEqualTo(TextLanguage.UNKNOWN)
        assertThat(LanguageDetector.detect("大丈夫", SourceLanguage.JAPANESE)).isEqualTo(TextLanguage.JAPANESE)
        // 学 and 国 are also the simplified forms, 説 and 気 are not Chinese standard at all
        assertThat(LanguageDetector.detect("学国", SourceLanguage.JAPANESE)).isEqualTo(TextLanguage.JAPANESE)
        assertThat(LanguageDetector.detect("駅前")).isEqualTo(TextLanguage.JAPANESE)
        assertThat(LanguageDetector.detect("住手", SourceLanguage.CHINESE)).isEqualTo(TextLanguage.UNKNOWN)
    }

    @Test
    fun aFewKanaDoNotMakeAChinesePageJapanese() {
        assertThat(LanguageDetector.detect("你这么说我也很为难，其实我早就发现了ドン")).isEqualTo(TextLanguage.CHINESE_SIMPLIFIED)
        // A Chinese release filed under a Japanese source: enough text overrules the source.
        val long = "昨天的约定你没忘记吧没想到来的人竟然是你沿着这条路一直走就到车站了安静好像有人在里面这座小镇有个古老的传说"
        assertThat(LanguageDetector.detect(long, SourceLanguage.JAPANESE)).isEqualTo(TextLanguage.CHINESE_SIMPLIFIED)
    }

    @Test
    fun everyFixturePageIsRecognisedFromItsText() {
        for (page in OcrFixtures.pages) {
            val counts = page.objects.fold(ScriptCounts()) { a, o -> a + LanguageDetector.count(o.text) }
            val expected = mapOf("ja" to TextLanguage.JAPANESE, "zh-Hans" to TextLanguage.CHINESE_SIMPLIFIED, "zh-Hant" to TextLanguage.CHINESE_TRADITIONAL).getValue(page.lang)
            assertWithMessage(page.file).that(LanguageDetector.detect(counts)).isEqualTo(expected)
        }
    }
}

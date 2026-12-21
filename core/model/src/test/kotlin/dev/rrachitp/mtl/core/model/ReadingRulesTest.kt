package dev.rrachitp.mtl.core.model

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.model.ReadingDirection.LEFT_TO_RIGHT
import dev.rrachitp.mtl.core.model.ReadingDirection.RIGHT_TO_LEFT
import dev.rrachitp.mtl.core.model.ReadingDirection.TOP_TO_BOTTOM
import org.junit.Test

/** M06.reading.rules: automatic direction and the user's override. */
class ReadingRulesTest {
    private fun auto(
        language: SourceLanguage,
        vertical: Float?,
        height: Int = 1528,
    ) = ReadingRules.direction(ReadingChoice.AUTO, 1080, height, language, vertical)

    @Test
    fun automaticFollowsShapeThenLanguageThenTextDirection() {
        assertThat(auto(SourceLanguage.JAPANESE, 1f)).isEqualTo(RIGHT_TO_LEFT)
        assertThat(auto(SourceLanguage.JAPANESE, 0f)).isEqualTo(RIGHT_TO_LEFT)
        assertThat(auto(SourceLanguage.CHINESE, 0.9f)).isEqualTo(RIGHT_TO_LEFT)
        assertThat(auto(SourceLanguage.CHINESE, 0.1f)).isEqualTo(LEFT_TO_RIGHT)
        assertThat(auto(SourceLanguage.CHINESE, null)).isEqualTo(LEFT_TO_RIGHT)
        assertThat(auto(SourceLanguage.OTHER, 1f)).isEqualTo(RIGHT_TO_LEFT)
        assertThat(auto(SourceLanguage.JAPANESE, 1f, height = 6000)).isEqualTo(TOP_TO_BOTTOM)
    }

    @Test
    fun theUsersChoiceAlwaysWins() {
        for (choice in ReadingChoice.entries.filter { it != ReadingChoice.AUTO }) {
            for (language in SourceLanguage.entries) {
                assertThat(ReadingRules.direction(choice, 800, 6000, language, 1f)).isEqualTo(choice.direction)
            }
        }
        assertThat(ReadingChoice.of("LEFT_TO_RIGHT")).isEqualTo(ReadingChoice.LEFT_TO_RIGHT)
        assertThat(ReadingChoice.of("SPIRAL")).isEqualTo(ReadingChoice.AUTO)
        assertThat(ReadingChoice.of(null)).isEqualTo(ReadingChoice.AUTO)
    }
}

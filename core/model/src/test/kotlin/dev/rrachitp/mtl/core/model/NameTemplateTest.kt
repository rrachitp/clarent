package dev.rrachitp.mtl.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** M10.name-template. */
class NameTemplateTest {
    @Test
    fun theTitleGoesIntoTheTemplate() {
        assertThat(NameTemplate.apply(NameTemplate.DEFAULT, "Frieren")).isEqualTo("Frieren [EN]")
        assertThat(NameTemplate.apply("EN - {title}", "Frieren")).isEqualTo("EN - Frieren")
    }

    @Test
    fun aTemplateNeedsTheTitleOnceAndSomethingElse() {
        listOf("{title} [EN]", "EN {title}", "{title} (translated)").forEach { assertThat(NameTemplate.isValid(it)).isTrue() }
        // The title alone could be the folder of the user's own copy.
        listOf("", "{title}", " {title} ", "{title} -", "English", "{title}{title} EN", "{title}/EN", "../{title}", "{title} EN\n", ".{title} EN", "{title} {lang}", "{title}" + "x".repeat(80))
            .forEach { assertThat(NameTemplate.isValid(it)).isFalse() }
        assertThat(NameTemplate.usable("{title}")).isEqualTo(NameTemplate.DEFAULT)
        assertThat(NameTemplate.usable(null)).isEqualTo(NameTemplate.DEFAULT)
    }
}

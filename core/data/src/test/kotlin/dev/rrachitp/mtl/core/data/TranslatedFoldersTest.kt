package dev.rrachitp.mtl.core.data

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.data.TranslatedFolders.Series
import dev.rrachitp.mtl.core.model.NameTemplate
import org.junit.Test

/** M10.folders: one folder per series, for good. */
class TranslatedFoldersTest {
    private fun assign(
        vararg s: Series<Int>,
        local: List<String> = emptyList(),
        template: String = NameTemplate.DEFAULT,
    ) = TranslatedFolders.assign(s.toList(), local, template)

    @Test
    fun theTemplateNamesNewSeriesOnly() {
        val r = assign(Series(1, "A", "X", current = "A [EN]"), Series(2, "B", "X"), local = listOf("A [EN]"), template = "{title} (English)")
        assertThat(r).containsExactly(1, "A [EN]", 2, "B (English)")
    }

    @Test
    fun sameTitlesNeverShareAFolder() {
        val r = assign(Series(1, "A", "MangaDex"), Series(2, "a", "Manhuagui"), Series(3, "A", "Manhuagui"))
        assertThat(r).containsExactly(1, "A [EN]", 2, "a (Manhuagui) [EN]", 3, "A (Manhuagui 2) [EN]")
        // The second one was translated first and keeps its folder; the first one is not pushed into it.
        val later = assign(Series(1, "A", "MangaDex"), Series(2, "A", "Manhuagui", current = "A (Manhuagui) [EN]"), local = listOf("A (Manhuagui) [EN]"))
        assertThat(later).containsExactly(1, "A [EN]", 2, "A (Manhuagui) [EN]")
    }

    @Test
    fun foldersFromBeforeTheAppWasInstalledAreFound() {
        assertThat(assign(Series(1, "A", "X"), local = listOf("a [en]"), template = "{title} (English)")).containsExactly(1, "a [en]")
        // A folder that was deleted is not kept.
        assertThat(assign(Series(1, "A", "X", current = "Old [EN]"))).containsExactly(1, "A [EN]")
    }

    @Test
    fun namesAreMadeForFileSystems() {
        assertThat(assign(Series(1, "Re:Zero / Part 1?", "X"))).containsExactly(1, "Re_Zero _ Part 1_ [EN]")
        val long = assign(Series(1, "話".repeat(200), "X"), Series(2, "話".repeat(200), "Y"))
        assertThat(long.values.toSet()).hasSize(2)
        assertThat(long.values.all { it.toByteArray().size <= 240 && it.endsWith("[EN]") }).isTrue()
    }
}

package dev.rrachitp.mtl.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** M03.ui.library (logic): search, language and translation filters, sorts. */
class LibraryQueryTest {
    private fun s(id: Long, title: String, lang: String?, chapters: Int, translated: Int, latest: Long) = LibrarySeries(id, title, "Src", lang, chapters, translated, 0, null, latest, 0)

    private val all = listOf(
        s(1, "beta", "ja", 10, 10, 5),
        s(2, "Alpha", "zh", 3, 0, 9),
        s(3, "gamma", "ko", 7, 2, 1),
    )

    private fun titles(prefs: LibraryPrefs, q: String = "") = LibraryQuery.apply(all, prefs, q).map { it.title }

    @Test
    fun sortsAndFilters() {
        assertThat(titles(LibraryPrefs())).containsExactly("Alpha", "beta", "gamma").inOrder()
        assertThat(titles(LibraryPrefs(sort = LibrarySort.LATEST, ascending = false))).containsExactly("Alpha", "beta", "gamma").inOrder()
        assertThat(titles(LibraryPrefs(sort = LibrarySort.CHAPTERS, ascending = false))).containsExactly("beta", "gamma", "Alpha").inOrder()
        assertThat(titles(LibraryPrefs(sort = LibrarySort.UNTRANSLATED, ascending = false))).containsExactly("gamma", "Alpha", "beta").inOrder()
        assertThat(titles(LibraryPrefs(translationFilter = TranslationFilter.UNTRANSLATED))).containsExactly("Alpha", "gamma").inOrder()
        assertThat(titles(LibraryPrefs(translationFilter = TranslationFilter.TRANSLATED))).containsExactly("beta", "gamma").inOrder()
        assertThat(titles(LibraryPrefs(languages = setOf(SourceLanguage.JAPANESE, SourceLanguage.CHINESE)))).containsExactly("Alpha", "beta").inOrder()
        assertThat(titles(LibraryPrefs(), "AM")).containsExactly("gamma")
    }

    @Test
    fun languageGroups() {
        assertThat(SourceLanguage.of("zh-hant")).isEqualTo(SourceLanguage.CHINESE)
        assertThat(SourceLanguage.of("ja")).isEqualTo(SourceLanguage.JAPANESE)
        assertThat(SourceLanguage.of(null)).isEqualTo(SourceLanguage.OTHER)
    }
}

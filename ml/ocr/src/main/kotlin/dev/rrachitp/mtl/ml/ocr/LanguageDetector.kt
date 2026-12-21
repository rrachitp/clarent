package dev.rrachitp.mtl.ml.ocr

import dev.rrachitp.mtl.core.model.SourceLanguage
import dev.rrachitp.mtl.core.model.TextLanguage

/** Characters that point to one language, counted over some text. */
data class ScriptCounts(
    val kana: Int = 0,
    val han: Int = 0,
    val simplifiedOnly: Int = 0,
    val traditionalOnly: Int = 0,
    val japaneseOnly: Int = 0,
) {
    operator fun plus(o: ScriptCounts) = ScriptCounts(kana + o.kana, han + o.han, simplifiedOnly + o.simplifiedOnly, traditionalOnly + o.traditionalOnly, japaneseOnly + o.japaneseOnly)
}

/**
 * Japanese, simplified or traditional Chinese (ROADMAP M06), from the characters themselves: kana only exists in
 * Japanese; many characters exist only in one of the three standards (tables from OpenCC). Works on a page or a whole
 * chapter: add up the counts. Text with only shared characters ("大丈夫") stays UNKNOWN unless the source's language helps.
 */
object LanguageDetector {
    private val tables: List<Set<Char>> by lazy {
        OcrDictionary.resource("variants.txt").trim('\n').split('\n').map { it.toSet() }.also { require(it.size == 3) { "variants.txt has ${it.size} lines" } }
    }

    /** This many Chinese characters without any kana is not Japanese, whatever the source says. */
    private const val ENOUGH_HAN = 40

    fun count(text: String): ScriptCounts {
        val (s, t, j) = tables
        var c = ScriptCounts()
        for (ch in text) {
            c +=
                when {
                    // ー is left out: recognisers also produce it for dashes.
                    ch in '\u3041'..'\u3096' || ch in '\u30A1'..'\u30FA' || ch in '\uFF66'..'\uFF9D' -> ScriptCounts(kana = 1)

                    ch in '\u4E00'..'\u9FFF' || ch in '\u3400'..'\u4DBF' -> ScriptCounts(han = 1, simplifiedOnly = if (ch in s) 1 else 0, traditionalOnly = if (ch in t) 1 else 0, japaneseOnly = if (ch in j) 1 else 0)

                    else -> continue
                }
        }
        return c
    }

    fun detect(
        counts: ScriptCounts,
        source: SourceLanguage = SourceLanguage.OTHER,
    ): TextLanguage {
        val letters = counts.kana + counts.han
        if (letters == 0) return TextLanguage.UNKNOWN
        // Chinese pages do carry a stray の or a Japanese sound effect, so kana needs a real share.
        if (counts.kana >= letters * 0.15f) return TextLanguage.JAPANESE
        // Japanese shares 学, 国 or 説 with one Chinese standard, so for short kana-free text the source decides.
        if (source == SourceLanguage.JAPANESE && counts.han < ENOUGH_HAN) return TextLanguage.JAPANESE
        if (source != SourceLanguage.CHINESE && counts.japaneseOnly > maxOf(counts.simplifiedOnly, counts.traditionalOnly)) return TextLanguage.JAPANESE
        return when {
            counts.simplifiedOnly > counts.traditionalOnly -> TextLanguage.CHINESE_SIMPLIFIED
            counts.traditionalOnly > counts.simplifiedOnly -> TextLanguage.CHINESE_TRADITIONAL
            else -> TextLanguage.UNKNOWN
        }
    }

    fun detect(
        text: String,
        source: SourceLanguage = SourceLanguage.OTHER,
    ): TextLanguage = detect(count(text), source)
}

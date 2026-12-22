package dev.rrachitp.mtl.core.storage.comicinfo

/** Writes ComicInfo.xml (Anansi schema 2.0) the way Mihon reads it: one element per known field, everything escaped. */
object ComicInfoWriter {
    fun write(info: ComicInfo): ByteArray = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<ComicInfo xmlns:xsd=\"http://www.w3.org/2001/XMLSchema\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">\n")
        // The order of the schema.
        field("Title", info.title)
        field("Series", info.series)
        field("Number", info.number)
        field("Volume", info.volume)
        field("Summary", info.summary)
        field("Writer", info.writer)
        field("Penciller", info.penciller)
        field("Translator", info.translator)
        field("Genre", info.genre)
        field("Web", info.web)
        field("PageCount", info.pageCount?.toString())
        field("LanguageISO", info.languageIso)
        field("Manga", info.manga)
        append("</ComicInfo>\n")
    }.toByteArray()

    private fun StringBuilder.field(
        name: String,
        value: String?,
    ) {
        val v = value?.trim()?.take(ComicInfoParser.MAX_FIELD_CHARS)?.takeIf { it.isNotEmpty() } ?: return
        append("  <").append(name).append('>')
        var i = 0
        while (i < v.length) {
            val cp = v.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp == '&'.code -> append("&amp;")

                cp == '<'.code -> append("&lt;")

                cp == '>'.code -> append("&gt;")

                // XML 1.0 has no way to write other control characters, half surrogates or U+FFFE/F.
                cp == 0x9 || cp == 0xA || cp == 0xD || (cp in 0x20..0xFFFD && cp !in 0xD800..0xDFFF) || cp >= 0x10000 -> appendCodePoint(cp)
            }
        }
        append("</").append(name).append(">\n")
    }
}

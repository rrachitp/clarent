package dev.rrachitp.mtl.core.storage.comicinfo

/**
 * The fields of ComicInfo.xml (Anansi schema) that the app uses. Mihon writes this file into every CBZ it
 * downloads: Series, Title, Number, Translator (the scanlator), Web, Summary, Writer, Penciller, Genre.
 */
data class ComicInfo(
    val series: String? = null,
    val title: String? = null,
    val number: String? = null,
    val volume: String? = null,
    val summary: String? = null,
    val writer: String? = null,
    val penciller: String? = null,
    val translator: String? = null,
    val genre: String? = null,
    val web: String? = null,
    val languageIso: String? = null,
    val pageCount: Int? = null,
    /** "YesAndRightToLeft" for right-to-left manga. */
    val manga: String? = null,
)

/**
 * A deliberately small XML reader for ComicInfo.xml. It reads the text of the root element's direct children and
 * nothing else: DOCTYPEs are skipped without being processed and only the five predefined and numeric entities are
 * decoded, so external entities (XXE) and entity expansion ("billion laughs") can't happen. Never throws on bad
 * input; returns null when the file isn't a ComicInfo document.
 */
object ComicInfoParser {
    const val MAX_BYTES = 256 * 1024
    const val MAX_FIELD_CHARS = 4_000

    fun parse(bytes: ByteArray): ComicInfo? {
        if (bytes.size > MAX_BYTES) return null
        val text = decode(bytes)
        val fields = readFields(text) ?: return null
        fun f(name: String) = fields[name.lowercase()]?.takeIf { it.isNotBlank() }
        return ComicInfo(
            series = f("Series"),
            title = f("Title"),
            number = f("Number"),
            volume = f("Volume"),
            summary = f("Summary"),
            writer = f("Writer"),
            penciller = f("Penciller"),
            translator = f("Translator"),
            genre = f("Genre"),
            web = f("Web"),
            languageIso = f("LanguageISO"),
            pageCount = f("PageCount")?.trim()?.toIntOrNull()?.takeIf { it >= 0 },
            manga = f("Manga"),
        )
    }

    private fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        val start = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
        return String(bytes, start, bytes.size - start, Charsets.UTF_8)
    }

    /** Local names (lower case, namespace prefix dropped) of the root's children -> their text. */
    private fun readFields(s: String): Map<String, String>? {
        val out = HashMap<String, String>()
        var i = 0
        var depth = 0
        var rootSeen = false
        var current: String? = null
        val text = StringBuilder()
        while (i < s.length) {
            val lt = s.indexOf('<', i)
            if (lt < 0) break
            if (depth == 2 && current != null) appendText(text, s, i, lt)
            when {
                s.startsWith("<?", lt) -> i = s.indexOf("?>", lt).let { if (it < 0) return null else it + 2 }

                s.startsWith("<!--", lt) -> i = s.indexOf("-->", lt).let { if (it < 0) return null else it + 3 }

                s.startsWith("<![CDATA[", lt) -> {
                    val end = s.indexOf("]]>", lt)
                    if (end < 0) return null
                    if (depth == 2 && current != null) text.append(s, lt + 9, minOf(end, lt + 9 + MAX_FIELD_CHARS))
                    i = end + 3
                }

                s.startsWith("<!", lt) -> i = skipDeclaration(s, lt) ?: return null

                s.startsWith("</", lt) -> {
                    val gt = s.indexOf('>', lt)
                    if (gt < 0) return null
                    if (depth == 2 && current != null) {
                        out.putIfAbsent(current, text.toString().trim().take(MAX_FIELD_CHARS))
                        current = null
                    }
                    depth--
                    i = gt + 1
                    if (depth == 0) break
                }

                else -> {
                    val gt = s.indexOf('>', lt)
                    if (gt < 0) return null
                    val selfClosing = s[gt - 1] == '/'
                    val name = localName(s.substring(lt + 1, gt).trimEnd('/').trim().substringBefore(' ').substringBefore('\t').substringBefore('\n'))
                    if (depth == 0) {
                        if (name != "comicinfo") return null
                        rootSeen = true
                    }
                    if (!selfClosing) {
                        depth++
                        if (depth == 2) {
                            current = name
                            text.setLength(0)
                        }
                    }
                    i = gt + 1
                }
            }
        }
        return if (rootSeen) out else null
    }

    /** Skips <!DOCTYPE ...> including an internal subset in [...], without interpreting it. */
    private fun skipDeclaration(
        s: String,
        lt: Int,
    ): Int? {
        var i = lt + 2
        var bracket = 0
        while (i < s.length) {
            when (s[i]) {
                '[' -> bracket++
                ']' -> bracket--
                '>' -> if (bracket <= 0) return i + 1
            }
            i++
        }
        return null
    }

    private fun localName(qualified: String): String = qualified.substringAfter(':').lowercase()

    private fun appendText(
        out: StringBuilder,
        s: String,
        from: Int,
        to: Int,
    ) {
        var i = from
        while (i < to && out.length < MAX_FIELD_CHARS) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i)
                if (semi in (i + 2)..minOf(to - 1, i + 10)) {
                    val decoded = entity(s.substring(i + 1, semi))
                    if (decoded != null) {
                        out.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            out.append(c)
            i++
        }
    }

    private fun entity(name: String): String? = when {
        name == "amp" -> "&"
        name == "lt" -> "<"
        name == "gt" -> ">"
        name == "quot" -> "\""
        name == "apos" -> "'"
        name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.let(::codePoint)
        name.startsWith("#") -> name.substring(1).toIntOrNull()?.let(::codePoint)
        else -> null
    }

    private fun codePoint(cp: Int): String? = if ((cp in 0x20..0x10FFFF && cp !in 0xD800..0xDFFF) || cp == 0x9 || cp == 0xA || cp == 0xD) String(Character.toChars(cp)) else null
}

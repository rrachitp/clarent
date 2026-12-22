package dev.rrachitp.mtl.core.storage.mihon

import dev.rrachitp.mtl.core.model.NameTemplate

/** Names the app uses inside Mihon's `local/` folder. */
object MihonNames {
    private const val MAX_BYTES = 240

    /**
     * `local/` folder for a series' translations: the user's name template (Settings > Pipeline) with the title in it. [mark] tells
     * series of the same title apart. A name too long for the file system loses the end of its title, never the mark or "[EN]".
     */
    fun translatedDirName(
        title: String,
        template: String = NameTemplate.DEFAULT,
        mark: String = "",
    ): String {
        var short = title
        while (true) {
            val name = NameTemplate.apply(template, short + mark)
            if (name.toByteArray().size <= MAX_BYTES || short.isEmpty()) return validFileName(name)
            short = short.dropLast(if (short.last().isLowSurrogate()) 2 else 1)
        }
    }

    /** The chapter's name without the archive extension; translated chapters reuse it in `local/`. */
    fun chapterBaseName(
        entryName: String,
        kind: ChapterKind,
    ): String = if (kind == ChapterKind.CBZ) entryName.substringBeforeLast('.') else entryName

    /** Like Mihon's DiskUtil.buildValidFilename: no reserved characters, no control characters, at most 240 bytes. */
    fun validFileName(name: String): String {
        val cleaned = buildString {
            for (c in name.trim()) append(if (c.code < 0x20 || c.code == 0x7F || c in "\"*/:<>?\\|") '_' else c)
        }.trim().trim('.')
        var out = cleaned
        while (out.toByteArray().size > MAX_BYTES) out = out.dropLast(1)
        return out.ifEmpty { "(invalid)" }
    }
}

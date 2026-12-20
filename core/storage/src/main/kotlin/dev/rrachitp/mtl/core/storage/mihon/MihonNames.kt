package dev.rrachitp.mtl.core.storage.mihon

/** Names the app uses inside Mihon's `local/` folder. */
object MihonNames {
    const val TRANSLATED_SUFFIX = " [EN]"

    /** `local/` folder for a series' translations (the naming template becomes a setting in M10). */
    fun translatedDirName(title: String): String = validFileName(title + TRANSLATED_SUFFIX)

    /** The chapter's name without the archive extension; translated chapters reuse it in `local/`. */
    fun chapterBaseName(
        entryName: String,
        kind: ChapterKind,
    ): String = if (kind == ChapterKind.CBZ) entryName.substringBeforeLast('.') else entryName

    /** Like Mihon's DiskUtil.buildValidFilename: no reserved characters, no control characters, at most 240 bytes. */
    fun validFileName(name: String): String {
        val cleaned = buildString {
            for (c in name.trim()) append(if (c.code < 0x20 || c in "\"*/:<>?\\|") '_' else c)
        }.trim().trim('.')
        var out = cleaned
        while (out.toByteArray().size > 240) out = out.dropLast(1)
        return out.ifEmpty { "(invalid)" }
    }
}

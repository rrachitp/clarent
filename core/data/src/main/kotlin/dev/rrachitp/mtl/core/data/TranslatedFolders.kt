package dev.rrachitp.mtl.core.data

import dev.rrachitp.mtl.core.model.NameTemplate
import dev.rrachitp.mtl.core.storage.mihon.MihonNames

/**
 * Which folder in `local/` belongs to which series. A series keeps the folder it has, so changing the name template later does not
 * split it in two; two series with the same title (the Japanese and the Chinese edition, say) never share one, or the chapters of
 * one would replace the other's. The library scan and the export use the same answer.
 */
object TranslatedFolders {
    private const val MAX_SOURCE = 40

    data class Series<K>(
        val key: K,
        val title: String,
        val sourceName: String,
        /** The folder it had at the last scan. */
        val current: String? = null,
    )

    /** [series] in a stable order (oldest first); [local] are the folders that exist. */
    fun <K> assign(
        series: List<Series<K>>,
        local: Collection<String>,
        template: String,
    ): Map<K, String> {
        val existing = local.associateBy { it.lowercase() }
        val out = HashMap<K, String>()
        val taken = HashSet<String>()
        for (s in series) {
            val name = s.current?.let { existing[it.lowercase()] } ?: continue
            if (taken.add(name.lowercase())) out[s.key] = name
        }
        for (s in series) {
            if (s.key in out) continue
            val source = s.sourceName.take(MAX_SOURCE)
            val marks = sequenceOf("", " ($source)") + generateSequence(2) { it + 1 }.map { " ($source $it)" }
            for (mark in marks) {
                // Folders made before the template was changed (or before the app was installed again) are found too.
                val wanted = MihonNames.translatedDirName(s.title, template, mark)
                val old = MihonNames.translatedDirName(s.title, NameTemplate.DEFAULT, mark)
                val name = existing[wanted.lowercase()] ?: existing[old.lowercase()] ?: wanted
                if (taken.add(name.lowercase())) {
                    out[s.key] = name
                    break
                }
            }
        }
        return out
    }
}

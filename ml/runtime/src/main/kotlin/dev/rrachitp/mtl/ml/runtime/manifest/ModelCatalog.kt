package dev.rrachitp.mtl.ml.runtime.manifest

import dev.rrachitp.mtl.core.logging.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * The active model list: the bundled manifest, optionally overridden by a custom file (ROADMAP M04: "overridable").
 * Read once and cached; [reload] picks up a new override file. Call from a background thread (it reads files).
 */
class ModelCatalog(
    private val bundled: () -> String,
    /** The override file's location (it may not exist). Resolved lazily: finding it touches the disk. */
    private val overrideFile: () -> File?,
    private val repoRaw: String,
) {
    private val mutex = Mutex()

    @Volatile private var cached: ModelManifest? = null

    suspend fun manifest(): ModelManifest = cached ?: mutex.withLock { cached ?: load().also { cached = it } }

    suspend fun reload(): ModelManifest = mutex.withLock { load().also { cached = it } }

    suspend fun find(id: String): ModelSpec? = manifest().find(id)

    private fun load(): ModelManifest {
        val base = ModelManifestParser.parse(bundled(), repoRaw)
        val file = overrideFile()
        if (file == null || !file.isFile) return ModelManifest(base, ManifestSource.Bundled)
        if (file.length() > MAX_OVERRIDE_BYTES) return ModelManifest(base, ManifestSource.OverrideRejected("file is larger than 256 KB"))
        return try {
            val extra = ModelManifestParser.parse(file.readText(), repoRaw)
            ModelManifestParser.merge(base, extra).also { Log.i(TAG, "custom model list in use: ${it.source}") }
        } catch (e: ManifestException) {
            Log.w(TAG, "custom model list ignored: ${e.message}")
            ModelManifest(base, ManifestSource.OverrideRejected(e.message ?: "invalid"))
        }
    }

    private companion object {
        const val TAG = "Models"
        const val MAX_OVERRIDE_BYTES = 256L * 1024
    }
}

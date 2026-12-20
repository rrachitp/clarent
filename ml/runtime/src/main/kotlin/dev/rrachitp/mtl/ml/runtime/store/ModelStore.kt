package dev.rrachitp.mtl.ml.runtime.store

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A model file that passed its SHA-256 check and was installed. */
data class InstalledModel(
    val id: String,
    val version: String,
    val sha256: String,
    val sizeBytes: Long,
    val file: File,
    val installedAtMs: Long,
)

/** Bytes used on disk by models. */
data class ModelDiskUsage(
    val installedBytes: Long,
    val partialBytes: Long,
    val perModel: Map<String, Long>,
)

/**
 * Model files on disk (no-backup storage: models are re-downloadable and never leave the phone).
 *
 * ```
 * <root>/<id>/<version>/model.<format>   the model
 * <root>/<id>/installed.json             written last; a model counts as installed only if this file names it
 * <root>/.partial/<id>-<version>.part    a download in progress (+ .json with what it is for, for resuming)
 * ```
 *
 * Install is atomic: the verified download is moved into place with one rename, then installed.json is replaced
 * with one rename. A crash in between leaves an unreferenced version folder, which [recover] removes.
 */
class ModelStore(
    val root: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val partialDir get() = File(root, PARTIAL)
    private val lock = Any()

    fun installed(id: String): InstalledModel? = synchronized(lock) { readInstalled(id) }

    fun installedAll(): List<InstalledModel> = synchronized(lock) {
        root.listFiles()?.filter { it.isDirectory && it.name != PARTIAL }?.mapNotNull { readInstalled(it.name) }.orEmpty().sortedBy { it.id }
    }

    /** True if [spec] (same version and checksum) is installed. */
    fun isCurrent(spec: ModelSpec): Boolean = installed(spec.id)?.let { it.version == spec.version && it.sha256 == spec.sha256 } == true

    fun partialFile(spec: ModelSpec): File = File(partialDir, "${spec.id}-${spec.version}.part")

    /** What the partial file belongs to, so a resume never mixes bytes of two different files. */
    fun partialInfo(spec: ModelSpec): PartialInfo? {
        val f = File(partialDir, "${spec.id}-${spec.version}.json")
        if (!f.isFile) return null
        return try {
            json.decodeFromString(PartialInfo.serializer(), f.readText())
        } catch (_: Exception) {
            null
        }
    }

    fun writePartialInfo(
        spec: ModelSpec,
        info: PartialInfo,
    ) {
        partialDir.mkdirs()
        writeAtomically(File(partialDir, "${spec.id}-${spec.version}.json"), json.encodeToString(PartialInfo.serializer(), info))
    }

    fun deletePartial(spec: ModelSpec) {
        partialFile(spec).delete()
        File(partialDir, "${spec.id}-${spec.version}.json").delete()
    }

    /**
     * Moves a verified download into place and records it. The caller has checked size and SHA-256 of [verified]
     * (ModelDownloader does). Older versions of the model are removed afterwards.
     */
    fun install(
        spec: ModelSpec,
        verified: File,
    ): InstalledModel = synchronized(lock) {
        require(verified.length() == spec.sizeBytes) { "size ${verified.length()} != ${spec.sizeBytes}" }
        val modelDir = File(root, spec.id)
        val versionDir = File(modelDir, spec.version)
        if (!versionDir.isDirectory && !versionDir.mkdirs()) throw IOException("cannot create ${versionDir.name}")
        val target = File(versionDir, spec.fileName)
        move(verified, target)
        val record = InstalledRecord(spec.version, spec.sha256, spec.sizeBytes, spec.fileName, clock())
        writeAtomically(File(modelDir, INSTALLED), json.encodeToString(InstalledRecord.serializer(), record))
        File(partialDir, "${spec.id}-${spec.version}.json").delete()
        modelDir.listFiles()?.filter { it.isDirectory && it.name != spec.version }?.forEach { it.deleteRecursively() }
        Log.i(TAG, "installed ${spec.id} v${spec.version} (${spec.sizeBytes} bytes)")
        InstalledModel(spec.id, spec.version, spec.sha256, spec.sizeBytes, target, record.installedAtMs)
    }

    /** Removes a model: installed.json goes first, so a crash mid-delete never leaves a half model "installed". */
    fun delete(id: String): Boolean = synchronized(lock) {
        val modelDir = File(root, id)
        if (!modelDir.exists()) return false
        File(modelDir, INSTALLED).delete()
        val ok = modelDir.deleteRecursively()
        partialDir.listFiles()?.filter { it.name.startsWith("$id-") }?.forEach { it.delete() }
        Log.i(TAG, "deleted $id")
        ok
    }

    /** Removes leftovers of interrupted installs: version folders that installed.json does not name, temp files. */
    fun recover(): Int = synchronized(lock) {
        var removed = 0
        root.listFiles()?.filter { it.isDirectory && it.name != PARTIAL }?.forEach { modelDir ->
            val current = readRecord(modelDir.name)?.version
            modelDir.listFiles()?.forEach { f ->
                val stale = (f.isDirectory && f.name != current) || f.name.endsWith(TMP)
                if (stale && f.deleteRecursively()) removed++
            }
            if (modelDir.listFiles().isNullOrEmpty() && modelDir.delete()) removed++
        }
        partialDir.listFiles()?.filter { it.name.endsWith(TMP) }?.forEach { if (it.delete()) removed++ }
        if (removed > 0) Log.i(TAG, "recovered: removed $removed leftover file(s)")
        removed
    }

    fun usage(): ModelDiskUsage = synchronized(lock) {
        val per = installedAll().associate { it.id to it.file.length() }
        val partial = partialDir.listFiles()?.sumOf { it.length() } ?: 0L
        ModelDiskUsage(per.values.sum(), partial, per)
    }

    private fun readInstalled(id: String): InstalledModel? {
        val record = readRecord(id) ?: return null
        val file = File(File(File(root, id), record.version), record.fileName)
        // A file that vanished or changed size is not installed (the store never trusts a stale record).
        if (!file.isFile || file.length() != record.sizeBytes) return null
        return InstalledModel(id, record.version, record.sha256, record.sizeBytes, file, record.installedAtMs)
    }

    private fun readRecord(id: String): InstalledRecord? {
        val f = File(File(root, id), INSTALLED)
        if (!f.isFile) return null
        return try {
            json.decodeFromString(InstalledRecord.serializer(), f.readText())
        } catch (e: Exception) {
            Log.w(TAG, "unreadable installed record for $id", e)
            null
        }
    }

    private fun move(
        from: File,
        to: File,
    ) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            // Same folder tree, so this only happens on unusual file systems: rename is still a single step there.
            if (!from.renameTo(to)) throw IOException("cannot move the download into place")
        }
    }

    private fun writeAtomically(
        target: File,
        text: String,
    ) {
        val tmp = File(target.parentFile, target.name + TMP)
        tmp.writeText(text)
        move(tmp, target)
    }

    @Serializable
    private data class InstalledRecord(
        val version: String,
        val sha256: String,
        val sizeBytes: Long,
        val fileName: String,
        val installedAtMs: Long,
    )

    /** Describes a partial download: resumed only if URL, version and checksum still match. */
    @Serializable
    data class PartialInfo(
        val url: String,
        val sha256: String,
        val sizeBytes: Long,
        val etag: String? = null,
        val lastModified: String? = null,
    )

    companion object {
        const val PARTIAL = ".partial"
        const val INSTALLED = "installed.json"
        const val TMP = ".tmp"
        private const val TAG = "Models"
    }
}

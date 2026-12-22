package dev.rrachitp.mtl.ml.runtime.manifest

import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI

/** What a model is used for (the pipeline stage that loads it). */
enum class ModelPurpose(
    val wire: String,
) {
    SELFTEST("selftest"),
    DETECTION("detection"),
    OCR("ocr"),
    INPAINTING("inpainting"),
    TRANSLATION("translation"),
    ;

    companion object {
        fun fromWire(value: String): ModelPurpose? = entries.firstOrNull { it.wire == value }
    }
}

/**
 * One downloadable model, as listed in the model manifest (ROADMAP M04): where to get it, how big it is, its SHA-256
 * (checked before anything uses the file), its licence, and how much memory the phone needs.
 */
data class ModelSpec(
    val id: String,
    val name: String,
    val purpose: ModelPurpose,
    val version: String,
    val format: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    val licence: String,
    val licenceUrl: String?,
    /** The phone's total RAM must be at least this (MiB). */
    val minRamMb: Int,
    /** Memory the loaded model needs on top of the app (MiB, estimated from the weights and runtime arenas). */
    val memoryMb: Int,
    val source: String?,
    /** Measured to be faster on the plain CPU provider than on XNNPACK: automatic choice then skips XNNPACK. */
    val fasterOnCpu: Boolean = false,
    /** Processor threads that were measured to be fastest for this model; null: the runtime's usual number. */
    val threads: Int? = null,
    /** Language models: where the file can run, first choice first. */
    val backends: List<Accelerator> = emptyList(),
) {
    val fileName: String get() = "model.$format"
}

/** Where the active model list came from. */
sealed interface ManifestSource {
    /** The list built into the app (ml/runtime/src/main/assets/models/manifest.json). */
    data object Bundled : ManifestSource

    /** A custom list in the app's external files folder (models/manifest.json) replaced or added entries. */
    data class Override(
        val replaced: Int,
        val added: Int,
    ) : ManifestSource

    /** A custom list exists but was refused, so the built-in list is used. */
    data class OverrideRejected(
        val reason: String,
    ) : ManifestSource
}

data class ModelManifest(
    val models: List<ModelSpec>,
    val source: ManifestSource = ManifestSource.Bundled,
) {
    fun find(id: String): ModelSpec? = models.firstOrNull { it.id == id }
}

class ManifestException(
    message: String,
) : IllegalArgumentException(message)

/**
 * Reads and validates a model manifest. A manifest is trusted data from the repo, but an override file can be
 * written by anyone with adb, so every entry is checked: HTTPS URL, real SHA-256, sane size, unique ids, a known
 * purpose and format. `{repoRaw}` in a URL is replaced with the repo's raw-file base, so the manifest never spells
 * out the repo name (brand.properties stays the single place for it).
 */
object ModelManifestParser {
    const val SCHEMA = 1
    const val REPO_RAW = "{repoRaw}"

    /** Biggest model accepted (on-device language models are 0.5 to 4 GB). */
    const val MAX_SIZE_BYTES = 8L * 1024 * 1024 * 1024

    const val LITERTLM = "litertlm"

    private val FORMATS = setOf("onnx", "ort", LITERTLM, "tflite")

    /** GPU, then NPU, then CPU (ROADMAP M08). A file lists the NPU only if it was compiled for one. */
    private val BACKENDS = linkedMapOf("gpu" to Accelerator.GPU, "npu" to Accelerator.NPU, "cpu" to Accelerator.CPU)
    private val ID = Regex("[a-z0-9][a-z0-9._-]{1,63}")
    private val VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,31}")
    private val SHA256 = Regex("[0-9a-f]{64}")
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(
        text: String,
        repoRaw: String,
    ): List<ModelSpec> {
        val file =
            try {
                json.decodeFromString(ManifestFile.serializer(), text)
            } catch (e: IllegalArgumentException) {
                throw ManifestException("not a valid model list: ${e.message?.lineSequence()?.firstOrNull()}")
            }
        if (file.schema != SCHEMA) throw ManifestException("unsupported schema ${file.schema} (this app reads $SCHEMA)")
        val seen = mutableSetOf<String>()
        return file.models.map { e ->
            val spec = validate(e, repoRaw)
            if (!seen.add(spec.id)) throw ManifestException("duplicate model id ${spec.id}")
            spec
        }
    }

    /** The bundled list with entries of [override] replacing (same id) or added to it. */
    fun merge(
        bundled: List<ModelSpec>,
        override: List<ModelSpec>,
    ): ModelManifest {
        val byId = LinkedHashMap<String, ModelSpec>()
        bundled.forEach { byId[it.id] = it }
        var replaced = 0
        override.forEach { if (byId.put(it.id, it) != null) replaced++ }
        return ModelManifest(byId.values.toList(), ManifestSource.Override(replaced, override.size - replaced))
    }

    private fun validate(
        e: ManifestEntry,
        repoRaw: String,
    ): ModelSpec {
        fun bad(why: String): Nothing = throw ManifestException("model ${e.id.take(64)}: $why")
        if (!ID.matches(e.id)) bad("id must be lowercase letters, digits, '.', '_' or '-' (2-64 characters)")
        if (e.name.isBlank() || e.name.length > 80) bad("name must be 1-80 characters")
        val purpose = ModelPurpose.fromWire(e.purpose) ?: bad("unknown purpose '${e.purpose}'")
        if (!VERSION.matches(e.version)) bad("bad version '${e.version}'")
        if (e.format !in FORMATS) bad("unknown format '${e.format}'")
        val url = e.url.replace(REPO_RAW, repoRaw.trimEnd('/'))
        val uri =
            try {
                URI(url)
            } catch (_: Exception) {
                bad("bad URL")
            }
        if (uri.scheme != "https" || uri.host.isNullOrBlank()) bad("URL must be https://")
        if (e.sizeBytes !in 1..MAX_SIZE_BYTES) bad("size must be 1 byte to 8 GiB")
        val sha = e.sha256.lowercase()
        if (!SHA256.matches(sha)) bad("sha256 must be 64 hex characters")
        if (e.licence.isBlank()) bad("licence missing")
        if (e.minRamMb !in 256..65_536) bad("minRamMb out of range")
        if (e.memoryMb !in 1..32_768) bad("memoryMb out of range")
        if (e.threads != null && e.threads !in 1..16) bad("threads out of range")
        val licenceUrl = e.licenceUrl?.replace(REPO_RAW, repoRaw.trimEnd('/'))
        if (licenceUrl != null && !licenceUrl.startsWith("https://")) bad("licenceUrl must be https://")
        val unknown = e.backends.filter { it !in BACKENDS }
        if (unknown.isNotEmpty()) bad("unknown backend '${unknown.first().take(20)}'")
        if (e.backends.isNotEmpty() && e.format != LITERTLM) bad("backends are for $LITERTLM models")
        val backends = BACKENDS.filterKeys { it in e.backends.ifEmpty { listOf("gpu", "cpu") } }.values.toList()
        return ModelSpec(
            id = e.id,
            name = e.name.trim(),
            purpose = purpose,
            version = e.version,
            format = e.format,
            url = url,
            sizeBytes = e.sizeBytes,
            sha256 = sha,
            licence = e.licence.trim(),
            licenceUrl = licenceUrl,
            minRamMb = e.minRamMb,
            memoryMb = e.memoryMb,
            source = e.source?.trim()?.takeIf { it.isNotEmpty() },
            fasterOnCpu = e.fasterOnCpu,
            threads = e.threads,
            backends = if (e.format == LITERTLM) backends else emptyList(),
        )
    }

    @Serializable
    private data class ManifestFile(
        val schema: Int,
        val models: List<ManifestEntry>,
    )

    @Serializable
    private data class ManifestEntry(
        val id: String,
        val name: String,
        val purpose: String,
        val version: String,
        val format: String,
        val url: String,
        @SerialName("sizeBytes") val sizeBytes: Long,
        val sha256: String,
        val licence: String,
        val licenceUrl: String? = null,
        val minRamMb: Int,
        val memoryMb: Int,
        val source: String? = null,
        val fasterOnCpu: Boolean = false,
        val threads: Int? = null,
        val backends: List<String> = emptyList(),
    )
}

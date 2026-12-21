package dev.rrachitp.mtl.translate.gemini

import kotlinx.serialization.Serializable

/** One model from Google's live list. */
@Serializable
data class GeminiModel(
    /** Without the "models/" prefix. */
    val id: String,
    val name: String,
    val inputLimit: Int = 0,
    val methods: List<String> = emptyList(),
) {
    enum class Group {
        /** Google points these names at its newest model of a kind, so they are never retired. */
        LATEST,
        STABLE,
        PREVIEW,
    }

    val group: Group
        get() = when {
            id.endsWith("-latest") -> Group.LATEST
            PREVIEW.containsMatchIn(id) -> Group.PREVIEW
            else -> Group.STABLE
        }
}

private val PREVIEW = Regex("(^|-)(preview|exp|experimental)(-|$)")

/** Rules for the model picker. No model id is written down anywhere: names come from the live list (DESIGN.md §4.4). */
object GeminiModels {
    /** Words in the ids of models that make or listen to something other than text, or act as agents. The list has no field for it. */
    private val NOT_TEXT =
        setOf("image", "tts", "audio", "live", "embedding", "robotics", "transcribe", "omni", "banana", "video", "veo", "imagen", "computer", "aqa", "translate", "customtools", "decision", "research")

    /** Text-generation models, grouped (latest, stable, preview) and newest first within a group. */
    fun usable(all: List<GeminiModel>): List<GeminiModel> = all
        .filter { m -> m.id.startsWith("gemini-") && m.methods.any { it == "generateContent" || it.contains("interaction", ignoreCase = true) } && m.id.split('-').none { it in NOT_TEXT } }
        .distinctBy { it.id }
        .sortedWith(compareBy<GeminiModel> { it.group }.thenByDescending { version(it.id) }.thenBy { it.id })

    /**
     * The model used until the user picks one: Google's "latest Flash" name (quick, and on the free tier), else the newest
     * stable Flash, else the first stable model. Newer families no longer carry the word Flash, which is why the moving
     * name comes first.
     */
    fun default(usable: List<GeminiModel>): GeminiModel? {
        fun flash(g: GeminiModel.Group) = usable.firstOrNull { it.group == g && "flash" in it.id.split('-') && "lite" !in it.id.split('-') }
        return flash(GeminiModel.Group.LATEST) ?: flash(GeminiModel.Group.STABLE) ?: usable.firstOrNull { it.group == GeminiModel.Group.STABLE } ?: usable.firstOrNull()
    }

    private fun version(id: String): Double = id
        .split('-')
        .firstNotNullOfOrNull { it.toDoubleOrNull() } ?: 0.0
}

package dev.rrachitp.mtl.translate.gemini

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** M07.models: which of Google's models the picker offers. Ids as listed in the API reference on 2026-12-21. */
class GeminiModelsTest {
    private fun m(
        id: String,
        vararg methods: String = arrayOf("generateContent", "countTokens"),
    ) = GeminiModel(id, id, 1_000_000, methods.toList())

    private val live =
        listOf(
            "gemini-2.5-flash", "gemini-2.5-flash-image", "gemini-3-flash-preview", "gemini-3-pro-image", "gemini-3.1-flash-lite", "gemini-3.1-flash-tts-preview", "gemini-3.1-pro-preview",
            "gemini-3.1-pro-preview-customtools", "gemini-3.5-flash-lite", "gemini-3.5-transcribe", "gemini-3.8-flash", "gemini-3.8-flash-lite-tts", "gemini-3.8-live", "gemini-4-carbon", "gemini-4-neon",
            "gemini-flash-latest", "gemini-flash-lite-latest", "gemini-helium", "gemini-nano-banana-3", "gemini-robotics-er-1.6-preview", "gemini-transcribe-1", "gemini-pro-latest", "gemma-4-31b-it", "lyria-3-pro-preview",
        ).map { m(it) } + m("gemini-embedding-001", "embedContent")

    @Test
    fun onlyTextModelsAreOfferedGroupedNewestFirst() {
        val u = GeminiModels.usable(live)
        assertThat(u.filter { it.group == GeminiModel.Group.LATEST }.map { it.id }).containsExactly("gemini-flash-latest", "gemini-flash-lite-latest", "gemini-pro-latest")
        assertThat(u.filter { it.group == GeminiModel.Group.STABLE }.map { it.id })
            .containsExactly("gemini-4-carbon", "gemini-4-neon", "gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-2.5-flash", "gemini-helium")
            .inOrder()
        assertThat(u.filter { it.group == GeminiModel.Group.PREVIEW }.map { it.id }).containsExactly("gemini-3.1-pro-preview", "gemini-3-flash-preview").inOrder()
        assertThat(u.map { it.group }).isInOrder()
    }

    @Test
    fun theDefaultIsTheLatestFlashThenTheNewestStableFlashThenAnything() {
        val u = GeminiModels.usable(live)
        assertThat(GeminiModels.default(u)?.id).isEqualTo("gemini-flash-latest")
        assertThat(GeminiModels.default(u.filter { it.group != GeminiModel.Group.LATEST })?.id).isEqualTo("gemini-3.8-flash")
        assertThat(GeminiModels.default(u.filter { "flash" !in it.id })?.id).isEqualTo("gemini-4-carbon")
        assertThat(GeminiModels.default(u.filter { it.group == GeminiModel.Group.PREVIEW })?.id).isEqualTo("gemini-3.1-pro-preview")
        assertThat(GeminiModels.default(emptyList())).isNull()
    }
}

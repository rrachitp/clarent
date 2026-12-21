package dev.rrachitp.mtl.feature.translation

import androidx.compose.runtime.Composable
import dev.rrachitp.mtl.core.data.TokenCount
import dev.rrachitp.mtl.core.data.TokenUse
import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.TokenUsage
import dev.rrachitp.mtl.translate.gemini.CheckOutcome
import dev.rrachitp.mtl.translate.gemini.GeminiCheck
import dev.rrachitp.mtl.translate.gemini.GeminiKey
import dev.rrachitp.mtl.translate.gemini.GeminiModel
import dev.rrachitp.mtl.translate.gemini.GeminiState
import dev.rrachitp.mtl.translate.gemini.KeyRest
import java.time.Instant

/** Fixed states for previews, Robolectric and screenshot tests. The model names are made up. */
object TranslationSamples {
    val models =
        listOf(
            GeminiModel("gemini-flash-latest", "Gemini Flash Latest"),
            GeminiModel("gemini-9-flash", "Gemini 9 Flash"),
            GeminiModel("gemini-9-flash-lite", "Gemini 9 Flash-Lite"),
            GeminiModel("gemini-10-pro-preview", "Gemini 10 Pro Preview"),
        )

    fun noKey() = TranslationUiState(loading = false)

    fun badKey() = noKey().copy(keyFailure = ProviderFailure(ProviderFailure.Reason.BAD_KEY))

    fun ready() = TranslationUiState(
        loading = false,
        gemini = GeminiState(listOf(GeminiKey("a", "x4Qz", lastUsed = true)), models = models),
        use = TokenUse(TokenCount(3, 2_140, 610), TokenCount(128, 184_200, 41_950)),
        check = CheckOutcome.Works(GeminiCheck.SAMPLE, "Good morning, Senpai! Lovely weather again today, isn't it?", "gemini-9-flash", 1_840, TokenUsage(742, 96, 1)),
    )

    /** The first key is out of credit and a backup took over. */
    fun severalKeys(): TranslationUiState {
        val until = Instant.parse("2026-12-22T08:00:00Z")
        val keys =
            listOf(
                GeminiKey("a", "x4Qz", KeyRest(ProviderFailure.Reason.PAYMENT_NEEDED, until)),
                GeminiKey("b", "77Lm", KeyRest(ProviderFailure.Reason.QUOTA_USED_UP, until)),
                GeminiKey("c", "p0Rt", lastUsed = true),
            )
        return ready().let { it.copy(gemini = it.gemini.copy(keys = keys)) }
    }

    fun modelGone() = ready().copy(gemini = GeminiState(listOf(GeminiKey("a", "x4Qz")), models = models, chosen = "gemini-8-flash", chosenGone = true), check = null, honorifics = HonorificPolicy.ADAPT)

    fun offline() = ready().copy(offline = true, check = CheckOutcome.Fails(ProviderFailure(ProviderFailure.Reason.OFFLINE)))
}

/** The picker without its dialog window, for screenshot tests. */
@Composable
fun ModelPickerPreview(state: TranslationUiState) = ModelChoices(state, onEvent = {})

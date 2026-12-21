package dev.rrachitp.mtl.translate.ondevice

import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.translate.BubbleRef
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.SAMPLE_LINE
import dev.rrachitp.mtl.translate.SourceBubble
import dev.rrachitp.mtl.translate.SourcePage
import dev.rrachitp.mtl.translate.TranslationContext
import dev.rrachitp.mtl.translate.TranslationProvider
import dev.rrachitp.mtl.translate.TranslationRequest
import dev.rrachitp.mtl.translate.TranslationResult
import dev.rrachitp.mtl.translate.TranslationTask

sealed interface DeviceCheckOutcome {
    data class Works(
        val source: String,
        val english: String,
        val model: String,
        val backend: Accelerator,
        val loadMs: Long,
        val tokensPerSecond: Double,
        /** The GPU was tried and did not work. */
        val fellBack: Boolean,
    ) : DeviceCheckOutcome

    data class Fails(
        val failure: ProviderFailure,
    ) : DeviceCheckOutcome
}

/** "Test" for the on-device model: one line through the same prompt and checks as a chapter, then the memory is given back. */
class OnDeviceCheck(
    private val provider: TranslationProvider,
    private val model: OnDeviceModel,
    private val settings: OnDeviceSettings,
) {
    suspend fun run(honorifics: HonorificPolicy): DeviceCheckOutcome {
        // An update of the phone may have fixed its GPU driver: a test gives every backend a new chance.
        settings.forgetFailures()
        try {
            val page = SourcePage("check", listOf(SourceBubble(0, SAMPLE_LINE, maxChars = 60)))
            val context = TranslationContext(TextLanguage.JAPANESE, honorifics = honorifics)
            return when (val r = provider.translate(TranslationRequest(listOf(page), context, TranslationTask.QUICK))) {
                is TranslationResult.Failed -> DeviceCheckOutcome.Fails(r.failure)

                is TranslationResult.Success -> {
                    val run = checkNotNull(model.lastRun.value)
                    DeviceCheckOutcome.Works(
                        source = SAMPLE_LINE,
                        english = r.translation.texts.getValue(BubbleRef("check", 0)),
                        model = run.modelName,
                        backend = run.loaded.backend,
                        loadMs = run.loaded.loadMs,
                        tokensPerSecond = run.answer.tokensPerSecond,
                        fellBack = run.loaded.fallbacks.isNotEmpty(),
                    )
                }
            }
        } finally {
            provider.release()
        }
    }
}

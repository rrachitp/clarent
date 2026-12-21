package dev.rrachitp.mtl.translate

import dev.rrachitp.mtl.core.model.TranslationRoute

/** Turns the user's route into the order in which the engines are asked (ROADMAP M08). */
class TranslationRouter(
    private val gemini: TranslationProvider,
    private val device: TranslationProvider,
    private val route: suspend () -> TranslationRoute,
    /** Offline mode is off and the phone has a working connection. */
    private val online: suspend () -> Boolean,
) {
    suspend fun order(request: TranslationRequest): List<TranslationProvider> {
        val phoneFirst =
            when (route()) {
                TranslationRoute.DEVICE_ONLY -> return listOf(device)
                TranslationRoute.DEVICE_FIRST -> true
                TranslationRoute.GEMINI_FIRST -> !online()
                TranslationRoute.AUTOMATIC -> request.task == TranslationTask.QUICK || !online()
            }
        // Gemini stays in the list without a connection: its answer says why, and the connection may be back by then.
        return if (phoneFirst) listOf(device, gemini) else listOf(gemini, device)
    }
}

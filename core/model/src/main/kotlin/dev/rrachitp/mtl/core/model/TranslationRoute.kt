package dev.rrachitp.mtl.core.model

/** Which engine translates what (Settings > Translation, ROADMAP M08). Every route but [DEVICE_ONLY] falls back to the other engine. */
enum class TranslationRoute {
    /** Short tasks on the phone, pages with Gemini while there is a connection. */
    AUTOMATIC,

    GEMINI_FIRST,
    DEVICE_FIRST,

    /** No text leaves the phone. */
    DEVICE_ONLY,
    ;

    companion object {
        fun of(name: String?): TranslationRoute = entries.firstOrNull { it.name == name } ?: AUTOMATIC
    }
}

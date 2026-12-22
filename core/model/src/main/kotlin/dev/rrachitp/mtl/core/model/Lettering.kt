package dev.rrachitp.mtl.core.model

/** The fonts for the translation (Settings > Pipeline). All bundled ones are under the SIL Open Font License. */
enum class LetteringFont {
    COMIC_NEUE,
    COMIC_RELIEF,
    BALSAMIQ,
    PATRICK_HAND,

    /** A font file the user picked; [COMIC_NEUE] is used while there is none. */
    OWN,
}

enum class LetteringSize(
    /** Factor on the usual size of comic lettering. A text still never gets larger than its bubble allows. */
    val scale: Float,
) {
    SMALL(0.85f),
    NORMAL(1f),
    LARGE(1.2f),
}

/** What happens to sound effects drawn into the artwork. Captions outside bubbles are always translated. */
enum class SoundEffectMode {
    /** The original stays and a small translation is written beside it. */
    NOTE,

    /** The original is removed and the translation takes its place. */
    TRANSLATE,

    /** They stay as they are and are not translated. */
    KEEP,
}

data class LetteringSettings(
    val font: LetteringFont = LetteringFont.COMIC_NEUE,
    val size: LetteringSize = LetteringSize.NORMAL,
    /** Comics are usually lettered in capitals. */
    val capitals: Boolean = true,
    val soundEffects: SoundEffectMode = SoundEffectMode.NOTE,
)

/** How a series' translations are named in Mihon's `local/` folder: "{title} [EN]" (Settings > Pipeline). */
object NameTemplate {
    const val TITLE = "{title}"
    const val DEFAULT = "$TITLE [EN]"
    const val MAX_LENGTH = 60

    /**
     * Usable if it holds the title once and something else that a folder name can show: with the title alone, translations could
     * end up in a folder the user made for the original.
     */
    fun isValid(template: String): Boolean {
        if (template.length > MAX_LENGTH || template.split(TITLE).size != 2) return false
        val rest = template.replace(TITLE, "")
        return rest.any { it.isLetterOrDigit() } && rest.none { it.code < 0x20 || it in "\"*/:<>?\\|{}" } && !template.trim().startsWith('.')
    }

    /** [template], or [DEFAULT] if it can't be used. */
    fun usable(template: String?): String = template?.trim()?.takeIf(::isValid) ?: DEFAULT

    fun apply(
        template: String,
        title: String,
    ): String = usable(template).replace(TITLE, title)
}

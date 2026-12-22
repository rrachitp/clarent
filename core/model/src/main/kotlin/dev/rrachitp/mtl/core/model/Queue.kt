package dev.rrachitp.mtl.core.model

/** Where a chapter's translation stands (ROADMAP M11). Stored by name. */
enum class JobState {
    /** Its turn has not come, or it waits for something ([QueueJob.problem], [QueueBlock]). */
    QUEUED,
    RUNNING,
    FAILED,
    DONE,

    /** Cancelled, or cleared from the list. Auto-translate leaves such a chapter alone. */
    DISMISSED,
}

/** What the user asked for is done before what auto-translate found. */
enum class JobOrigin { USER, AUTO }

/** The three passes over a chapter's pages, then the archive. One model family is in memory at a time. */
enum class JobStage {
    READ,
    TRANSLATE,
    FINISH,
    SAVE,
}

/** Why a job failed, or what it waits for. */
enum class JobProblem(
    /** The job tries again by itself. */
    val waits: Boolean = false,
) {
    NO_CONNECTION(waits = true),

    /** Rate limit, daily limit, busy service. */
    SERVICE_BUSY(waits = true),
    NOT_ENOUGH_MEMORY(waits = true),

    /** The detector or the text recognition model is not installed. */
    MODELS_MISSING,

    /** Neither a Gemini key nor an on-device model that works. */
    NO_TRANSLATOR,

    /** Google refused the key, or it has no credit left. */
    KEY_REFUSED,
    TRANSLATION_FAILED,
    NO_WRITE_ACCESS,
    STORAGE_FULL,
    FOLDER_LOST,

    /** Writing into the local folder failed for another reason. */
    NOT_SAVED,

    /** The original was deleted, or a page of it can't be read. */
    CHAPTER_UNREADABLE,

    /** Android ended the app several times at the same place. */
    APP_KILLED,
    INTERNAL,
    ;

    companion object {
        fun of(name: String?): JobProblem? = name?.let { n -> entries.firstOrNull { it.name == n } ?: INTERNAL }
    }
}

/** One chapter in the queue. */
data class QueueJob(
    val id: Long,
    val chapterId: Long,
    val seriesId: Long,
    val seriesTitle: String,
    val chapterTitle: String,
    val state: JobState,
    val origin: JobOrigin = JobOrigin.USER,
    val stage: JobStage? = null,
    /** Pages finished in [stage]. */
    val pagesDone: Int = 0,
    val pagesTotal: Int = 0,
    val problem: JobProblem? = null,
    val detail: String? = null,
    /** When a waiting job is tried again; 0 if there is no such time. */
    val notBefore: Long = 0,
    /** Pages that kept their original text. */
    val pagesKept: Int = 0,
    val updatedAt: Long = 0,
) {
    val isActive: Boolean get() = state == JobState.QUEUED || state == JobState.RUNNING

    /** 0..1 over all three passes, or null before the first page. */
    val progress: Float?
        get() {
            val s = stage ?: return null
            if (pagesTotal <= 0) return null
            if (s == JobStage.SAVE) return 1f
            return ((s.ordinal * pagesTotal + pagesDone).toFloat() / (JobStage.SAVE.ordinal * pagesTotal)).coerceIn(0f, 1f)
        }
}

/** Why nothing in the queue is worked on right now, although something could be. */
enum class QueueBlock {
    /** The phone is hot; it goes on by itself when it has cooled down. */
    HOT,
    BATTERY_LOW,

    /** "Only while charging" is on. */
    NOT_CHARGING,

    /** "Only on Wi-Fi" is on, and the translation needs the internet. */
    NOT_ON_WIFI,
}

/** The state of the phone that decides whether to work. */
data class DeviceState(
    val batteryPercent: Int = 100,
    val charging: Boolean = false,
    /** PowerManager's thermal status: 0 none, 1 light, 2 moderate, 3 severe and worse above. */
    val thermal: Int = 0,
    val unmetered: Boolean = true,
)

/** Settings > Background. */
data class BackgroundSettings(
    val autoTranslate: Boolean = false,
    /** When [autoTranslate] was switched on: only chapters downloaded later are taken. */
    val autoSince: Long = 0,
    val chargingOnly: Boolean = false,
    val wifiOnly: Boolean = false,
)

/** The one place that decides whether the queue may work (pure, unit-tested). */
object QueueRules {
    const val LOW_BATTERY = 15
    private const val SEVERE = 3
    private const val MODERATE = 2

    /** [wasHot]: a hot phone has to cool down well below the point where it was stopped, or it would stop and start all the time. */
    fun block(
        device: DeviceState,
        settings: BackgroundSettings,
        route: TranslationRoute,
        wasHot: Boolean = false,
    ): QueueBlock? = when {
        device.thermal >= (if (wasHot) MODERATE else SEVERE) -> QueueBlock.HOT
        settings.chargingOnly && !device.charging -> QueueBlock.NOT_CHARGING
        !device.charging && device.batteryPercent <= LOW_BATTERY -> QueueBlock.BATTERY_LOW
        settings.wifiOnly && route != TranslationRoute.DEVICE_ONLY && !device.unmetered -> QueueBlock.NOT_ON_WIFI
        else -> null
    }
}

/** Auto-translate for one series. */
enum class AutoTranslateChoice {
    /** As in Settings > Background. */
    DEFAULT,
    ON,
    OFF,
    ;

    companion object {
        fun of(name: String?): AutoTranslateChoice = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** Which chapters auto-translate takes (pure, unit-tested). */
object AutoTranslateRules {
    /** From when on new chapters of a series are taken, or null for never. */
    fun since(
        global: BackgroundSettings,
        choice: AutoTranslateChoice,
        choiceSince: Long,
    ): Long? = when (choice) {
        AutoTranslateChoice.ON -> choiceSince
        AutoTranslateChoice.OFF -> null
        AutoTranslateChoice.DEFAULT -> global.autoSince.takeIf { global.autoTranslate }
    }

    /**
     * New means both downloaded and first seen later. The file's time alone would take a library that was copied to a new phone, the
     * scan's time alone one whose folder was picked again.
     */
    fun isNew(
        since: Long,
        lastModified: Long,
        firstSeen: Long,
    ): Boolean = lastModified >= since && firstSeen >= since
}

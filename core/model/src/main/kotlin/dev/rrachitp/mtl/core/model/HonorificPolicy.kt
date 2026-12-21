package dev.rrachitp.mtl.core.model

/** What happens to -san, -senpai, shixiong and the like (Settings > Translation). */
enum class HonorificPolicy {
    KEEP,

    /** Natural English instead (Mr., a first name, tone). */
    ADAPT,
    ;

    companion object {
        fun of(name: String?): HonorificPolicy = entries.firstOrNull { it.name == name } ?: KEEP
    }
}

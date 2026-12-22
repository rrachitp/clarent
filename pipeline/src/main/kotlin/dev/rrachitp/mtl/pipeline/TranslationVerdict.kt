package dev.rrachitp.mtl.pipeline

import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.translate.Attempt
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import kotlin.time.Duration

/** What a request that no engine could answer means for the chapter (pure, unit-tested). */
internal sealed interface TranslationVerdict {
    /** This text can't be translated by the engines there are; other pages can. */
    data object Content : TranslationVerdict

    data class Stop(
        val problem: JobProblem,
        val detail: String,
        /** How long the service asked to be left alone. */
        val retryAfter: Duration? = null,
    ) : TranslationVerdict

    companion object {
        private val CONTENT = setOf(Reason.INVALID_OUTPUT, Reason.BLOCKED, Reason.BAD_REQUEST)
        private val BUSY = setOf(Reason.RATE_LIMITED, Reason.QUOTA_USED_UP, Reason.SERVER, Reason.TIMEOUT)
        private val CONNECTION = setOf(Reason.NETWORK, Reason.OFFLINE)
        private val KEY = setOf(Reason.BAD_KEY, Reason.KEY_UNREADABLE, Reason.PAYMENT_NEEDED, Reason.NOT_ALLOWED)
        private val NOTHING_SET_UP = setOf(Reason.NO_KEY, Reason.NO_DEVICE_MODEL)

        /**
         * One engine that answered, but not usefully, decides first: the page keeps its original instead of holding up the chapter.
         * Then what passes by itself, then what the user has to put right.
         */
        fun of(attempts: List<Attempt>): TranslationVerdict {
            val failures = attempts.mapNotNull { it.failure }
            val detail = attempts.joinToString("; ") { a -> "${a.providerId}: ${a.failure?.reason}${a.failure?.detail?.let { " ($it)" }.orEmpty()}" }

            fun any(reasons: Set<Reason>) = failures.any { it.reason in reasons }
            return when {
                any(CONTENT) -> Content
                any(BUSY) -> Stop(JobProblem.SERVICE_BUSY, detail, failures.filter { it.reason in BUSY }.mapNotNull { it.retryAfter }.minOrNull())
                any(CONNECTION) -> Stop(JobProblem.NO_CONNECTION, detail)
                any(setOf(Reason.NOT_ENOUGH_MEMORY)) -> Stop(JobProblem.NOT_ENOUGH_MEMORY, detail)
                any(KEY) -> Stop(JobProblem.KEY_REFUSED, detail)
                failures.isEmpty() || failures.all { it.reason in NOTHING_SET_UP } -> Stop(JobProblem.NO_TRANSLATOR, detail)
                else -> Stop(JobProblem.TRANSLATION_FAILED, detail)
            }
        }
    }
}

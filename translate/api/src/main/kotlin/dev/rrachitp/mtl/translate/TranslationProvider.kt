package dev.rrachitp.mtl.translate

import kotlin.time.Duration

/** Why a provider gave no translation. Never holds page text or keys, so it is safe to log and to show. */
data class ProviderFailure(
    val reason: Reason,
    /** When the service said to come back. */
    val retryAfter: Duration? = null,
    /** A short technical note (an HTTP status, an error code). */
    val detail: String? = null,
) {
    enum class Reason {
        OFFLINE,
        NO_KEY,

        /** A key is stored but this phone can no longer decrypt it. */
        KEY_UNREADABLE,
        BAD_KEY,

        /** The key is fine but not allowed to do this (restricted key or project). */
        NOT_ALLOWED,
        NO_MODEL,

        /** No on-device model is installed. */
        NO_DEVICE_MODEL,

        /** The phone has not enough memory for the on-device model, now or ever. */
        NOT_ENOUGH_MEMORY,

        /** The on-device model runs on no part of this phone. */
        MODEL_FAILED,

        /** The chosen model was retired or is not available to this key. */
        MODEL_GONE,
        RATE_LIMITED,
        QUOTA_USED_UP,
        PAYMENT_NEEDED,

        /** The service refused the content. */
        BLOCKED,
        BAD_REQUEST,
        NETWORK,
        TIMEOUT,
        SERVER,

        /** The answer was unusable, also after one repair request. */
        INVALID_OUTPUT,
        INTERNAL,
    }

    /** Worth trying the same request again shortly. */
    val transient: Boolean get() = reason == Reason.RATE_LIMITED || reason == Reason.NETWORK || reason == Reason.SERVER
}

sealed interface TranslationResult {
    val usage: TokenUsage

    data class Success(
        val translation: Translation,
        val model: String,
        override val usage: TokenUsage,
        /** The first answer was unusable and the repair request fixed it. */
        val repaired: Boolean = false,
    ) : TranslationResult

    data class Failed(
        val failure: ProviderFailure,
        override val usage: TokenUsage = TokenUsage(),
    ) : TranslationResult
}

/** Something that translates pages: Gemini, an on-device model, a fake in tests. Cancellable. */
interface TranslationProvider {
    val id: String

    /** True when the provider answers "rate limited" by itself without asking the service, so the chain need not pause it. */
    val managesPauses: Boolean get() = false

    /** How long one request may take; null = the chain's own limit. */
    val timeout: Duration? get() = null

    suspend fun translate(request: TranslationRequest): TranslationResult

    /** The job is over: give back what was kept for its next request (a loaded model). */
    suspend fun release() = Unit
}

/** The line behind every Test button. */
const val SAMPLE_LINE = "先輩、おはようございます！今日もいい天気ですね。"

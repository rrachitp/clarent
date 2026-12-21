package dev.rrachitp.mtl.translate

import dev.rrachitp.mtl.core.common.Clock
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/** One provider's part in a request. [failure] is null for the one that answered. */
data class Attempt(
    val providerId: String,
    val failure: ProviderFailure?,
    /** Not asked at all: it is still inside the pause it asked for. */
    val skipped: Boolean = false,
)

data class ChainResult(
    val success: TranslationResult.Success?,
    val attempts: List<Attempt>,
    val usage: TokenUsage,
) {
    val providerId: String? get() = attempts.lastOrNull()?.takeIf { success != null }?.providerId
}

/**
 * Asks the providers in the user's order until one translates the request (ROADMAP M07). Any failure moves on to the
 * next one: no network, a rate limit, a timeout, a retired model, an unusable answer. A provider that is rate limited
 * is left alone until its pause is over, so a long chapter doesn't knock on a closed door for every page.
 */
class ProviderChain(
    /** The providers for a request, first choice first (the user's route, [TranslationRouter]). */
    private val order: suspend (TranslationRequest) -> List<TranslationProvider>,
    private val timeout: Duration = 4.minutes,
    private val clock: Clock = Clock.System,
) {
    constructor(providers: List<TranslationProvider>, timeout: Duration = 4.minutes, clock: Clock = Clock.System) : this({ providers }, timeout, clock)

    private data class Pause(
        val until: Instant,
        val failure: ProviderFailure,
    )

    private val pauses = ConcurrentHashMap<String, Pause>()
    private val used: MutableSet<TranslationProvider> = ConcurrentHashMap.newKeySet()

    suspend fun translate(request: TranslationRequest): ChainResult {
        val attempts = ArrayList<Attempt>()
        var usage = TokenUsage()
        for (p in order(request)) {
            val pause = pauses[p.id]
            if (pause != null && clock.now() < pause.until) {
                attempts += Attempt(p.id, pause.failure, skipped = true)
                continue
            }
            pauses.remove(p.id)
            used += p
            val result = ask(p, request)
            usage += result.usage
            when (result) {
                is TranslationResult.Success -> {
                    attempts += Attempt(p.id, null)
                    return ChainResult(result, attempts, usage)
                }

                is TranslationResult.Failed -> {
                    val f = result.failure
                    Log.w(TAG, "${p.id} gave no translation (${f.reason}${f.detail?.let { ", $it" }.orEmpty()})")
                    attempts += Attempt(p.id, f)
                    if (!p.managesPauses && (f.reason == Reason.RATE_LIMITED || f.reason == Reason.QUOTA_USED_UP)) {
                        val wait = f.retryAfter ?: if (f.reason == Reason.QUOTA_USED_UP) QUOTA_PAUSE else RATE_PAUSE
                        pauses[p.id] = Pause(clock.now().plus(wait.toJavaDuration()), f)
                    }
                }
            }
        }
        return ChainResult(null, attempts, usage)
    }

    /** Call when a job is over, also after a cancellation: an on-device model gives its memory back (DESIGN.md §6). */
    suspend fun release() = withContext(NonCancellable) {
        used.toList().forEach { p ->
            used -= p
            try {
                p.release()
            } catch (e: Exception) {
                Log.w(TAG, "${p.id} could not be released (${e.javaClass.simpleName})")
            }
        }
    }

    private suspend fun ask(
        p: TranslationProvider,
        request: TranslationRequest,
    ): TranslationResult = try {
        withTimeoutOrNull(p.timeout ?: timeout) { p.translate(request) } ?: TranslationResult.Failed(ProviderFailure(Reason.TIMEOUT))
    } catch (e: CancellationException) {
        // The caller stopped the job: pass that on. A provider's own stray cancellation is only its failure.
        currentCoroutineContext().ensureActive()
        TranslationResult.Failed(ProviderFailure(Reason.INTERNAL, detail = e.javaClass.simpleName))
    } catch (e: Exception) {
        // Only the type: an exception message could quote the page or the request.
        TranslationResult.Failed(ProviderFailure(Reason.INTERNAL, detail = e.javaClass.simpleName))
    }

    private companion object {
        const val TAG = "Translate"
        val RATE_PAUSE = 60.seconds
        val QUOTA_PAUSE = 30.minutes
    }
}

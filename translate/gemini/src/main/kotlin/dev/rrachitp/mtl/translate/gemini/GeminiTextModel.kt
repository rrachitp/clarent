package dev.rrachitp.mtl.translate.gemini

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.translate.Generation
import dev.rrachitp.mtl.translate.ModelPrompt
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import dev.rrachitp.mtl.translate.TextModel
import dev.rrachitp.mtl.translate.TokenUsage
import kotlinx.coroutines.delay
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Gemini as a [TextModel]: the user's keys and model. A busy service is asked again (exponential backoff with jitter, or the
 * wait it names). When a key is out of credit, over its limit or refused, it rests and the next key takes over at once
 * (M07.fix.keys); only when no key is left does the provider chain hear of it.
 */
class GeminiTextModel(
    private val api: GeminiApi,
    private val account: DefaultGeminiAccount,
    private val record: suspend (TokenUsage) -> Unit,
    private val pause: suspend (Duration) -> Unit = { delay(it) },
    private val random: Random = Random.Default,
) : TextModel {
    override val id = ID

    /** Keys rest by themselves, so the chain must not lock Gemini out as a whole: a key added now has to work now. */
    override val managesPauses = true

    override suspend fun generate(prompt: ModelPrompt): Generation {
        val tried = LinkedHashSet<String>()
        var last: Generation.Failed? = null
        while (true) {
            val failure: ProviderFailure
            val keyId: String
            when (val r = account.ready(tried)) {
                is Ready.No -> return last ?: Generation.Failed(r.failure)

                is Ready.KeyFailed -> {
                    keyId = r.keyId
                    failure = r.failure
                    last = Generation.Failed(failure)
                }

                is Ready.Go ->
                    when (val g = ask(r, prompt)) {
                        is Generation.Text -> {
                            account.used(r.keyId)
                            return g
                        }

                        is Generation.Failed -> {
                            keyId = r.keyId
                            failure = g.failure
                            last = g
                            // A model can be missing for one project only, so that also goes on to the next key.
                            if (!failure.aboutKey && !(failure.reason == Reason.MODEL_GONE && r.others)) return g
                        }
                    }
            }
            if (failure.aboutKey) account.rest(keyId, failure)
            tried += keyId
            Log.i(TAG, "key $keyId: ${failure.reason}, trying the next key")
        }
    }

    private suspend fun ask(
        first: Ready.Go,
        prompt: ModelPrompt,
    ): Generation {
        var go = first
        var retries = 0
        var thinking: String? = "low"
        var switched = false
        while (true) {
            val failed =
                when (val r = api.interact(go.key, go.model, prompt, thinking)) {
                    is ApiResult.Failed -> r

                    is ApiResult.Ok -> {
                        record(r.value.usage)
                        return Generation.Text(r.value.text, r.value.model, r.value.usage)
                    }
                }
            val f = failed.failure
            when {
                failed.aboutThinking && thinking != null -> thinking = null

                f.reason == Reason.MODEL_GONE -> {
                    if (go.others) return Generation.Failed(f.copy(detail = go.model))
                    val another = account.modelGone(go.key, go.model, go.automatic)
                    if (!another || switched) return Generation.Failed(f.copy(detail = go.model))
                    switched = true
                    val model = account.modelInUse() ?: return Generation.Failed(f.copy(detail = go.model))
                    go = go.copy(model = model)
                }

                // Another key can answer now; waiting is for the last one.
                f.reason == Reason.RATE_LIMITED && go.others -> return Generation.Failed(f)

                f.transient && retries < MAX_RETRIES -> {
                    val wait = f.retryAfter ?: (1.seconds * (1 shl retries) + random.nextInt(500).milliseconds)
                    if (wait > MAX_WAIT) return Generation.Failed(f)
                    retries++
                    Log.i(TAG, "${f.reason} (${f.detail}), retry $retries in $wait")
                    pause(wait)
                }

                else -> return Generation.Failed(f)
            }
        }
    }

    companion object {
        const val ID = "gemini"
        private const val TAG = "Gemini"
        const val MAX_RETRIES = 3
        val MAX_WAIT = 20.seconds
    }
}

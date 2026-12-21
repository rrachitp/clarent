package dev.rrachitp.mtl.translate.gemini

import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.translate.Generation
import dev.rrachitp.mtl.translate.ModelPrompt
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import dev.rrachitp.mtl.translate.TextModel
import dev.rrachitp.mtl.translate.TokenUsage
import kotlinx.coroutines.delay
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Gemini as a [TextModel]: the user's key and model, waiting and trying again when the service is busy (exponential backoff
 * with jitter, or the wait the service names). A longer wait is handed to the provider chain, which can use another engine.
 */
class GeminiTextModel(
    private val api: GeminiApi,
    private val account: DefaultGeminiAccount,
    private val record: suspend (TokenUsage) -> Unit,
    private val pause: suspend (Duration) -> Unit = { delay(it) },
    private val random: Random = Random.Default,
) : TextModel {
    override val id = ID

    override suspend fun generate(prompt: ModelPrompt): Generation {
        var retries = 0
        var thinking: String? = "low"
        var switched = false
        while (true) {
            val go =
                when (val r = account.ready()) {
                    is Ready.No -> return Generation.Failed(r.failure)
                    is Ready.Go -> r
                }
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
                    val another = account.modelGone(go.key, go.model, go.automatic)
                    if (!another || switched) return Generation.Failed(f.copy(detail = go.model))
                    switched = true
                }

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

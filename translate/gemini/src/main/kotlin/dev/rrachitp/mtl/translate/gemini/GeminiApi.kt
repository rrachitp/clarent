package dev.rrachitp.mtl.translate.gemini

import dev.rrachitp.mtl.core.security.Secret
import dev.rrachitp.mtl.translate.ModelPrompt
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import dev.rrachitp.mtl.translate.TokenUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

sealed interface ApiResult<out T> {
    data class Ok<T>(
        val value: T,
    ) : ApiResult<T>

    data class Failed(
        val failure: ProviderFailure,
        /** The request was refused because of the thinking level: worth sending again without it. */
        val aboutThinking: Boolean = false,
    ) : ApiResult<Nothing>
}

data class GeminiReply(
    val text: String,
    /** The model that answered (a "latest" name resolves to a real one). */
    val model: String,
    val usage: TokenUsage,
)

/**
 * The two Gemini REST calls the app makes: list models, and one Interactions request (Google's primary API since June 2026;
 * generateContent is its legacy one, ADR 0011).
 *
 * The key only ever travels in the `x-goog-api-key` header, never in a URL, and redirects are not followed, so it can't be
 * carried to another host. `store=false` keeps Google from storing the pages as a retrievable interaction.
 */
class GeminiApi(
    /** Asked for with the first request, never on the main thread: building a client loads the phone's certificates (M11.fix.http-off-main). */
    private val http: () -> OkHttpClient,
    private val base: HttpUrl = "https://generativelanguage.googleapis.com/".toHttpUrl(),
    private val isOffline: () -> Boolean,
) {
    private val client by lazy {
        http()
            .newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            // Thinking models can take a while before the first byte.
            .readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    suspend fun models(key: Secret): ApiResult<List<GeminiModel>> {
        val out = ArrayList<GeminiModel>()
        var page: String? = null
        repeat(MAX_PAGES) {
            val url =
                base
                    .newBuilder()
                    .addPathSegments("v1beta/models")
                    .addQueryParameter("pageSize", "1000")
                    .apply { page?.let { addQueryParameter("pageToken", it) } }
                    .build()
            val body =
                when (val r = send(request(url, key).get().build())) {
                    is ApiResult.Failed -> return r
                    is ApiResult.Ok -> r.value
                }
            val root = body as? JsonObject ?: return badAnswer()
            (root["models"] as? JsonArray).orEmpty().mapNotNullTo(out) { model(it as? JsonObject) }
            page = root["nextPageToken"].text()?.ifEmpty { null } ?: return ApiResult.Ok(out)
        }
        return ApiResult.Ok(out)
    }

    private fun model(o: JsonObject?): GeminiModel? {
        val id = o?.get("name").text()?.removePrefix("models/") ?: return null
        return GeminiModel(
            id = id,
            name = o?.get("displayName").text()?.ifBlank { null } ?: id,
            inputLimit = o?.get("inputTokenLimit").number()?.toInt() ?: 0,
            methods = (o?.get("supportedGenerationMethods") as? JsonArray).orEmpty().mapNotNull { it.text() },
        )
    }

    suspend fun interact(
        key: Secret,
        model: String,
        prompt: ModelPrompt,
        thinkingLevel: String? = "low",
    ): ApiResult<GeminiReply> {
        val body =
            buildJsonObject {
                put("model", model)
                put("store", false)
                put("system_instruction", prompt.instructions)
                put("input", prompt.input)
                put(
                    "response_format",
                    buildJsonObject {
                        put("type", "text")
                        put("mime_type", "application/json")
                        put("schema", prompt.schema)
                    },
                )
                put(
                    "generation_config",
                    buildJsonObject {
                        // Answer and thinking together. Far above a normal page; it bounds the cost of a runaway answer.
                        put("max_output_tokens", MAX_OUTPUT)
                        thinkingLevel?.let { put("thinking_level", it) }
                    },
                )
            }
        val url = base.newBuilder().addPathSegments("v1beta/interactions").build()
        val r = send(request(url, key).header("Api-Revision", REVISION).post(body.toString().toRequestBody(JSON)).build())
        return when (r) {
            is ApiResult.Failed -> r
            is ApiResult.Ok -> reply(r.value as? JsonObject ?: return badAnswer(), model)
        }
    }

    private fun reply(
        o: JsonObject,
        asked: String,
    ): ApiResult<GeminiReply> {
        val status = o["status"].text()
        if (status == "failed" || status == "cancelled") {
            val code = ((o["errors"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("code").text()?.substringAfterLast('/')
            return ApiResult.Failed(if (code in BLOCKED) ProviderFailure(Reason.BLOCKED, detail = code) else ProviderFailure(Reason.SERVER, detail = note(status, code)))
        }
        // An "incomplete" answer (cut off at the limit) goes on as it is: it fails the JSON check and gets a repair request.
        val text =
            (o["steps"] as? JsonArray)
                .orEmpty()
                .mapNotNull { it as? JsonObject }
                .filter { it["type"].text() == "model_output" }
                .flatMap { (it["content"] as? JsonArray).orEmpty() }
                .mapNotNull { it as? JsonObject }
                .filter { it["type"].text() == "text" }
                .joinToString("") { it["text"].text().orEmpty() }
        val u = o["usage"] as? JsonObject
        val usage = TokenUsage(u?.get("total_input_tokens").number() ?: 0, (u?.get("total_output_tokens").number() ?: 0) + (u?.get("total_thought_tokens").number() ?: 0), 1)
        return ApiResult.Ok(GeminiReply(text, o["model"].text()?.removePrefix("models/") ?: asked, usage))
    }

    private fun request(
        url: HttpUrl,
        key: Secret,
    ) = Request.Builder().url(url).header("x-goog-api-key", key.reveal())

    /** Runs the call on OkHttp's threads and reads the whole (bounded) body there. Cancelling the coroutine cancels the call. */
    private suspend fun send(request: Request): ApiResult<JsonElement> {
        val client = withContext(Dispatchers.IO) { client }
        return answer(client.newCall(request))
    }

    private suspend fun answer(call: Call): ApiResult<JsonElement> = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(
                    call: Call,
                    e: IOException,
                ) = cont.resume(ApiResult.Failed(networkFailure(e)))

                override fun onResponse(
                    call: Call,
                    response: Response,
                ) = cont.resume(
                    try {
                        response.use(::read)
                    } catch (e: IOException) {
                        ApiResult.Failed(networkFailure(e))
                    },
                )
            },
        )
    }

    private fun networkFailure(e: IOException) = when {
        isOffline() -> ProviderFailure(Reason.OFFLINE)
        e is java.io.InterruptedIOException -> ProviderFailure(Reason.TIMEOUT)
        else -> ProviderFailure(Reason.NETWORK, detail = e.javaClass.simpleName)
    }

    private fun read(r: Response): ApiResult<JsonElement> {
        val source = r.body.source()
        if (source.request(MAX_BODY)) return ApiResult.Failed(ProviderFailure(Reason.SERVER, detail = "answer too large"))
        val json =
            try {
                Json.parseToJsonElement(source.readUtf8())
            } catch (_: IllegalArgumentException) {
                null
            }
        if (r.isSuccessful) return if (json == null) badAnswer() else ApiResult.Ok(json)
        return GeminiErrors.read(r.code, r.header("Retry-After"), json)
    }

    private fun badAnswer() = ApiResult.Failed(ProviderFailure(Reason.SERVER, detail = "unexpected answer format"))

    internal companion object {
        const val REVISION = "2026-05-20"
        const val MAX_OUTPUT = 16_384
        private const val MAX_PAGES = 10
        private const val MAX_BODY = 8L * 1024 * 1024
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** The API's "generation blocked" codes. */
        val BLOCKED = setOf("safety", "recitation", "language", "prohibited_content", "spii", "blocklist", "content_blocked")

        fun note(vararg parts: String?) = parts.filterNotNull().joinToString(" ").take(80)
    }
}

/**
 * Turns an error answer into a reason. Google sends two shapes: `{"error": {"code": "model_not_found"}}` (Interactions) and
 * the older `{"error": {"code": 400, "status": ..., "details": [...]}}`, which the live service also returns for
 * Interactions, wrapped in a list (seen 2026-12-21). The message text is never kept: it can quote the request.
 */
internal object GeminiErrors {
    fun read(
        http: Int,
        retryAfter: String?,
        body: JsonElement?,
    ): ApiResult.Failed {
        val root = if (body is JsonArray) body.firstOrNull() else body
        val error = (root as? JsonObject)?.get("error") as? JsonObject
        val code = (error?.get("code") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error?.get("status").text()?.lowercase()
        val details = (error?.get("details") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val info = details.firstNotNullOfOrNull { it["reason"].text() }
        val message = error?.get("message").text().orEmpty()
        val wait = retryAfter?.trim()?.toLongOrNull()?.seconds ?: details.firstNotNullOfOrNull { delay(it["retryDelay"].text()) }
        val daily = code == "quota_exceeded" || details.any { "PerDay" in it.toString() }
        val reason =
            when {
                info == "API_KEY_INVALID" || code == "authentication" || http == 401 -> Reason.BAD_KEY
                code in GeminiApi.BLOCKED -> Reason.BLOCKED
                http == 402 -> Reason.PAYMENT_NEEDED
                http == 403 || code == "failed_precondition" -> Reason.NOT_ALLOWED
                http == 404 -> Reason.MODEL_GONE
                http == 429 -> if (daily) Reason.QUOTA_USED_UP else Reason.RATE_LIMITED
                http == 408 || http == 504 -> Reason.TIMEOUT
                http >= 500 -> Reason.SERVER
                else -> Reason.BAD_REQUEST
            }
        return ApiResult.Failed(
            ProviderFailure(reason, wait, GeminiApi.note("HTTP $http", info?.lowercase() ?: code)),
            aboutThinking = reason == Reason.BAD_REQUEST && "thinking" in message.lowercase(),
        )
    }

    /** "34s" or "34.07s". */
    private fun delay(text: String?): Duration? = text?.removeSuffix("s")?.toDoubleOrNull()?.takeIf { it >= 0 }?.seconds
}

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString || it.booleanOrNull == null }?.contentOrNull

internal fun JsonElement?.number(): Long? = (this as? JsonPrimitive)?.longOrNull

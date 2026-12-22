package dev.rrachitp.mtl.translate.gemini

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.common.Clock
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.logging.CrashReporter
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.logging.LogLevel
import dev.rrachitp.mtl.core.logging.Redactor
import dev.rrachitp.mtl.core.logging.RingBufferSink
import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.core.security.Secret
import dev.rrachitp.mtl.core.security.SecretName
import dev.rrachitp.mtl.core.security.SecretState
import dev.rrachitp.mtl.core.security.SecretStore
import dev.rrachitp.mtl.translate.PromptedProvider
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.ProviderFailure.Reason
import dev.rrachitp.mtl.translate.TokenUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * M07.gemini: the provider against a local server that answers like Google's API. The error bodies are the documented
 * ones (ai.google.dev, API errors) and the ones the live service sent on 2026-12-21 for a wrong key.
 */
class GeminiProviderTest {
    @get:Rule val tmp = TemporaryFolder()

    private class MemorySecrets : SecretStore {
        val state = MutableStateFlow<SecretState>(SecretState.None)

        override fun observe(name: SecretName): Flow<SecretState> = state

        override suspend fun write(
            name: SecretName,
            secret: Secret,
        ): Boolean {
            state.value = SecretState.Saved(secret)
            return true
        }

        override suspend fun delete(name: SecretName) {
            state.value = SecretState.None
        }
    }

    private val server = MockWebServer()
    private val secrets = MemorySecrets()
    private val prefs = MemoryPreferences()
    private var offline = false
    private var now = Instant.parse("2026-12-21T10:00:00Z")
    private val waits = ArrayList<Duration>()
    private var used = TokenUsage()
    private lateinit var api: GeminiApi
    private lateinit var account: DefaultGeminiAccount
    private lateinit var model: GeminiTextModel
    private val key = "test-key-of-an-unknown-format-42"

    private val http = OkHttpClient()

    @Before
    fun setUp() {
        server.start()
        api = GeminiApi({ http }, server.url("/")) { offline }
        account = DefaultGeminiAccount(api, secrets, prefs, { offline }, Clock { now })
        model = GeminiTextModel(api, account, record = { used += it }, pause = { waits += it })
    }

    @After
    fun tearDown() {
        Log.reset()
        server.close()
    }

    private fun json(
        body: String,
        code: Int = 200,
        vararg headers: Pair<String, String>,
    ) = server.enqueue(MockResponse.Builder().code(code).body(body).apply { headers.forEach { (k, v) -> setHeader(k, v) } }.build())

    private fun models(vararg ids: String) = json(ids.joinToString(",", "{\"models\":[", "]}") { """{"name":"models/$it","displayName":"Name of $it","inputTokenLimit":1048576,"supportedGenerationMethods":["generateContent"],"thinking":true}""" })

    private fun reply(
        text: String = "Good morning, Senpai!",
        status: String = "completed",
    ) {
        val answer = """{"bubbles":[{"id":"1-0","text":"$text"}],"glossary_suggestions":[],"summary":"They meet."}"""
        json(
            """{"id":"x","object":"interaction","status":"$status","model":"gemini-real-1","steps":[{"type":"thought","signature":"abc"},{"type":"model_output","content":[{"type":"text","text":${JsonPrimitive(answer)}}]}],"usage":{"total_input_tokens":700,"total_output_tokens":40,"total_thought_tokens":60,"total_tokens":800}}""",
        )
    }

    private fun error(
        http: Int,
        code: String,
        vararg headers: Pair<String, String>,
    ) = json("""{"error":{"code":"$code","message":"secret message あ"}}""", http, *headers)

    private fun signIn(vararg ids: String = arrayOf("gemini-flash-latest", "gemini-9-flash")) = runBlocking {
        models(*ids)
        assertThat(account.addKey(key)).isNull()
        server.takeRequest()
        Unit
    }

    private fun check() = runBlocking { GeminiCheck(PromptedProvider(model), before = { account.wakeKeys() }).run(HonorificPolicy.KEEP) }

    /** Like a chapter: resting keys are left alone. */
    private fun page() = runBlocking { GeminiCheck(PromptedProvider(model)).run(HonorificPolicy.KEEP) }

    private fun failure() = (check() as CheckOutcome.Fails).failure

    private fun body(r: RecordedRequest) = Json.parseToJsonElement(r.body!!.utf8()).jsonObject

    /** M11.fix.http-off-main: the app's first screen creates the queue and with it this, on the main thread. */
    @Test
    fun theHttpClientIsNotBuiltBeforeTheFirstRequest() = runBlocking {
        var built = 0
        val api =
            GeminiApi({
                built++
                http
            }, server.url("/")) { offline }
        assertThat(built).isEqualTo(0)
        repeat(2) {
            server.enqueue(MockResponse.Builder().body("""{"models":[]}""").build())
            api.models(Secret("k"))
        }
        assertThat(built).isEqualTo(1)
    }

    @Test
    fun aTranslationSendsTheDocumentedRequest() {
        signIn()
        reply()
        val r = check() as CheckOutcome.Works
        assertThat(r.english).isEqualTo("Good morning, Senpai!")
        assertThat(r.model).isEqualTo("gemini-real-1")
        assertThat(used).isEqualTo(TokenUsage(700, 100, 1))
        val sent = server.takeRequest()
        assertThat(sent.method).isEqualTo("POST")
        assertThat(sent.url.encodedPath).isEqualTo("/v1beta/interactions")
        assertThat(sent.url.query).isNull()
        assertThat(sent.headers["x-goog-api-key"]).isEqualTo(key)
        val b = body(sent)
        assertThat(b.getValue("model").jsonPrimitive.content).isEqualTo("gemini-flash-latest")
        assertThat(b.getValue("store").jsonPrimitive.content).isEqualTo("false")
        assertThat(b.getValue("input").jsonPrimitive.content).contains(GeminiCheck.SAMPLE)
        assertThat(b.getValue("system_instruction").jsonPrimitive.content).doesNotContain(GeminiCheck.SAMPLE)
        assertThat(b.getValue("response_format").jsonObject.getValue("mime_type").jsonPrimitive.content).isEqualTo("application/json")
        assertThat(b.getValue("generation_config").jsonObject.keys).containsExactly("max_output_tokens", "thinking_level")
    }

    @Test
    fun aKeyIsOnlySavedWhenGoogleAcceptsIt() = runBlocking<Unit> {
        // Both shapes the live service sends for a wrong key.
        val live = """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"}]}}"""
        for (body in listOf(live, "[$live]")) {
            json(body, 400)
            assertThat(account.addKey(key)?.reason).isEqualTo(Reason.BAD_KEY)
        }
        assertThat(secrets.state.value).isEqualTo(SecretState.None)
        val before = server.requestCount
        for (typed in listOf("", "short", "a pasted sentence with spaces in it", "キー".repeat(20))) assertThat(account.addKey(typed)?.reason).isEqualTo(Reason.BAD_KEY)
        assertThat(server.requestCount).isEqualTo(before)
        models("gemini-flash-latest")
        assertThat(account.addKey("  $key\n")).isNull()
        val s = account.state.first()
        assertThat(s.keys.single().hint).isEqualTo("t-42")
        assertThat(s.inUse?.name).isEqualTo("Name of gemini-flash-latest")
        account.deleteKey(s.keys.single().id)
        assertThat(account.state.first()).isEqualTo(GeminiState())
    }

    @Test
    fun theModelListIsReadOverSeveralPages() = runBlocking<Unit> {
        json("""{"models":[{"name":"models/gemini-9-flash","supportedGenerationMethods":["generateContent"]}],"nextPageToken":"more"}""")
        models("gemini-flash-latest")
        assertThat(account.addKey(key)).isNull()
        server.takeRequest()
        assertThat(server.takeRequest().url.queryParameter("pageToken")).isEqualTo("more")
        assertThat(account.state.first().models.map { it.id }).containsExactly("gemini-flash-latest", "gemini-9-flash").inOrder()
    }

    @Test
    fun theModelListIsReusedForADay() {
        signIn()
        reply()
        reply()
        check()
        now = now.plusSeconds(23 * 3600)
        check()
        assertThat(server.requestCount).isEqualTo(3)
        now = now.plusSeconds(2 * 3600)
        models("gemini-flash-latest")
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
        assertThat(server.requestCount).isEqualTo(5)
        // An old list is better than no translation.
        now = now.plusSeconds(25 * 3600)
        error(500, "api_error")
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
    }

    /** ROADMAP M07 AC: a retired model id gives a clear state and asks for another model; nothing crashes. */
    @Test
    fun aRetiredChosenModelAsksForAnother() = runBlocking<Unit> {
        signIn("gemini-flash-latest", "gemini-9-flash", "gemini-8-flash")
        account.choose("gemini-8-flash")
        error(404, "model_not_found")
        models("gemini-flash-latest", "gemini-9-flash", "gemini-8-flash")
        val f = failure()
        assertThat(f.reason).isEqualTo(Reason.MODEL_GONE)
        assertThat(f.detail).isEqualTo("gemini-8-flash")
        val s = account.state.first()
        assertThat(s.chosenGone).isTrue()
        assertThat(s.inUse).isNull()
        val asked = server.requestCount
        assertThat(failure().reason).isEqualTo(Reason.MODEL_GONE)
        assertThat(server.requestCount).isEqualTo(asked)
        account.choose("gemini-9-flash")
        assertThat(account.state.first().chosenGone).isFalse()
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
    }

    @Test
    fun aChosenModelMissingFromANewListIsReportedBeforeAnyRequest() = runBlocking<Unit> {
        signIn("gemini-flash-latest", "gemini-8-flash")
        account.choose("gemini-8-flash")
        models("gemini-flash-latest")
        assertThat(account.refreshModels()).isNull()
        assertThat(account.state.first().chosenGone).isTrue()
    }

    @Test
    fun automaticChoiceMovesOnByItselfWhenAModelIsRetired() {
        signIn("gemini-9-flash", "gemini-8-flash")
        error(404, "model_not_found")
        models("gemini-9-flash", "gemini-8-flash")
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
        server.takeRequest()
        server.takeRequest()
        assertThat(body(server.takeRequest()).getValue("model").jsonPrimitive.content).isEqualTo("gemini-8-flash")
    }

    @Test
    fun aBusyServiceIsAskedAgainWithGrowingWaits() {
        signIn()
        error(429, "rate_limit_exceeded")
        error(503, "service_unavailable")
        error(500, "api_error")
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
        assertThat(waits).hasSize(3)
        assertThat(waits[0]).isAtLeast(1.seconds)
        assertThat(waits[1]).isAtLeast(2.seconds)
        assertThat(waits[2]).isAtLeast(4.seconds)
        assertThat(waits[2]).isAtMost(5.seconds)
    }

    @Test
    fun theServicesOwnWaitIsUsedAndALongOneIsHandedOn() {
        signIn()
        error(429, "rate_limit_exceeded", "Retry-After" to "7")
        json("""{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"m","details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"41.5s"}]}}""", 429)
        val f = failure()
        assertThat(waits).containsExactly(7.seconds)
        assertThat(f.reason).isEqualTo(Reason.RATE_LIMITED)
        assertThat(f.retryAfter).isEqualTo(41.5.seconds)
    }

    /** M08.fix.gemini-503: what lost a page on the phone on 2026-12-22. */
    @Test
    fun anOverloadedServiceIsAskedAgainWhenItSaysSo() {
        signIn()
        error(503, "service_unavailable", "Retry-After" to "30")
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
        assertThat(waits).containsExactly(30.seconds)
    }

    @Test
    fun aLongOutageDoesNotHoldUpEveryPage() {
        signIn()
        repeat(4) { error(503, "service_unavailable", "Retry-After" to "30") }
        assertThat(failure().reason).isEqualTo(Reason.SERVER)
        assertThat(waits).containsExactly(30.seconds, 30.seconds, 30.seconds)
        // The next page moves on at once, so that the phone can take over.
        error(503, "service_unavailable", "Retry-After" to "30")
        assertThat(failure().reason).isEqualTo(Reason.SERVER)
        assertThat(waits).hasSize(3)
        // Answered again: back to normal.
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
        error(503, "service_unavailable", "Retry-After" to "30")
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
        assertThat(waits).hasSize(4)
    }

    @Test
    fun aVeryLongWaitIsNotWaitedFor() {
        signIn()
        error(503, "service_unavailable", "Retry-After" to "300")
        assertThat(failure().reason).isEqualTo(Reason.SERVER)
        assertThat(waits).isEmpty()
    }

    @Test
    fun itStopsAfterThreeRetries() {
        signIn()
        repeat(4) { error(503, "service_unavailable") }
        assertThat(failure().reason).isEqualTo(Reason.SERVER)
        assertThat(server.requestCount).isEqualTo(5)
    }

    @Test
    fun errorsThatWaitingWillNotFixAreNotRepeated() {
        signIn()
        val cases =
            listOf(
                Triple(401, "authentication", Reason.BAD_KEY),
                Triple(402, "payment_required", Reason.PAYMENT_NEEDED),
                Triple(403, "permission_denied", Reason.NOT_ALLOWED),
                Triple(400, "failed_precondition", Reason.NOT_ALLOWED),
                Triple(400, "prohibited_content", Reason.BLOCKED),
                Triple(400, "safety", Reason.BLOCKED),
                Triple(400, "invalid_request", Reason.BAD_REQUEST),
                Triple(429, "quota_exceeded", Reason.QUOTA_USED_UP),
                Triple(504, "deadline_exceeded", Reason.TIMEOUT),
            )
        for ((http, code, reason) in cases) {
            val before = server.requestCount
            error(http, code)
            val f = failure()
            assertWithMessage(code).that(f.reason).isEqualTo(reason)
            assertThat(f.detail).isEqualTo("HTTP $http $code")
            assertThat(server.requestCount).isEqualTo(before + 1)
        }
        assertThat(waits).isEmpty()
    }

    @Test
    fun aModelWithoutThatThinkingLevelIsAskedWithoutIt() {
        signIn()
        json("""{"error":{"code":"invalid_request","message":"Thinking level 'low' is not supported for this model."}}""", 400)
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
        server.takeRequest()
        assertThat(body(server.takeRequest()).getValue("generation_config").jsonObject.containsKey("thinking_level")).isFalse()
    }

    @Test
    fun aCutOffAnswerIsRepairedOnce() {
        signIn()
        json("""{"status":"incomplete","steps":[{"type":"model_output","content":[{"type":"text","text":"{\"bubbles\":[{\"id\":"}]}],"usage":{"total_input_tokens":1,"total_output_tokens":2}}""")
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
        assertThat(used.requests).isEqualTo(2)
    }

    @Test
    fun strangeAnswersAndLostConnectionsAreFailuresNotCrashes() {
        signIn()
        for (b in listOf("", "<html>", "[]", "3")) {
            json(b)
            repeat(3) { json(b) }
            assertThat(failure().reason).isEqualTo(Reason.SERVER)
        }
        repeat(2) { json("{}") }
        assertThat(failure().reason).isEqualTo(Reason.INVALID_OUTPUT)
        json("""{"status":"failed","errors":[{"code":"https://x/errors/safety","message":"m"}]}""")
        assertThat(failure().reason).isEqualTo(Reason.BLOCKED)
        server.close()
        assertThat(failure().reason).isEqualTo(Reason.NETWORK)
    }

    @Test
    fun aRedirectNeverCarriesTheKeyElsewhere() {
        signIn()
        MockWebServer().use { other ->
            other.start()
            json("", 307, "Location" to other.url("/steal").toString())
            assertThat(check()).isInstanceOf(CheckOutcome.Fails::class.java)
            assertThat(other.requestCount).isEqualTo(0)
        }
    }

    @Test
    fun withoutKeyOrNetworkNothingIsSent() = runBlocking<Unit> {
        assertThat(failure().reason).isEqualTo(Reason.NO_KEY)
        secrets.state.value = SecretState.Unreadable
        assertThat(failure().reason).isEqualTo(Reason.KEY_UNREADABLE)
        assertThat(account.state.first().unreadable).isTrue()
        offline = true
        assertThat(failure()).isEqualTo(ProviderFailure(Reason.OFFLINE))
        assertThat(account.addKey(key)?.reason).isEqualTo(Reason.OFFLINE)
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun cancellingStopsTheRequest() = runBlocking<Unit> {
        signIn()
        server.enqueue(MockResponse.Builder().body("{}").headersDelay(30, TimeUnit.SECONDS).build())
        val job = launch(Dispatchers.IO) { GeminiCheck(PromptedProvider(model)).run(HonorificPolicy.KEEP) }
        server.takeRequest()
        val t0 = System.nanoTime()
        job.cancelAndJoin()
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(5_000)
    }

    /** ROADMAP M07 AC: the key never appears in logs or crash files. Page text and error messages stay out as well. */
    @Test
    fun neitherTheKeyNorPageTextReachesLogsOrCrashFiles() {
        val ring = RingBufferSink(500)
        val redactor = Redactor()
        Log.install(Log.LogConfig(LogLevel.VERBOSE, listOf(ring), redactor))
        signIn()
        reply()
        check()
        repeat(4) { error(503, "service_unavailable") }
        check()
        error(400, "invalid_request")
        check()
        json("not json")
        repeat(3) { json("not json") }
        check()
        val crash = CrashReporter(directoryProvider = { tmp.root }, redactor = redactor, buildInfo = emptyMap(), beforeWrite = {}).record(Thread.currentThread(), IllegalStateException("header x-goog-api-key: $key and $key"))
        val lines = ring.snapshot().joinToString("\n") { "${it.message} ${it.throwable.orEmpty()}" }
        assertThat(lines).contains("retry 1")
        for (text in listOf(lines, crash.readText())) {
            assertThat(text).doesNotContain(key)
            assertThat(text).doesNotContain("おはよう")
            assertThat(text).doesNotContain("secret message")
        }
    }

    private val spare = "spare-key-from-another-project-77"
    private val third = "third-key-from-another-project-99"

    private fun addSpare(typed: String = spare) = runBlocking {
        models("gemini-flash-latest", "gemini-9-flash")
        assertThat(account.addKey(typed)).isNull()
        server.takeRequest()
        Unit
    }

    private fun keyOfNextRequest() = server.takeRequest().headers["x-goog-api-key"]

    /** The case from the phone run of 2026-12-21: HTTP 402, no credit left. */
    @Test
    fun aKeyWithoutCreditIsReplacedByTheNextAndRests() = runBlocking<Unit> {
        signIn()
        addSpare()
        error(402, "payment_required")
        reply()
        assertThat(page()).isInstanceOf(CheckOutcome.Works::class.java)
        assertThat(keyOfNextRequest()).isEqualTo(key)
        assertThat(keyOfNextRequest()).isEqualTo(spare)
        assertThat(waits).isEmpty()
        val keys = account.state.first().keys
        assertThat(keys.map { it.rest?.reason }).containsExactly(Reason.PAYMENT_NEEDED, null).inOrder()
        assertThat(keys.map { it.lastUsed }).containsExactly(false, true).inOrder()
        // The next page goes straight to the working key.
        reply()
        page()
        assertThat(keyOfNextRequest()).isEqualTo(spare)
        // After an hour the first key gets another chance.
        now = now.plusSeconds(3_601)
        reply()
        page()
        assertThat(keyOfNextRequest()).isEqualTo(key)
    }

    @Test
    fun everyKeyProblemSwitchesAndServerTroubleDoesNot() {
        signIn()
        addSpare()
        for ((http, code) in listOf(401 to "authentication", 403 to "permission_denied", 429 to "quota_exceeded", 429 to "rate_limit_exceeded", 404 to "model_not_found")) {
            error(http, code)
            reply()
            assertWithMessage(code).that(check()).isInstanceOf(CheckOutcome.Works::class.java)
            assertThat(keyOfNextRequest()).isEqualTo(key)
            assertThat(keyOfNextRequest()).isEqualTo(spare)
        }
        error(400, "prohibited_content")
        assertThat(failure().reason).isEqualTo(Reason.BLOCKED)
        assertThat(keyOfNextRequest()).isEqualTo(key)
    }

    @Test
    fun whenAllKeysRestNothingIsSentAndTheSoonestReturnIsNamed() = runBlocking<Unit> {
        signIn()
        addSpare()
        error(429, "quota_exceeded")
        error(402, "payment_required")
        assertThat((page() as CheckOutcome.Fails).failure.reason).isEqualTo(Reason.PAYMENT_NEEDED)
        val asked = server.requestCount
        val f = (page() as CheckOutcome.Fails).failure
        assertThat(server.requestCount).isEqualTo(asked)
        assertThat(f.reason).isEqualTo(Reason.PAYMENT_NEEDED)
        assertThat(f.retryAfter).isEqualTo(3_600.seconds)
        // 10:00 UTC is 02:00 in California: the daily limit is back at the next midnight there.
        assertThat(
            account.state
                .first()
                .keys
                .first()
                .rest
                ?.until,
        ).isEqualTo(Instant.parse("2026-12-22T08:00:00Z"))
        // "Test" asks again, because the user may have added credit.
        reply()
        assertThat(check()).isInstanceOf(CheckOutcome.Works::class.java)
        assertThat(account.state.first().keys.mapNotNull { it.rest }).isEmpty()
    }

    @Test
    fun keysCanBeOrderedAndDeletedAndDoublesAreIgnored() = runBlocking<Unit> {
        signIn()
        addSpare()
        addSpare(third)
        addSpare()
        val ids = account.state.first().keys
        assertThat(ids.map { it.hint }).containsExactly("t-42", "t-77", "t-99").inOrder()
        account.preferKey(ids[2].id)
        assertThat(account.state.first().keys.map { it.hint }).containsExactly("t-99", "t-42", "t-77").inOrder()
        reply()
        page()
        assertThat(keyOfNextRequest()).isEqualTo(third)
        account.deleteKey(ids[2].id)
        assertThat(account.state.first().keys.map { it.hint }).containsExactly("t-42", "t-77").inOrder()
        assertThat(account.state.first().models).isNotEmpty()
        assertThat("${account.state.first()}").doesNotContain("project")
    }

    /** The first M07 build stored one bare key; an update must not lose it. */
    @Test
    fun theKeyOfTheFirstBuildIsKept() = runBlocking<Unit> {
        secrets.state.value = SecretState.Saved(Secret(key))
        assertThat(account.state.first().keys.map { it.hint }).containsExactly("t-42")
        addSpare()
        assertThat(account.state.first().keys.map { it.hint }).containsExactly("t-42", "t-77").inOrder()
    }

    @Test
    fun anExpiredModelListIsFetchedWithAKeyThatWorks() {
        signIn()
        addSpare()
        now = now.plusSeconds(25 * 3_600)
        error(401, "authentication")
        models("gemini-flash-latest")
        reply()
        assertThat(page()).isInstanceOf(CheckOutcome.Works::class.java)
        assertThat(listOf(keyOfNextRequest(), keyOfNextRequest(), keyOfNextRequest())).containsExactly(key, spare, spare).inOrder()
    }

    /** Every key is redacted by itself, not only the stored list as a whole. */
    @Test
    fun everyKeyOfTheListIsRedacted() = runBlocking<Unit> {
        signIn()
        val fresh = "fresh-key-only-in-the-store-1234567"
        secrets.state.value = SecretState.Saved(Secret("[{\"key\":\"$fresh\"}]"))
        account.state.first()
        assertThat(Redactor().redact("x $fresh y")).isEqualTo("x ${Redactor.SECRET} y")
    }
}

package dev.rrachitp.mtl

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.DeviceTestSupport.openCategory
import dev.rrachitp.mtl.DeviceTestSupport.openSettings
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.DeviceTestSupport.waitForTag
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.core.security.Secret
import dev.rrachitp.mtl.core.security.SecretName
import dev.rrachitp.mtl.core.security.SecretState
import dev.rrachitp.mtl.ml.runtime.download.DownloadFailure
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.translate.ProviderFailure
import dev.rrachitp.mtl.translate.gemini.CheckOutcome
import dev.rrachitp.mtl.ui.AppEntryPoint
import dev.rrachitp.mtl.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * M07 on the phone: secrets in the real Android Keystore, the offline switch, the Translation screen, and (only with
 * `-e mtlCloud true` and a key saved in the app) one real Gemini translation. The user's own key is never read, changed or
 * written anywhere: key tests use a name of their own, and the offline choice is restored.
 */
@RunWith(AndroidJUnit4::class)
class TranslationDeviceTest {
    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)

    /** M07.device.key: encrypted by the Keystore; not in any file of the app, in no known key format, and not in logs or crash files. */
    @Test
    fun aKeyIsStoredEncryptedAndAppearsInNoFile() = runBlocking<Unit> {
        val key = "checker+" + UUID.randomUUID().toString().replace("-", "~")
        val secrets = entry.secrets()
        val logging = ApplicationProvider.getApplicationContext<MtlApplication>().appLogging
        val before = logging.crashReporter.pendingCrashes().toSet()
        try {
            val t0 = System.nanoTime()
            assertThat(secrets.write(SecretName.SELF_TEST, Secret(key))).isTrue()
            assertThat((secrets.read(SecretName.SELF_TEST) as SecretState.Saved).secret.reveal()).isEqualTo(key)
            val ms = (System.nanoTime() - t0) / 1_000_000
            Log.i("Checker", "request with $key failed")
            val crash = logging.crashReporter.record(Thread.currentThread(), IllegalStateException("header $key"))
            assertThat(logging.flush(5_000)).isTrue()
            assertThat(crash.readText()).contains("IllegalStateException")
            val dataDir = File(inst.targetContext.applicationInfo.dataDir)
            val needle = key.encodeToByteArray()
            val files = dataDir.walkTopDown().onEnter { it.name != "models" && it.name != "lib" }.filter { it.isFile && it.length() < MAX_FILE }.toList()
            // A temporary file may be gone by the time it is read; the one that matters must be there.
            assertThat(files.map { it.name }).contains("secrets.preferences_pb")
            val hits = files.filter { f -> (runCatching { f.readBytes() }.getOrNull() ?: ByteArray(0)).contains(needle) }.map { it.name }
            assertWithMessage("files with the key in the clear").that(hits).isEmpty()
            DeviceTestSupport.saveCheckerJson("M07-key.json", """{"filesSearched":${files.size},"roundTripMs":$ms}""")
        } finally {
            secrets.delete(SecretName.SELF_TEST)
            logging.crashReporter.pendingCrashes().filter { it !in before }.forEach { it.delete() }
        }
        assertThat(secrets.read(SecretName.SELF_TEST)).isEqualTo(SecretState.None)
    }

    private fun ByteArray.contains(needle: ByteArray): Boolean {
        if (needle.size > size) return false
        return (0..size - needle.size).any { i -> needle.indices.all { this[i + it] == needle[it] } }
    }

    /** M07.device.offline: the switch in More blocks Gemini and model downloads at once, and the Translation screen says so. */
    @Test
    fun offlineModeBlocksEverything() {
        val offline = entry.offline()
        val saved = runBlocking { offline.enabled.first() }
        val wasInstalled = entry.modelStore().installed(SELFTEST) != null
        val wifi = runBlocking { entry.modelSettings().prefs.first() }
        try {
            runBlocking {
                offline.set(false)
                entry.modelSettings().update { it.copy(wifiOnly = false) }
            }
            compose.waitForTag("nav_more")
            compose.onNodeWithTag("nav_more").performClick()
            compose.waitForTag("more_offline")
            compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("more_offline") and hasText("uses the internet", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("more_offline").performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("more_offline") and hasText("blocked", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            assertThat(offline.isOn()).isTrue()
            compose.saveScreenshot("M07-offline")

            // Not saved: the key is refused before anything is sent.
            val failure = runBlocking { entry.gemini().addKey("checker-key-that-does-not-exist-000") }
            assertThat(failure?.reason).isEqualTo(ProviderFailure.Reason.OFFLINE)
            if (!wasInstalled && online()) {
                val state =
                    runBlocking {
                        entry.models().download(SELFTEST)
                        withTimeout(30_000) { entry.models().entries.first { l -> l.first { it.spec.id == SELFTEST }.download is DownloadState.Failed } }.first { it.spec.id == SELFTEST }.download
                    }
                assertThat(state).isEqualTo(DownloadState.Failed(DownloadFailure.Offline))
            }
            compose.openSettings()
            compose.openCategory("translation")
            compose.waitForTag("translation_offline")
        } finally {
            runBlocking {
                offline.set(saved)
                entry.modelSettings().update { wifi }
                // Clears the failed download from the Storage screen.
                if (!wasInstalled) entry.models().delete(SELFTEST)
            }
        }
    }

    /** WorkManager only starts a download with a network, so without one there is nothing to observe. */
    private fun online(): Boolean {
        val cm = inst.targetContext.getSystemService(android.net.ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    /** M07.device.screen: Settings > Translation opens and shows the key state, honorifics and token use. */
    @Test
    fun translationScreenOpens() {
        compose.openSettings()
        compose.openCategory("translation")
        val saved = runBlocking { entry.gemini().state.first() }.hasKey
        compose.waitForTag("translation_list")
        // Below the route since M08.
        compose.onNodeWithTag("translation_list").performScrollToNode(hasTestTag(if (saved) "keys" else "key_field"))
        // The end of a real key would be in the picture, so the screenshot is only taken without one.
        if (!saved) compose.saveScreenshot("M07-translation")
        compose.onNodeWithTag("translation_list").performScrollToNode(hasTestTag("use_total"))
        compose.onNodeWithTag("use_today").assert(hasAnyDescendant(hasText("Today")))
        if (saved) compose.saveScreenshot("M07-translation")
    }

    /** M07.cloud.gemini: one real line with the user's own key and model. Costs about a thousand tokens. */
    @Test
    fun geminiTranslatesWithTheSavedKey() {
        assumeTrue("run the checker with -WithCloud to use Gemini", InstrumentationRegistry.getArguments().getString("mtlCloud") == "true")
        assumeTrue("no Gemini key saved in the app (Settings > Translation)", runBlocking { entry.gemini().state.first() }.hasKey)
        // Credit, limits and a refused key are about the Google account, not the app: said in words, not a failure (M07.fix.cloud-account).
        runBlocking { entry.gemini().refreshModels() }?.let { assumeTrue("Google: ${it.reason}", it.reason !in ACCOUNT) }
        val listed = runBlocking { entry.gemini().state.first() }.models
        val r = runBlocking { entry.geminiCheck().run(HonorificPolicy.KEEP) }
        if (r is CheckOutcome.Fails && r.failure.reason in ACCOUNT) {
            val keys = runBlocking { entry.gemini().state.first() }.keys
            assumeTrue("no key can translate right now: " + keys.joinToString { "key ${keys.indexOf(it) + 1} ${it.rest?.reason ?: r.failure.reason}" }, false)
        }
        assertWithMessage("$r").that(r).isInstanceOf(CheckOutcome.Works::class.java)
        r as CheckOutcome.Works
        assertThat(r.english.lowercase()).contains("morning")
        DeviceTestSupport.saveCheckerJson("M07-gemini.json", """{"model":"${r.model}","models":${listed.size},"ms":${r.ms},"input":${r.usage.input},"output":${r.usage.output},"requests":${r.usage.requests},"english":"${r.english.replace("\\", "").replace("\"", "'").replace("\n", " ")}"}""")
    }

    private companion object {
        const val SELFTEST = "selftest-matmul"
        val ACCOUNT =
            setOf(
                ProviderFailure.Reason.PAYMENT_NEEDED,
                ProviderFailure.Reason.QUOTA_USED_UP,
                ProviderFailure.Reason.RATE_LIMITED,
                ProviderFailure.Reason.BAD_KEY,
                ProviderFailure.Reason.NOT_ALLOWED,
            )
        const val MAX_FILE = 20L * 1024 * 1024
    }
}

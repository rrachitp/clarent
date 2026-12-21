package dev.rrachitp.mtl.feature.translation

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.core.model.TranslationRoute
import dev.rrachitp.mtl.translate.ProviderFailure
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M07.ui.translation: key entry, model picker, retired model, test, offline and every failure in words. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class TranslationScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<TranslationEvent>()
    private var storageOpened = 0

    private fun show(state: TranslationUiState) = compose.setContent { MtlTheme { TranslationScreen(state, onEvent = { events += it }, onOpenStorage = { storageOpened++ }, onBack = {}) } }

    private fun scrollTo(tag: String) = compose.onNodeWithTag("translation_list").performScrollToNode(hasTestTag(tag))

    private fun count(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    @Test
    fun aTypedKeyIsHiddenSentOnceAndGoneAfterARestart() {
        val restart = StateRestorationTester(compose)
        restart.setContent { MtlTheme { TranslationScreen(TranslationSamples.noKey(), onEvent = { events += it }, onOpenStorage = { storageOpened++ }, onBack = {}) } }
        compose.onNodeWithTag("key_save").assertIsNotEnabled()
        compose.onNodeWithTag("key_field").performTextInput(KEY)
        // Android masks fields with this flag for screen readers and keyboards; the text can't be copied out either.
        val field = compose.onNodeWithTag("key_field").fetchSemanticsNode().config
        assertThat(field.contains(SemanticsProperties.Password)).isTrue()
        assertThat(field.contains(SemanticsActions.CopyText)).isFalse()
        assertThat(field.contains(SemanticsActions.CutText)).isFalse()
        compose.onNodeWithTag("key_save").performClick()
        val e = events.single() as TranslationEvent.SaveKey
        assertThat(e.typed).isEqualTo(KEY)
        assertThat(e.toString()).doesNotContain(KEY)
        // Saved instance state is written to disk by Android, so the field must not take part in it.
        restart.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("key_save").assertIsNotEnabled()
        assertThat(count("model_row")).isEqualTo(0)
    }

    @Test
    fun aRejectedKeySaysWhatToDo() {
        show(TranslationSamples.badKey())
        scrollTo("key_failure")
        compose.onNodeWithTag("key_failure").assertTextContains("can take a minute to work", substring = true)
    }

    @Test
    fun aSavedKeyShowsOnlyItsEndAndDeletingAsksFirst() {
        show(TranslationSamples.ready().copy(confirmDeleteKey = "a"))
        assertThat(compose.onAllNodes(hasText("Key ending in x4Qz")).fetchSemanticsNodes()).hasSize(1)
        assertThat(count("key_field")).isEqualTo(0)
        compose.onNodeWithTag("key_delete_confirm").performClick()
        assertThat(events).containsExactly(TranslationEvent.ConfirmDeleteKey)
    }

    /** M07.fix.keys: the order, what is wrong with a key in words, choosing, deleting and adding. */
    @Test
    fun severalKeysShowTheirStateAndCanBeChosen() {
        show(TranslationSamples.severalKeys())
        scrollTo("keys")
        compose.onNodeWithTag("key_0").assertIsSelected().assertTextContains("No credit left. Add credit in Google AI Studio, then tap Test.")
        compose.onNodeWithTag("key_1").assertTextContains("Daily limit used up.", substring = true)
        compose.onNodeWithTag("key_2").performScrollTo().assertTextContains("Working, last used").performClick()
        compose.onNodeWithTag("key_1_delete").performScrollTo().performClick()
        compose.onNodeWithTag("key_add").performScrollTo().performClick()
        assertThat(events).containsExactly(TranslationEvent.PreferKey("c"), TranslationEvent.AskDeleteKey("b"), TranslationEvent.AddKey).inOrder()
    }

    @Test
    fun theTestShowsTheTranslationAndWhatItUsed() {
        show(TranslationSamples.ready())
        scrollTo("test_button")
        compose.onNodeWithTag("test_result").performScrollTo().assertTextContains("Good morning, Senpai!", substring = true).assertTextContains("gemini-9-flash, 1.8 s, 838 tokens", substring = true)
        compose.onNodeWithTag("test_button").performScrollTo().performClick()
        assertThat(events).containsExactly(TranslationEvent.Test)
    }

    /** ROADMAP M07 AC: a retired model id shows a clear message and a picker prompt. */
    @Test
    fun aRetiredModelIsNamedAndOffersThePicker() {
        show(TranslationSamples.modelGone())
        scrollTo("model_gone")
        compose.onNodeWithTag("model_gone").assertTextContains("The model gemini-8-flash is no longer available. Pick another one.")
        compose.onNodeWithTag("test_button").assertIsNotEnabled()
        compose.onNodeWithTag("model_pick_another").performScrollTo().performClick()
        assertThat(events).containsExactly(TranslationEvent.OpenPicker)
    }

    @Test
    fun thePickerListsGroupsAndChooses() {
        show(TranslationSamples.ready().copy(pickerOpen = true))
        compose.onNodeWithTag("model_auto").assertIsSelected().assertTextContains("Now: Gemini Flash Latest")
        listOf("Always the newest", "Stable", "Preview").forEach { assertWithMessage(it).that(compose.onAllNodes(hasText(it)).fetchSemanticsNodes()).hasSize(1) }
        compose.onNodeWithTag("models_refresh").performClick()
        compose.onNodeWithTag("model_gemini-9-flash-lite").performScrollTo().performClick()
        assertThat(events).containsExactly(TranslationEvent.RefreshModels, TranslationEvent.Choose("gemini-9-flash-lite")).inOrder()
    }

    @Test
    fun offlineModeIsShownAndTheTestIsOff() {
        show(TranslationSamples.offline())
        compose.onNodeWithTag("translation_offline").assert(hasAnyDescendant(hasText("Offline mode is on")))
        scrollTo("test_button")
        compose.onNodeWithTag("test_button").assertIsNotEnabled()
    }

    @Test
    fun honorificsAndTokenUse() {
        show(TranslationSamples.ready())
        scrollTo("honorifics_adapt")
        compose.onNodeWithTag("honorifics_adapt").performClick()
        scrollTo("use_reset")
        compose.onNodeWithTag("use_today").assert(hasAnyDescendant(hasText("3 requests, 2,140 tokens in, 610 tokens out")))
        compose.onNodeWithTag("use_reset").assertIsEnabled().performClick()
        assertThat(events).containsExactly(TranslationEvent.SetHonorifics(HonorificPolicy.ADAPT), TranslationEvent.ResetUse).inOrder()
    }

    /** M08: every route in words, and a warning when "only this phone" has nothing to translate with. */
    @Test
    fun theRouteCanBeChosen() {
        show(TranslationSamples.deviceMissing())
        compose.onNodeWithTag("route_device_only").assertIsSelected().assertTextContains("No text is ever sent to Google.")
        compose.onNodeWithTag("route_problem").assertTextContains("nothing can be translated", substring = true)
        compose.onNodeWithTag("route_automatic").performScrollTo().performClick()
        assertThat(events).containsExactly(TranslationEvent.SetRoute(TranslationRoute.AUTOMATIC))
        scrollTo("device_storage")
        compose.onNodeWithTag("device_storage").performScrollTo().performClick()
        assertThat(storageOpened).isEqualTo(1)
    }

    @Test
    fun theDeviceTestShowsWhereItRanAndHowFast() {
        show(TranslationSamples.device())
        assertThat(count("route_problem")).isEqualTo(0)
        scrollTo("device_test_result")
        compose.onNodeWithTag("device_test_result").performScrollTo().assertTextContains("Graphics processor, loaded in 3.4 s, 48 tokens a second")
        compose.onNodeWithTag("device_test").performScrollTo().performClick()
        assertThat(events).containsExactly(TranslationEvent.TestDevice)
    }

    @Test
    fun severalDeviceModelsAndTheCpuFallback() {
        show(TranslationSamples.deviceModels())
        scrollTo("device_model_sample-large")
        compose.onNodeWithTag("device_model_gemma-4-e2b").assertIsSelected()
        compose.onNodeWithTag("device_model_sample-large").performScrollTo().performClick()
        compose.onNodeWithTag("device_gpu").performScrollTo().performClick()
        compose.onNodeWithTag("device_test_result").performScrollTo().assertTextContains("did not work with this model", substring = true)
        assertThat(events).containsExactly(TranslationEvent.ChooseDevice("sample-large"), TranslationEvent.SetCpuOnly(true)).inOrder()
    }

    @Test
    fun everyFailureHasItsOwnWords() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        val texts = ProviderFailure.Reason.entries.associateWith { failureText(c, ProviderFailure(it, detail = "x-1")) }
        texts.forEach { (r, t) -> assertWithMessage(r.name).that(t.length).isGreaterThan(15) }
        assertThat(texts.values.toSet().size).isAtLeast(texts.size - 1)
    }

    private companion object {
        const val KEY = "typed-key-0123456789-abcdef"
    }
}

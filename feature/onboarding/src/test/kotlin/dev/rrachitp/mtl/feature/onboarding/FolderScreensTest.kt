package dev.rrachitp.mtl.feature.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.FolderInspection
import dev.rrachitp.mtl.core.model.MihonFolderKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M03.ui.onboarding: each kind of picked folder gets its own explanation; only Mihon's folder can continue. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class FolderScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private fun check(kind: MihonFolderKind) = FolderInspection(kind, 2, kind == MihonFolderKind.MIHON_ROOT, true, "Picked")

    @Test
    fun everyResultKindHasACard() {
        var state by mutableStateOf(FolderUiState())
        compose.setContent { MtlTheme { MihonFolderScreen(state, {}, {}) } }
        val tags = mapOf(
            MihonFolderKind.MIHON_ROOT to "folder_ok",
            MihonFolderKind.DOWNLOADS_FOLDER to "folder_downloads",
            MihonFolderKind.LOCAL_FOLDER to "folder_local",
            MihonFolderKind.NOT_MIHON to "folder_not_mihon",
            MihonFolderKind.UNREADABLE to "folder_unreadable",
        )
        for ((kind, tag) in tags) {
            state = FolderUiState(check = check(kind))
            compose.onNodeWithTag(tag).assertIsDisplayed()
        }
        state = FolderUiState("Mihon", FolderAccess.LOST)
        compose.onNodeWithTag("folder_lost").assertIsDisplayed()
    }

    @Test
    fun onboardingContinuesOnlyForMihonsFolder() {
        var state by mutableStateOf(FolderUiState())
        var later = 0
        var cont = 0
        compose.setContent { MtlTheme { OnboardingScreen(state, {}, { later++ }, { cont++ }) } }
        compose.onNodeWithTag("onboarding_later").performScrollTo().performClick()
        state = FolderUiState(check = check(MihonFolderKind.NOT_MIHON))
        compose.onNodeWithTag("onboarding_choose").performScrollTo().assertIsDisplayed()
        state = FolderUiState("Mihon", FolderAccess.OK, check = check(MihonFolderKind.MIHON_ROOT))
        compose.onNodeWithTag("onboarding_continue").performScrollTo().performClick()
        assertThat(later to cont).isEqualTo(1 to 1)
    }
}

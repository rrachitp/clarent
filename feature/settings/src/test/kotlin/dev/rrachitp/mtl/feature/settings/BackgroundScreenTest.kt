package dev.rrachitp.mtl.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.model.BackgroundSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** M11.ui.background: the switches show the settings and change them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BackgroundScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun switches() {
        val set = ArrayList<Pair<BackgroundOption, Boolean>>()
        var state by mutableStateOf(BackgroundSettings(chargingOnly = true))
        compose.setContent { MtlTheme { BackgroundScreen(state, onSet = { o, on -> set += o to on }, onBack = {}) } }
        compose.onNodeWithTag("background_auto").assertIsOff().performClick()
        compose.onNodeWithTag("background_charging").assertIsOn().performClick()
        compose.onNodeWithTag("background_list").performScrollToNode(hasTestTag("background_wifi"))
        compose.onNodeWithTag("background_wifi").assertIsOff().performClick()
        assertThat(set).containsExactly(BackgroundOption.AUTO_TRANSLATE to true, BackgroundOption.CHARGING_ONLY to false, BackgroundOption.WIFI_ONLY to true).inOrder()
        state = BackgroundSettings(autoTranslate = true)
        compose.onNodeWithTag("background_list").performScrollToNode(hasTestTag("background_auto"))
        compose.onNodeWithTag("background_auto").assertIsOn()
        compose.onNodeWithTag("background_charging").assertIsOff()
    }
}

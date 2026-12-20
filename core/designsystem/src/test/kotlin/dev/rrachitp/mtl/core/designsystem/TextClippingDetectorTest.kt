package dev.rrachitp.mtl.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.designsystem.component.allowTruncation
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.core.testing.findClippedText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Proves the no-clipped-text check used by every screenshot test really finds clipped text. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class TextClippingDetectorTest {
    @get:Rule
    val compose = createComposeRule()

    private val long = "A sentence that is far too long to fit in the little box it was given"

    private fun problems(content: @androidx.compose.runtime.Composable () -> Unit): List<String> {
        compose.setContent { MtlTheme { Column { content() } } }
        compose.waitForIdle()
        return compose.findClippedText()
    }

    @Test
    fun textThatFitsPasses() {
        // A long text that wraps onto more lines is fine.
        assertThat(
            problems {
                Text("Short", Modifier.testTag("t"))
                Text(long, Modifier.width(120.dp))
            },
        ).isEmpty()
    }

    @Test
    fun textInATooShortBoxIsFound() {
        val p = problems { Box(Modifier.width(120.dp).height(20.dp)) { Text(long) } }
        assertThat(p.single()).contains("too tall")
    }

    @Test
    fun ellipsizedTextIsFound() {
        assertThat(problems { Text(long, Modifier.width(120.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }.single())
            .contains("ellipsis")
    }

    @Test
    fun textCutAfterMaxLinesIsFound() {
        assertThat(problems { Text(long, Modifier.width(120.dp), maxLines = 2, overflow = TextOverflow.Clip) }.single())
            .contains("cut after")
    }

    @Test
    fun textThatDoesNotWrapAndIsTooWideIsFound() {
        assertThat(problems { Text(long, Modifier.width(120.dp), softWrap = false, overflow = TextOverflow.Clip) }).hasSize(1)
    }

    @Test
    fun allowedTruncationIsIgnored() {
        assertThat(problems { Text(long, Modifier.width(120.dp).allowTruncation(), maxLines = 1, overflow = TextOverflow.Ellipsis) }).isEmpty()
    }
}

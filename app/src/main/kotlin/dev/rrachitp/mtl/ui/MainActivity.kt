package dev.rrachitp.mtl.ui

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.rrachitp.mtl.core.designsystem.theme.LocalThemeInfo
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.ui.shell.AppShell

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            val theme = state.theme
            if (theme != null) {
                MtlTheme(settings = theme) {
                    val dark = LocalThemeInfo.current.isDark
                    // The app's own light/dark choice can differ from the system's, so system bar icons follow it.
                    LaunchedEffect(dark) {
                        val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                    }
                    AppShell(
                        showCrashNotice = state.showCrashNotice,
                        onDismissCrashNotice = viewModel::dismissCrashNotice,
                    )
                }
            }
        }
    }
}

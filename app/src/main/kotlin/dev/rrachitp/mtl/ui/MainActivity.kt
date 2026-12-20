package dev.rrachitp.mtl.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.rrachitp.mtl.ui.shell.AppShell
import dev.rrachitp.mtl.ui.theme.MtlTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            MtlTheme {
                AppShell(
                    showCrashNotice = state.showCrashNotice,
                    onDismissCrashNotice = viewModel::dismissCrashNotice,
                )
            }
        }
    }
}

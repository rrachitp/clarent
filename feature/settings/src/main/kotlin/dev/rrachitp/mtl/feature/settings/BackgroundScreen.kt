package dev.rrachitp.mtl.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.BackgroundSettingsRepository
import dev.rrachitp.mtl.core.data.TranslationQueue
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroup
import dev.rrachitp.mtl.core.designsystem.component.SettingsSwitchRow
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.BackgroundSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class BackgroundOption { AUTO_TRANSLATE, CHARGING_ONLY, WIFI_ONLY }

@HiltViewModel
class BackgroundViewModel
@Inject
constructor(
    private val repository: BackgroundSettingsRepository,
    private val queue: TranslationQueue,
) : ViewModel() {
    /** null until the stored settings are loaded. */
    val state: StateFlow<BackgroundSettings?> = repository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun set(
        option: BackgroundOption,
        on: Boolean,
    ) {
        viewModelScope.launch {
            when (option) {
                BackgroundOption.AUTO_TRANSLATE -> {
                    repository.setAutoTranslate(on)
                    queue.autoTranslateChanged()
                }

                BackgroundOption.CHARGING_ONLY -> repository.setChargingOnly(on)

                BackgroundOption.WIFI_ONLY -> repository.setWifiOnly(on)
            }
            // Chapters that waited for a charger or Wi-Fi may go on now.
            if (option != BackgroundOption.AUTO_TRANSLATE && !on) queue.resume()
        }
    }
}

@Composable
fun BackgroundSettingsRoute(
    onBack: () -> Unit,
    viewModel: BackgroundViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Only for the notifications: chapters are translated either way.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    BackgroundScreen(
        state,
        onSet = { option, on ->
            if (option == BackgroundOption.AUTO_TRANSLATE && on && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.set(option, on)
        },
        onBack = onBack,
    )
}

/** Settings > Background (M11): auto-translate, and when the queue may work. */
@Composable
fun BackgroundScreen(
    state: BackgroundSettings?,
    onSet: (BackgroundOption, Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.testTag("screen_settings_background"),
        topBar = { MtlTopAppBar(stringResource(R.string.settings_background), onBack = onBack) },
    ) { padding ->
        if (state == null) return@Scaffold
        LazyColumn(Modifier.padding(padding).testTag("background_list")) {
            item {
                SettingsGroup(stringResource(R.string.background_group_auto)) {
                    item {
                        SettingsSwitchRow(
                            stringResource(R.string.background_auto),
                            state.autoTranslate,
                            { onSet(BackgroundOption.AUTO_TRANSLATE, it) },
                            Modifier.testTag("background_auto"),
                            stringResource(R.string.background_auto_summary),
                        )
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.background_auto_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.m),
                )
            }
            item {
                SettingsGroup(stringResource(R.string.background_group_when)) {
                    item {
                        SettingsSwitchRow(
                            stringResource(R.string.background_charging),
                            state.chargingOnly,
                            { onSet(BackgroundOption.CHARGING_ONLY, it) },
                            Modifier.testTag("background_charging"),
                            stringResource(R.string.background_charging_summary),
                        )
                    }
                    item {
                        SettingsSwitchRow(
                            stringResource(R.string.background_wifi),
                            state.wifiOnly,
                            { onSet(BackgroundOption.WIFI_ONLY, it) },
                            Modifier.testTag("background_wifi"),
                            stringResource(R.string.background_wifi_summary),
                        )
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.background_pause_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l),
                )
            }
        }
    }
}

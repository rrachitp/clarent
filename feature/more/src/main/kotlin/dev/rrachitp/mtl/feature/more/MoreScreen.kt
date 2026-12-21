package dev.rrachitp.mtl.feature.more

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.rrachitp.mtl.core.designsystem.component.MoreHeader
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.component.SettingsSwitchRow
import dev.rrachitp.mtl.core.navigation.MoreKey
import dev.rrachitp.mtl.core.navigation.Navigator
import dev.rrachitp.mtl.core.navigation.SettingsKey
import dev.rrachitp.mtl.core.designsystem.R as DsR

/** App identity shown in the More header; it comes from the app module (brand.properties). */
data class AppIdentity(
    val name: String,
    val version: String,
    @param:DrawableRes val icon: Int,
)

fun EntryProviderScope<NavKey>.moreEntries(
    identity: AppIdentity,
    navigator: Navigator,
    /** The offline switch's state and its action, from the app (Hilt) or a test. */
    offline: @Composable () -> OfflineControl,
) {
    entry<MoreKey> {
        MoreScreen(identity = identity, offline = offline(), onOpenSettings = { navigator.navigate(SettingsKey) })
    }
}

data class OfflineControl(
    val on: Boolean,
    val onChange: (Boolean) -> Unit,
)

@Composable
fun offlineControl(viewModel: MoreViewModel = hiltViewModel()): OfflineControl {
    val on by viewModel.offline.collectAsStateWithLifecycle()
    return OfflineControl(on, viewModel::setOffline)
}

/** The More tab (Mihon style): header, quick switches, then rows to the rest of the app. */
@Composable
fun MoreScreen(
    identity: AppIdentity,
    offline: OfflineControl,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val later = stringResource(R.string.more_coming_later)
    Scaffold(modifier.testTag("screen_more")) { padding ->
        LazyColumn(Modifier.padding(padding).testTag("more_list")) {
            item {
                MoreHeader(
                    icon = painterResource(identity.icon),
                    title = identity.name,
                    subtitle = stringResource(R.string.more_version, identity.version),
                )
            }
            item {
                SettingsSwitchRow(
                    title = stringResource(R.string.more_offline),
                    subtitle = stringResource(if (offline.on) R.string.more_offline_on else R.string.more_offline_off),
                    icon = painterResource(DsR.drawable.ic_ms_cloud_off),
                    checked = offline.on,
                    onCheckedChange = offline.onChange,
                    modifier = Modifier.testTag("more_offline"),
                )
            }
            item {
                SettingsRow(
                    title = stringResource(R.string.more_settings),
                    icon = painterResource(DsR.drawable.ic_ms_settings),
                    iconTint = MaterialTheme.colorScheme.primary,
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag("more_settings"),
                )
            }
            val disabled =
                listOf(
                    R.string.more_statistics to DsR.drawable.ic_ms_bar_chart,
                    R.string.more_logs to DsR.drawable.ic_ms_article,
                    R.string.more_help to DsR.drawable.ic_ms_help,
                    R.string.more_about to DsR.drawable.ic_ms_info,
                )
            disabled.forEach { (title, icon) ->
                item {
                    SettingsRow(title = stringResource(title), subtitle = later, icon = painterResource(icon), enabled = false)
                }
            }
        }
    }
}

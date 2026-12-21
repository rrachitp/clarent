package dev.rrachitp.mtl.feature.translation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroup
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.component.SettingsSwitchRow
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.TranslationRoute
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.translate.ondevice.DeviceCheckOutcome
import dev.rrachitp.mtl.core.designsystem.R as DsR

/** Which engine translates what (M08). */
@Composable
internal fun RouteGroup(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
) {
    SettingsGroup(stringResource(R.string.translation_route_group)) {
        item {
            Column(Modifier.padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.s).selectableGroup()) {
                TranslationRoute.entries.forEach { r ->
                    val (title, summary) =
                        when (r) {
                            TranslationRoute.AUTOMATIC -> R.string.translation_route_auto to R.string.translation_route_auto_summary
                            TranslationRoute.GEMINI_FIRST -> R.string.translation_route_gemini to R.string.translation_route_gemini_summary
                            TranslationRoute.DEVICE_FIRST -> R.string.translation_route_device to R.string.translation_route_device_summary
                            TranslationRoute.DEVICE_ONLY -> R.string.translation_route_only to R.string.translation_route_only_summary
                        }
                    Choice(stringResource(title), stringResource(summary), state.route == r, "route_${r.name.lowercase()}") { onEvent(TranslationEvent.SetRoute(r)) }
                }
                if (state.route == TranslationRoute.DEVICE_ONLY && state.device.inUse == null) {
                    Problem(stringResource(R.string.translation_route_only_problem), Modifier.padding(vertical = Tokens.spacing.s).testTag("route_problem"))
                }
            }
        }
    }
}

/** The on-device model: which one, GPU or CPU, and a test (M08). */
@Composable
internal fun DeviceGroup(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
    onOpenStorage: () -> Unit,
) {
    val d = state.device
    SettingsGroup(stringResource(R.string.translation_device_group)) {
        item { Note(stringResource(R.string.translation_device_explain), Modifier.padding(Tokens.spacing.l)) }
        if (d.inUse == null) {
            item {
                Column(Modifier.fillMaxWidth().padding(Tokens.spacing.l).testTag("device_none"), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
                    Text(stringResource(if (d.downloading) R.string.translation_device_downloading else R.string.translation_device_none), style = MaterialTheme.typography.bodyLarge)
                    FilledTonalButton(onClick = onOpenStorage, modifier = Modifier.testTag("device_storage")) {
                        Text(stringResource(if (d.downloading) R.string.translation_device_see else R.string.translation_device_get))
                    }
                }
            }
        } else {
            if (d.models.size == 1) {
                item { SettingsRow(stringResource(R.string.translation_model_title), subtitle = d.inUse!!.name, icon = painterResource(DsR.drawable.ic_ms_translate), modifier = Modifier.testTag("device_model")) }
            } else {
                item {
                    Column(Modifier.padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.s).selectableGroup()) {
                        Text(stringResource(R.string.translation_model_title), style = MaterialTheme.typography.bodyLarge)
                        d.models.forEach { m -> Choice(m.name, null, m == d.inUse, "device_model_${m.id}") { onEvent(TranslationEvent.ChooseDevice(m.id)) } }
                    }
                }
            }
            item {
                SettingsSwitchRow(
                    title = stringResource(R.string.translation_device_gpu),
                    subtitle = stringResource(R.string.translation_device_gpu_summary),
                    checked = !d.cpuOnly,
                    onCheckedChange = { onEvent(TranslationEvent.SetCpuOnly(!it)) },
                    icon = painterResource(DsR.drawable.ic_ms_tune),
                    modifier = Modifier.testTag("device_gpu"),
                )
            }
            item { DeviceTest(state, onEvent) }
        }
    }
}

@Composable
private fun DeviceTest(
    state: TranslationUiState,
    onEvent: (TranslationEvent) -> Unit,
) {
    val testing = state.busy == Busy.TESTING_DEVICE
    Column(Modifier.fillMaxWidth().padding(Tokens.spacing.l), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
        Note(stringResource(R.string.translation_device_test_explain))
        FilledTonalButton(onClick = { onEvent(TranslationEvent.TestDevice) }, enabled = state.busy == null, modifier = Modifier.testTag("device_test")) {
            Text(stringResource(if (testing) R.string.translation_test_running else R.string.translation_test_action))
        }
        if (testing) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (val c = state.deviceCheck) {
            is DeviceCheckOutcome.Works ->
                Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.testTag("device_test_result"), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.xs)) {
                    Text(c.source, style = MaterialTheme.typography.bodyMedium)
                    Text(c.english, style = MaterialTheme.typography.titleMedium)
                    Note(stringResource(R.string.translation_device_test_works, stringResource(backendName(c.backend)), seconds(c.loadMs), number(c.tokensPerSecond.toLong())))
                    if (c.fellBack) Note(stringResource(R.string.translation_device_fell_back))
                }

            is DeviceCheckOutcome.Fails -> Problem(failureText(LocalContext.current, c.failure), Modifier.testTag("device_test_failure"))

            null -> Unit
        }
    }
}

private fun backendName(a: Accelerator): Int = when (a) {
    Accelerator.GPU -> R.string.translation_backend_gpu
    Accelerator.NPU -> R.string.translation_backend_npu
    Accelerator.CPU, Accelerator.XNNPACK -> R.string.translation_backend_cpu
}

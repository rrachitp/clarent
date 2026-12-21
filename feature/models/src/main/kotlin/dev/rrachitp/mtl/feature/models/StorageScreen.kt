package dev.rrachitp.mtl.feature.models

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rrachitp.mtl.core.designsystem.component.BadgeSpec
import dev.rrachitp.mtl.core.designsystem.component.BadgeTone
import dev.rrachitp.mtl.core.designsystem.component.LabelBadge
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.component.SettingsGroup
import dev.rrachitp.mtl.core.designsystem.component.SettingsRow
import dev.rrachitp.mtl.core.designsystem.component.SettingsSwitchRow
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.ml.runtime.CheckResult
import dev.rrachitp.mtl.ml.runtime.ModelEntry
import dev.rrachitp.mtl.ml.runtime.download.DownloadFailure
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.ml.runtime.manifest.ManifestSource
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.session.AcceleratorPreference
import dev.rrachitp.mtl.core.designsystem.R as DsR

/** Downloads from this size on show a notification (the same limit as the download itself uses). */
private const val NOTIFY_FROM_BYTES = 100L * 1024 * 1024

/** Settings > Storage (Hilt-backed). */
@Composable
fun StorageRoute(
    onBack: () -> Unit,
    viewModel: StorageViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Only for the progress in the notification: the download runs either way.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    StorageScreen(
        state,
        onEvent = { e ->
            val big = e is StorageEvent.Download && (state.models.firstOrNull { it.spec.id == e.id }?.spec?.sizeBytes ?: 0) >= NOTIFY_FROM_BYTES
            if (big && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.onEvent(e)
        },
        onBack = onBack,
    )
}

/** Stateless Storage screen: models (download, cancel, check, delete), download settings, disk use. */
@Composable
fun StorageScreen(
    state: StorageUiState,
    onEvent: (StorageEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Scaffold(
        modifier = modifier.testTag("screen_settings_storage"),
        topBar = { MtlTopAppBar(stringResource(R.string.storage_title), onBack = onBack) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).testTag("storage_list")) {
            item(key = "models") {
                SettingsGroup(stringResource(R.string.storage_models_group)) {
                    item {
                        Text(
                            stringResource(R.string.storage_models_explain),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(Tokens.spacing.l),
                        )
                    }
                    state.models.forEach { m ->
                        item { ModelCard(m, state.checking.contains(m.spec.id), state.checks[m.spec.id], onEvent) }
                    }
                }
            }
            item(key = "settings") {
                SettingsGroup(stringResource(R.string.storage_downloads_group)) {
                    item {
                        SettingsSwitchRow(
                            title = stringResource(R.string.wifi_only_title),
                            subtitle = stringResource(R.string.wifi_only_summary),
                            checked = state.prefs.wifiOnly,
                            onCheckedChange = { onEvent(StorageEvent.SetWifiOnly(it)) },
                            icon = painterResource(DsR.drawable.ic_ms_download),
                            modifier = Modifier.testTag("storage_wifi_only"),
                        )
                    }
                    item {
                        SettingsSwitchRow(
                            title = stringResource(R.string.acceleration_title),
                            subtitle = stringResource(R.string.acceleration_summary),
                            checked = state.prefs.accelerator == AcceleratorPreference.AUTO,
                            onCheckedChange = { onEvent(StorageEvent.SetAcceleration(it)) },
                            icon = painterResource(DsR.drawable.ic_ms_tune),
                            modifier = Modifier.testTag("storage_acceleration"),
                        )
                    }
                }
            }
            item(key = "usage") {
                val u = state.usage
                SettingsGroup(stringResource(R.string.storage_usage_group), Modifier.testTag("storage_usage")) {
                    if (u == null) {
                        item { SettingsRow(stringResource(R.string.usage_loading)) }
                    } else {
                        item { UsageRow(R.string.usage_models, u.modelsBytes, "usage_models") }
                        if (u.partialBytes > 0) item { UsageRow(R.string.usage_partial, u.partialBytes, "usage_partial") }
                        item {
                            SettingsRow(
                                title = stringResource(R.string.usage_covers),
                                subtitle = size(context, u.coverCacheBytes) + " · " + stringResource(R.string.usage_covers_summary),
                                modifier = Modifier.testTag("usage_covers"),
                                trailing = {
                                    TextButton(onClick = { onEvent(StorageEvent.ClearCoverCache) }, enabled = u.coverCacheBytes > 0, modifier = Modifier.testTag("usage_covers_clear")) {
                                        Text(stringResource(R.string.action_clear))
                                    }
                                },
                            )
                        }
                        if (u.llmCacheBytes > 0) {
                            item {
                                SettingsRow(
                                    title = stringResource(R.string.usage_llm_cache),
                                    subtitle = size(context, u.llmCacheBytes) + " · " + stringResource(R.string.usage_llm_cache_summary),
                                    modifier = Modifier.testTag("usage_llm_cache"),
                                    trailing = { TextButton(onClick = { onEvent(StorageEvent.ClearLlmCache) }, modifier = Modifier.testTag("usage_llm_cache_clear")) { Text(stringResource(R.string.action_clear)) } },
                                )
                            }
                        }
                        item { UsageRow(R.string.usage_logs, u.logBytes, "usage_logs") }
                        item { UsageRow(R.string.usage_free, u.freeBytes, "usage_free") }
                    }
                }
            }
            item(key = "source") {
                Text(
                    sourceText(state.source),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.source is ManifestSource.OverrideRejected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.l).testTag("storage_source"),
                )
            }
        }
    }
    val deleting = state.models.firstOrNull { it.spec.id == state.confirmDelete }
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { onEvent(StorageEvent.DismissDelete) },
            title = { Text(stringResource(R.string.delete_title, deleting.spec.name)) },
            text = { Text(stringResource(R.string.delete_body, size(context, deleting.installed?.sizeBytes ?: deleting.spec.sizeBytes))) },
            confirmButton = {
                TextButton(onClick = { onEvent(StorageEvent.ConfirmDelete) }, modifier = Modifier.testTag("delete_confirm")) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { onEvent(StorageEvent.DismissDelete) }, modifier = Modifier.testTag("delete_dismiss")) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun UsageRow(
    title: Int,
    bytes: Long,
    tag: String,
) {
    SettingsRow(title = stringResource(title), subtitle = size(LocalContext.current, bytes), modifier = Modifier.testTag(tag))
}

@Composable
private fun ModelCard(
    m: ModelEntry,
    checking: Boolean,
    check: CheckResult?,
    onEvent: (StorageEvent) -> Unit,
) {
    val context = LocalContext.current
    val id = m.spec.id
    val dl = m.download
    Column(
        Modifier.fillMaxWidth().padding(Tokens.spacing.l).testTag("model_$id"),
        verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.m)) {
            Column(Modifier.weight(1f)) {
                Text(m.spec.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.model_details, purposeText(m.spec.purpose), size(context, m.spec.sizeBytes), m.spec.licence),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(stringResource(R.string.model_version, m.installed?.version ?: m.spec.version), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LabelBadge(badge(m), Modifier.testTag("model_${id}_status"))
        }
        if (dl is DownloadState.Running) {
            val p = if (dl.total > 0) (dl.bytes.toFloat() / dl.total).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.model_progress, size(context, dl.bytes), size(context, dl.total)), style = MaterialTheme.typography.bodySmall)
        }
        val message = message(m, checking, check)
        if (message != null) {
            Text(
                message.first,
                style = MaterialTheme.typography.bodyMedium,
                color = if (message.second) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("model_${id}_message"),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.s), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.xs)) {
            when {
                dl is DownloadState.Running || dl is DownloadState.Queued ->
                    OutlinedButton(onClick = { onEvent(StorageEvent.Cancel(id)) }, modifier = Modifier.testTag("model_${id}_cancel")) { Text(stringResource(R.string.action_cancel)) }

                m.installed == null || m.updateAvailable -> {
                    val label = if (m.updateAvailable) {
                        R.string.action_update
                    } else if (dl is DownloadState.Failed) {
                        R.string.action_retry
                    } else {
                        R.string.action_download
                    }
                    FilledTonalButton(onClick = { onEvent(StorageEvent.Download(id)) }, modifier = Modifier.testTag("model_${id}_download")) { Text(stringResource(label)) }
                }
            }
            if (m.installed != null) {
                OutlinedButton(onClick = { onEvent(StorageEvent.Check(id)) }, enabled = !checking, modifier = Modifier.testTag("model_${id}_check")) { Text(stringResource(R.string.action_check)) }
                TextButton(onClick = { onEvent(StorageEvent.AskDelete(id)) }, modifier = Modifier.testTag("model_${id}_delete")) { Text(stringResource(R.string.action_delete)) }
            }
        }
    }
}

@Composable
private fun badge(m: ModelEntry): BadgeSpec = when (m.download) {
    is DownloadState.Running -> BadgeSpec(stringResource(R.string.badge_downloading), BadgeTone.TERTIARY, stringResource(R.string.badge_downloading_desc))

    is DownloadState.Queued -> BadgeSpec(stringResource(R.string.badge_waiting), BadgeTone.NEUTRAL, stringResource(R.string.badge_waiting_desc))

    is DownloadState.Failed -> BadgeSpec(stringResource(R.string.badge_failed), BadgeTone.TERTIARY, stringResource(R.string.badge_failed_desc))

    DownloadState.None ->
        when {
            m.installed == null -> BadgeSpec(stringResource(R.string.badge_not_downloaded), BadgeTone.NEUTRAL, stringResource(R.string.badge_not_downloaded_desc))
            m.updateAvailable -> BadgeSpec(stringResource(R.string.badge_update), BadgeTone.TERTIARY, stringResource(R.string.badge_update_desc))
            else -> BadgeSpec(stringResource(R.string.badge_installed), BadgeTone.PRIMARY, stringResource(R.string.badge_installed_desc))
        }
}

/** The line under a model, and whether it is an error. */
@Composable
private fun message(
    m: ModelEntry,
    checking: Boolean,
    check: CheckResult?,
): Pair<String, Boolean>? {
    val context = LocalContext.current
    if (checking) return stringResource(R.string.check_running) to false
    when (val d = m.download) {
        is DownloadState.Queued ->
            return when {
                d.lastFailure != null -> failureText(context, d.lastFailure!!) + " " + stringResource(R.string.model_retrying_soon, d.retry + 1)
                d.retry > 0 -> stringResource(R.string.model_retrying, d.retry + 1)
                d.wifiOnly -> stringResource(R.string.model_waiting_wifi)
                else -> stringResource(R.string.model_waiting_network)
            } to false

        is DownloadState.Failed -> return failureText(context, d.failure) to true

        else -> Unit
    }
    if (check != null) return checkText(context, check)
    if (m.updateAvailable) return stringResource(R.string.model_update_available, m.spec.version) to false
    return null
}

private fun failureText(
    c: Context,
    f: DownloadFailure,
): String = when (f) {
    is DownloadFailure.Http -> if (f.code == 404 || f.code == 410) c.getString(R.string.fail_http_missing, f.code) else c.getString(R.string.fail_http, f.code)
    is DownloadFailure.Network -> c.getString(R.string.fail_network, f.message.substringBefore(':'))
    is DownloadFailure.Checksum -> c.getString(R.string.fail_checksum)
    is DownloadFailure.Size -> c.getString(R.string.fail_size, size(c, f.got), size(c, f.expected))
    is DownloadFailure.NoSpace -> c.getString(R.string.fail_space, size(c, f.neededBytes), size(c, f.freeBytes))
    DownloadFailure.Offline -> c.getString(R.string.fail_offline)
    is DownloadFailure.NotHttps -> c.getString(R.string.fail_https)
}

/** Check result text; the refusal explains why in words (ROADMAP M04: "tells the user why"). */
internal fun checkText(
    c: Context,
    r: CheckResult,
): Pair<String, Boolean> {
    val mb = 1024L * 1024
    return when (r) {
        is CheckResult.Loaded -> {
            val parts = mutableListOf(c.getString(R.string.check_loaded, acceleratorName(c, r.accelerator), r.loadMs.toInt()))
            if (r.fallbacks.isNotEmpty()) parts += c.getString(R.string.check_fallback, fallbackName(c, r.fallbacks.first()))
            when (r.selftestOk) {
                true -> parts += c.getString(R.string.check_selftest_ok)
                false -> parts += c.getString(R.string.check_selftest_wrong)
                null -> Unit
            }
            parts.joinToString(" ") to (r.selftestOk == false)
        }

        is CheckResult.Refused ->
            when (val x = r.refusal) {
                is LoadRefusal.DeviceTooSmall -> c.getString(R.string.refuse_device, size(c, x.requiredMb * mb), size(c, x.totalMb * mb))
                is LoadRefusal.NotEnoughFree -> c.getString(R.string.refuse_free, size(c, x.neededMb * mb), size(c, x.freeMb * mb))
                is LoadRefusal.SystemPressure -> c.getString(R.string.refuse_pressure)
            } to true

        is CheckResult.Failed -> c.getString(R.string.check_failed, r.errors.lastOrNull().orEmpty().take(160)) to true

        CheckResult.NotInstalled -> c.getString(R.string.check_not_installed) to true
    }
}

private fun acceleratorName(
    c: Context,
    a: Accelerator,
) = c.getString(
    when (a) {
        Accelerator.XNNPACK -> R.string.accelerator_xnnpack
        Accelerator.CPU -> R.string.accelerator_cpu
        Accelerator.GPU -> R.string.accelerator_gpu
        Accelerator.NPU -> R.string.accelerator_npu
    },
)

/** Errors start with the accelerator they came from ("GPU: ..."). */
private fun fallbackName(
    c: Context,
    error: String,
): String = Accelerator.entries.firstOrNull { it.name == error.substringBefore(':') }?.let { acceleratorName(c, it) } ?: c.getString(R.string.accelerator_xnnpack)

@Composable
private fun purposeText(p: ModelPurpose): String = stringResource(
    when (p) {
        ModelPurpose.SELFTEST -> R.string.purpose_selftest
        ModelPurpose.DETECTION -> R.string.purpose_detection
        ModelPurpose.OCR -> R.string.purpose_ocr
        ModelPurpose.INPAINTING -> R.string.purpose_inpainting
        ModelPurpose.TRANSLATION -> R.string.purpose_translation
    },
)

@Composable
private fun sourceText(s: ManifestSource): String = when (s) {
    ManifestSource.Bundled -> stringResource(R.string.source_bundled)
    is ManifestSource.Override -> stringResource(R.string.source_override, s.replaced, s.added)
    is ManifestSource.OverrideRejected -> stringResource(R.string.source_rejected, s.reason)
}

/** "262 kB" with a no-break space, so a size never wraps between the number and its unit (200% font). */
internal fun size(
    c: Context,
    bytes: Long,
): String = Formatter.formatShortFileSize(c, bytes).replace(' ', '\u00A0')

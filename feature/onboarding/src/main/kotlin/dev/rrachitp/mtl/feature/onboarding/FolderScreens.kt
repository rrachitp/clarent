package dev.rrachitp.mtl.feature.onboarding

import android.content.ActivityNotFoundException
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rrachitp.mtl.core.designsystem.component.MtlTopAppBar
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.FolderInspection
import dev.rrachitp.mtl.core.model.MihonFolderKind
import dev.rrachitp.mtl.core.designsystem.R as DsR

/** Where the picker starts: Mihon's default folder on the phone's main storage (if it exists there). */
private val PICKER_START: Uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Mihon")

/** Opens the system folder picker (SAF). Returns a launcher; the picked tree URI goes to [onPicked]. */
@Composable
fun rememberFolderPicker(onPicked: (String?) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { onPicked(it?.toString()) }
    return {
        try {
            launcher.launch(PICKER_START)
        } catch (_: ActivityNotFoundException) {
            // No DocumentsUI (very unusual); treated like a cancelled pick.
            onPicked(null)
        }
    }
}

/** First run: what the app does, then the folder step. "Later" skips; the Library asks again. */
@Composable
fun OnboardingRoute(
    onDone: () -> Unit,
    viewModel: MihonFolderViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pick = rememberFolderPicker(viewModel::onPicked)
    OnboardingScreen(
        state = state,
        onChoose = pick,
        onLater = {
            viewModel.finishOnboarding()
            onDone()
        },
        onContinue = {
            viewModel.finishOnboarding()
            onDone()
        },
    )
}

@Composable
fun OnboardingScreen(
    state: FolderUiState,
    onChoose: () -> Unit,
    onLater: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(modifier.testTag("screen_onboarding")) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tokens.spacing.xl, vertical = Tokens.spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.spacing.l),
        ) {
            Icon(painterResource(DsR.drawable.ic_ms_translate), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
            Text(stringResource(R.string.onb_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.widthIn(max = 560.dp))
            Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.m)) {
                Point(DsR.drawable.ic_ms_folder_open, stringResource(R.string.onb_point_read))
                Point(DsR.drawable.ic_ms_translate, stringResource(R.string.onb_point_translate))
                Point(DsR.drawable.ic_ms_collections_bookmark, stringResource(R.string.onb_point_save))
                Point(DsR.drawable.ic_ms_info, stringResource(R.string.onb_point_cbz))
            }
            FolderStatus(state, Modifier.widthIn(max = 560.dp))
            if (state.accepted) {
                Button(onClick = onContinue, modifier = Modifier.testTag("onboarding_continue")) { Text(stringResource(R.string.onb_continue)) }
            } else {
                Button(onClick = onChoose, enabled = !state.checking, modifier = Modifier.testTag("onboarding_choose")) {
                    Text(stringResource(if (state.check == null) R.string.onb_choose else R.string.folder_choose_again))
                }
                TextButton(onClick = onLater, modifier = Modifier.testTag("onboarding_later")) { Text(stringResource(R.string.onb_later)) }
            }
        }
    }
}

/** Settings > Library & Mihon folder, and the Library's "choose folder" action. */
@Composable
fun MihonFolderRoute(
    onBack: () -> Unit,
    viewModel: MihonFolderViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pick = rememberFolderPicker(viewModel::onPicked)
    // A folder picked from here also completes onboarding (the user skipped it before).
    LaunchedEffect(state.accepted) { if (state.accepted) viewModel.finishOnboarding() }
    MihonFolderScreen(state, onChoose = pick, onBack = onBack)
}

@Composable
fun MihonFolderScreen(
    state: FolderUiState,
    onChoose: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.testTag("screen_mihon_folder"),
        topBar = { MtlTopAppBar(stringResource(R.string.folder_title), onBack = onBack) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(Tokens.spacing.l),
            verticalArrangement = Arrangement.spacedBy(Tokens.spacing.l),
        ) {
            Text(stringResource(R.string.folder_explain), style = MaterialTheme.typography.bodyLarge)
            FolderStatus(state)
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
                Button(onClick = onChoose, enabled = !state.checking, modifier = Modifier.testTag("folder_choose")) {
                    Text(stringResource(if (state.currentName == null) R.string.onb_choose else R.string.folder_choose_again))
                }
                if (state.accepted) OutlinedButton(onClick = onBack, modifier = Modifier.testTag("folder_done")) { Text(stringResource(R.string.folder_done)) }
            }
        }
    }
}

@Composable
private fun Point(
    icon: Int,
    text: String,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.m), verticalAlignment = Alignment.Top) {
        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

/** The current folder, the access state and the result for a just-picked folder (announced by TalkBack). */
@Composable
internal fun FolderStatus(
    state: FolderUiState,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s)) {
        if (state.currentName != null && state.check == null) {
            Text(stringResource(R.string.folder_current, state.currentName), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("folder_current"))
        }
        if (state.access == FolderAccess.LOST && state.check == null) {
            ResultCard(stringResource(R.string.folder_unreadable_title), stringResource(R.string.folder_access_lost), good = false, tag = "folder_lost")
        }
        if (state.checking) {
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.m), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text(stringResource(R.string.folder_checking))
            }
        }
        state.check?.let { CheckResult(it) }
    }
}

@Composable
private fun CheckResult(check: FolderInspection) {
    when (check.kind) {
        MihonFolderKind.MIHON_ROOT -> {
            val body = stringResource(R.string.folder_ok_body, check.name, check.sourceCount) +
                if (check.hasLocal) "" else "\n" + stringResource(R.string.folder_ok_no_local)
            ResultCard(stringResource(R.string.folder_ok_title), body, good = true, tag = "folder_ok")
        }

        MihonFolderKind.DOWNLOADS_FOLDER -> ResultCard(stringResource(R.string.folder_downloads_title), stringResource(R.string.folder_downloads_body), false, "folder_downloads")

        MihonFolderKind.LOCAL_FOLDER -> ResultCard(stringResource(R.string.folder_local_title), stringResource(R.string.folder_local_body), false, "folder_local")

        MihonFolderKind.NOT_MIHON -> ResultCard(stringResource(R.string.folder_not_mihon_title), stringResource(R.string.folder_not_mihon_body, check.name), false, "folder_not_mihon")

        MihonFolderKind.UNREADABLE -> ResultCard(stringResource(R.string.folder_unreadable_title), stringResource(R.string.folder_unreadable_body), false, "folder_unreadable")
    }
}

@Composable
private fun ResultCard(
    title: String,
    body: String,
    good: Boolean,
    tag: String,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = if (good) colors.primaryContainer else colors.errorContainer),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Row(Modifier.padding(Tokens.spacing.l), horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.m)) {
            // Icon and words carry the meaning; the colour only repeats it.
            Icon(
                painterResource(if (good) DsR.drawable.ic_ms_check else DsR.drawable.ic_ms_error),
                null,
                tint = if (good) colors.onPrimaryContainer else colors.onErrorContainer,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.spacing.xs)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = if (good) colors.onPrimaryContainer else colors.onErrorContainer)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = if (good) colors.onPrimaryContainer else colors.onErrorContainer)
            }
        }
    }
}

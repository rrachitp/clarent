package dev.rrachitp.mtl.ui.shell

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.rrachitp.mtl.R

/** Top-level destinations. Navigation 3 replaces this simple tab state in M02. */
enum class TopLevelDestination(
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
    @param:StringRes val emptyTitle: Int,
    @param:StringRes val emptyHint: Int,
) {
    LIBRARY(R.string.tab_library, R.drawable.ic_nav_library, R.string.empty_library_title, R.string.empty_library_hint),
    QUEUE(R.string.tab_queue, R.drawable.ic_nav_queue, R.string.empty_queue_title, R.string.empty_queue_hint),
    GLOSSARY(R.string.tab_glossary, R.drawable.ic_nav_glossary, R.string.empty_glossary_title, R.string.empty_glossary_hint),
    MORE(R.string.tab_more, R.drawable.ic_nav_more, R.string.empty_more_title, R.string.empty_more_hint),
}

/**
 * The app frame. [NavigationSuiteScaffold] shows a bottom bar on phones and a navigation rail on wider
 * screens automatically.
 */
@Composable
fun AppShell(
    showCrashNotice: Boolean,
    onDismissCrashNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var current by rememberSaveable { mutableStateOf(TopLevelDestination.LIBRARY) }
    NavigationSuiteScaffold(
        modifier = modifier,
        navigationSuiteItems = {
            TopLevelDestination.entries.forEach { dest ->
                item(
                    selected = dest == current,
                    onClick = { current = dest },
                    icon = { Icon(painterResource(dest.icon), contentDescription = null) },
                    label = { Text(stringResource(dest.label)) },
                    modifier = Modifier.testTag("nav_${dest.name.lowercase()}"),
                )
            }
        },
    ) {
        Scaffold { padding ->
            EmptyState(
                title = stringResource(current.emptyTitle),
                hint = stringResource(current.emptyHint),
                modifier =
                Modifier
                    .padding(padding)
                    .testTag("screen_${current.name.lowercase()}"),
            )
        }
    }
    if (showCrashNotice) {
        AlertDialog(
            onDismissRequest = onDismissCrashNotice,
            title = { Text(stringResource(R.string.crash_dialog_title)) },
            text = { Text(stringResource(R.string.crash_dialog_body)) },
            confirmButton = {
                TextButton(onClick = onDismissCrashNotice, modifier = Modifier.testTag("crash_dismiss")) {
                    Text(stringResource(R.string.crash_dialog_dismiss))
                }
            },
        )
    }
}

@Composable
fun EmptyState(
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            hint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

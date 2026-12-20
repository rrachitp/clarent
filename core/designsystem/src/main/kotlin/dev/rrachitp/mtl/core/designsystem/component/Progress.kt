package dev.rrachitp.mtl.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.rrachitp.mtl.core.designsystem.theme.Tokens
import kotlin.math.roundToInt

/** A running job (Queue tab): title, status text, a progress bar and an optional cancel button. */
@Composable
fun ProgressItem(
    title: String,
    status: String,
    progress: Float?,
    modifier: Modifier = Modifier,
    cancelLabel: String? = null,
    onCancel: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.m),
        verticalArrangement = Arrangement.spacedBy(Tokens.spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                val percent = progress?.let { " · ${(it.coerceIn(0f, 1f) * 100).roundToInt()}%" }.orEmpty()
                Text(status + percent, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onCancel != null && cancelLabel != null) TextButton(onClick = onCancel) { Text(cancelLabel) }
        }
        if (progress == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        }
    }
}

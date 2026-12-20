package dev.rrachitp.mtl.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.rrachitp.mtl.core.designsystem.theme.Tokens

/**
 * A settings row: icon + title + subtitle (Mihon style). [onClick] null means the row is informational.
 * Disabled rows are dimmed and not clickable; their subtitle should say why.
 */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: Painter? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val click = if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier
    RowLayout(title, subtitle, icon, iconTint, enabled, modifier.then(click), trailing)
}

/** A row with a switch; the whole row toggles it (one big touch target). */
@Composable
fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: Painter? = null,
    enabled: Boolean = true,
) {
    RowLayout(
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
        enabled = enabled,
        modifier = modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        trailing = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
    )
}

@Composable
private fun RowLayout(
    title: String,
    subtitle: String?,
    icon: Painter?,
    iconTint: Color,
    enabled: Boolean,
    modifier: Modifier,
    trailing: (@Composable () -> Unit)?,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.l),
    ) {
        val dim = if (enabled) Modifier else Modifier.alpha(DISABLED_ALPHA)
        if (icon != null) Icon(icon, contentDescription = null, tint = iconTint, modifier = dim.size(24.dp))
        Column(dim.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing?.invoke()
    }
}

/** Collects the items of a [SettingsGroup]. */
class SettingsGroupScope {
    internal val items = mutableListOf<@Composable () -> Unit>()

    fun item(content: @Composable () -> Unit) {
        items += content
    }
}

/**
 * Options grouped into connected rounded cards under a section header (SpotiFLAC / Android 16 style): the
 * first and last card have large outer corners, the ones in between small corners, with a 2 dp gap.
 */
@Composable
fun SettingsGroup(
    title: String?,
    modifier: Modifier = Modifier,
    content: SettingsGroupScope.() -> Unit,
) {
    val items = SettingsGroupScope().apply(content).items
    Column(modifier.fillMaxWidth().padding(horizontal = Tokens.spacing.l)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier =
                Modifier
                    .padding(start = Tokens.spacing.l, top = Tokens.spacing.xl, bottom = Tokens.spacing.s)
                    .semantics { heading() },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items.forEachIndexed { index, item ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = groupShape(index, items.size),
                    modifier = Modifier.fillMaxWidth(),
                ) { item() }
            }
        }
    }
}

internal fun groupShape(
    index: Int,
    count: Int,
): RoundedCornerShape {
    val outer = Tokens.groupOuterCorner
    val inner = Tokens.groupInnerCorner
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

internal const val DISABLED_ALPHA = 0.38f

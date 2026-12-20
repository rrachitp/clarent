package dev.rrachitp.mtl.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.rrachitp.mtl.core.designsystem.R
import dev.rrachitp.mtl.core.designsystem.theme.Tokens

/**
 * A small picture of the app drawn in [scheme] (top bar, covers, navigation bar), for the Appearance screen.
 * The selected card gets a thick outline in the current theme's primary colour and a check mark.
 */
@Composable
fun ThemePreviewCard(
    name: String,
    scheme: ColorScheme,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Wider at large font sizes so names like "Material You" don't break inside a word.
    val width = PREVIEW_WIDTH * LocalDensity.current.fontScale.coerceIn(1f, MAX_WIDTH_SCALE)
    val outline = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier
            .width(width)
            .clip(MaterialTheme.shapes.medium)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(Tokens.spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.spacing.s),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(9f / 16f)
                .border(if (selected) 3.dp else 1.dp, outline, MaterialTheme.shapes.medium)
                .padding(if (selected) 5.dp else 3.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(scheme.surface),
        ) {
            MiniApp(scheme)
            if (selected) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(22.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_ms_check), null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                }
            }
        }
        Text(name, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

@Composable
private fun MiniApp(scheme: ColorScheme) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(22.dp).background(scheme.surfaceContainer).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Bar(scheme.onSurface, 36.dp)
        }
        Column(Modifier.weight(1f).padding(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Cover(scheme.primaryContainer, scheme.primary, Modifier.weight(1f))
                Cover(scheme.tertiaryContainer, scheme.tertiary, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Cover(scheme.secondaryContainer, scheme.secondary, Modifier.weight(1f))
                Cover(scheme.surfaceContainerHighest, scheme.primary, Modifier.weight(1f))
            }
        }
        Row(
            Modifier.fillMaxWidth().height(20.dp).background(scheme.surfaceContainer),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(width = 18.dp, height = 9.dp).background(scheme.secondaryContainer, CircleShape))
            repeat(3) { Box(Modifier.size(7.dp).background(scheme.onSurfaceVariant, CircleShape)) }
        }
    }
}

@Composable
private fun Cover(
    color: Color,
    badge: Color,
    modifier: Modifier,
) {
    Box(modifier.aspectRatio(Tokens.COVER_ASPECT_RATIO).background(color, RoundedCornerShape(3.dp))) {
        Spacer(Modifier.padding(3.dp).size(width = 10.dp, height = 5.dp).background(badge, RoundedCornerShape(2.dp)))
    }
}

@Composable
private fun Bar(
    color: Color,
    width: androidx.compose.ui.unit.Dp,
) {
    Box(Modifier.width(width).fillMaxHeight(0.3f).background(color, RoundedCornerShape(2.dp)))
}

private val PREVIEW_WIDTH = 96.dp
private const val MAX_WIDTH_SCALE = 1.45f

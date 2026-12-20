package dev.rrachitp.mtl.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Badge colours. Badges always carry a word or number too, so status is never shown by colour alone. */
enum class BadgeTone { PRIMARY, TERTIARY, NEUTRAL }

/** One badge: [text] is what is shown (e.g. "EN 12"), [description] is read by TalkBack ("12 chapters translated"). */
@Immutable
data class BadgeSpec(
    val text: String,
    val tone: BadgeTone,
    val description: String,
)

@Composable
fun LabelBadge(
    badge: BadgeSpec,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val (container, content) =
        when (badge.tone) {
            BadgeTone.PRIMARY -> colors.primary to colors.onPrimary
            BadgeTone.TERTIARY -> colors.tertiary to colors.onTertiary
            BadgeTone.NEUTRAL -> colors.secondaryContainer to colors.onSecondaryContainer
        }
    BadgeText(badge, container, content, modifier)
}

@Composable
private fun BadgeText(
    badge: BadgeSpec,
    container: Color,
    content: Color,
    modifier: Modifier,
) {
    Text(
        text = badge.text,
        style = MaterialTheme.typography.labelMedium,
        color = content,
        maxLines = 1,
        softWrap = false,
        modifier =
        modifier
            .semantics { contentDescription = badge.description }
            .background(container, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Badges side by side, as on Mihon's covers; they wrap onto a second line when they don't fit (large fonts). */
@Composable
fun BadgeRow(
    badges: List<BadgeSpec>,
    modifier: Modifier = Modifier,
) {
    if (badges.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        badges.forEach { LabelBadge(it) }
    }
}

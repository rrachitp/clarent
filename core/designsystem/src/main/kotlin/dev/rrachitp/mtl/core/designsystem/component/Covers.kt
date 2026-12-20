package dev.rrachitp.mtl.core.designsystem.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rrachitp.mtl.core.designsystem.theme.LocalThemeInfo
import dev.rrachitp.mtl.core.designsystem.theme.SchemeFactory
import dev.rrachitp.mtl.core.designsystem.theme.Tokens

/** Library layouts, as in Mihon. */
enum class LibraryDisplayMode(
    val minCellWidth: Dp,
) {
    COMPACT_GRID(104.dp),
    COMFORTABLE_GRID(120.dp),
    LIST(320.dp),
}

/** Cell width for [this] mode: wider at large font sizes so badges and titles keep room (capped at 1.6x). */
@Composable
fun LibraryDisplayMode.cellWidth(): Dp = minCellWidth * LocalDensity.current.fontScale.coerceIn(1f, MAX_CELL_SCALE)

private const val MAX_CELL_SCALE = 1.6f

/** Adaptive grid: the column count follows the window width, so phones, foldables and tablets all fit. */
@Composable
fun LibraryGrid(
    mode: LibraryDisplayMode,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(8.dp),
    content: LazyGridScope.() -> Unit,
) {
    val gap = if (mode == LibraryDisplayMode.LIST) 0.dp else Tokens.spacing.s
    LazyVerticalGrid(
        columns = GridCells.Adaptive(mode.cellWidth()),
        modifier = modifier,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap),
        content = content,
    )
}

/**
 * Stand-in cover until real covers load (M03): a tonal block coloured from the title, with its initials.
 * The initials are decoration (the title is shown and read next to the cover), so they scale with the cover's
 * size rather than the font size and are hidden from TalkBack.
 */
@Composable
fun CoverPlaceholder(
    title: String,
    modifier: Modifier = Modifier,
) {
    val dark = LocalThemeInfo.current.isDark
    val (background, content) = remember(title, dark) { SchemeFactory.labelColors(title, dark) }
    val initials = remember(title) { title.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) } }
    BoxWithConstraints(modifier.background(background).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val size = with(LocalDensity.current) { (maxWidth * INITIALS_FRACTION).toPx() / fontScale / density }
        Text(initials.uppercase(), fontSize = size.sp, color = content, maxLines = 1, softWrap = false)
    }
}

private const val INITIALS_FRACTION = 0.3f

/**
 * One series in the library. [progress] (0..1) shows a ring while a chapter is being translated.
 * [cover] draws the image; the default is [CoverPlaceholder].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverCard(
    title: String,
    mode: LibraryDisplayMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    badges: List<BadgeSpec> = emptyList(),
    progress: Float? = null,
    onLongClick: (() -> Unit)? = null,
    cover: @Composable (Modifier) -> Unit = { CoverPlaceholder(title, it) },
) {
    val clickable = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    when (mode) {
        LibraryDisplayMode.LIST ->
            Row(
                modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .then(clickable)
                    .heightIn(min = 72.dp)
                    .padding(horizontal = Tokens.spacing.l, vertical = Tokens.spacing.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.l),
            ) {
                cover(
                    Modifier
                        .width(40.dp)
                        .aspectRatio(Tokens.COVER_ASPECT_RATIO)
                        .clip(MaterialTheme.shapes.extraSmall),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.allowTruncation(),
                    )
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (progress != null) ProgressRing(progress, 24.dp)
                BadgeRow(badges)
            }

        LibraryDisplayMode.COMPACT_GRID, LibraryDisplayMode.COMFORTABLE_GRID ->
            Column(modifier.clip(MaterialTheme.shapes.small).then(clickable).padding(Tokens.spacing.xs)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(Tokens.COVER_ASPECT_RATIO)
                        .clip(MaterialTheme.shapes.small),
                ) {
                    cover(Modifier.fillMaxSize())
                    // Leave room on the right for the progress ring, so it never covers a badge.
                    val ringRoom = if (progress != null) 36.dp else Tokens.spacing.xs
                    BadgeRow(
                        badges,
                        Modifier.align(Alignment.TopStart).padding(start = Tokens.spacing.xs, top = Tokens.spacing.xs, end = ringRoom),
                    )
                    if (progress != null) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.align(Alignment.TopEnd).padding(Tokens.spacing.xs),
                        ) { ProgressRing(progress, 28.dp, Modifier.padding(3.dp)) }
                    }
                    if (mode == LibraryDisplayMode.COMPACT_GRID) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                                .padding(start = Tokens.spacing.s, end = Tokens.spacing.s, top = Tokens.spacing.l, bottom = Tokens.spacing.s)
                                .allowTruncation(),
                        )
                    }
                }
                if (mode == LibraryDisplayMode.COMFORTABLE_GRID) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = Tokens.spacing.xs, start = Tokens.spacing.xxs).allowTruncation(),
                    )
                }
            }
    }
}

@Composable
private fun ProgressRing(
    progress: Float,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    CircularProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) },
        strokeWidth = 3.dp,
        modifier =
        modifier
            .size(size)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f) },
    )
}

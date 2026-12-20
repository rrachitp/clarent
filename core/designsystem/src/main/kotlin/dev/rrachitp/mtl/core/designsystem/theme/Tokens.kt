package dev.rrachitp.mtl.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Spacing scale (4 dp grid). Components use these instead of literal dp values. */
@Immutable
data class Spacing(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val s: Dp = 8.dp,
    val m: Dp = 12.dp,
    val l: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val xxxl: Dp = 48.dp,
)

val LocalSpacing = staticCompositionLocalOf { Spacing() }

/** Material 3 shape scale. */
val MtlShapes =
    Shapes(
        extraSmall = RoundedCornerShape(4.dp),
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(16.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )

/** Material 3 type scale (system font; sizes in sp so they follow the user's font size). */
val MtlTypography = Typography()

/** Read-only access to the tokens: `Tokens.spacing.l`. */
object Tokens {
    val spacing: Spacing
        @Composable @ReadOnlyComposable
        get() = LocalSpacing.current

    /** Manga covers are 2:3 (width:height). */
    const val COVER_ASPECT_RATIO = 2f / 3f

    /** Minimum touch target (Material and WCAG AAA). */
    val minTouchTarget: Dp = 48.dp

    /** Outer and inner corners of grouped settings cards (Android 16 style). */
    val groupOuterCorner: Dp = 20.dp
    val groupInnerCorner: Dp = 4.dp
}

package dev.rrachitp.mtl.core.designsystem.component

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics

/**
 * Marks a text whose truncation with an ellipsis is by design (e.g. a two-line cover title or a top bar title).
 * The no-clipped-text test (`:core:testing`) fails on every other text that does not fit.
 */
val AllowTextTruncation = SemanticsPropertyKey<Boolean>("AllowTextTruncation")
var SemanticsPropertyReceiver.allowTextTruncation by AllowTextTruncation

fun Modifier.allowTruncation(): Modifier = semantics { allowTextTruncation = true }

package dev.rrachitp.mtl.core.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.text.TextLayoutResult
import dev.rrachitp.mtl.core.designsystem.component.AllowTextTruncation

/**
 * Fails if any text on screen does not fit: cut off at the bottom or side, or ended with an ellipsis, unless the
 * text is marked with `Modifier.allowTruncation()` (by-design truncation such as two-line cover titles).
 * Checks every composed text, including ones scrolled out of view inside a scrollable column.
 */
fun SemanticsNodeInteractionsProvider.assertNoClippedText(where: String = "") {
    val problems = findClippedText()
    if (problems.isNotEmpty()) {
        throw AssertionError(
            "Clipped text${if (where.isBlank()) "" else " in $where"} (${problems.size}):\n" + problems.joinToString("\n") { "  - $it" },
        )
    }
}

/** Descriptions of texts that do not fit (empty when everything fits). */
fun SemanticsNodeInteractionsProvider.findClippedText(): List<String> = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
    .fetchSemanticsNodes(atLeastOneRootRequired = false)
    .mapNotNull(::describeIfClipped)

private fun describeIfClipped(node: SemanticsNode): String? {
    if (node.config.getOrNull(AllowTextTruncation) == true) return null
    val results = mutableListOf<TextLayoutResult>()
    val ok = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results) ?: false
    val layout = results.firstOrNull()
    if (!ok || layout == null) return null
    // TextLayoutResult.didOverflowWidth compares against the paragraph's constraint width, which is wider than the
    // text box for wrapped text, so each line's real width is compared with the box instead.
    val box = layout.size
    val lines = 0 until layout.lineCount
    val why =
        buildList {
            if (layout.multiParagraph.didExceedMaxLines) add("cut after ${layout.lineCount} line(s)")
            if (box.height + SLACK_PX < layout.multiParagraph.height) add("too tall")
            if (lines.any { layout.isLineEllipsized(it) }) add("ends with an ellipsis")
            if (lines.any { layout.getLineRight(it) - layout.getLineLeft(it) > box.width + SLACK_PX }) add("too wide")
        }.distinct().joinToString(", ")
    if (why.isEmpty()) return null
    val text = layout.layoutInput.text.text.replace('\n', ' ').take(MAX_TEXT)
    return "\"$text\" ($why; box ${box.width}x${box.height}px)"
}

private const val MAX_TEXT = 60
private const val SLACK_PX = 1f

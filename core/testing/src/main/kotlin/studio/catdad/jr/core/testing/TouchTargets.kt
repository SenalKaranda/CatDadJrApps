package studio.catdad.jr.core.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.unit.Dp
import kotlin.math.max

/**
 * A node the user can press: it has a click or long-click action, or it is a toggle or a selectable. Disabled ones
 * count too: a control must not shrink below the minimum because it has nothing to do right now.
 */
val isTouchTarget: SemanticsMatcher = SemanticsMatcher("is a touch target (click, long click, toggle, selectable)") {
    SemanticsActions.OnClick in it.config ||
        SemanticsActions.OnLongClick in it.config ||
        SemanticsProperties.ToggleableState in it.config ||
        SemanticsProperties.Selected in it.config
}

/**
 * Asserts the minimum touch-target size of 00-shared-platform §7.3 for everything composed right now: every touch
 * target ([isTouchTarget]; unmerged tree, all roots including dialogs and popups) is at least [minimum] wide and
 * high. Kid UI: 56 dp. Parent area: 48 dp.
 *
 * - The size is the larger of the node's laid-out size and its touch bounds, so a control that Compose pads out to
 *   its minimum interactive size passes with the size it really has for a finger.
 * - [exempt]: nodes that may be smaller, e.g. the one parent control in kid UI. Assert those separately.
 * - It fails when no touch target is checked at all (the positive control): an empty or wrong screen must not pass.
 * - Like every semantics check it sees what is composed now: scroll lazy lists with [scrollThrough] and call it at
 *   each step.
 *
 * Returns the number of targets checked.
 */
fun SemanticsNodeInteractionsProvider.assertTouchTargetsAtLeast(
    minimum: Dp,
    exempt: SemanticsMatcher? = null,
    where: String = "",
): Int {
    val targets = onAllNodes(isTouchTarget, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .filter { exempt == null || !exempt.matches(it) }
    if (targets.isEmpty()) {
        throw AssertionError("${touchPrefix(where)}no touch target found: nothing was checked against the $minimum minimum.")
    }
    val tooSmall = targets.mapNotNull { node ->
        val (width, height) = node.targetSizePx()
        val minimumPx = with(node.layoutInfo.density) { minimum.toPx() }
        // Half a pixel of tolerance: dp sizes round to whole pixels.
        if (width + 0.5f < minimumPx || height + 0.5f < minimumPx) {
            val density = node.layoutInfo.density.density
            "${describeTarget(node)} is ${width / density} x ${height / density} dp"
        } else {
            null
        }
    }
    if (tooSmall.isNotEmpty()) {
        throw AssertionError(
            "${touchPrefix(where)}${tooSmall.size} of ${targets.size} touch target(s) are smaller than $minimum " +
                "(00-shared-platform §7.3): ${tooSmall.joinToString("; ")}.",
        )
    }
    return targets.size
}

private fun SemanticsNode.targetSizePx(): Pair<Float, Float> {
    val touch = touchBoundsInRoot
    return max(size.width.toFloat(), touch.width) to max(size.height.toFloat(), touch.height)
}

private fun describeTarget(node: SemanticsNode): String {
    val tag = node.config.getOrNull(SemanticsProperties.TestTag)
    val description = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
    val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    val name = listOfNotNull(tag?.let { "tag \"$it\"" }, description?.let { "\"$it\"" }, text?.let { "text \"$it\"" })
    return if (name.isEmpty()) "node #${node.id}" else "node #${node.id} (${name.joinToString()})"
}

private fun touchPrefix(where: String): String = if (where.isEmpty()) "" else "$where: "

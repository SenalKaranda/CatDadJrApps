package studio.catdad.jr.core.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule

/**
 * Scrolls every scroll container on screen through, from its start to its end, and runs [onEachStep] on the screen
 * as it is first and again after every step. Lazy layouts compose only the items near their viewport, so this is
 * how a check sees every item of a long list: the flag matrix runs its screen checks this way.
 *
 * - A scroll container is a node with the `ScrollBy` semantics action and a scroll axis range: `verticalScroll`,
 *   `horizontalScroll`, `LazyColumn`, `LazyRow`, lazy grids, and pagers that let the user scroll. All roots
 *   (dialogs and popups too), the unmerged tree.
 * - Each step scrolls about 90 % of the container's own size, so every item is in the viewport at some step.
 * - Nested containers (a `LazyRow` inside a `LazyColumn` item) are scrolled through at every position of their
 *   parent where they appear.
 * - Containers are left scrolled to their end.
 *
 * Not covered: scrolling that has no `ScrollBy` action (a custom gesture, a pager with `userScrollEnabled = false`,
 * a list drawn on a Canvas). A container still moving after [maxStepsPerContainer] steps (an endless list) fails
 * with an [AssertionError]: check such a screen another way.
 */
fun ComposeTestRule.scrollThrough(maxStepsPerContainer: Int = DEFAULT_MAX_SCROLL_STEPS, onEachStep: () -> Unit) {
    require(maxStepsPerContainer > 0) { "maxStepsPerContainer must be positive" }
    waitForIdle()
    onEachStep()
    ScrollWalker(this, maxStepsPerContainer, onEachStep).walkAll()
}

/** Default step limit of [scrollThrough], per container: 500 viewports. */
const val DEFAULT_MAX_SCROLL_STEPS: Int = 500

private const val STEP_FRACTION = 0.9f

private val isScrollContainer = SemanticsMatcher("is a scroll container (ScrollBy and a scroll axis range)") { node ->
    SemanticsActions.ScrollBy in node.config &&
        (SemanticsProperties.VerticalScrollAxisRange in node.config || SemanticsProperties.HorizontalScrollAxisRange in node.config)
}

private class ScrollWalker(
    private val rule: ComposeTestRule,
    private val maxSteps: Int,
    private val onEachStep: () -> Unit,
) {
    /** Containers already scrolled through. A lazy item that is composed again gets new node ids, so it is walked again. */
    private val walked = HashSet<Int>()

    fun walkAll() {
        for (id in containerIds(parent = null)) walk(id)
    }

    private fun containers(): List<SemanticsNode> =
        rule.onAllNodes(isScrollContainer, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

    /** The containers whose nearest scroll-container ancestor is [parent] (null: none), not walked yet. */
    private fun containerIds(parent: Int?): List<Int> {
        val all = containers()
        val ids = all.mapTo(HashSet()) { it.id }
        return all.filter { it.id !in walked && nearestContainer(it, ids) == parent }.map { it.id }
    }

    private fun nearestContainer(node: SemanticsNode, ids: Set<Int>): Int? {
        var current = node.parent
        while (current != null) {
            if (current.id in ids) return current.id
            current = current.parent
        }
        return null
    }

    private fun walk(id: Int) {
        if (!walked.add(id)) return
        // To the start first: a container may begin scrolled (reverse layout, a restored position).
        var steps = 0
        var moved = false
        while (scroll(id, forward = false)) {
            moved = true
            limit(id, ++steps)
        }
        if (moved) onEachStep()
        walkChildren(id)
        steps = 0
        while (scroll(id, forward = true)) {
            limit(id, ++steps)
            onEachStep()
            walkChildren(id)
        }
    }

    private fun walkChildren(id: Int) {
        for (child in containerIds(parent = id)) walk(child)
    }

    private fun limit(id: Int, steps: Int) {
        if (steps > maxSteps) {
            throw AssertionError(
                "scrollThrough: scroll container #$id is still scrolling after $maxSteps steps (an endless list?). " +
                    "Check this screen another way (in the flag matrix: screen(scrollThrough = false) { … } plus a test " +
                    "of the list's items).",
            )
        }
    }

    /** Scrolls container [id] by one step; true if it moved. False also when it is gone (its parent scrolled on). */
    private fun scroll(id: Int, forward: Boolean): Boolean {
        val node = containers().firstOrNull { it.id == id } ?: return false
        val vertical = SemanticsProperties.VerticalScrollAxisRange in node.config
        val sign = if (forward) 1f else -1f
        val dx = if (vertical) 0f else sign * node.size.width * STEP_FRACTION
        val dy = if (vertical) sign * node.size.height * STEP_FRACTION else 0f
        if (dx == 0f && dy == 0f) return false
        val before = position(node)
        val action = node.config[SemanticsActions.ScrollBy].action ?: return false
        rule.runOnUiThread { action(dx, dy) }
        rule.waitForIdle()
        val after = containers().firstOrNull { it.id == id } ?: return false
        return position(after) != before
    }

    private fun position(node: SemanticsNode): Pair<Float?, Float?> = Pair(
        node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke(),
        node.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)?.value?.invoke(),
    )
}

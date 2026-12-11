package studio.catdad.jr.core.testing

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasTestTag
import studio.catdad.jr.core.features.FeatureKey

/*
 * Building blocks of the flag matrix (00-shared-platform §5.2 rule 7). Every search covers ALL roots (the screen,
 * dialogs, popups, menus, bottom sheets) and the UNMERGED tree, so a tagged node inside a button, a merged row or a
 * separate window is found too.
 *
 * A search sees what is composed right now, in Compose's semantics tree: not the off-screen items of a lazy layout
 * (wrap the check in scrollThrough { … }), not a tag placed after Modifier.clearAndSetSemantics on the same node
 * (descendants of that node are seen: the unmerged tree keeps them), and nothing outside the composition (other
 * Activities, Views, View-based windows). See flagMatrix for the full list.
 */

/** Every node tagged `feature:<id>` ([FeatureKey.testTag]) of [key], in every root, in the unmerged tree. */
fun SemanticsNodeInteractionsProvider.featureNodes(key: FeatureKey): List<SemanticsNode> =
    onAllNodes(hasTestTag(key.testTag), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

/** The ids of every `feature:<id>` tag on screen right now, in every root, in the unmerged tree. */
fun SemanticsNodeInteractionsProvider.visibleFeatureIds(): Set<String> =
    onAllNodes(hasFeatureTag, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag)?.removePrefix(FeatureKey.TEST_TAG_PREFIX) }
        .toSet()

private val hasFeatureTag = SemanticsMatcher("has a ${FeatureKey.TEST_TAG_PREFIX}<id> test tag") {
    it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(FeatureKey.TEST_TAG_PREFIX) == true
}

/**
 * Asserts that [key] has no UI anywhere: no node tagged `feature:<id>` in any root (dialogs and popups included),
 * in the unmerged tree. A feature that is off composes nothing (00 §5.2 rule 1): not hidden, not zero-sized, not
 * transparent, but absent.
 */
fun SemanticsNodeInteractionsProvider.assertFeatureAbsent(key: FeatureKey, where: String = "") {
    val nodes = featureNodes(key)
    if (nodes.isNotEmpty()) {
        throw AssertionError(
            "${prefix(where)}\"${key.id}\" is OFF, but ${nodes.size} node(s) tagged \"${key.testTag}\" exist " +
                "(unmerged tree, all roots including dialogs and popups): ${describe(nodes)}. A feature that is off " +
                "composes nothing (00-shared-platform §5.2 rule 1): wrap its UI in FeatureGate(${key.id}) { … }.",
        )
    }
}

/**
 * The positive control: asserts that at least one node tagged `feature:<id>` of [key] exists in some root. Without
 * it, a feature that forgot `Modifier.featureTag(key)` would pass every absence check.
 */
fun SemanticsNodeInteractionsProvider.assertFeaturePresent(key: FeatureKey, where: String = "") {
    if (featureNodes(key).isEmpty()) throw positiveControlFailed(key, where, scrolled = false)
}

/** The failure of a screen's positive control; [scrolled]: every scroll position was checked. */
internal fun positiveControlFailed(key: FeatureKey, where: String, scrolled: Boolean): AssertionError =
    AssertionError(
        "${prefix(where)}positive control failed: \"${key.id}\" is ON, but no node tagged \"${key.testTag}\" " +
            "exists in any root${if (scrolled) ", at any scroll position" else ""}. Tag the feature's UI with " +
            "Modifier.featureTag(key), or let the case show it (arrange = { … } to open the menu or dialog it " +
            "lives in). A tag after Modifier.clearAndSetSemantics on the same node is cleared: put featureTag first.",
    )

/**
 * The gesture / shortcut no-op check (00-shared-platform §5.2 rule 3): runs [action] (with the feature off) and
 * asserts that [probe], which observes what the action would change, gives an equal value before and after.
 */
fun <T> assertNoOp(probe: () -> T, where: String = "", action: () -> Unit) {
    val before = probe()
    action()
    val after = probe()
    if (before != after) {
        throw AssertionError(
            "${prefix(where)}the feature is OFF, but the action changed the probe from <$before> to <$after>. " +
                "Its handler must do nothing while the feature is off (00-shared-platform §5.2 rule 3): check " +
                "rememberFeatureEnabled(key) / FeatureGuard.runIfEnabled(key) in the handler.",
        )
    }
}

/**
 * The positive control of [assertNoOp]: runs [action] (with the feature on) and asserts that [probe] changed.
 * Without it, a probe that observes nothing would pass every no-op check.
 */
fun <T> assertHasEffect(probe: () -> T, where: String = "", action: () -> Unit) {
    val before = probe()
    action()
    val after = probe()
    if (before == after) {
        throw AssertionError(
            "${prefix(where)}positive control failed: the feature is ON, but the action did not change the probe " +
                "(still <$before>). Make the probe observe what the action does, and the action reach the handler.",
        )
    }
}

private fun prefix(where: String): String = if (where.isEmpty()) "" else "[$where] "

private fun describe(nodes: List<SemanticsNode>): String =
    nodes.joinToString(limit = 5) { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
        val description = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        buildString {
            append("node #").append(node.id)
            if (!text.isNullOrEmpty()) append(" text=\"").append(text).append('"')
            if (!description.isNullOrEmpty()) append(" description=\"").append(description).append('"')
            append(" bounds=").append(node.boundsInRoot)
        }
    }

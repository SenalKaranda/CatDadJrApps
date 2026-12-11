package studio.catdad.jr.core.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo

/*
 * The steps of a UI test that walks through parent UI (WP-C08): each one checks, when it is done, that every window
 * had FLAG_SECURE whenever parent UI showed ([SecureWindowWatch.assertSecure]), so a test built from them checks it
 * after every click and every wait. Call SecureWindowWatch.start(tags) and watch(rule) first.
 */

/** How long a step waits by default: a PIN check is PBKDF2 at its real cost, on a real thread. */
const val PARENT_UI_TIMEOUT: Long = 30_000

/** Taps the control tagged [tag], scrolling it into view first when it is inside a scroll container. */
fun ComposeTestRule.pressTag(tag: String) {
    val node = onNodeWithTag(tag)
    if (node.fetchSemanticsNode().inScrollContainer()) node.performScrollTo()
    node.performClick()
    SecureWindowWatch.assertSecure()
}

/** Waits until a node tagged [tag] exists. */
@OptIn(ExperimentalTestApi::class)
fun ComposeTestRule.awaitTag(tag: String, timeoutMillis: Long = PARENT_UI_TIMEOUT) {
    waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis)
    SecureWindowWatch.assertSecure()
}

/** Waits until no node tagged [tag] exists. */
@OptIn(ExperimentalTestApi::class)
fun ComposeTestRule.awaitNoTag(tag: String, timeoutMillis: Long = PARENT_UI_TIMEOUT) {
    waitUntilDoesNotExist(hasTestTag(tag), timeoutMillis)
    SecureWindowWatch.assertSecure()
}

/**
 * Waits for [condition], running the main looper meanwhile: coroutines that IO threads resume on the main thread (a
 * gate's answer, a store result) only continue when the looper runs.
 */
fun ComposeTestRule.awaitThat(what: String, timeoutMillis: Long = PARENT_UI_TIMEOUT, condition: () -> Boolean) {
    waitUntil(what, timeoutMillis) {
        waitForIdle()
        condition()
    }
    SecureWindowWatch.assertSecure()
}

/**
 * Waits until the node tagged [tag] has a text: a line that is always there and says something only once there is an
 * answer (a PIN pad's message line), so that the next step does not type into a pad that is still checking.
 */
fun ComposeTestRule.awaitTextAt(tag: String, timeoutMillis: Long = PARENT_UI_TIMEOUT) {
    awaitThat("a text at $tag", timeoutMillis) {
        onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().any { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.isNotBlank() }
        }
    }
}

/** Whether a node tagged [tag] exists right now ([unmerged]: also one that a parent's semantics merged in). */
fun ComposeTestRule.tagExists(tag: String, unmerged: Boolean = false): Boolean =
    onAllNodes(hasTestTag(tag), useUnmergedTree = unmerged).fetchSemanticsNodes().isNotEmpty()

private fun SemanticsNode.inScrollContainer(): Boolean {
    var current = parent
    while (current != null) {
        if (SemanticsActions.ScrollBy in current.config) return true
        current = current.parent
    }
    return false
}

package studio.catdad.jr.core.features

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/**
 * The kid-facing [FeatureSnapshot] (00-shared-platform §5.1), provided once at the root with [ProvideFeatures].
 *
 * It has no default: reading it outside [ProvideFeatures] throws, so a screen can never silently run with made-up
 * flag values. It is a static local because it changes rarely (when the parent leaves the parent area) and then the
 * whole tree must recompose anyway, so layouts reflow (§5.2 rule 2).
 */
val LocalFeatures: ProvidableCompositionLocal<FeatureSnapshot> = staticCompositionLocalOf {
    error(
        "LocalFeatures was read outside ProvideFeatures. Wrap the app's root content in ProvideFeatures(flags) { … } " +
            "(00-shared-platform §5.1).",
    )
}

/**
 * Provides the applied (kid-facing) snapshot of [flags] to [content]. Until the store has read its file, [content]
 * is not composed at all and [whileLoading] is shown instead (nothing, by default): the UI never composes with
 * placeholder values. Afterwards [content] follows [FeatureFlags.applied], which only changes when the parent
 * leaves the parent area.
 */
@Composable
fun ProvideFeatures(
    flags: FeatureFlags,
    whileLoading: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val snapshot by flags.applied.collectAsState()
    if (snapshot.isLoaded) ProvideFeatures(snapshot, content) else whileLoading()
}

/** Provides a fixed [snapshot] to [content]: previews, tests, the flag-matrix helpers. */
@Composable
fun ProvideFeatures(snapshot: FeatureSnapshot, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalFeatures provides snapshot, content = content)
}

/**
 * Composes [content] only while [key] is on (00-shared-platform §5.2 rule 1). When it is off, nothing is composed:
 * no node, no space, no hidden placeholder. Tag the feature's UI inside with [featureTag].
 */
@Composable
fun FeatureGate(key: FeatureKey, content: @Composable () -> Unit) {
    if (LocalFeatures.current[key]) content()
}

/** Whether [key] is on for the kid-facing UI, for composables that need the value itself (e.g. to pick a layout). */
@Composable
fun rememberFeatureEnabled(key: FeatureKey): Boolean = LocalFeatures.current[key]

/**
 * Tags a feature's UI with `feature:<id>` ([FeatureKey.testTag]) so tests and the flag-matrix helpers of
 * `:core:testing` can find it. Put it on every element that belongs to [key]: buttons, menu items, panels, the
 * content of dialogs and popups.
 *
 * On a node that also has `Modifier.clearAndSetSemantics { }`, put `featureTag` **before** it in the chain:
 * `Modifier.featureTag(key).clearAndSetSemantics { … }`. One after it is cleared with the rest of that node's
 * semantics, so no test can find it. (Tags on the children of such a node are fine: the tests read the unmerged
 * tree, which keeps them.)
 */
fun Modifier.featureTag(key: FeatureKey): Modifier = testTag(key.testTag)

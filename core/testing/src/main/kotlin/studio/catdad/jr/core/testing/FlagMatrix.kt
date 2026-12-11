package studio.catdad.jr.core.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import studio.catdad.jr.core.features.FeatureFlags
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.features.ProvideFeatures

/**
 * The flag matrix of 00-shared-platform §5.2 rule 7 for every key of [registry], in one call. [cases] is asked for
 * each registered key; it declares where that feature lives, and every key needs at least one case, so a key added
 * later without coverage fails the test:
 *
 * ```
 * @get:Rule val compose = createComposeRule()   // androidx.compose.ui.test.junit4.v2
 *
 * @Test fun flagMatrix() = compose.flagMatrix(MyFeatures.registry) { key ->
 *     when (key) {
 *         MyFeatures.Layers -> screen { flags -> EditorScreen(flags) }
 *         MyFeatures.Stamps -> {
 *             screen(arrange = { onNodeWithTag("tools").performClick() }) { EditorScreen(it) } // a menu
 *             gesture(content = { EditorScreen(it) }, perform = { … }, probe = { stamps.size })
 *         }
 *         CommonFeatures.Haptics -> noUi("vibration only; covered by HapticsTest")
 *         // … every registered key, explicitly. No `else` branch: it would cover keys added later.
 *     }
 * }
 * ```
 *
 * For every case, with the key **off** (every other feature on, the cascade applied): no node tagged
 * `feature:<id>` of the key or of any feature that needs it in any root (unmerged tree, dialogs and popups
 * included), and gestures and entry points change nothing. With every feature **on**, the positive control: a
 * screen shows at least one node tagged `feature:<id>`, and gestures and entry points have an effect.
 * The matrix also fails when a key declared [FlagMatrixScope.noUi] shows tagged UI in another case, and when UI is
 * tagged with an id that is not registered (unregistered features are always off, so that UI is not gated).
 *
 * Screen cases check every scroll position: they scroll every scroll container through ([scrollThrough]; lazy
 * lists and grids, `verticalScroll`, pagers, nested ones too) and check after each step, so an item far down a
 * `LazyColumn` is seen.
 *
 * Each case runs in a fresh composition with a fresh `ViewModelStore`, under `ProvideFeatures` of a
 * [FakeFeatureFlags] that is also passed to the content, so ViewModels and handlers see the same flags as the UI.
 * The matrix calls `setContent` itself: call it once per test, without `setContent` of your own.
 *
 * **What the matrix cannot see.** It reads Compose's semantics tree, so it misses:
 * - items that are never composed: off-screen items of a lazy layout in a **gesture** case (only screen cases
 *   scroll), of a screen case with `scrollThrough = false`, or of a container that scrolls without the `ScrollBy`
 *   semantics action (a custom gesture, `userScrollEnabled = false`, a list drawn on a Canvas);
 * - a `featureTag` placed **after** `Modifier.clearAndSetSemantics { }` on the same node
 *   (`Modifier.clearAndSetSemantics { … }.featureTag(key)`): that node's own semantics are cleared, the tag with
 *   them, so a leak tagged that way passes the off check. Put the tag first: `Modifier.featureTag(key)
 *   .clearAndSetSemantics { … }`. Tags on the *descendants* of a `clearAndSetSemantics` node are found: the
 *   matrix reads the unmerged tree, which keeps them (FlagMatrixTest pins both);
 * - anything outside the composition: other Activities, Fragments, Views (`AndroidView` content, a View-based
 *   `PopupWindow`, Toasts, system dialogs, notifications) and whatever an intent starts. Cover those with
 *   [FlagMatrixScope.entryPoint] cases that probe the effect, or with instrumented tests.
 */
fun ComposeContentTestRule.flagMatrix(registry: FeatureRegistry, cases: FlagMatrixScope.(key: FeatureKey) -> Unit) {
    val plan = registry.keys.map { key -> FlagMatrixScope(key).apply { cases(key) } }
    val uncovered = plan.filter { it.cases.isEmpty() }.map { it.key.id }
    if (uncovered.isNotEmpty()) {
        throw AssertionError(
            "Flag matrix: no case for ${uncovered.joinToString { "\"$it\"" }}. Every registered feature needs " +
                "screen { … }, gesture(…), entryPoint(…) or noUi(\"why\") (00-shared-platform §5.2 rule 7).",
        )
    }
    val runner = FlagMatrixRunner(this, registry)
    try {
        for (scope in plan) for (case in scope.cases) runner.run(scope.key, case)
        for (scope in plan) {
            if (scope.cases.all { it is FlagCase.NoUi }) runner.assertNeverSeen(scope.key, scope.cases.first() as FlagCase.NoUi)
        }
    } finally {
        runner.close()
    }
}

/**
 * One screen case of the flag matrix for [key] alone: with [key] off (every other feature on, cascade applied) no
 * node tagged `feature:<id>` of it or of anything that needs it exists in any root, at any scroll position; with
 * every feature on, at least one does at some position (the positive control). [scrollThrough]: see
 * [FlagMatrixScope.screen]. Calls `setContent` itself: once per test.
 */
fun ComposeContentTestRule.assertFeatureGated(
    registry: FeatureRegistry,
    key: FeatureKey,
    arrange: ComposeContentTestRule.() -> Unit = {},
    scrollThrough: Boolean = true,
    content: @Composable (flags: FeatureFlags) -> Unit,
) {
    val runner = FlagMatrixRunner(this, registry)
    try {
        runner.run(key, FlagCase.Screen("screen", scrollThrough, arrange, content))
    } finally {
        runner.close()
    }
}

/**
 * One gesture case of the flag matrix for [key] alone: with [key] off, [perform] leaves [probe] unchanged (and no
 * tagged UI of [key] exists); with every feature on, [perform] changes [probe] (the positive control). Calls
 * `setContent` itself: once per test.
 */
fun ComposeContentTestRule.assertGestureGated(
    registry: FeatureRegistry,
    key: FeatureKey,
    content: @Composable (flags: FeatureFlags) -> Unit,
    arrange: ComposeContentTestRule.() -> Unit = {},
    perform: ComposeContentTestRule.() -> Unit,
    probe: () -> Any?,
) {
    val runner = FlagMatrixRunner(this, registry)
    try {
        runner.run(key, FlagCase.Gesture("gesture", content, arrange, perform, probe))
    } finally {
        runner.close()
    }
}

/** Declares the cases of one key for [flagMatrix]. */
class FlagMatrixScope internal constructor(
    /** The key the cases are for. */
    val key: FeatureKey,
) {
    internal val cases = ArrayList<FlagCase>()

    /**
     * The feature has UI in [content]. Off: no tagged node of it in any root, at any scroll position. On: at least
     * one, at some position. [arrange] runs after the content is shown, in both runs, e.g. to open the menu or
     * dialog that holds the feature. With [scrollThrough] (the default) every scroll container is scrolled through
     * after [arrange] and checked at each step ([scrollThrough]); turn it off only for a screen that cannot be
     * scrolled to an end (an endless list) and test its items another way.
     */
    fun screen(
        name: String = "screen",
        scrollThrough: Boolean = true,
        arrange: ComposeContentTestRule.() -> Unit = {},
        content: @Composable (flags: FeatureFlags) -> Unit,
    ) {
        cases += FlagCase.Screen(name, scrollThrough, arrange, content)
    }

    /**
     * The feature has a gesture or keyboard shortcut in [content]. Off: [perform] does not change [probe] (and no
     * tagged UI of the feature is on the first screen; gesture cases do not scroll). On: [perform] changes [probe].
     */
    fun gesture(
        name: String = "gesture",
        content: @Composable (flags: FeatureFlags) -> Unit,
        arrange: ComposeContentTestRule.() -> Unit = {},
        perform: ComposeContentTestRule.() -> Unit,
        probe: () -> Any?,
    ) {
        cases += FlagCase.Gesture(name, content, arrange, perform, probe)
    }

    /**
     * A non-UI entry point (intent, deep link, app shortcut, activity key shortcut) that checks [FeatureFlags]
     * itself, e.g. with `runIfEnabled`. Off: `perform(flags)` does not change [probe]. On: it does.
     */
    fun entryPoint(name: String, perform: (flags: FeatureFlags) -> Unit, probe: () -> Any?) {
        cases += FlagCase.EntryPoint(name, perform, probe)
    }

    /**
     * The feature has nothing to test here (e.g. `common.haptics` in an app without vibration). [reason] is required.
     * If tagged UI of the feature shows up in any other case, the matrix fails.
     */
    fun noUi(reason: String) {
        require(reason.isNotBlank()) { "noUi(reason): say why \"${key.id}\" has no UI to test" }
        cases += FlagCase.NoUi(reason)
    }
}

/** The cases [FlagMatrixScope] declares. */
internal sealed interface FlagCase {
    val name: String

    class Screen(
        override val name: String,
        val scrollThrough: Boolean,
        val arrange: ComposeContentTestRule.() -> Unit,
        val content: @Composable (FeatureFlags) -> Unit,
    ) : FlagCase

    class Gesture(
        override val name: String,
        val content: @Composable (FeatureFlags) -> Unit,
        val arrange: ComposeContentTestRule.() -> Unit,
        val perform: ComposeContentTestRule.() -> Unit,
        val probe: () -> Any?,
    ) : FlagCase

    class EntryPoint(
        override val name: String,
        val perform: (FeatureFlags) -> Unit,
        val probe: () -> Any?,
    ) : FlagCase

    class NoUi(val reason: String) : FlagCase {
        override val name: String get() = "noUi"
    }
}

/** Runs flag cases on one rule: one `setContent`, a fresh composition and ViewModelStore for every run. */
internal class FlagMatrixRunner(
    private val rule: ComposeContentTestRule,
    private val registry: FeatureRegistry,
) {
    private val host = ScenarioHost()
    private var contentSet = false

    /** Feature id -> the first case it was seen in (with every feature on). */
    private val seen = LinkedHashMap<String, String>()

    fun run(key: FeatureKey, case: FlagCase) {
        val where = "flag matrix: ${key.id} / ${case.name}"
        when (case) {
            is FlagCase.Screen -> {
                show(FakeFeatureFlags.allOnExcept(registry, key), case.content, case.arrange)
                atEveryPosition(case.scrollThrough) { assertOff(key, "$where / off") }
                show(FakeFeatureFlags.allOn(registry), case.content, case.arrange)
                val ids = HashSet<String>()
                atEveryPosition(case.scrollThrough) { ids += checkRegistered("$where / on") }
                record(ids, "$where / on")
                if (key.id !in ids) throw positiveControlFailed(key, "$where / on", scrolled = case.scrollThrough)
            }
            is FlagCase.Gesture -> {
                show(FakeFeatureFlags.allOnExcept(registry, key), case.content, case.arrange)
                assertOff(key, "$where / off")
                assertNoOp(case.probe, "$where / off") { perform(case.perform) }
                show(FakeFeatureFlags.allOn(registry), case.content, case.arrange)
                record(checkRegistered("$where / on"), "$where / on")
                assertHasEffect(case.probe, "$where / on") { perform(case.perform) }
            }
            is FlagCase.EntryPoint -> {
                val off = FakeFeatureFlags.allOnExcept(registry, key)
                assertNoOp(case.probe, "$where / off") { case.perform(off) }
                val on = FakeFeatureFlags.allOn(registry)
                assertHasEffect(case.probe, "$where / on") { case.perform(on) }
            }
            is FlagCase.NoUi -> Unit
        }
    }

    /** Fails if [key], declared `noUi`, was seen in another case. */
    fun assertNeverSeen(key: FeatureKey, case: FlagCase.NoUi) {
        val where = seen[key.id] ?: return
        throw AssertionError(
            "Flag matrix: \"${key.id}\" is declared noUi(\"${case.reason}\"), but nodes tagged \"${key.testTag}\" " +
                "were seen in [$where]. Give it a screen case.",
        )
    }

    fun close() {
        if (contentSet) host.show(rule, scenario = null)
    }

    private fun show(flags: FakeFeatureFlags, content: @Composable (FeatureFlags) -> Unit, arrange: ComposeContentTestRule.() -> Unit) {
        if (!contentSet) {
            contentSet = true
            rule.setContent { host.Content() }
        }
        host.show(rule, Scenario(flags, content))
        arrange(rule)
        rule.waitForIdle()
    }

    private fun perform(action: ComposeContentTestRule.() -> Unit) {
        action(rule)
        rule.waitForIdle()
    }

    /** Runs [check] on the screen, and with [scroll] again at every scroll position ([scrollThrough]). */
    private fun atEveryPosition(scroll: Boolean, check: () -> Unit) {
        if (scroll) rule.scrollThrough(onEachStep = check) else check()
    }

    /** The key is off: neither it nor anything that needs it (off by the cascade) has UI. */
    private fun assertOff(key: FeatureKey, where: String) {
        checkRegistered(where)
        rule.assertFeatureAbsent(key, where)
        for (dependent in registry.allDependentsOf(key)) {
            rule.assertFeatureAbsent(dependent, "$where (\"${dependent.id}\" needs \"${key.id}\", so it is off too)")
        }
    }

    private fun record(ids: Set<String>, where: String) {
        for (id in ids) seen.putIfAbsent(id, where)
    }

    /** Every tagged feature on screen must be registered: an unregistered feature is always off. */
    private fun checkRegistered(where: String): Set<String> {
        val ids = rule.visibleFeatureIds()
        val unregistered = ids.filter { registry.find(it) == null }
        if (unregistered.isNotEmpty()) {
            throw AssertionError(
                "[$where] UI tagged ${unregistered.joinToString { "\"${FeatureKey.TEST_TAG_PREFIX}$it\"" }} is on " +
                    "screen, but no such feature is registered. An unregistered feature is always off, so this UI " +
                    "is not gated: register the key, or gate the UI with the right key.",
            )
        }
        return ids
    }
}

/** What one run composes. */
internal class Scenario(val flags: FeatureFlags, val content: @Composable (FeatureFlags) -> Unit) {
    val owner = object : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }
}

/** Hosts the runs in one composition; each run gets a fresh subtree (`key`) and its own ViewModelStore. */
internal class ScenarioHost {
    private var current by mutableStateOf<Pair<Int, Scenario>?>(null)
    private var runs = 0

    @Composable
    fun Content() {
        val (id, scenario) = current ?: return
        key(id) {
            CompositionLocalProvider(LocalViewModelStoreOwner provides scenario.owner) {
                ProvideFeatures(scenario.flags) { scenario.content(scenario.flags) }
            }
        }
    }

    /** Replaces the current run by [scenario] (or by nothing) and waits until the old one is gone. */
    fun show(rule: ComposeContentTestRule, scenario: Scenario?) {
        val previous = current?.second
        rule.runOnIdle { current = scenario?.let { runs++ to it } }
        rule.waitForIdle()
        previous?.owner?.viewModelStore?.clear()
    }
}

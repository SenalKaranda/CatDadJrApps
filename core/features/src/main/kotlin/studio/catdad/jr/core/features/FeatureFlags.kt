package studio.catdad.jr.core.features

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * The parent's feature toggles (00-shared-platform §5.1), with the live-update rule of §5.2 rule 6.
 *
 * **Two snapshots.**
 * - [state] is what the parent has chosen, including edits made in the parent area a moment ago. Every edit is
 *   persisted before [state] shows it, so killing the process loses nothing. The parent panel reads this one.
 * - [applied] is what the kid-facing UI uses ([ProvideFeatures], [isEnabled]). It changes only when
 *   [applyPendingChanges] is called, which the parent-area scaffold does when the parent leaves the parent area:
 *   features appear or disappear then, without a restart. On a cold start [applied] is the stored values directly.
 *
 * **Before the first read** both snapshots are the all-off placeholder ([FeatureSnapshot.isLoaded] false):
 * [isEnabled] is false for every key and [ProvideFeatures] composes nothing. An entry point that may run at cold
 * start and must not simply refuse (an intent or deep link, an app shortcut) calls [awaitLoaded] first.
 *
 * **Call order.** [set], [applyPreset], [dismissResetNotice] and [applyPendingChanges] take effect one at a time,
 * in the order they were called: each call is queued when it starts, before it first suspends. Start them with
 * `CoroutineStart.UNDISPATCHED` from a click handler (as [FeaturesSection] does), so an edit made just before the
 * parent leaves is queued in front of the [applyPendingChanges] that leaving triggers. A started call completes
 * even if its caller is cancelled.
 *
 * **Effective values (the cascade).** A feature is on when its own value is on and every feature it requires is
 * (effectively) on. So:
 * - turning a feature off turns off everything that requires it, directly or indirectly; the snapshots show
 *   those as off, while their own values are kept for when the requirement comes back;
 * - turning a feature on also turns on everything it requires, so that it really is on. The parent panel says so
 *   in the feature's dependency note before the parent does it.
 *
 * **Presets.** [set] switches the preset to [AgePreset.CUSTOM] (unless nothing changes); [applyPreset] overwrites
 * every registered feature with the preset's defaults, also after a custom change. See [FeatureSettings].
 *
 * **Failure.** Nothing here throws into the UI because of storage. A file that cannot be read is read again with
 * a short, capped backoff while everything stays off; a corrupt file, or one with an unknown format version or
 * preset, gives the LITTLE values and the reset notice ([FeatureSnapshot.resetNotice]); a failed write leaves
 * [state] as it was. Programming errors still throw: [set] with a key that is not registered, [applyPreset] with
 * CUSTOM.
 */
interface FeatureFlags : FeatureGuard {

    /** This app's features. */
    val registry: FeatureRegistry

    /** The parent's current choices: every persisted edit, at once. For the parent area. */
    val state: StateFlow<FeatureSnapshot>

    /** What the kid-facing UI uses. Advances only in [applyPendingChanges] (and on the first load). */
    val applied: StateFlow<FeatureSnapshot>

    /** Sets [key] for the parent and persists it; the preset becomes CUSTOM. Applies to the kid UI only later. */
    suspend fun set(key: FeatureKey, enabled: Boolean)

    /** Applies the named [preset] to every registered feature and persists it. Not for [AgePreset.CUSTOM]. */
    suspend fun applyPreset(preset: AgePreset)

    /**
     * Makes [applied] equal to [state], after every edit called before it. This is how a parent's change reaches
     * the kid-facing UI (00 §5.2 rule 6), so the parent-area scaffold (WP-C08) must call it on **every** way out
     * of the parent area:
     * - back or up navigation out of the parent area;
     * - the PIN session ending by timeout while the parent area is open;
     * - `onStop` of the activity while the parent area is shown (home button, app switcher, screen off).
     *
     * Missing one only delays the change until the next exit or cold start (where [applied] is the stored
     * values), but the parent expects it at once. Call it from the scaffold, not from a screen: a screen that is
     * not composed when the parent leaves would never call it.
     */
    suspend fun applyPendingChanges()

    /** Hides the "settings were reset" notice ([FeatureSnapshot.resetNotice]) and persists that. For the parent panel. */
    suspend fun dismissResetNotice()

    /**
     * Suspends until the stored values are loaded ([applied] is no longer the all-off placeholder). Until then
     * [isEnabled] is false for every key. An entry point that can run at cold start (an intent or deep link, an
     * app shortcut) and should honour an enabled feature awaits this before it checks:
     *
     * ```
     * lifecycleScope.launch {
     *     flags.awaitLoaded()
     *     flags.runIfEnabled(MyFeatures.Share) { share(intent) }
     * }
     * ```
     */
    suspend fun awaitLoaded() {
        applied.first { it.isLoaded }
    }

    /**
     * Whether [key] is on for the kid-facing UI right now (the [applied] snapshot). Not composable; for handlers.
     * False for every key until the stored values are loaded (see [awaitLoaded]).
     */
    override fun isEnabled(key: FeatureKey): Boolean = applied.value.isEnabled(key)
}

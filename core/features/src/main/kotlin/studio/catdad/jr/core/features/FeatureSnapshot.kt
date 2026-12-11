package studio.catdad.jr.core.features

import androidx.compose.runtime.Immutable
import java.util.Collections

/**
 * An immutable view of every registered feature's **effective** value (cascade applied), plus the current preset
 * (00-shared-platform §5.1). The UI gets it through [LocalFeatures]; non-UI code through [FeatureFlags.applied]
 * or [FeatureFlags.isEnabled].
 *
 * A key that is not registered is always off, and so is every key while the snapshot is not loaded.
 */
@Immutable
class FeatureSnapshot internal constructor(
    /** The current preset; [AgePreset.CUSTOM] after the parent changed a single toggle. */
    val preset: AgePreset,
    values: Map<String, Boolean>,
    /**
     * False only for the placeholder a [FeatureFlagsStore] holds until it has read its file. The placeholder is
     * **all-off**: [get] and [isEnabled] are false for every key, so nothing that runs before the first read (an
     * intent, an app shortcut, a [FeatureGuard] check at cold start) can use a feature the parent turned off.
     * [ProvideFeatures] composes nothing until the real values are there; an entry point that must not simply
     * refuse calls [FeatureFlags.awaitLoaded] first.
     */
    val isLoaded: Boolean,
    /**
     * True when the stored settings could not be used (a corrupt file, or one with an unknown format version or
     * preset) and were reset to the fail-safe values. Stays true, also across restarts, until the parent dismisses
     * the notice in the parent panel ([FeatureFlags.dismissResetNotice]).
     */
    val resetNotice: Boolean = false,
) : FeatureGuard {
    // Not loaded: no values at all, whatever the snapshot was built from.
    private val values: Map<String, Boolean> =
        if (isLoaded) Collections.unmodifiableMap(HashMap(values)) else emptyMap()

    /** True if the snapshot is loaded and [key] is registered and effectively on. */
    operator fun get(key: FeatureKey): Boolean = values[key.id] == true

    override fun isEnabled(key: FeatureKey): Boolean = get(key)

    /** Ids of the registered features that are effectively on (none while not loaded). */
    val enabledIds: Set<String> get() = values.filterValues { it }.keys

    override fun equals(other: Any?): Boolean =
        other is FeatureSnapshot && other.preset == preset && other.isLoaded == isLoaded &&
            other.resetNotice == resetNotice && other.values == values

    override fun hashCode(): Int =
        ((preset.hashCode() * 31 + isLoaded.hashCode()) * 31 + resetNotice.hashCode()) * 31 + values.hashCode()

    override fun toString(): String =
        "FeatureSnapshot(preset=$preset, loaded=$isLoaded, resetNotice=$resetNotice, on=${enabledIds.sorted()})"

    internal companion object {
        /** What a [FeatureFlagsStore] holds until it has read its file: not loaded, every feature off. */
        val NotLoaded: FeatureSnapshot = FeatureSnapshot(AgePreset.LITTLE, emptyMap(), isLoaded = false)
    }
}

/**
 * Anything that can say whether a feature is on, for entry points that are not composed UI: intents and deep
 * links, app shortcuts, gestures, hardware-keyboard shortcuts (00-shared-platform §5.2 rule 3). [FeatureFlags]
 * answers from the applied (kid-facing) snapshot; a [FeatureSnapshot] (e.g. `LocalFeatures.current` inside a
 * gesture handler) answers from itself. Before the first read every answer is "off"; see
 * [FeatureFlags.awaitLoaded].
 */
fun interface FeatureGuard {
    fun isEnabled(key: FeatureKey): Boolean
}

/**
 * Runs [action] only if [key] is on. When it is off this does nothing and returns false, so a handler can report
 * the event as not handled:
 *
 * ```
 * override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
 *     KeyEvent.KEYCODE_L -> flags.runIfEnabled(MyFeatures.Layers) { openLayers() }
 *     else -> super.onKeyShortcut(keyCode, event)
 * }
 * ```
 */
inline fun FeatureGuard.runIfEnabled(key: FeatureKey, action: () -> Unit): Boolean {
    if (!isEnabled(key)) return false
    action()
    return true
}

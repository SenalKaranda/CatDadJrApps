package studio.catdad.jr.core.features

import androidx.compose.runtime.Immutable
import java.util.Collections

/**
 * What the parent chose: a preset and a stored value per feature id. Pure and immutable; [FeatureFlagsStore]
 * persists it, and the in-memory fakes of `:core:testing` use it directly, so both behave the same.
 *
 * - [preset]: the current preset; [AgePreset.CUSTOM] after any single change.
 * - [basePreset]: the last named preset. While [preset] is CUSTOM, a feature without a stored value (a key that an
 *   app update registered later) takes this preset's default. Equal to [preset] for a named preset.
 * - [stored]: id -> value. Ids that are no longer registered stay in here (and in the file) but are ignored.
 * - [resetNotice]: the stored settings could not be used and were reset to the fail-safe values; the parent
 *   panel says so until the parent dismisses it ([withoutResetNotice]). Edits and presets keep it.
 *
 * Effective values ([resolve]) apply the cascade: a feature is on when its own value is on **and** every
 * requirement is (effectively) on. See [withFeature] and [withPreset] for what a change does.
 */
@Immutable
class FeatureSettings(
    val preset: AgePreset,
    val basePreset: AgePreset,
    stored: Map<String, Boolean>,
    val resetNotice: Boolean = false,
) {
    val stored: Map<String, Boolean> = Collections.unmodifiableMap(LinkedHashMap(stored))

    init {
        require(basePreset.isNamed) { "basePreset must be LITTLE, GROWING or BIG_KID, not $basePreset" }
        require(preset == AgePreset.CUSTOM || preset == basePreset) { "basePreset of the named preset $preset must be $preset" }
    }

    /**
     * Effective values for every key of [registry] (the snapshot the UI reads). Own value: the stored one, else
     * the default of [preset] (of [basePreset] while CUSTOM). Effective value: own value AND every requirement's
     * effective value.
     */
    fun resolve(registry: FeatureRegistry): FeatureSnapshot = resolve(registry, isLoaded = true)

    internal fun resolve(registry: FeatureRegistry, isLoaded: Boolean): FeatureSnapshot {
        val effective = HashMap<String, Boolean>(registry.keys.size * 2)
        for (key in registry.evaluationOrder) {
            val own = ownValue(registry, key)
            effective[key.id] = own && registry.requirementsOf(key).all { effective.getValue(it.id) }
        }
        return FeatureSnapshot(preset, effective, isLoaded, resetNotice)
    }

    /**
     * The result of the parent setting [key] to [enabled] (`FeatureFlags.set`):
     * - Turning a feature **off** stores off for it alone. Its dependents keep their own values but are
     *   effectively off while it is off (the cascade), and come back when it is turned on again.
     * - Turning a feature **on** stores on for it and for everything it requires, directly or indirectly, so it
     *   really is on afterwards. The parent panel says so beforehand ("Turning this on also turns on …").
     * - Any change switches [preset] to CUSTOM. Every registered feature is stored explicitly first, so the
     *   custom choice keeps its values when an app update changes a preset's defaults. [basePreset] is kept.
     * - When nothing would change, this is returned unchanged (the preset stays as it is).
     *
     * Throws [IllegalArgumentException] if [key] is not registered.
     */
    fun withFeature(registry: FeatureRegistry, key: FeatureKey, enabled: Boolean): FeatureSettings {
        val target = registry.registered(key)
        val current = registry.keys.associate { it.id to ownValue(registry, it) }
        val next = LinkedHashMap(current)
        next[target.id] = enabled
        if (enabled) for (requirement in registry.allRequirementsOf(target)) next[requirement.id] = true
        if (next == current) return this
        val merged = LinkedHashMap(stored)
        merged.putAll(next)
        return FeatureSettings(AgePreset.CUSTOM, basePreset, merged, resetNotice)
    }

    /**
     * The result of applying the named [preset] (`FeatureFlags.applyPreset`): every registered feature is
     * overwritten with that preset's default. Ids that are not registered keep their stored values. Applying the
     * same preset again after a custom change is allowed and restores it.
     *
     * Throws [IllegalArgumentException] for [AgePreset.CUSTOM], which has no values to apply.
     */
    fun withPreset(registry: FeatureRegistry, preset: AgePreset): FeatureSettings {
        require(preset.isNamed) { "applyPreset needs LITTLE, GROWING or BIG_KID; CUSTOM has no values to apply" }
        val merged = LinkedHashMap(stored)
        for (key in registry.keys) merged[key.id] = registry.defaultOf(key, preset)
        return FeatureSettings(preset, preset, merged, resetNotice)
    }

    /** These settings without the reset notice: the parent dismissed it (`FeatureFlags.dismissResetNotice`). */
    fun withoutResetNotice(): FeatureSettings =
        if (resetNotice) FeatureSettings(preset, basePreset, stored, resetNotice = false) else this

    private fun ownValue(registry: FeatureRegistry, key: FeatureKey): Boolean =
        stored[key.id] ?: registry.defaultOf(key, if (preset.isNamed) preset else basePreset)

    override fun equals(other: Any?): Boolean =
        other is FeatureSettings && other.preset == preset && other.basePreset == basePreset &&
            other.stored == stored && other.resetNotice == resetNotice

    override fun hashCode(): Int =
        ((preset.hashCode() * 31 + basePreset.hashCode()) * 31 + stored.hashCode()) * 31 + resetNotice.hashCode()

    override fun toString(): String =
        "FeatureSettings(preset=$preset, basePreset=$basePreset, stored=$stored, resetNotice=$resetNotice)"

    companion object {
        /** The fail-safe settings: LITTLE, nothing stored, so every feature has its LITTLE default. */
        val Default: FeatureSettings = FeatureSettings(AgePreset.LITTLE, AgePreset.LITTLE, emptyMap())

        /** The named [preset] applied to every key of [registry], as `FeatureFlags.applyPreset` stores it. */
        fun of(registry: FeatureRegistry, preset: AgePreset): FeatureSettings = Default.withPreset(registry, preset)
    }
}

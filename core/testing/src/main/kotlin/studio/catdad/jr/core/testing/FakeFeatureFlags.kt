package studio.catdad.jr.core.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.features.FeatureFlags
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.features.FeatureSettings
import studio.catdad.jr.core.features.FeatureSnapshot

/**
 * In-memory [FeatureFlags] for tests, with exactly the semantics of `FeatureFlagsStore`, because both are built on
 * [FeatureSettings]: the cascade, [set] switching to [AgePreset.CUSTOM], [applyPreset] overwriting every registered
 * key (also the same preset again), unknown ids kept, newly registered keys taking the preset's default, the reset
 * notice ([FeatureSettings.resetNotice], [dismissResetNotice]), and the two snapshots: [state] follows every edit
 * at once, [applied] (the kid-facing UI) only moves on [applyPendingChanges]. Programming errors throw the same way
 * (an unregistered key, applying CUSTOM).
 *
 * It is loaded from the start ([awaitLoaded] returns at once): to test what runs before the store's first read,
 * use the all-off placeholder of a real `FeatureFlagsStore`. Nothing is persisted and nothing suspends, so tests
 * can also use [setNow], [applyPresetNow], [applyNow] and [dismissResetNoticeNow]. Thread-safe; calls take effect
 * in call order.
 */
class FakeFeatureFlags(
    override val registry: FeatureRegistry,
    initial: FeatureSettings = FeatureSettings.Default,
) : FeatureFlags {

    private val lock = Any()
    private var current: FeatureSettings = initial
    private val stateFlow = MutableStateFlow(initial.resolve(registry))
    private val appliedFlow = MutableStateFlow(stateFlow.value)

    /** The settings behind [state]: what `FeatureFlagsStore` would have written to `features.pb`. */
    val settings: FeatureSettings get() = synchronized(lock) { current }

    override val state: StateFlow<FeatureSnapshot> = stateFlow.asStateFlow()

    override val applied: StateFlow<FeatureSnapshot> = appliedFlow.asStateFlow()

    override suspend fun set(key: FeatureKey, enabled: Boolean) = setNow(key, enabled)

    override suspend fun applyPreset(preset: AgePreset) = applyPresetNow(preset)

    override suspend fun applyPendingChanges() = applyNow()

    override suspend fun dismissResetNotice() = dismissResetNoticeNow()

    /** [set] without suspending. */
    fun setNow(key: FeatureKey, enabled: Boolean) = update { it.withFeature(registry, key, enabled) }

    /** [applyPreset] without suspending. */
    fun applyPresetNow(preset: AgePreset) = update { it.withPreset(registry, preset) }

    /** [applyPendingChanges] without suspending: [applied] becomes [state]. */
    fun applyNow() {
        synchronized(lock) { appliedFlow.value = stateFlow.value }
    }

    /** [dismissResetNotice] without suspending. */
    fun dismissResetNoticeNow() = update { it.withoutResetNotice() }

    private inline fun update(change: (FeatureSettings) -> FeatureSettings) {
        synchronized(lock) {
            val next = change(current)
            if (next != current) {
                current = next
                stateFlow.value = next.resolve(registry)
            }
        }
    }

    override fun toString(): String = "FakeFeatureFlags(state=${state.value}, applied=${applied.value})"

    companion object {
        /** The named [preset] applied, as after the first-run setup (00 §6.2 step 4). */
        fun of(registry: FeatureRegistry, preset: AgePreset): FakeFeatureFlags =
            FakeFeatureFlags(registry, FeatureSettings.of(registry, preset))

        /** Every registered feature on: the most UI there can be. */
        fun allOn(registry: FeatureRegistry): FakeFeatureFlags = FakeFeatureFlags(registry, FlagMatrixSettings.allOn(registry))

        /** Every registered feature on except [key]; the cascade turns off everything that needs [key] too. */
        fun allOnExcept(registry: FeatureRegistry, key: FeatureKey): FakeFeatureFlags =
            FakeFeatureFlags(registry, FlagMatrixSettings.allOnExcept(registry, key))
    }
}

/** The flag values of the flag matrix (00-shared-platform §5.2 rule 7). */
object FlagMatrixSettings {
    /** Every registered feature on (preset CUSTOM). */
    fun allOn(registry: FeatureRegistry): FeatureSettings =
        FeatureSettings(AgePreset.CUSTOM, AgePreset.LITTLE, registry.keys.associate { it.id to true })

    /**
     * Every registered feature on except [key], which is off. The cascade applies: every feature that needs [key],
     * directly or not, is off as well.
     */
    fun allOnExcept(registry: FeatureRegistry, key: FeatureKey): FeatureSettings =
        allOn(registry).withFeature(registry, key, false)
}

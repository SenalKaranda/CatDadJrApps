package studio.catdad.jr.core.features

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A minimal in-memory [FeatureFlags] for this module's own UI tests (`:core:testing` has the real fake, but it
 * depends on this module). [state] and [applied] can also be set directly, e.g. to an unloaded snapshot.
 */
internal class InMemoryFlags(
    override val registry: FeatureRegistry,
    initial: FeatureSettings = FeatureSettings.Default,
    loaded: Boolean = true,
) : FeatureFlags {
    var settings: FeatureSettings = initial
        private set

    val stateFlow = MutableStateFlow(initial.resolve(registry, isLoaded = loaded))
    val appliedFlow = MutableStateFlow(stateFlow.value)

    override val state: StateFlow<FeatureSnapshot> = stateFlow.asStateFlow()
    override val applied: StateFlow<FeatureSnapshot> = appliedFlow.asStateFlow()

    /** Every [set] call, recorded the moment the call starts, and whether it started inside a touch dispatch. */
    val setCalls = ArrayList<Pair<String, Boolean>>()
    val setCallsInsideTouchDispatch = ArrayList<Boolean>()

    override suspend fun set(key: FeatureKey, enabled: Boolean) {
        setCalls += key.id to enabled
        setCallsInsideTouchDispatch += Thread.currentThread().stackTrace.any { it.methodName == "dispatchTouchEvent" }
        settings = settings.withFeature(registry, key, enabled)
        stateFlow.value = settings.resolve(registry)
    }

    override suspend fun applyPreset(preset: AgePreset) {
        settings = settings.withPreset(registry, preset)
        stateFlow.value = settings.resolve(registry)
    }

    override suspend fun applyPendingChanges() {
        appliedFlow.value = stateFlow.value
    }

    override suspend fun dismissResetNotice() {
        settings = settings.withoutResetNotice()
        stateFlow.value = settings.resolve(registry)
    }
}

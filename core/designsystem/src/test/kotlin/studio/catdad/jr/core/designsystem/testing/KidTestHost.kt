package studio.catdad.jr.core.designsystem.testing

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.designsystem.sound.AutomaticSpeechGate
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.sound.KidSoundPlayer
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.CatDadJrTheme
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureFlags
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.features.ProvideFeatures
import studio.catdad.jr.core.testing.FakeFeatureFlags

/** The common flags `:core:designsystem` reads, as an app would register them. */
internal object DsFeatures {
    val registry: FeatureRegistry = FeatureRegistry.build {
        common(CommonFeatures.Labels)
        common(CommonFeatures.SpokenLabels)
        common(CommonFeatures.KidThemePicker)
        common(CommonFeatures.Sounds)
        common(CommonFeatures.Haptics)
        common(CommonFeatures.CalmMotion)
    }

    /** Every flag on. Note: that includes `common.calm_motion`, so motion is calm. */
    fun allOn(): FakeFeatureFlags = FakeFeatureFlags.allOn(registry)

    fun allOnExcept(key: FeatureKey): FakeFeatureFlags = FakeFeatureFlags.allOnExcept(registry, key)

    /** Every flag on except `common.calm_motion`: full, expressive motion. */
    fun fullMotion(): FakeFeatureFlags = allOnExcept(CommonFeatures.CalmMotion)
}

/** Records the sounds asked for; as a speech gate it answers [speechAllowed]. */
internal class RecordingSounds(var speechAllowed: Boolean = true) : KidSoundPlayer, AutomaticSpeechGate {
    val played = ArrayList<KidSound>()

    override fun play(sound: KidSound) {
        played += sound
    }

    override fun isAutomaticSpeechAllowed(): Boolean = speechAllowed
}

/** Stands in for the platform's haptics (the theme wraps it by `common.haptics`). */
internal class RecordingHaptics : HapticFeedback {
    val performed = ArrayList<HapticFeedbackType>()

    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        performed += hapticFeedbackType
    }
}

/**
 * Kid UI as an app composes it: `ProvideFeatures`, the platform haptics ([haptics] stands in for them), then
 * `CatDadJrTheme`, on the theme's background.
 */
@Composable
internal fun KidTestContent(
    flags: FeatureFlags,
    look: LookSettings = LookSettings.Default,
    brand: AppBrand = AppBrand.SKETCHPAD,
    sounds: KidSoundPlayer = RecordingSounds(),
    haptics: HapticFeedback = RecordingHaptics(),
    systemDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    ProvideFeatures(flags) {
        CompositionLocalProvider(LocalHapticFeedback provides haptics) {
            CatDadJrTheme(brand, look, sounds = sounds, systemDark = systemDark) {
                Surface(color = MaterialTheme.colorScheme.background, content = content)
            }
        }
    }
}

/**
 * Watches the composition from outside: [recompositions] counts the times a recomposer applied changes, and
 * [stateWrites] the writes to snapshot state. Zero writes over a stretch of time means nothing could have been
 * invalidated: no recomposition, no relayout, no redraw.
 */
internal class CompositionProbe : AutoCloseable {
    private var writes = 0
    private val handle: ObserverHandle = Snapshot.registerGlobalWriteObserver { writes++ }

    val stateWrites: Int get() = writes

    val recompositions: Long get() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    override fun close() = handle.dispose()
}

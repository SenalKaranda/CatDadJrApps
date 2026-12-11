package studio.catdad.jr.core.designsystem.motion

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * How much the kid UI moves (00-shared-platform §7.5).
 *
 * - [FULL]: expressive springs, squish on press, shape morphs, particles.
 * - [CALM] (`common.calm_motion`): short fades only. No bounce, no squish, no morph animation, no particles.
 * - [NONE] (the system's "Remove animations", animator duration scale 0): no motion at all. It always wins.
 */
enum class MotionLevel {
    FULL,
    CALM,
    NONE,
    ;

    companion object {
        /** The level for the system setting and the parent's `common.calm_motion` flag; "remove animations" wins. */
        fun of(systemAnimationsRemoved: Boolean, calmMotion: Boolean): MotionLevel = when {
            systemAnimationsRemoved -> NONE
            calmMotion -> CALM
            else -> FULL
        }
    }
}

/**
 * The animation specs of the kid components for one [MotionLevel]. Components take every spec from here (through
 * [LocalKidMotion]), so a level is honoured everywhere. Animated values are read in the draw phase
 * (`graphicsLayer { }`, `drawBehind { }`): an animation never recomposes, and an idle screen does no work at all.
 */
@Immutable
class KidMotion internal constructor(
    val level: MotionLevel,
    private val expressive: MotionScheme,
) {
    /** Movement, size and shape. FULL: the expressive fast spatial spring (it overshoots). Otherwise: no animation. */
    fun <T> spatial(): AnimationSpec<T> = if (level == MotionLevel.FULL) expressive.fastSpatialSpec() else snap()

    /** Bigger movement (a morph, a selection). FULL: the expressive default spatial spring. Otherwise: no animation. */
    fun <T> spatialDefault(): AnimationSpec<T> = if (level == MotionLevel.FULL) expressive.defaultSpatialSpec() else snap()

    /** Colour and opacity. FULL: the expressive effects spec. CALM: a short fade. NONE: no animation. */
    fun <T> effects(): AnimationSpec<T> = when (level) {
        MotionLevel.FULL -> expressive.fastEffectsSpec()
        MotionLevel.CALM -> tween(durationMillis = CALM_FADE_MILLIS)
        MotionLevel.NONE -> snap()
    }

    /** The scale of a pressed control: 0.9 with full motion (the "squish"), 1 otherwise. */
    val pressScale: Float get() = if (level == MotionLevel.FULL) PRESS_SCALE else 1f

    /** The opacity of a pressed control with calm motion (a short fade instead of the squish); 1 otherwise. */
    val pressAlpha: Float get() = if (level == MotionLevel.CALM) CALM_PRESS_ALPHA else 1f

    /** Particles and other decorative movement: with full motion only. */
    val particles: Boolean get() = level == MotionLevel.FULL

    /** The Material 3 motion scheme for this level, for `MaterialExpressiveTheme`. */
    internal val materialScheme: MotionScheme
        get() = when (level) {
            MotionLevel.FULL -> expressive
            MotionLevel.CALM -> CalmMotionScheme
            MotionLevel.NONE -> NoMotionScheme
        }

    override fun equals(other: Any?): Boolean = other is KidMotion && other.level == level

    override fun hashCode(): Int = level.hashCode()

    override fun toString(): String = "KidMotion($level)"

    companion object {
        const val PRESS_SCALE: Float = 0.9f
        const val CALM_PRESS_ALPHA: Float = 0.7f
        const val CALM_FADE_MILLIS: Int = 150

        private val levels = MotionLevel.entries.map { KidMotion(it, MotionScheme.expressive()) }

        /** The (shared) motion of [level]. */
        fun of(level: MotionLevel): KidMotion = levels[level.ordinal]
    }
}

/** Calm motion for Material's own components: short fades for everything, nothing that overshoots. */
private object CalmMotionScheme : MotionScheme {
    private fun <T> fade(): FiniteAnimationSpec<T> = tween(durationMillis = KidMotion.CALM_FADE_MILLIS)
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = fade()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = fade()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = fade()
}

/** "Remove animations": Material's own components do not move either. */
private object NoMotionScheme : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

/** The motion of the kid UI; `CatDadJrTheme` provides it. Outside the theme: full motion. */
val LocalKidMotion: ProvidableCompositionLocal<KidMotion> = staticCompositionLocalOf { KidMotion.of(MotionLevel.FULL) }

/** True when the system's "Remove animations" is on: the animator duration scale is 0. */
fun systemAnimationsRemoved(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/**
 * [systemAnimationsRemoved], read when the composition starts and again on every resume: the setting can only change
 * while the app is not in front. No observer, no polling, and no recomposition unless the value changed.
 */
@Composable
fun rememberSystemAnimationsRemoved(): Boolean {
    val context = LocalContext.current
    var removed by remember(context) { mutableStateOf(systemAnimationsRemoved(context)) }
    LifecycleResumeEffect(context) {
        removed = systemAnimationsRemoved(context)
        onPauseOrDispose { }
    }
    return removed
}

/**
 * The press feedback of a kid control, to read in `graphicsLayer { }`: scale (full motion) and alpha (calm motion).
 * The states only change while a press animates; reading them in the layer block keeps that out of composition.
 */
@Composable
internal fun rememberPressFeedback(interactionSource: InteractionSource): PressFeedback {
    val motion = LocalKidMotion.current
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) motion.pressScale else 1f, motion.spatial(), label = "kidPressScale")
    val alpha = animateFloatAsState(if (pressed) motion.pressAlpha else 1f, motion.effects(), label = "kidPressAlpha")
    return remember(scale, alpha) { PressFeedback(scale, alpha) }
}

internal class PressFeedback(val scale: State<Float>, val alpha: State<Float>)

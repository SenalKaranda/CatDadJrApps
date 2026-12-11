package studio.catdad.jr.core.designsystem.internal

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import studio.catdad.jr.core.designsystem.motion.PressFeedback
import studio.catdad.jr.core.designsystem.motion.rememberPressFeedback
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.sound.LocalAutomaticSpeechGate
import studio.catdad.jr.core.designsystem.sound.LocalKidSoundPlayer
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.rememberFeatureEnabled

/**
 * What every pressable kid control shares (00-shared-platform §7.4–§7.6): a click with its sound and haptic, the
 * long-press that speaks the control's name, and the press feedback (squish or fade, per motion level).
 */
internal class KidPress(
    /** Put it where the control is clicked: its own semantics (role, click and long-click actions) included. */
    val clickable: Modifier,
    /** To read in `graphicsLayer { }` or a draw block. */
    val feedback: PressFeedback,
)

/** The press feedback as a layer: the whole control squishes (full motion) or fades (calm motion). */
internal fun Modifier.pressFeedback(feedback: PressFeedback): Modifier = graphicsLayer {
    val scale = feedback.scale.value
    scaleX = scale
    scaleY = scale
    alpha = feedback.alpha.value
}

/**
 * The click behaviour of a kid control.
 *
 * - [onClick] plays [sound] ([LocalKidSoundPlayer]: silent when sounds are off or muted) and [haptic]
 *   ([LocalHapticFeedback]: nothing when `common.haptics` is off), then runs.
 * - [onSpeak] (the spoken name, `common.spoken_labels`): the long-press exists only while that flag is on (00 §5.2
 *   rule 3: no action, no semantics, nothing to reach), and it runs only while automatic speech is allowed
 *   ([LocalAutomaticSpeechGate]: the kid mute silences it).
 */
@Composable
internal fun rememberKidPress(
    onClick: () -> Unit,
    role: Role,
    enabled: Boolean = true,
    sound: KidSound? = KidSound.TAP,
    haptic: HapticFeedbackType? = HapticFeedbackType.ContextClick,
    onClickLabel: String? = null,
    onSpeak: (() -> Unit)? = null,
    onSpeakLabel: String? = null,
): KidPress {
    val interactionSource = remember { MutableInteractionSource() }
    val feedback = rememberPressFeedback(interactionSource)
    val sounds = LocalKidSoundPlayer.current
    val haptics = LocalHapticFeedback.current
    val speechGate = LocalAutomaticSpeechGate.current
    val currentOnClick = rememberUpdatedState(onClick)
    val currentOnSpeak = rememberUpdatedState(onSpeak)
    val speaks = onSpeak != null && rememberFeatureEnabled(CommonFeatures.SpokenLabels)
    val clickable = Modifier.combinedClickable(
        interactionSource = interactionSource,
        indication = LocalIndication.current,
        enabled = enabled,
        onClickLabel = onClickLabel,
        role = role,
        onLongClickLabel = if (speaks) onSpeakLabel else null,
        onLongClick = if (speaks) {
            { if (speechGate.isAutomaticSpeechAllowed()) currentOnSpeak.value?.invoke() }
        } else {
            null
        },
        onClick = {
            if (sound != null) sounds.play(sound)
            if (haptic != null) haptics.performHapticFeedback(haptic)
            currentOnClick.value()
        },
    )
    return KidPress(clickable, feedback)
}

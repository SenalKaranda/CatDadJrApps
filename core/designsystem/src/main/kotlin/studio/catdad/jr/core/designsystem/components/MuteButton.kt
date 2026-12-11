package studio.catdad.jr.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.internal.pressFeedback
import studio.catdad.jr.core.designsystem.motion.rememberPressFeedback
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.sound.LocalKidSoundPlayer
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGate
import studio.catdad.jr.core.features.featureTag

/**
 * The kid mute button (00-shared-platform §7.6): always visible in each app's top bar **while `common.sounds` is
 * on**. With the parent's master switch off it is not composed at all (00 §5.4: "no sounds at all; mute button
 * removed"); it gates itself, so no caller can forget.
 *
 * It is a switch: on means sound is on. Its state is never colour alone: the icon changes (speaker / crossed-out
 * speaker), the shape changes (round / rounded square) and screen readers hear "Sound, on" or "Sound, off".
 *
 * [muted] comes from the app's `LookStore` (`look.muted`), and [onMutedChange] writes it back
 * (`scope.launch { lookStore.setMuted(it) }`): the state is persisted, and `KidSounds` silences sound effects and
 * automatic speech while it is set. Turning sound back on plays a tap, so the child hears that it worked.
 */
@Composable
fun MuteButton(
    muted: Boolean,
    onMutedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    FeatureGate(CommonFeatures.Sounds) {
        val size = LocalUiSize.current.secondary
        val colors = MaterialTheme.colorScheme
        val sounds = LocalKidSoundPlayer.current
        val haptics = LocalHapticFeedback.current
        val interactionSource = remember { MutableInteractionSource() }
        val feedback = rememberPressFeedback(interactionSource)
        val label = stringResource(R.string.ds_sound)
        val state = stringResource(if (muted) R.string.ds_sound_off else R.string.ds_sound_on)
        val shape = if (muted) RoundedCornerShape(size / 4) else CircleShape
        // The tap that says "sound is back": played once [muted] has really become false (the store applied it), so
        // the player lets it through. Never on first composition.
        val wasMuted = remember { booleanArrayOf(muted) }
        LaunchedEffect(muted) {
            if (wasMuted[0] && !muted) sounds.play(KidSound.TAP)
            wasMuted[0] = muted
        }
        Box(
            modifier = modifier
                .featureTag(CommonFeatures.Sounds)
                .size(size)
                .clip(shape)
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    stateDescription = state
                }
                .toggleable(
                    value = !muted,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Switch,
                    onValueChange = { soundOn ->
                        haptics.performHapticFeedback(if (soundOn) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                        onMutedChange(!soundOn)
                    },
                )
                .pressFeedback(feedback),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(size * 0.9f)
                    .background(if (muted) colors.surfaceContainerHighest else colors.tertiaryContainer, shape)
                    .border(2.dp, colors.outline, shape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (muted) KidIcons.VolumeOff else KidIcons.VolumeOn,
                    contentDescription = null,
                    modifier = Modifier.size(size * 0.5f),
                    tint = if (muted) colors.onSurface else colors.onTertiaryContainer,
                )
            }
        }
    }
}

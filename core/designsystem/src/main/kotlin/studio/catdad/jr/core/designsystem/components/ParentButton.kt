package studio.catdad.jr.core.designsystem.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.motion.LocalKidMotion
import studio.catdad.jr.core.designsystem.motion.MotionLevel
import studio.catdad.jr.core.designsystem.size.KidTouchTargets

/**
 * The "Grown-ups" button (00-shared-platform §6.1): small (48 dp), quiet, in the top-end corner of an app's home
 * screen, never on an editor canvas or in a kid toolbar. **Press and hold for two seconds**, while a ring fills,
 * and [onOpen] runs; letting go earlier does nothing and the ring empties.
 *
 * This is the gesture and the visual only. The hold keeps small children from opening the PIN pad by accident; it
 * is not the gate. `:core:parental` (WP-C02) passes an [onOpen] that shows the PIN pad, and the PIN is the gate.
 *
 * - Quiet but visible: the glyph is the outline colour, which still has 3:1 contrast on every surface (00 §7.1).
 * - It makes no sound and it is the one control in kid UI that may be 48 dp (00 §7.3 gives kid controls 56 dp).
 * - Screen readers hear "Grown-ups, hold for two seconds" and can activate it directly: a timed hold is not
 *   possible with TalkBack or Switch Access, and what opens is the PIN pad.
 * - The two seconds are real time, measured on frames: the system's animator scale cannot shorten them. With
 *   "remove animations" the ring fills in four steps instead of smoothly.
 */
@Composable
fun ParentButton(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val stepped = LocalKidMotion.current.level == MotionLevel.NONE
    val scope = rememberCoroutineScope()
    val currentOnOpen = rememberUpdatedState(onOpen)
    // Read in the draw phase only: filling the ring never recomposes.
    val progress = remember { mutableFloatStateOf(0f) }
    val label = stringResource(R.string.ds_grown_ups)
    val hint = stringResource(R.string.ds_grown_ups_hold)
    val open = stringResource(R.string.ds_grown_ups_open)
    Box(
        modifier = modifier
            .size(KidTouchTargets.ParentMinimum)
            .testTag(KidTestTags.PARENT_BUTTON)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = hint
                role = Role.Button
                // For accessibility services only: there is no pointer click, a touch must hold.
                onClick(open) {
                    currentOnOpen.value()
                    true
                }
            }
            .pointerInput(haptics) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val hold = scope.launch {
                        val start = withFrameNanos { it }
                        while (true) {
                            val elapsed = withFrameNanos { it } - start
                            val fraction = (elapsed / HOLD_NANOS.toFloat()).coerceIn(0f, 1f)
                            progress.floatValue = fraction
                            if (fraction >= 1f) break
                        }
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        progress.floatValue = 0f
                        currentOnOpen.value()
                    }
                    waitForUpOrCancellation()
                    if (hold.isActive) {
                        hold.cancel()
                        progress.floatValue = 0f
                    }
                }
            }
            .drawBehind {
                val stroke = 3.dp.toPx()
                val inset = stroke
                val arcSize = Size(size.width - 2 * inset, size.height - 2 * inset)
                drawArc(colors.outlineVariant, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                val raw = progress.floatValue
                val shown = if (stepped) (raw * RING_STEPS).toInt() / RING_STEPS.toFloat() else raw
                if (shown > 0f) {
                    drawArc(colors.primary, -90f, 360f * shown, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(KidIcons.GrownUps, contentDescription = null, modifier = Modifier.size(24.dp), tint = colors.outline)
    }
}

/** How long the parent button must be held (00 §6.1). */
const val PARENT_BUTTON_HOLD_MILLIS: Long = 2_000

private const val HOLD_NANOS: Long = PARENT_BUTTON_HOLD_MILLIS * 1_000_000
private const val RING_STEPS = 4

package studio.catdad.jr.core.designsystem.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.internal.pressFeedback
import studio.catdad.jr.core.designsystem.internal.rememberKidPress
import studio.catdad.jr.core.designsystem.motion.LocalKidMotion
import studio.catdad.jr.core.designsystem.motion.MotionLevel
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.KidSound

/**
 * The five-second undo after a kid's delete (00-shared-platform §5.4 `common.delete`, §7.4).
 *
 * The pattern: when the child confirms ([KidConfirm]), take the thing out of view (do not delete it yet) and call
 * [show]. `onUndo` puts it back; `onExpired` deletes it for real. Exactly one of the two runs for every [show]:
 * - the child taps Undo: `onUndo`;
 * - the time runs out, another [show] replaces this one, or the [KidUndoSnackbar] leaves the screen: `onExpired`.
 *
 * It does not survive process death: keep "hidden, not yet deleted" durable in the app (a flag in its index), and
 * finish such deletes at the next start.
 */
@Stable
class KidUndoState {
    internal class Pending(val id: Int, val message: String, val onUndo: () -> Unit, val onExpired: () -> Unit)

    private var nextId = 0

    internal var pending: Pending? by mutableStateOf(null)
        private set

    /** True while the snackbar is showing. */
    val isShowing: Boolean get() = pending != null

    /** Shows the snackbar with [message] (three words at most, e.g. "Deleted"). A pending one expires first. */
    fun show(message: String, onUndo: () -> Unit, onExpired: () -> Unit = {}) {
        expire()
        pending = Pending(nextId++, message, onUndo, onExpired)
    }

    /** The child tapped Undo. */
    internal fun undo(target: Pending) {
        if (pending !== target) return
        pending = null
        target.onUndo()
    }

    /** Ends the pending undo, if any, as expired: the delete becomes final. */
    fun expire() {
        val target = pending ?: return
        pending = null
        target.onExpired()
    }

    internal fun expire(target: Pending) {
        if (pending === target) expire()
    }

    companion object {
        /** How long the child can undo (00 §5.4). Longer when an accessibility service asks for more time. */
        const val TIMEOUT_MILLIS: Long = 5_000
    }
}

@Composable
fun rememberKidUndoState(): KidUndoState = remember { KidUndoState() }

/**
 * Shows the pending undo of [state]: a short message and a big Undo button, for five seconds
 * ([KidUndoState.TIMEOUT_MILLIS]; longer if the system's accessibility timeout says so). Put it at the bottom of the
 * screen, above the navigation area. It composes nothing while nothing is pending.
 *
 * With full motion a ring around the button drains as the time runs out (drawn in the draw phase); with calm motion
 * or "remove animations" the ring stays still.
 */
@Composable
fun KidUndoSnackbar(state: KidUndoState, modifier: Modifier = Modifier) {
    // Leaving the screen ends the undo window: the delete becomes final rather than staying in limbo.
    DisposableEffect(state) { onDispose { state.expire() } }
    val pending = state.pending ?: return
    val uiSize = LocalUiSize.current
    val colors = MaterialTheme.colorScheme
    val motion = LocalKidMotion.current
    val accessibility = LocalAccessibilityManager.current
    val timeout = remember(pending.id, accessibility) {
        accessibility?.calculateRecommendedTimeoutMillis(
            originalTimeoutMillis = KidUndoState.TIMEOUT_MILLIS,
            containsIcons = true,
            containsText = true,
            containsControls = true,
        )?.coerceAtLeast(KidUndoState.TIMEOUT_MILLIS) ?: KidUndoState.TIMEOUT_MILLIS
    }
    val remaining = remember(pending.id) { Animatable(1f) }
    LaunchedEffect(pending.id, timeout) {
        delay(timeout)
        state.expire(pending)
    }
    if (motion.level == MotionLevel.FULL) {
        LaunchedEffect(pending.id, timeout) {
            remaining.animateTo(0f, tween(durationMillis = timeout.toInt(), easing = LinearEasing))
        }
    }
    val press = rememberKidPress(
        onClick = { state.undo(pending) },
        role = Role.Button,
        sound = KidSound.UNDO_WHOOSH,
        haptic = HapticFeedbackType.Confirm,
    )
    Surface(
        modifier = modifier
            .padding(uiSize.spacing)
            .widthIn(max = 560.dp)
            .testTag(KidTestTags.UNDO_SNACKBAR)
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = CircleShape,
        color = colors.inverseSurface,
        contentColor = colors.inverseOnSurface,
    ) {
        Row(
            Modifier.padding(start = uiSize.spacing * 2, end = uiSize.spacing / 2, top = uiSize.spacing / 2, bottom = uiSize.spacing / 2),
            horizontalArrangement = Arrangement.spacedBy(uiSize.spacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = pending.message,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .testTag(KidTestTags.UNDO_SNACKBAR_ACTION)
                    .semantics(mergeDescendants = true) { }
                    .then(press.clickable)
                    .pressFeedback(press.feedback)
                    .background(colors.inversePrimary, CircleShape)
                    .padding(end = uiSize.spacing),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ring = colors.inverseSurface
                Box(
                    Modifier.size(uiSize.secondary).drawBehind {
                        val stroke = 4.dp.toPx()
                        val inset = stroke * 1.5f
                        drawArc(
                            color = ring,
                            startAngle = -90f,
                            sweepAngle = 360f * remaining.value,
                            useCenter = false,
                            topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                            size = androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset),
                            style = Stroke(stroke, cap = StrokeCap.Round),
                        )
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(KidIcons.Undo, contentDescription = null, modifier = Modifier.size(uiSize.secondary * 0.46f), tint = colors.inverseSurface)
                }
                Text(stringResource(R.string.ds_undo), style = MaterialTheme.typography.labelLarge, color = colors.inverseSurface)
            }
        }
    }
}

package studio.catdad.jr.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.internal.pressFeedback
import studio.catdad.jr.core.designsystem.internal.rememberKidPress
import studio.catdad.jr.core.designsystem.size.KidTouchTargets
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.KidSound

/**
 * A round icon button of the kid UI (00-shared-platform §7.4).
 *
 * - Size: [LocalUiSize]'s secondary size (72 / 64 / 56 dp) unless [size] says otherwise; never below 56 dp.
 * - [contentDescription] is required: an icon alone says nothing to a screen reader (00 §10.3).
 * - [enabled] false is for an action that has nothing to do right now (undo with nothing to undo): it is drawn
 *   smaller, hollow and fainter, and announced as disabled. It is **not** how a feature is switched off: a feature
 *   that is off is not composed at all (00 §5.2).
 * - Press: squish or fade per motion level, [sound] and a haptic.
 * - [onSpeakLabel]: long-press speaks the name (see [KidToolButton]).
 */
@Composable
fun KidIconButton(
    icon: Painter,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = LocalUiSize.current.secondary,
    sound: KidSound? = KidSound.TAP,
    onSpeakLabel: (() -> Unit)? = null,
) {
    val target = size.coerceAtLeast(KidTouchTargets.KidMinimum)
    val colors = MaterialTheme.colorScheme
    val press = rememberKidPress(
        onClick = onClick,
        role = Role.Button,
        enabled = enabled,
        sound = sound,
        haptic = HapticFeedbackType.ContextClick,
        onSpeak = onSpeakLabel,
        onSpeakLabel = stringResource(R.string.ds_action_hear_name),
    )
    Box(
        modifier = modifier
            .size(target)
            .clip(CircleShape)
            .semantics(mergeDescendants = true) { this.contentDescription = contentDescription }
            .then(press.clickable)
            .pressFeedback(press.feedback),
        contentAlignment = Alignment.Center,
    ) {
        // Enabled: a filled disc. Disabled: a smaller hollow ring, so the difference is shape and size, not colour alone.
        val disc = if (enabled) {
            Modifier.size(target * ENABLED_FRACTION).background(colors.secondaryContainer, CircleShape)
                .border(2.dp, colors.outline, CircleShape)
        } else {
            Modifier.size(target * DISABLED_FRACTION).border(2.dp, colors.outlineVariant, CircleShape)
        }
        Box(disc, contentAlignment = Alignment.Center) {
            Icon(
                painter = icon,
                contentDescription = null,
                modifier = Modifier.size(target * (if (enabled) ICON_FRACTION else DISABLED_ICON_FRACTION)),
                tint = if (enabled) colors.onSecondaryContainer else colors.outline,
            )
        }
    }
}

/** [KidIconButton] with a vector icon. */
@Composable
fun KidIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = LocalUiSize.current.secondary,
    sound: KidSound? = KidSound.TAP,
    onSpeakLabel: (() -> Unit)? = null,
) = KidIconButton(rememberVectorPainter(icon), contentDescription, onClick, modifier, enabled, size, sound, onSpeakLabel)

/**
 * Undo and redo, side by side (00-shared-platform §7.4): always visible in editors, and big ([LocalUiSize]'s primary
 * size). A button with nothing to do is shown disabled (see [KidIconButton]), not removed, so the pair never jumps.
 * Each plays the undo whoosh.
 */
@Composable
fun UndoRedoPair(
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiSize = LocalUiSize.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(uiSize.spacing), verticalAlignment = Alignment.CenterVertically) {
        KidIconButton(
            icon = KidIcons.Undo,
            contentDescription = stringResource(R.string.ds_undo),
            onClick = onUndo,
            modifier = Modifier.testTag(KidTestTags.UNDO),
            enabled = canUndo,
            size = uiSize.primary,
            sound = KidSound.UNDO_WHOOSH,
        )
        KidIconButton(
            icon = KidIcons.Redo,
            contentDescription = stringResource(R.string.ds_redo),
            onClick = onRedo,
            modifier = Modifier.testTag(KidTestTags.REDO),
            enabled = canRedo,
            size = uiSize.primary,
            sound = KidSound.UNDO_WHOOSH,
        )
    }
}

private const val ENABLED_FRACTION = 0.9f
private const val DISABLED_FRACTION = 0.7f
private const val ICON_FRACTION = 0.5f
private const val DISABLED_ICON_FRACTION = 0.36f

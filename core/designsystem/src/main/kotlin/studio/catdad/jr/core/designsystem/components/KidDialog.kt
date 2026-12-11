package studio.catdad.jr.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.internal.pressFeedback
import studio.catdad.jr.core.designsystem.internal.rememberKidPress
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.window.GuardWindowKeys

/**
 * One choice of a [KidDialog]: an icon **and** a word (00-shared-platform §7.4), so a child who cannot read yet and
 * a child who cannot tell the colours apart both know what it does. Keep [label] to three words at most (00 §4).
 */
@Immutable
class KidDialogChoice(
    val icon: ImageVector,
    val label: String,
    /** The sound of the choice; a plain tap by default. */
    val sound: KidSound = KidSound.TAP,
    val onClick: () -> Unit,
)

/**
 * A dialog for the child (00-shared-platform §7.4): a picture, a short question and at most **two** big choices,
 * each an icon with a word. There is no third button and no text-only button; back and a tap outside call
 * [onDismissRequest].
 *
 * The [primary] choice is the filled one, at the end; the [secondary] one is outlined, at the start. The two differ
 * by icon, word, fill and outline, never by colour alone.
 *
 * It is a kid dialog: not a parent or PIN window, so no `FLAG_SECURE` (00 §9.4).
 */
@Composable
fun KidDialog(
    onDismissRequest: () -> Unit,
    title: String,
    primary: KidDialogChoice,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    secondary: KidDialogChoice? = null,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GuardWindowKeys()
        KidDialogContent(title, primary, modifier.padding(24.dp), icon, secondary)
    }
}

/** The card of a [KidDialog] without its window: for embedding in a screen, previews and screenshots. */
@Composable
fun KidDialogContent(
    title: String,
    primary: KidDialogChoice,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    secondary: KidDialogChoice? = null,
) {
    val uiSize = LocalUiSize.current
    Surface(
        modifier = modifier.widthIn(max = 560.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        border = androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(
            // Scrolls when the font scale or a short window leaves too little room: nothing is ever clipped.
            Modifier.verticalScroll(rememberScrollState()).padding(uiSize.spacing * 2),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(uiSize.spacing),
        ) {
            if (icon != null) {
                Box(
                    Modifier.size(uiSize.secondary).background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(uiSize.secondary * 0.56f), tint = MaterialTheme.colorScheme.onTertiaryContainer)
                }
            }
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(uiSize.spacing * 2), verticalAlignment = Alignment.Top) {
                if (secondary != null) ChoiceButton(secondary, filled = false, Modifier.testTag(KidTestTags.dialogChoice(1)))
                ChoiceButton(primary, filled = true, Modifier.testTag(KidTestTags.dialogChoice(0)))
            }
        }
    }
}

@Composable
private fun ChoiceButton(choice: KidDialogChoice, filled: Boolean, modifier: Modifier = Modifier) {
    val size = LocalUiSize.current.primary
    val colors = MaterialTheme.colorScheme
    val press = rememberKidPress(
        onClick = choice.onClick,
        role = Role.Button,
        sound = choice.sound,
        haptic = if (filled) HapticFeedbackType.Confirm else HapticFeedbackType.ContextClick,
    )
    val shape = RoundedCornerShape(size / 3)
    Column(
        // No content description: the word is on screen, and the merged node reads it.
        modifier = modifier
            .widthIn(min = size)
            .clip(shape)
            .semantics(mergeDescendants = true) { }
            .then(press.clickable)
            .pressFeedback(press.feedback),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val container = if (filled) {
            Modifier.background(colors.primary, shape)
        } else {
            Modifier.background(colors.surfaceContainerHighest, shape).border(3.dp, colors.outline, shape)
        }
        Box(Modifier.size(size).then(container), contentAlignment = Alignment.Center) {
            Icon(choice.icon, contentDescription = null, modifier = Modifier.size(size * 0.56f), tint = if (filled) colors.onPrimary else colors.onSurface)
        }
        Text(
            text = choice.label,
            modifier = Modifier.widthIn(max = size * 1.6f),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * "Delete?" (00-shared-platform §7.4, `common.delete`): [question] with a big ✗ (no; outlined, at the start) and a
 * big ✓ (yes; filled, at the end). Back and a tap outside mean no.
 *
 * After the child says yes, give them five seconds to change their mind: remove the thing from view, call
 * [KidUndoState.show], and only really delete it when that expires (see [KidUndoSnackbar]).
 */
@Composable
fun KidConfirm(
    question: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = KidIcons.Delete,
    confirmLabel: String = stringResource(R.string.ds_yes),
    dismissLabel: String = stringResource(R.string.ds_no),
) {
    KidDialog(
        onDismissRequest = onDismiss,
        title = question,
        primary = KidDialogChoice(KidIcons.Check, confirmLabel, onClick = onConfirm),
        modifier = modifier,
        icon = icon,
        secondary = KidDialogChoice(KidIcons.Close, dismissLabel, onClick = onDismiss),
    )
}

/** The card of a [KidConfirm] without its window: for embedding, previews and screenshots. */
@Composable
fun KidConfirmContent(
    question: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = KidIcons.Delete,
    confirmLabel: String = stringResource(R.string.ds_yes),
    dismissLabel: String = stringResource(R.string.ds_no),
) {
    KidDialogContent(
        title = question,
        primary = KidDialogChoice(KidIcons.Check, confirmLabel, onClick = onConfirm),
        modifier = modifier,
        icon = icon,
        secondary = KidDialogChoice(KidIcons.Close, dismissLabel, onClick = onDismiss),
    )
}

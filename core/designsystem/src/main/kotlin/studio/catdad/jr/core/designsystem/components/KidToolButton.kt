package studio.catdad.jr.core.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.internal.MorphContainerStyle
import studio.catdad.jr.core.designsystem.internal.morphContainer
import studio.catdad.jr.core.designsystem.internal.pressFeedback
import studio.catdad.jr.core.designsystem.internal.rememberKidPress
import studio.catdad.jr.core.designsystem.motion.LocalKidMotion
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.featureTag
import studio.catdad.jr.core.features.rememberFeatureEnabled

/**
 * A tool in a toolbar or rail (00-shared-platform §7.4): a big icon, with its word underneath while `common.labels`
 * is on. One of a group is [selected].
 *
 * **Selected is never colour alone** (00 §7.1): the container morphs from a rounded square to a blob, is drawn
 * bigger with a thicker outline, and gets a check badge; screen readers hear "selected".
 *
 * - Size: [LocalUiSize]'s primary size (96 / 80 / 64 dp), never below 56 dp.
 * - [label] is always the content description; it is *shown* only while `common.labels` is on (and then composed
 *   with that feature's tag; off means not composed, and the icon keeps its place).
 * - Press: squish (full motion) or fade (calm motion); a tool-select sound and a haptic tick.
 * - [onSpeakLabel]: long-press speaks the name, while `common.spoken_labels` is on and sound is not muted. Pass
 *   `{ speech.speakLabel(label) }` (`:core:speech`); null means no long-press at all.
 *
 * Needs `ProvideFeatures` above it, like every kid component.
 */
@Composable
fun KidToolButton(
    icon: Painter,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onSpeakLabel: (() -> Unit)? = null,
) {
    val size = LocalUiSize.current.primary
    val motion = LocalKidMotion.current
    val colors = MaterialTheme.colorScheme
    val showLabel = rememberFeatureEnabled(CommonFeatures.Labels)
    val press = rememberKidPress(
        onClick = onClick,
        role = Role.RadioButton,
        enabled = enabled,
        sound = KidSound.TOOL_SELECT,
        haptic = HapticFeedbackType.SegmentTick,
        onSpeak = onSpeakLabel,
        onSpeakLabel = stringResource(R.string.ds_action_hear_name),
    )
    val progress = animateFloatAsState(if (selected) 1f else 0f, motion.spatialDefault(), label = "kidToolSelected")
    val stateText = stringResource(if (selected) R.string.ds_state_selected else R.string.ds_state_not_selected)
    val style = MorphContainerStyle(
        restingFill = colors.surfaceContainerHigh,
        selectedFill = colors.primaryContainer,
        restingOutline = colors.outline,
        selectedOutline = colors.primary,
        restingOutlineWidth = 2.dp,
        selectedOutlineWidth = 4.dp,
        restingScale = RESTING_SCALE,
        selectedScale = SELECTED_SCALE,
    )
    Column(
        modifier = modifier
            .widthIn(min = size)
            .clip(RoundedCornerShape(size / 4))
            .semantics(mergeDescendants = true) {
                contentDescription = label
                this.selected = selected
                stateDescription = stateText
            }
            .then(press.clickable)
            .pressFeedback(press.feedback),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.size(size).morphContainer(progress, style), contentAlignment = Alignment.Center) {
            Icon(
                painter = icon,
                contentDescription = null,
                modifier = Modifier.size(size * ICON_FRACTION),
                tint = if (selected) colors.onPrimaryContainer else colors.onSurface,
            )
            if (selected) {
                // Composed only while selected: the mark that does not depend on colour or shape perception.
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-2).dp, y = 2.dp)
                        .size(size * BADGE_FRACTION)
                        .background(colors.primary, CircleShape)
                        .testTag(KidTestTags.SELECTED_CHECK),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(KidIcons.Check, contentDescription = null, modifier = Modifier.padding(3.dp), tint = colors.onPrimary)
                }
            }
        }
        if (showLabel) {
            Text(
                text = label,
                // The tag goes first: clearAndSetSemantics clears what comes after it on this node.
                modifier = Modifier
                    .featureTag(CommonFeatures.Labels)
                    .clearAndSetSemantics { } // the button already says the label
                    .widthIn(max = size * 1.5f)
                    .padding(horizontal = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** [KidToolButton] with a vector icon. */
@Composable
fun KidToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onSpeakLabel: (() -> Unit)? = null,
) = KidToolButton(rememberVectorPainter(icon), label, selected, onClick, modifier, enabled, onSpeakLabel)

private const val RESTING_SCALE = 0.84f
private const val SELECTED_SCALE = 0.96f
private const val ICON_FRACTION = 0.5f
private const val BADGE_FRACTION = 0.3f

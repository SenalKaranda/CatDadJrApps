package studio.catdad.jr.core.designsystem.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.internal.WrapRow
import studio.catdad.jr.core.designsystem.internal.pressFeedback
import studio.catdad.jr.core.designsystem.internal.rememberKidPress
import studio.catdad.jr.core.designsystem.motion.LocalKidMotion
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.KidColorSchemes
import studio.catdad.jr.core.designsystem.theme.KidTheme
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGate
import studio.catdad.jr.core.features.featureTag

/**
 * The child's theme picker (00-shared-platform §7.1): one big swatch card per [KidTheme], each a small picture of
 * the theme (its surface, a toolbar strip and three colour blobs) with **no text**. The cards wrap and reflow.
 *
 * It exists only while `common.kid_theme_picker` is on; off, it composes nothing and the theme is the parent's
 * choice (it gates itself). Pass the child's current theme as [selected] and store the pick in [onSelect]
 * (`scope.launch { lookStore.setKidTheme(it) }`).
 *
 * - The selected card is never colour alone: a thick outline, a check badge, and "selected" for screen readers; each
 *   card's content description is the theme's name.
 * - The tiny animated preview: picking a card makes its blobs bounce once (full motion only). Nothing moves while
 *   idle.
 */
@Composable
fun KidThemePicker(
    brand: AppBrand,
    selected: KidTheme,
    onSelect: (KidTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    FeatureGate(CommonFeatures.KidThemePicker) {
        WrapRow(
            spacing = LocalUiSize.current.spacing,
            modifier = modifier.featureTag(CommonFeatures.KidThemePicker).semantics { selectableGroup() },
        ) {
            for (theme in KidTheme.entries) {
                ThemeCard(brand, theme, selected = theme == selected, onClick = { onSelect(theme) })
            }
        }
    }
}

@Composable
private fun ThemeCard(brand: AppBrand, theme: KidTheme, selected: Boolean, onClick: () -> Unit) {
    val size = LocalUiSize.current.primary * CARD_FACTOR
    val current = MaterialTheme.colorScheme
    val preview = KidColorSchemes.scheme(brand, theme)
    val motion = LocalKidMotion.current
    val name = stringResource(theme.label)
    val stateText = stringResource(if (selected) R.string.ds_state_selected else R.string.ds_state_not_selected)
    val press = rememberKidPress(onClick = onClick, role = Role.RadioButton, sound = KidSound.TOOL_SELECT, haptic = HapticFeedbackType.SegmentTick)
    val selection = animateFloatAsState(if (selected) 1f else 0f, motion.effects(), label = "kidThemeSelected")
    // The tiny preview animation: one bounce of the blobs when this card becomes the selected one.
    val bounce = remember { Animatable(1f) }
    LaunchedEffect(selected) {
        if (selected && motion.particles) {
            bounce.snapTo(0.6f)
            bounce.animateTo(1f, motion.spatialDefault())
        } else {
            bounce.snapTo(1f)
        }
    }
    val shape = RoundedCornerShape(size / 5)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .testTag(KidTestTags.themeCard(theme.storageId))
            .semantics(mergeDescendants = true) {
                contentDescription = name
                this.selected = selected
                stateDescription = stateText
            }
            .then(press.clickable)
            .pressFeedback(press.feedback)
            .themePreview(preview, current, selection, bounce.asState()),
    ) {
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-6).dp, y = 6.dp)
                    .size(size * 0.26f)
                    .background(current.primary, CircleShape)
                    .testTag(KidTestTags.SELECTED_CHECK),
                contentAlignment = Alignment.Center,
            ) {
                Icon(KidIcons.Check, contentDescription = null, modifier = Modifier.padding(3.dp), tint = current.onPrimary)
            }
        }
    }
}

/** Draws a theme's little picture, and the card's outline in the *current* theme's colours. Draw phase only. */
private fun Modifier.themePreview(
    preview: ColorScheme,
    current: ColorScheme,
    selection: State<Float>,
    bounce: State<Float>,
): Modifier = drawBehind {
    val corner = CornerRadius(size.minDimension / 5f)
    drawRoundRect(preview.surface, cornerRadius = corner)
    // A toolbar strip along the bottom.
    val strip = size.height * 0.24f
    drawRect(preview.primaryContainer, Offset(0f, size.height - strip), Size(size.width, strip))
    // Three blobs: the theme's three accents.
    val radius = size.minDimension * 0.15f * bounce.value
    val y = size.height * 0.4f
    drawCircle(preview.primary, radius, Offset(size.width * 0.24f, y))
    drawCircle(preview.tertiary, radius, Offset(size.width * 0.5f, y))
    drawCircle(preview.secondary, radius, Offset(size.width * 0.76f, y))
    // The outline: thin and quiet at rest, thick in the primary colour when selected.
    val t = selection.value.coerceIn(0f, 1f)
    val thin = 2.dp.toPx()
    val thick = 5.dp.toPx()
    val stroke = thin + (thick - thin) * t
    drawRoundRect(
        color = androidx.compose.ui.graphics.lerp(current.outline, current.primary, t),
        topLeft = Offset(stroke / 2f, stroke / 2f),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = corner,
        style = Stroke(stroke),
    )
}

private const val CARD_FACTOR = 1.25f

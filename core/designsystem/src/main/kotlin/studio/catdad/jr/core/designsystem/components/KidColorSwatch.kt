package studio.catdad.jr.core.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.internal.pressFeedback
import studio.catdad.jr.core.designsystem.internal.rememberKidPress
import studio.catdad.jr.core.designsystem.motion.LocalKidMotion
import studio.catdad.jr.core.designsystem.size.KidTouchTargets
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.KidSound

/**
 * The pattern drawn over a colour swatch (00-shared-platform §7.4: "pattern overlay for colour-blind safety"). Two
 * swatches that look alike to a colour-blind child still differ by their pattern, so give neighbouring colours
 * different ones: [forIndex] cycles through them in palette order.
 */
enum class SwatchPattern {
    /** No pattern: for a single swatch, or the first of a palette. */
    SOLID,
    DOTS,
    STRIPES_DIAGONAL,
    STRIPES_HORIZONTAL,
    STRIPES_VERTICAL,
    GRID,
    CROSSHATCH,
    RINGS,
    ZIGZAG,
    PLUSES,
    ;

    companion object {
        /** The pattern of the swatch at [index] in a palette: all ten patterns, then round again. */
        fun forIndex(index: Int): SwatchPattern = entries[Math.floorMod(index, entries.size)]
    }
}

/**
 * A colour to pick (00-shared-platform §7.4).
 *
 * - Colour is never the only cue: [pattern] is drawn over the colour, [name] is the content description, and the
 *   [selected] swatch gets a ring around it and a check; screen readers hear "selected".
 * - Size: [LocalUiSize]'s secondary size unless [size] says otherwise; never below 56 dp.
 * - [onSpeakName]: long-press speaks the colour's name, while `common.spoken_labels` is on and sound is not muted
 *   (pass `{ speech.speakLabel(name) }`; null means no long-press at all).
 */
@Composable
fun KidColorSwatch(
    color: Color,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pattern: SwatchPattern = SwatchPattern.SOLID,
    size: Dp = LocalUiSize.current.secondary,
    onSpeakName: (() -> Unit)? = null,
) {
    val target = size.coerceAtLeast(KidTouchTargets.KidMinimum)
    val colors = MaterialTheme.colorScheme
    val motion = LocalKidMotion.current
    val press = rememberKidPress(
        onClick = onClick,
        role = Role.RadioButton,
        sound = KidSound.TOOL_SELECT,
        haptic = HapticFeedbackType.SegmentTick,
        onSpeak = onSpeakName,
        onSpeakLabel = stringResource(R.string.ds_action_hear_name),
    )
    val progress = animateFloatAsState(if (selected) 1f else 0f, motion.spatialDefault(), label = "kidSwatchSelected")
    val stateText = stringResource(if (selected) R.string.ds_state_selected else R.string.ds_state_not_selected)
    // Ink that shows on the colour: dark on light colours, light on dark ones.
    val ink = if (color.luminance() > 0.4f) Color.Black else Color.White
    Box(
        modifier = modifier
            .size(target)
            .clip(CircleShape)
            .semantics(mergeDescendants = true) {
                contentDescription = name
                this.selected = selected
                stateDescription = stateText
            }
            .then(press.clickable)
            .pressFeedback(press.feedback)
            .testTag(KidTestTags.SWATCH)
            .swatch(color, ink, pattern, colors.outline, colors.onSurface, progress),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                Modifier.size(target * 0.42f).background(ink, CircleShape).testTag(KidTestTags.SELECTED_CHECK),
                contentAlignment = Alignment.Center,
            ) {
                Icon(KidIcons.Check, contentDescription = null, modifier = Modifier.padding(3.dp), tint = color)
            }
        }
    }
}

/** Draws the swatch: the colour disc, its pattern, a thin outline, and the selection ring. All in the draw phase. */
private fun Modifier.swatch(
    color: Color,
    ink: Color,
    pattern: SwatchPattern,
    outline: Color,
    ring: Color,
    selection: State<Float>,
): Modifier = drawWithCache {
    val disc = Path()
    val patternPath = Path()
    val thin = 2.dp.toPx()
    val ringWidth = 4.dp.toPx()
    val gap = 3.dp.toPx()
    val lineWidth = (size.minDimension / 22f).coerceAtLeast(1.5f)
    onDrawBehind {
        val raw = selection.value
        val t = raw.coerceIn(0f, 1f)
        val outer = size.minDimension / 2f
        // Selected: the disc makes room for the ring. Unselected: a slightly smaller disc.
        val radius = (outer * (RESTING_FRACTION + (SELECTED_FRACTION - RESTING_FRACTION) * raw)).coerceIn(outer * 0.5f, outer - ringWidth - gap)
        disc.rewind()
        disc.addOval(Rect(center, radius))
        drawPath(disc, color)
        if (pattern != SwatchPattern.SOLID) {
            clipPath(disc) { drawPattern(pattern, patternPath, ink.copy(alpha = PATTERN_ALPHA), lineWidth) }
        }
        drawCircle(outline, radius - thin / 2f, style = Stroke(thin))
        if (t > 0f) drawCircle(ring.copy(alpha = t), outer - ringWidth / 2f, style = Stroke(ringWidth))
    }
}

private fun DrawScope.drawPattern(pattern: SwatchPattern, path: Path, ink: Color, lineWidth: Float) {
    val step = size.minDimension / 6f
    val w = size.width
    val h = size.height
    fun line(from: Offset, to: Offset) = drawLine(ink, from, to, lineWidth, StrokeCap.Round)
    when (pattern) {
        SwatchPattern.SOLID -> Unit
        SwatchPattern.DOTS -> {
            var row = 0
            var y = step / 2f
            while (y < h) {
                var x = if (row % 2 == 0) step / 2f else step
                while (x < w) {
                    drawCircle(ink, lineWidth, Offset(x, y))
                    x += step
                }
                y += step
                row++
            }
        }
        SwatchPattern.STRIPES_DIAGONAL -> {
            var offset = -h
            while (offset < w) {
                line(Offset(offset, h), Offset(offset + h, 0f))
                offset += step
            }
        }
        SwatchPattern.STRIPES_HORIZONTAL -> {
            var y = step / 2f
            while (y < h) {
                line(Offset(0f, y), Offset(w, y))
                y += step
            }
        }
        SwatchPattern.STRIPES_VERTICAL -> {
            var x = step / 2f
            while (x < w) {
                line(Offset(x, 0f), Offset(x, h))
                x += step
            }
        }
        SwatchPattern.GRID -> {
            drawPattern(SwatchPattern.STRIPES_HORIZONTAL, path, ink, lineWidth)
            drawPattern(SwatchPattern.STRIPES_VERTICAL, path, ink, lineWidth)
        }
        SwatchPattern.CROSSHATCH -> {
            drawPattern(SwatchPattern.STRIPES_DIAGONAL, path, ink, lineWidth)
            var offset = -h
            while (offset < w) {
                line(Offset(offset, 0f), Offset(offset + h, h))
                offset += step
            }
        }
        SwatchPattern.RINGS -> {
            var radius = step / 2f
            while (radius < size.maxDimension / 2f) {
                drawCircle(ink, radius, style = Stroke(lineWidth))
                radius += step
            }
        }
        SwatchPattern.ZIGZAG -> {
            var y = step / 2f
            while (y < h + step) {
                path.rewind()
                path.moveTo(0f, y)
                var x = 0f
                var up = true
                while (x < w) {
                    x += step / 2f
                    path.lineTo(x, if (up) y - step / 2f else y)
                    up = !up
                }
                drawPath(path, ink, style = Stroke(lineWidth, cap = StrokeCap.Round))
                y += step
            }
        }
        SwatchPattern.PLUSES -> {
            val arm = step / 4f
            var y = step / 2f
            while (y < h) {
                var x = step / 2f
                while (x < w) {
                    line(Offset(x - arm, y), Offset(x + arm, y))
                    line(Offset(x, y - arm), Offset(x, y + arm))
                    x += step
                }
                y += step
            }
        }
    }
}

private const val RESTING_FRACTION = 0.8f
private const val SELECTED_FRACTION = 0.74f
private const val PATTERN_ALPHA = 0.5f

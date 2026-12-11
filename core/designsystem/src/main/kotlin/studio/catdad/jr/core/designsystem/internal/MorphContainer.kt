package studio.catdad.jr.core.designsystem.internal

import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import androidx.graphics.shapes.star

/**
 * The two shapes of a kid control and the morph between them (00-shared-platform §7.4: "selected = morphs to a
 * blob shape"), from `androidx.graphics:graphics-shapes` (stable; Material 3 brings it). Both fit the square
 * −1..1, so a control scales them to its own size. Shared by every control: a [Morph] is immutable.
 */
internal object KidMorphs {
    /** A rounded square: the resting shape. */
    private val roundedSquare: RoundedPolygon = RoundedPolygon.rectangle(width = 2f, height = 2f, rounding = CornerRounding(0.62f))

    /** A soft eight-lobed "cookie": the selected shape. */
    private val blob: RoundedPolygon = RoundedPolygon.star(
        numVerticesPerRadius = 8,
        radius = 1f,
        innerRadius = 0.84f,
        rounding = CornerRounding(0.3f),
        innerRounding = CornerRounding(0.3f),
    )

    val squareToBlob: Morph = Morph(roundedSquare, blob)
}

/** Writes [morph] at [progress] into [path], centred in [size] and scaled by [scale] (1 = touching the edges). */
internal fun Path.setMorph(morph: Morph, progress: Float, size: Size, scale: Float) {
    rewind()
    val cx = size.width / 2f
    val cy = size.height / 2f
    val rx = cx * scale
    val ry = cy * scale
    var first = true
    morph.forEachCubic(progress.coerceIn(0f, 1f)) { cubic ->
        if (first) {
            moveTo(cx + cubic.anchor0X * rx, cy + cubic.anchor0Y * ry)
            first = false
        }
        cubicTo(
            cx + cubic.control0X * rx, cy + cubic.control0Y * ry,
            cx + cubic.control1X * rx, cy + cubic.control1Y * ry,
            cx + cubic.anchor1X * rx, cy + cubic.anchor1Y * ry,
        )
    }
    close()
}

/** The colours and sizes of a [morphContainer] at its two ends. */
internal class MorphContainerStyle(
    val restingFill: Color,
    val selectedFill: Color,
    val restingOutline: Color,
    val selectedOutline: Color,
    val restingOutlineWidth: Dp,
    val selectedOutlineWidth: Dp,
    /** The drawn size at rest, as a fraction of the layout size: the selected control is drawn bigger. */
    val restingScale: Float,
    /** The drawn size when selected. Below 1, so the overshoot of a spring still fits the layout bounds. */
    val selectedScale: Float,
)

/**
 * Draws a control's container behind it: the rounded square at [progress] 0, the blob at 1, with fill, outline and
 * size in between. [progress] is read in the draw phase only: animating it redraws, it never recomposes or relays out.
 * A spring may overshoot 1; the shape stops at the blob, the size follows the overshoot (the "bounce").
 */
internal fun Modifier.morphContainer(progress: State<Float>, style: MorphContainerStyle): Modifier = drawWithCache {
    val path = Path()
    val restingWidth = style.restingOutlineWidth.toPx()
    val selectedWidth = style.selectedOutlineWidth.toPx()
    onDrawBehind {
        val raw = progress.value
        val t = raw.coerceIn(0f, 1f)
        val strokeWidth = restingWidth + (selectedWidth - restingWidth) * t
        // The outline is centred on the path: keep it inside the layout bounds.
        val inset = 1f - strokeWidth / size.minDimension
        val scale = (style.restingScale + (style.selectedScale - style.restingScale) * raw).coerceIn(0.5f, 1f) * inset
        path.setMorph(KidMorphs.squareToBlob, t, size, scale)
        drawPath(path, lerp(style.restingFill, style.selectedFill, t))
        drawPath(path, lerp(style.restingOutline, style.selectedOutline, t), style = Stroke(strokeWidth))
    }
}

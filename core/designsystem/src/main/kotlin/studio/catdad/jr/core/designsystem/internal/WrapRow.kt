package studio.catdad.jr.core.designsystem.internal

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/**
 * Children side by side, wrapping to the next line when the width runs out, each line centred. Items reflow when
 * one is removed (00-shared-platform §5.2 rule 2). A small stand-in for `FlowRow`, which is still experimental in
 * Compose 1.13.
 */
@Composable
internal fun WrapRow(spacing: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val placeables = measurables.map { it.measure(Constraints(maxWidth = maxWidth)) }
        // Break into lines.
        val lines = ArrayList<List<Int>>()
        var line = ArrayList<Int>()
        var lineWidth = 0
        for ((index, placeable) in placeables.withIndex()) {
            val needed = if (line.isEmpty()) placeable.width else lineWidth + gap + placeable.width
            if (line.isNotEmpty() && needed > maxWidth) {
                lines += line
                line = ArrayList()
                lineWidth = placeable.width
            } else {
                lineWidth = needed
            }
            line += index
        }
        if (line.isNotEmpty()) lines += line
        val lineWidths = lines.map { indices -> indices.sumOf { placeables[it].width } + gap * (indices.size - 1) }
        val lineHeights = lines.map { indices -> indices.maxOf { placeables[it].height } }
        val contentWidth = lineWidths.maxOrNull() ?: 0
        val width = if (constraints.hasBoundedWidth && constraints.minWidth > contentWidth) constraints.minWidth else contentWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = (lineHeights.sum() + gap * (lines.size - 1).coerceAtLeast(0)).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var y = 0
            for ((lineIndex, indices) in lines.withIndex()) {
                var x = (width - lineWidths[lineIndex]) / 2
                for (index in indices) {
                    val placeable = placeables[index]
                    placeable.placeRelative(x, y + (lineHeights[lineIndex] - placeable.height) / 2)
                    x += placeable.width + gap
                }
                y += lineHeights[lineIndex] + gap
            }
        }
    }
}

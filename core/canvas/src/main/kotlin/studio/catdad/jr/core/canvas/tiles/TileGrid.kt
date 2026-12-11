package studio.catdad.jr.core.canvas.tiles

import androidx.compose.ui.unit.IntRect

/**
 * The tile-border maths of a tiled layer (01 §6.4): 256 × 256 tiles, column `c` covering pixels `[256c, 256c + 256)`.
 * A 2048 × 1536 document is 8 × 6 = 48 tiles; 1600 × 1200 is 7 × 5 = 35, the last column and row partly outside.
 *
 * Every function here takes **any** `Int` and never overflows: coordinates are clamped into the document (whose sides
 * are at most 4096) before any arithmetic. Rectangles are half-open (`left` and `top` inside, `right` and `bottom`
 * not); one whose right is not greater than its left, or bottom than top, is empty.
 */
object TileGrid {

    /** The side of a tile, in pixels. */
    const val TILE_SIZE: Int = 256

    /** Tiles needed to cover [lengthPx] pixels (at least 1). */
    fun tilesFor(lengthPx: Int): Int {
        require(lengthPx > 0) { "a length in pixels must be positive" }
        return (lengthPx - 1) / TILE_SIZE + 1
    }

    /** The first pixel of tile [index] (column or row). */
    fun tileStart(index: Int): Int = index * TILE_SIZE

    /**
     * The rectangle `[left, right) × [top, bottom)` clipped to a `width × height` document, or null when nothing of it
     * is inside. Never overflows, whatever the inputs.
     */
    fun clip(left: Int, top: Int, right: Int, bottom: Int, width: Int, height: Int): IntRect? {
        val l = left.coerceIn(0, width)
        val r = right.coerceIn(0, width)
        val t = top.coerceIn(0, height)
        val b = bottom.coerceIn(0, height)
        return if (l < r && t < b) IntRect(l, t, r, b) else null
    }

    /**
     * The rectangle at [x], [y] of [width] × [height] pixels clipped to a `docWidth × docHeight` document, or null.
     * `x + width` is computed in `Long`, so no input overflows; a negative [width] or [height] is empty.
     */
    fun clipSized(x: Int, y: Int, width: Int, height: Int, docWidth: Int, docHeight: Int): IntRect? {
        if (width <= 0 || height <= 0) return null
        val right = (x.toLong() + width).coerceIn(0L, docWidth.toLong()).toInt()
        val bottom = (y.toLong() + height).coerceIn(0L, docHeight.toLong()).toInt()
        return clip(x, y, right, bottom, docWidth, docHeight)
    }

    /** The first column (or row) a clipped, non-empty span `[start, end)` touches. */
    internal fun firstTile(clippedStart: Int): Int = clippedStart / TILE_SIZE

    /** The last column (or row) a clipped, non-empty span `[start, end)` touches. */
    internal fun lastTile(clippedEnd: Int): Int = (clippedEnd - 1) / TILE_SIZE
}

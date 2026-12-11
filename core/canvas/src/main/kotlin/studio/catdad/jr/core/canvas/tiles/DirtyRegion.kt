package studio.catdad.jr.core.canvas.tiles

import androidx.compose.ui.unit.IntRect
import studio.catdad.jr.core.canvas.document.CanvasSize

/**
 * The part of a [size]-sized document that changed: a set of tiles (one bit per tile) plus the pixel bounding box of
 * everything added. A [TiledLayer] keeps one for the changes since its last commit; a commit hands it on (undo captures
 * those tiles, WP-S04; the alpha scan reads only them).
 *
 * Every input is clipped to the document first ([TileGrid]), so no `Int` overflows and no tile outside the grid is
 * ever marked. Not thread-safe: it belongs to whoever made it (a layer's own one to the layer's thread).
 */
class DirtyRegion(val size: CanvasSize) {

    private val bits = LongArray((size.tileCount + BITS_PER_WORD - 1) / BITS_PER_WORD)

    private var count = 0
    private var hasBounds = false
    private var boundsLeft = 0
    private var boundsTop = 0
    private var boundsRight = 0
    private var boundsBottom = 0

    /** Nothing was added since creation or [clear]. */
    val isEmpty: Boolean get() = count == 0

    /** How many tiles are marked (at most [CanvasSize.tileCount]). */
    val tileCount: Int get() = count

    /** The pixel bounding box of everything added, inside the document; null when [isEmpty]. */
    val bounds: IntRect? get() = if (count == 0) null else IntRect(boundsLeft, boundsTop, boundsRight, boundsBottom)

    /**
     * Marks the half-open rectangle `[left, right) × [top, bottom)` (any `Int`; clipped to the document). Answers false
     * when nothing of it is inside.
     */
    fun add(left: Int, top: Int, right: Int, bottom: Int): Boolean {
        val clipped = TileGrid.clip(left, top, right, bottom, size.width, size.height) ?: return false
        addClipped(clipped.left, clipped.top, clipped.right, clipped.bottom)
        return true
    }

    /** Marks [width] × [height] pixels at [x], [y] (any `Int`; clipped). Answers false when nothing of it is inside. */
    fun addSized(x: Int, y: Int, width: Int, height: Int): Boolean {
        val clipped = TileGrid.clipSized(x, y, width, height, size.width, size.height) ?: return false
        addClipped(clipped.left, clipped.top, clipped.right, clipped.bottom)
        return true
    }

    /** Marks one tile (its pixels inside the document). Answers false for a tile outside the grid. */
    fun addTile(column: Int, row: Int): Boolean {
        if (column !in 0 until size.columns || row !in 0 until size.rows) return false
        val left = TileGrid.tileStart(column)
        val top = TileGrid.tileStart(row)
        addClipped(left, top, minOf(left + TileGrid.TILE_SIZE, size.width), minOf(top + TileGrid.TILE_SIZE, size.height))
        return true
    }

    /** Adds everything [other] (a region of the same document size) marks. */
    fun add(other: DirtyRegion) {
        require(other.size == size) { "dirty regions of different document sizes" }
        if (other.count == 0) return
        for (i in bits.indices) bits[i] = bits[i] or other.bits[i]
        count = bits.sumOf(java.lang.Long::bitCount)
        unionBounds(other.boundsLeft, other.boundsTop, other.boundsRight, other.boundsBottom)
    }

    /** True when the tile at [column], [row] is marked (false outside the grid). */
    fun containsTile(column: Int, row: Int): Boolean {
        if (column !in 0 until size.columns || row !in 0 until size.rows) return false
        val index = row * size.columns + column
        return bits[index / BITS_PER_WORD] and (1L shl (index % BITS_PER_WORD)) != 0L
    }

    /** Calls [action] for every marked tile, row by row, left to right. */
    fun forEachTile(action: (column: Int, row: Int) -> Unit) {
        if (count == 0) return
        val columns = size.columns
        for (word in bits.indices) {
            var w = bits[word]
            while (w != 0L) {
                val bit = java.lang.Long.numberOfTrailingZeros(w)
                val index = word * BITS_PER_WORD + bit
                action(index % columns, index / columns)
                w = w and (w - 1)
            }
        }
    }

    /** The bounding box of the marked tiles in tile units (`right` and `bottom` exclusive); null when [isEmpty]. */
    fun tileBounds(): IntRect? {
        if (count == 0) return null
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        forEachTile { column, row ->
            if (column < left) left = column
            if (row < top) top = row
            if (column + 1 > right) right = column + 1
            if (row + 1 > bottom) bottom = row + 1
        }
        return IntRect(left, top, right, bottom)
    }

    /** Forgets everything. */
    fun clear() {
        bits.fill(0L)
        count = 0
        hasBounds = false
    }

    /** An independent copy. */
    fun copy(): DirtyRegion = DirtyRegion(size).also { copy ->
        bits.copyInto(copy.bits)
        copy.count = count
        copy.hasBounds = hasBounds
        copy.boundsLeft = boundsLeft
        copy.boundsTop = boundsTop
        copy.boundsRight = boundsRight
        copy.boundsBottom = boundsBottom
    }

    override fun toString(): String = "DirtyRegion(tiles=$count, bounds=$bounds)"

    /** Marks a rectangle already clipped to the document and not empty. */
    private fun addClipped(left: Int, top: Int, right: Int, bottom: Int) {
        val columns = size.columns
        for (row in TileGrid.firstTile(top)..TileGrid.lastTile(bottom)) {
            for (column in TileGrid.firstTile(left)..TileGrid.lastTile(right)) {
                val index = row * columns + column
                val word = index / BITS_PER_WORD
                val mask = 1L shl (index % BITS_PER_WORD)
                if (bits[word] and mask == 0L) {
                    bits[word] = bits[word] or mask
                    count++
                }
            }
        }
        unionBounds(left, top, right, bottom)
    }

    private fun unionBounds(left: Int, top: Int, right: Int, bottom: Int) {
        if (!hasBounds) {
            // The first rectangle since creation or clear(): take it as it is.
            hasBounds = true
            boundsLeft = left
            boundsTop = top
            boundsRight = right
            boundsBottom = bottom
        } else {
            boundsLeft = minOf(boundsLeft, left)
            boundsTop = minOf(boundsTop, top)
            boundsRight = maxOf(boundsRight, right)
            boundsBottom = maxOf(boundsBottom, bottom)
        }
    }

    private companion object {
        const val BITS_PER_WORD = 64
    }
}

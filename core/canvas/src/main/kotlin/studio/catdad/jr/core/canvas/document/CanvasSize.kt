package studio.catdad.jr.core.canvas.document

import androidx.compose.runtime.Immutable
import studio.catdad.jr.core.canvas.tiles.TileGrid

/** The orientation a document is created in (01 §6.3, D3); it never changes afterwards. */
enum class CanvasOrientation { Landscape, Portrait }

/**
 * The pixel size of a document: 4:3, fixed when the document is created (01 D3, §6.3). Landscape is 4 wide by 3 high,
 * portrait 3 wide by 4 high: 2048 × 1536 / 1536 × 2048 on the normal memory tier, 1600 × 1200 / 1200 × 1600 on the low
 * one ([CanvasMemoryBudget][studio.catdad.jr.core.canvas.memory.CanvasMemoryBudget]).
 *
 * Only valid sizes exist: [of] answers null for anything else (0, negative, not exactly 4:3, a long side above
 * [MAX_LONG_SIDE]), so a size read from a file can be checked without a try. The long side is always a multiple of 4.
 */
@Immutable
class CanvasSize private constructor(val width: Int, val height: Int) {

    val orientation: CanvasOrientation get() = if (width > height) CanvasOrientation.Landscape else CanvasOrientation.Portrait

    val longSide: Int get() = maxOf(width, height)

    /** Tile columns ([TileGrid.TILE_SIZE] pixels each; the last one may stick out of the document). */
    val columns: Int = TileGrid.tilesFor(width)

    /** Tile rows. */
    val rows: Int = TileGrid.tilesFor(height)

    /** The most tiles a layer of this size can ever hold. */
    val tileCount: Int = columns * rows

    override fun equals(other: Any?): Boolean = other is CanvasSize && other.width == width && other.height == height

    override fun hashCode(): Int = 31 * width + height

    override fun toString(): String = "CanvasSize(${width}x$height)"

    companion object {
        /** The smallest long side (a 4 × 3 document, for tests). */
        const val MIN_LONG_SIDE: Int = 4

        /** The largest long side of any document: 01 §8 caps layer images at 4096 × 4096. */
        const val MAX_LONG_SIDE: Int = 4096

        /** A 4:3 size with [longSide] pixels on the long side, or null if [longSide] is not a valid long side. */
        fun of(orientation: CanvasOrientation, longSide: Int): CanvasSize? {
            if (longSide < MIN_LONG_SIDE || longSide > MAX_LONG_SIDE || longSide % 4 != 0) return null
            val shortSide = longSide / 4 * 3
            return when (orientation) {
                CanvasOrientation.Landscape -> CanvasSize(longSide, shortSide)
                CanvasOrientation.Portrait -> CanvasSize(shortSide, longSide)
            }
        }

        /** [width] × [height] if that is an exact 4:3 size in either orientation within the limits, else null. */
        fun of(width: Int, height: Int): CanvasSize? {
            if (width <= 0 || height <= 0) return null
            val landscape = width.toLong() * 3 == height.toLong() * 4
            val portrait = height.toLong() * 3 == width.toLong() * 4
            return when {
                landscape -> of(CanvasOrientation.Landscape, width)
                portrait -> of(CanvasOrientation.Portrait, height)
                else -> null
            }
        }
    }
}

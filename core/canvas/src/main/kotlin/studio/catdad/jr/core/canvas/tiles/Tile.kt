package studio.catdad.jr.core.canvas.tiles

import android.graphics.Bitmap
import android.graphics.Canvas

/**
 * One 256 × 256 tile of a [TiledLayer]: an ARGB_8888, premultiplied, mutable [Bitmap] (01 §6.4).
 *
 * **Ownership** (docs/build/README.md §3.9): a tile belongs either to exactly one [TiledLayer] (between
 * [TilePool.acquire] and [TilePool.release]) or to its [TilePool] (free, waiting to be reused or recycled). Only the
 * pool creates and recycles tile bitmaps; nothing else keeps a reference to one past the call that got it. The
 * Compositor only draws the bitmap; HWUI uploads it again only when its generation id changed, so a stroke re-uploads
 * only the tiles it touched.
 */
internal class Tile(val bitmap: Bitmap, val pool: TilePool) {

    /** True between [TilePool.acquire] and [TilePool.release]. */
    var inUse: Boolean = false

    private var cachedCanvas: Canvas? = null

    /** A canvas on [bitmap], made once per tile; callers leave it as they found it (save / restore). */
    val canvas: Canvas
        get() = cachedCanvas ?: Canvas(bitmap).also { cachedCanvas = it }

    /**
     * True when the alpha of every pixel is 0: a scan in bands of rows, into [band] (a multiple of
     * [TileGrid.TILE_SIZE] long), that stops at the first pixel that is not fully transparent.
     */
    fun isFullyTransparent(band: IntArray): Boolean {
        val size = TileGrid.TILE_SIZE
        val bandRows = band.size / size
        check(bandRows > 0) { "the scan band holds no row" }
        var y = 0
        while (y < size) {
            val rows = minOf(bandRows, size - y)
            bitmap.getPixels(band, 0, size, 0, y, size, rows)
            for (i in 0 until rows * size) {
                if (band[i] ushr ALPHA_SHIFT != 0) return false
            }
            y += rows
        }
        return true
    }

    /** Called by the pool when the tile is recycled: the bitmap is gone, so is its canvas. */
    fun dropCanvas() {
        cachedCanvas = null
    }

    private companion object {
        const val ALPHA_SHIFT = 24
    }
}

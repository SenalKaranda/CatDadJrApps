package studio.catdad.jr.core.canvas.tiles

import android.graphics.Bitmap
import studio.catdad.jr.core.canvas.ThreadConfinement

/**
 * The only maker and recycler of tile bitmaps (01 §6.4, §6.11): [TiledLayer]s take tiles from it and give back the
 * ones they no longer need (a fully transparent tile after a commit, every tile of a cleared or closed layer).
 *
 * - **Bounded:** at most [capacity] free tiles are kept for reuse; a tile given back beyond that is recycled at once
 *   ([Bitmap.recycle]). Tiles in use are bounded by the layers themselves (a layer never holds more tiles than its
 *   document has).
 * - **Release on trim:** [trim] recycles every free tile. Call it on memory pressure (`onTrimMemory`, the Android 17
 *   memory budget's callback, 01 §6.11) and when the editor closes.
 * - **Thread:** like every document object, the pool belongs to the thread that created it (main thread only,
 *   docs/build/README.md §3.9); the layers that use it must be created on the same thread.
 *
 * A reused tile is cleared to transparent before it is handed out.
 *
 * @param capacity how many free tiles to keep for reuse, from 0 to [MAX_CAPACITY]. Use
 *   [CanvasMemoryBudget.tilePoolCapacity][studio.catdad.jr.core.canvas.memory.CanvasMemoryBudget.tilePoolCapacity]:
 *   one full layer, so the scratch layer can refill after every stroke without new allocations.
 */
class TilePool(val capacity: Int) {

    init {
        require(capacity in 0..MAX_CAPACITY) { "a tile pool keeps 0 to $MAX_CAPACITY free tiles" }
    }

    internal val confinement = ThreadConfinement()

    private val free = ArrayDeque<Tile>()

    private var live = 0

    private var created = 0

    /** Free tiles kept for reuse. */
    val pooledCount: Int
        get() {
            confinement.check()
            return free.size
        }

    /** Tiles handed out and not given back yet (held by layers). */
    val liveCount: Int
        get() {
            confinement.check()
            return live
        }

    /** Tile bitmaps this pool has ever made (a reused tile is not counted again). */
    val bitmapsCreated: Int
        get() {
            confinement.check()
            return created
        }

    /** A cleared (fully transparent) tile, reused when one is free, else a new bitmap. */
    internal fun acquire(): Tile {
        confinement.check()
        val tile = free.removeLastOrNull()?.also { it.bitmap.eraseColor(TRANSPARENT) } ?: newTile()
        tile.inUse = true
        live++
        return tile
    }

    /** Takes [tile] back: kept for reuse while fewer than [capacity] are free, else recycled. */
    internal fun release(tile: Tile) {
        confinement.check()
        check(tile.pool === this && tile.inUse) { "a tile was given back twice, or to a pool that did not make it" }
        tile.inUse = false
        live--
        if (free.size < capacity) {
            free.addLast(tile)
        } else {
            recycle(tile)
        }
    }

    /** Recycles every free tile (01 §6.11 "release TilePool"); answers how many. Tiles in use are not touched. */
    fun trim(): Int {
        confinement.check()
        val count = free.size
        while (free.isNotEmpty()) recycle(free.removeLast())
        return count
    }

    private fun newTile(): Tile {
        val size = TileGrid.TILE_SIZE
        // ARGB_8888 bitmaps are mutable, premultiplied and have alpha; said explicitly because the layers rely on it.
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bitmap.setHasAlpha(true)
        bitmap.isPremultiplied = true
        created++
        return Tile(bitmap, this)
    }

    private fun recycle(tile: Tile) {
        tile.dropCanvas()
        tile.bitmap.recycle()
    }

    companion object {
        /** The largest [capacity]: 1024 tiles are 256 MiB, far beyond any memory tier. */
        const val MAX_CAPACITY: Int = 1024

        private const val TRANSPARENT: Int = 0
    }
}

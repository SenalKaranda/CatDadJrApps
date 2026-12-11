package studio.catdad.jr.core.canvas.tiles

import android.graphics.Canvas
import androidx.compose.runtime.mutableIntStateOf
import studio.catdad.jr.core.canvas.document.CanvasSize

/**
 * The pixels of one layer (01 §6.4): a grid of 256 × 256 ARGB_8888 premultiplied [Tile]s over a [size]-sized document,
 * **allocated lazily**: an empty layer holds no tile, a full 2048 × 1536 layer 48 (12.6 MB).
 *
 * - **Writes** ([draw], [writePixels], [clear]) are clipped to the document: pixels outside it stay transparent and no
 *   tile outside the grid exists, whatever the coordinates (any `Int`; no overflow). A write that is fully transparent
 *   where no tile exists allocates none ([writePixels]); one that ends transparent anyway is undone by the next commit.
 * - **Commit** ([commit]): the end of one edit (a stroke, a fill, a stamp). It scans the alpha of the tiles changed
 *   since the last commit, and only those, and gives every fully transparent one back to the [TilePool].
 * - **Reads** ([readPixels], [pixelAt]): a missing tile reads as transparent, so does anything outside the document.
 * - **Compose:** [revision] is snapshot state and changes with every write, so a Compositor that reads it in its draw
 *   phase draws again, without recomposition.
 * - **Thread:** the layer belongs to its pool's thread, the main thread (docs/build/README.md §3.9); every call checks it.
 *
 * Values are ARGB colour ints, not premultiplied (as [android.graphics.Bitmap.setPixels] / `getPixels` take them).
 */
class TiledLayer(val size: CanvasSize, private val pool: TilePool) {

    private val confinement = pool.confinement.also { it.check() }

    private val tiles = arrayOfNulls<Tile>(size.tileCount)

    private val pending = DirtyRegion(size)

    private val revisionState = mutableIntStateOf(0)

    private var band: IntArray? = null

    private var allocated = 0

    private var drawing = false

    /** True after [close]: the tiles went back to the pool and writes are refused. */
    var isClosed: Boolean = false
        private set

    /** Snapshot state that changes whenever the pixels change; read it in a draw phase to redraw on change. */
    val revision: Int get() = revisionState.intValue

    /** Tiles that exist now (at most [CanvasSize.tileCount]). */
    val allocatedTileCount: Int
        get() {
            confinement.check()
            return allocated
        }

    /** True when something changed since the last [commit]. */
    val hasPendingChanges: Boolean
        get() {
            confinement.check()
            return !pending.isEmpty
        }

    /** A copy of what changed since the last [commit]. */
    fun pendingRegion(): DirtyRegion {
        confinement.check()
        return pending.copy()
    }

    /** True when the tile at [column], [row] exists (false outside the grid). */
    fun isAllocated(column: Int, row: Int): Boolean = tileAt(column, row) != null

    /** True when this layer takes its tiles from [other]. */
    internal fun usesPool(other: TilePool): Boolean = pool === other

    /** The tile at [column], [row], or null if it does not exist or is outside the grid. Never keep it. */
    internal fun tileAt(column: Int, row: Int): Tile? {
        confinement.check()
        if (column !in 0 until size.columns || row !in 0 until size.rows) return null
        return tiles[row * size.columns + column]
    }

    /**
     * Draws into the layer: [block] runs once for every tile the rectangle `[left, right) × [top, bottom)` (clipped to
     * the document) touches, on that tile's canvas, clipped to the rectangle and translated so that it draws in
     * document pixels. A missing tile is allocated first unless [allocateMissing] is false (an eraser, which cannot add
     * pixels, passes false). Every tile drawn into counts as changed until the next [commit].
     *
     * [block] must only draw (no other call on this layer): nested writes are refused. Answers false when nothing of
     * the rectangle is inside the document.
     */
    fun draw(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        allocateMissing: Boolean = true,
        block: (Canvas) -> Unit,
    ): Boolean {
        checkWritable()
        val area = TileGrid.clip(left, top, right, bottom, size.width, size.height) ?: return false
        var touched = false
        drawing = true
        try {
            for (row in TileGrid.firstTile(area.top)..TileGrid.lastTile(area.bottom)) {
                for (column in TileGrid.firstTile(area.left)..TileGrid.lastTile(area.right)) {
                    val index = row * size.columns + column
                    val tile = tiles[index] ?: if (allocateMissing) allocate(index) else continue
                    val tileLeft = TileGrid.tileStart(column)
                    val tileTop = TileGrid.tileStart(row)
                    // Counted as changed before the block runs: a block that throws half-way still left its marks.
                    pending.add(
                        maxOf(area.left, tileLeft),
                        maxOf(area.top, tileTop),
                        minOf(area.right, tileLeft + TileGrid.TILE_SIZE),
                        minOf(area.bottom, tileTop + TileGrid.TILE_SIZE),
                    )
                    touched = true
                    val canvas = tile.canvas
                    val saved = canvas.save()
                    try {
                        canvas.clipRect(area.left - tileLeft, area.top - tileTop, area.right - tileLeft, area.bottom - tileTop)
                        canvas.translate(-tileLeft.toFloat(), -tileTop.toFloat())
                        block(canvas)
                    } finally {
                        canvas.restoreToCount(saved)
                    }
                }
            }
        } finally {
            drawing = false
            if (touched) changed()
        }
        return true
    }

    /**
     * Replaces [width] × [height] pixels at [x], [y] (any `Int`; clipped to the document) with ARGB colours from
     * [pixels], row by row from [offset] with [stride] between rows ([android.graphics.Bitmap.setPixels] semantics).
     * Where a tile does not exist and every pixel written there is fully transparent, nothing is allocated.
     *
     * @throws IllegalArgumentException when the buffer arguments do not fit [pixels] (negative sizes, `stride < width`,
     *   a range past the end): a programming error, unlike coordinates, which are clipped.
     */
    fun writePixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        checkWritable()
        checkBuffer(pixels.size, offset, stride, width, height)
        val area = TileGrid.clipSized(x, y, width, height, size.width, size.height) ?: return
        var wrote = false
        for (row in TileGrid.firstTile(area.top)..TileGrid.lastTile(area.bottom)) {
            for (column in TileGrid.firstTile(area.left)..TileGrid.lastTile(area.right)) {
                val tileLeft = TileGrid.tileStart(column)
                val tileTop = TileGrid.tileStart(row)
                val left = maxOf(area.left, tileLeft)
                val top = maxOf(area.top, tileTop)
                val right = minOf(area.right, tileLeft + TileGrid.TILE_SIZE)
                val bottom = minOf(area.bottom, tileTop + TileGrid.TILE_SIZE)
                // (left - x) and (top - y) lie in [0, width) and [0, height): computed in Long, they fit an Int.
                val source = offset + ((top.toLong() - y) * stride + (left.toLong() - x)).toInt()
                val index = row * size.columns + column
                val existing = tiles[index]
                if (existing == null && isTransparent(pixels, source, stride, right - left, bottom - top)) continue
                val tile = existing ?: allocate(index)
                tile.bitmap.setPixels(pixels, source, stride, left - tileLeft, top - tileTop, right - left, bottom - top)
                pending.add(left, top, right, bottom)
                wrote = true
            }
        }
        if (wrote) changed()
    }

    /**
     * Copies [width] × [height] pixels at [x], [y] into [pixels] ([android.graphics.Bitmap.getPixels] semantics): ARGB
     * colours, 0 where no tile exists and outside the document.
     *
     * @throws IllegalArgumentException when the buffer arguments do not fit [pixels].
     */
    fun readPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        confinement.check()
        checkBuffer(pixels.size, offset, stride, width, height)
        if (width == 0 || height == 0) return
        for (row in 0 until height) {
            val start = offset + row * stride
            pixels.fill(0, start, start + width)
        }
        if (isClosed) return
        val area = TileGrid.clipSized(x, y, width, height, size.width, size.height) ?: return
        for (row in TileGrid.firstTile(area.top)..TileGrid.lastTile(area.bottom)) {
            for (column in TileGrid.firstTile(area.left)..TileGrid.lastTile(area.right)) {
                val tile = tiles[row * size.columns + column] ?: continue
                val tileLeft = TileGrid.tileStart(column)
                val tileTop = TileGrid.tileStart(row)
                val left = maxOf(area.left, tileLeft)
                val top = maxOf(area.top, tileTop)
                val right = minOf(area.right, tileLeft + TileGrid.TILE_SIZE)
                val bottom = minOf(area.bottom, tileTop + TileGrid.TILE_SIZE)
                val target = offset + ((top.toLong() - y) * stride + (left.toLong() - x)).toInt()
                tile.bitmap.getPixels(pixels, target, stride, left - tileLeft, top - tileTop, right - left, bottom - top)
            }
        }
    }

    /** The ARGB colour at [x], [y]: 0 where no tile exists and outside the document. */
    fun pixelAt(x: Int, y: Int): Int {
        confinement.check()
        if (isClosed || x !in 0 until size.width || y !in 0 until size.height) return 0
        val tile = tiles[(y / TileGrid.TILE_SIZE) * size.columns + x / TileGrid.TILE_SIZE] ?: return 0
        return tile.bitmap.getPixel(x % TileGrid.TILE_SIZE, y % TileGrid.TILE_SIZE)
    }

    /**
     * Ends an edit: scans the alpha of the tiles changed since the last commit (only those) and gives every fully
     * transparent one back to the pool. Answers what changed (for undo and history) and how many tiles went back.
     */
    fun commit(): CommitResult {
        checkWritable()
        val changedRegion = pending.copy()
        var released = 0
        pending.forEachTile { column, row ->
            val index = row * size.columns + column
            val tile = tiles[index]
            if (tile != null && tile.isFullyTransparent(scanBand())) {
                tiles[index] = null
                allocated--
                pool.release(tile)
                released++
            }
        }
        pending.clear()
        if (released > 0) changed()
        return CommitResult(changedRegion, released)
    }

    /** Gives every tile back to the pool: the layer is empty. The tiles that existed count as changed. */
    fun clear() {
        checkWritable()
        if (allocated == 0) return
        for (index in tiles.indices) {
            val tile = tiles[index] ?: continue
            tiles[index] = null
            pool.release(tile)
            pending.addTile(index % size.columns, index / size.columns)
        }
        allocated = 0
        changed()
    }

    /** Gives every tile back to the pool for good; later writes fail, reads see a transparent layer. Idempotent. */
    fun close() {
        confinement.check()
        check(!drawing) { "a layer cannot be closed from inside its own draw block" }
        if (isClosed) return
        for (index in tiles.indices) {
            val tile = tiles[index] ?: continue
            tiles[index] = null
            pool.release(tile)
        }
        allocated = 0
        pending.clear()
        isClosed = true
        band = null
        changed()
    }

    private fun allocate(index: Int): Tile {
        val tile = pool.acquire()
        tiles[index] = tile
        allocated++
        return tile
    }

    private fun scanBand(): IntArray = band ?: IntArray(TileGrid.TILE_SIZE * SCAN_ROWS).also { band = it }

    private fun changed() {
        revisionState.intValue = revisionState.intValue + 1
    }

    private fun checkWritable() {
        confinement.check()
        check(!isClosed) { "the layer is closed" }
        check(!drawing) { "a layer cannot be changed from inside its own draw block" }
    }

    private companion object {
        /** Rows read per step of the alpha scan (16 KB of ints). */
        const val SCAN_ROWS = 16

        private const val ALPHA_SHIFT = 24

        /** `Bitmap.setPixels` / `getPixels` rules for a positive stride, checked in `Long` (no overflow). */
        fun checkBuffer(length: Int, offset: Int, stride: Int, width: Int, height: Int) {
            require(width >= 0 && height >= 0) { "width and height must not be negative" }
            require(offset >= 0) { "offset must not be negative" }
            require(stride >= width && stride > 0) { "stride must be positive and at least the width" }
            if (width == 0 || height == 0) return
            val end = offset.toLong() + (height - 1).toLong() * stride + width
            require(end <= length) { "the pixel buffer is too small for the rectangle" }
        }

        fun isTransparent(pixels: IntArray, offset: Int, stride: Int, width: Int, height: Int): Boolean {
            for (row in 0 until height) {
                val start = offset + row * stride
                for (i in start until start + width) {
                    if (pixels[i] ushr ALPHA_SHIFT != 0) return false
                }
            }
            return true
        }
    }
}

/**
 * What a [TiledLayer.commit] ended: [changed] is the region written since the previous commit (undo snapshots and the
 * history use it), [releasedTiles] how many tiles turned out fully transparent and went back to the pool.
 */
class CommitResult(val changed: DirtyRegion, val releasedTiles: Int)

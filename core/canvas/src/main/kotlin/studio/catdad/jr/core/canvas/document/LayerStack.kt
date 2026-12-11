package studio.catdad.jr.core.canvas.document

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import studio.catdad.jr.core.canvas.tiles.TilePool
import studio.catdad.jr.core.canvas.tiles.TiledLayer

/**
 * A document's layers, **bottom → top** (01 §6.4): the optional [LayerKind.Photo] layer, the [LayerKind.User] layers,
 * the optional [LayerKind.LineArt] layer on top. Paper is procedural ([CanvasDocument.paper]); the scratch layer and the
 * overlay are the engine's (WP-S03). The order by kind is kept by every call: a photo can only be at the bottom, line
 * art only on top, and user layers move only among themselves.
 *
 * **Caps** (01 §6.3, §4.2): at most [maxUserLayers] user layers (5, or 3 on the low memory tier); [addUserLayer] and
 * [restore] refuse one more ([LayerRefusal.LayerCapReached]). At most one photo and one line-art layer.
 *
 * **Input:** every call checks its values and answers [LayerResult.Refused] with a reason instead of throwing, so values
 * read from a file can be passed straight in.
 *
 * **Pixels and ownership:** each layer's pixels are a [TiledLayer] of the document's size ([pixels]), owned by the
 * stack. [remove] hands them over with the [RemovedLayer] (undo keeps them, WP-S04); [restore] takes them back, and
 * [RemovedLayer.discard] gives their tiles back to the pool.
 *
 * **Compose and threads:** [layers] is snapshot state, so a Compositor reading it in its draw phase redraws when a layer
 * is added, removed, moved, hidden or faded. Main thread only, like the whole document (docs/build/README.md §3.9).
 */
@Stable
class LayerStack internal constructor(
    val size: CanvasSize,
    private val pool: TilePool,
    val maxUserLayers: Int,
) {
    init {
        require(maxUserLayers in 1..MAX_USER_LAYERS) { "a document allows 1 to $MAX_USER_LAYERS user layers" }
    }

    private val confinement = pool.confinement.also { it.check() }

    private val order = mutableStateListOf<Layer>()

    private val pixelsById = HashMap<Int, TiledLayer>()

    private var nextId = 1

    private var closed = false

    /** Every layer, bottom → top (snapshot state). */
    val layers: List<Layer> get() = order

    /** The user layers, bottom → top. */
    val userLayers: List<Layer> get() = order.filter { it.kind == LayerKind.User }

    /** How many user layers there are (at most [maxUserLayers]). */
    val userLayerCount: Int get() = order.count { it.kind == LayerKind.User }

    /** The photo layer, if there is one (always at the bottom). */
    val photo: Layer? get() = order.firstOrNull { it.kind == LayerKind.Photo }

    /** The line-art layer, if there is one (always on top). */
    val lineArt: Layer? get() = order.firstOrNull { it.kind == LayerKind.LineArt }

    /** The layer with [id], or null. */
    fun layer(id: LayerId): Layer? = order.firstOrNull { it.id == id }

    /** The pixels of the layer with [id], or null. Owned by the stack: never close them yourself. */
    fun pixels(id: LayerId): TiledLayer? {
        confinement.check()
        return pixelsById[id.value]
    }

    /** The position of the user layer [id] among the user layers (0 = bottom), or -1. */
    fun userIndexOf(id: LayerId): Int = userLayers.indexOfFirst { it.id == id }

    /**
     * The layer edits go to when the layers panel is off (01 §4.2 `sketch.layers` off-behaviour): the topmost user layer
     * that is visible and not locked, or null when there is none (the caller then adds one on top).
     */
    fun topmostEditableUserLayer(): Layer? = order.lastOrNull { it.kind == LayerKind.User && it.visible && !it.locked }

    /**
     * Adds an empty, visible, unlocked, fully opaque user layer at [index] among the user layers (0 = bottom; the
     * default is the top). Refused past [maxUserLayers], for an index outside `0..userLayerCount` or an invalid name.
     */
    fun addUserLayer(name: String = "", index: Int = userLayerCount): LayerResult {
        confinement.check()
        refusalToAdd(LayerKind.User, name)?.let { return LayerResult.Refused(it) }
        if (index !in 0..userLayerCount) return LayerResult.Refused(LayerRefusal.IndexOutOfRange)
        val layer = Layer(newId(), LayerKind.User, name, visible = true, opacity = 1f, locked = false)
        insert(layer, TiledLayer(size, pool), userStart() + index)
        return LayerResult.Applied(layer)
    }

    /** Adds the empty, locked photo layer at the bottom. Refused when there is one already. */
    fun addPhotoLayer(name: String = ""): LayerResult {
        confinement.check()
        refusalToAdd(LayerKind.Photo, name)?.let { return LayerResult.Refused(it) }
        val layer = Layer(newId(), LayerKind.Photo, name, visible = true, opacity = 1f, locked = true)
        insert(layer, TiledLayer(size, pool), 0)
        return LayerResult.Applied(layer)
    }

    /** Adds the empty, locked line-art layer on top. Refused when there is one already. */
    fun addLineArtLayer(name: String = ""): LayerResult {
        confinement.check()
        refusalToAdd(LayerKind.LineArt, name)?.let { return LayerResult.Refused(it) }
        val layer = Layer(newId(), LayerKind.LineArt, name, visible = true, opacity = 1f, locked = true)
        insert(layer, TiledLayer(size, pool), order.size)
        return LayerResult.Applied(layer)
    }

    /**
     * Takes the layer [id] out of the stack and hands it, with its pixels, to the caller: keep it for undo and give it
     * back with [restore], or [RemovedLayer.discard] it. Null for an unknown id (or a closed stack).
     */
    fun remove(id: LayerId): RemovedLayer? {
        confinement.check()
        if (closed) return null
        val position = order.indexOfFirst { it.id == id }
        if (position < 0) return null
        val layer = order[position]
        val userIndex = if (layer.kind == LayerKind.User) position - userStart() else -1
        order.removeAt(position)
        val pixels = checkNotNull(pixelsById.remove(id.value)) { "a layer without pixels" }
        return RemovedLayer(layer, userIndex, pixels)
    }

    /**
     * Puts a [removed] layer back with its id, properties and pixels: a user layer at its old position among the user
     * layers (or the top, if there are fewer now), a photo at the bottom, line art on top. Refused past the cap, when
     * its slot or id is taken, when it was already restored or discarded, or when it comes from another document.
     */
    fun restore(removed: RemovedLayer): LayerResult {
        confinement.check()
        if (closed) return LayerResult.Refused(LayerRefusal.Closed)
        if (removed.isSpent) return LayerResult.Refused(LayerRefusal.AlreadyUsed)
        val pixels = removed.pixels
        if (pixels.size != size || !pixels.usesPool(pool)) return LayerResult.Refused(LayerRefusal.OtherDocument)
        val layer = removed.layer
        if (order.any { it.id == layer.id }) return LayerResult.Refused(LayerRefusal.IdInUse)
        refusalToAdd(layer.kind, layer.name)?.let { return LayerResult.Refused(it) }
        val position = when (layer.kind) {
            LayerKind.Photo -> 0
            LayerKind.LineArt -> order.size
            LayerKind.User -> userStart() + removed.userIndex.coerceIn(0, userLayerCount)
        }
        removed.markSpent()
        insert(layer, pixels, position)
        if (layer.id.value >= nextId) nextId = layer.id.value + 1
        return LayerResult.Applied(layer)
    }

    /** Moves the user layer [id] to [toIndex] among the user layers (0 = bottom). */
    fun moveUserLayer(id: LayerId, toIndex: Int): LayerResult {
        confinement.check()
        if (closed) return LayerResult.Refused(LayerRefusal.Closed)
        val layer = layer(id) ?: return LayerResult.Refused(LayerRefusal.UnknownLayer)
        if (layer.kind != LayerKind.User) return LayerResult.Refused(LayerRefusal.NotAUserLayer)
        if (toIndex !in 0 until userLayerCount) return LayerResult.Refused(LayerRefusal.IndexOutOfRange)
        val from = order.indexOf(layer)
        val to = userStart() + toIndex
        if (from != to) {
            order.removeAt(from)
            order.add(to, layer)
        }
        return LayerResult.Applied(layer)
    }

    /** Shows or hides the layer [id]. Hidden layers are not drawn (and their data is kept, 01 §4.2). */
    fun setVisible(id: LayerId, visible: Boolean): LayerResult = update(id) { it.copy(visible = visible) }

    /** Sets the opacity of the layer [id]: a finite value from 0 to 1. */
    fun setOpacity(id: LayerId, opacity: Float): LayerResult {
        if (!Layer.isValidOpacity(opacity)) {
            confinement.check()
            return LayerResult.Refused(LayerRefusal.InvalidOpacity)
        }
        return update(id) { it.copy(opacity = opacity) }
    }

    /** Locks or unlocks the layer [id]. Photo and line-art layers cannot be unlocked. */
    fun setLocked(id: LayerId, locked: Boolean): LayerResult {
        confinement.check()
        val layer = layer(id) ?: return LayerResult.Refused(LayerRefusal.UnknownLayer)
        if (!locked && layer.kind != LayerKind.User) return LayerResult.Refused(LayerRefusal.AlwaysLocked)
        return update(id) { it.copy(locked = locked) }
    }

    /** Renames the layer [id] (at most [Layer.MAX_NAME_LENGTH] characters, no control character). */
    fun rename(id: LayerId, name: String): LayerResult {
        if (!Layer.isValidName(name)) {
            confinement.check()
            return LayerResult.Refused(LayerRefusal.InvalidName)
        }
        return update(id) { it.copy(name = name) }
    }

    /** Gives every layer's tiles back to the pool; the stack is empty and refuses changes afterwards. */
    internal fun close() {
        confinement.check()
        if (closed) return
        closed = true
        pixelsById.values.forEach(TiledLayer::close)
        pixelsById.clear()
        order.clear()
    }

    private fun update(id: LayerId, change: (Layer) -> Layer): LayerResult {
        confinement.check()
        if (closed) return LayerResult.Refused(LayerRefusal.Closed)
        val position = order.indexOfFirst { it.id == id }
        if (position < 0) return LayerResult.Refused(LayerRefusal.UnknownLayer)
        val changed = change(order[position])
        if (changed != order[position]) order[position] = changed
        return LayerResult.Applied(changed)
    }

    /** Why a layer of [kind] named [name] cannot be added now, or null if it can. */
    private fun refusalToAdd(kind: LayerKind, name: String): LayerRefusal? = when {
        closed -> LayerRefusal.Closed
        !Layer.isValidName(name) -> LayerRefusal.InvalidName
        kind == LayerKind.User && userLayerCount >= maxUserLayers -> LayerRefusal.LayerCapReached
        kind == LayerKind.Photo && photo != null -> LayerRefusal.SlotTaken
        kind == LayerKind.LineArt && lineArt != null -> LayerRefusal.SlotTaken
        else -> null
    }

    private fun insert(layer: Layer, pixels: TiledLayer, position: Int) {
        pixelsById[layer.id.value] = pixels
        order.add(position, layer)
    }

    /** Where the user layers start in [order]: after the photo, if there is one. */
    private fun userStart(): Int = if (order.firstOrNull()?.kind == LayerKind.Photo) 1 else 0

    private fun newId(): LayerId {
        check(nextId < Int.MAX_VALUE) { "layer ids are used up" }
        return LayerId(nextId++)
    }

    companion object {
        /** The most user layers any memory tier may allow. */
        const val MAX_USER_LAYERS: Int = 16
    }
}

/** What a change to a [LayerStack] did. */
sealed interface LayerResult {
    /** Done; [layer] is the layer as it is now. */
    data class Applied(val layer: Layer) : LayerResult

    /** Nothing changed, because of [reason]. */
    data class Refused(val reason: LayerRefusal) : LayerResult
}

/** Why a [LayerStack] refused a change. */
enum class LayerRefusal {
    /** The user-layer cap of the memory tier is reached (01 §6.3). */
    LayerCapReached,

    /** No layer has that id. */
    UnknownLayer,

    /** The index is outside the user layers. */
    IndexOutOfRange,

    /** There is a photo (or line-art) layer already. */
    SlotTaken,

    /** A layer with that id is in the stack. */
    IdInUse,

    /** The name is too long or holds a control character. */
    InvalidName,

    /** The opacity is not a finite value from 0 to 1. */
    InvalidOpacity,

    /** Photo and line-art layers are always locked. */
    AlwaysLocked,

    /** The call is for user layers only. */
    NotAUserLayer,

    /** The removed layer was already restored or discarded. */
    AlreadyUsed,

    /** The removed layer belongs to another document (size or tile pool). */
    OtherDocument,

    /** The document is closed. */
    Closed,
}

/**
 * A layer taken out of a [LayerStack] by [LayerStack.remove], with its pixels: the caller owns it until it gives it to
 * [LayerStack.restore] or calls [discard] (which gives the tiles back to the pool). Use it once.
 *
 * @property userIndex its position among the user layers when it was removed (-1 for photo and line art).
 */
class RemovedLayer internal constructor(val layer: Layer, val userIndex: Int, internal val pixels: TiledLayer) {

    /** True once it was restored or discarded. */
    var isSpent: Boolean = false
        private set

    /** Tiles of the removed layer that exist (what undo keeps in memory). */
    val allocatedTileCount: Int get() = if (isSpent) 0 else pixels.allocatedTileCount

    /** Gives the tiles back to the pool; the layer cannot be restored afterwards. Idempotent. */
    fun discard() {
        if (isSpent) return
        isSpent = true
        pixels.close()
    }

    internal fun markSpent() {
        isSpent = true
    }
}

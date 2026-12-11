package studio.catdad.jr.core.canvas.document

import androidx.compose.runtime.Immutable

/**
 * A layer's identity within its document: a positive number, unique in its [LayerStack], never reused by it. Only
 * digits, so it is safe in a file name (`layers/<layerId>.<rev>.png`, 01 §6.8).
 */
@JvmInline
value class LayerId(val value: Int)

/**
 * What a layer is (01 §6.4). The order in a [LayerStack] follows from it: [Photo] at the bottom, then the [User]
 * layers, then [LineArt] on top. Paper is procedural ([PaperSpec]) and never a layer; the scratch layer of the stroke in
 * progress and the screen-space overlay belong to the engine (WP-S03), not to the document.
 */
enum class LayerKind {
    /** The photo background (`common.import_photos`): at most one, always locked. */
    Photo,

    /** The child's own layers: at most [LayerStack.maxUserLayers] (5, or 3 on the low memory tier). */
    User,

    /** A coloring page's line art: at most one, always locked, always above the user layers. */
    LineArt,
}

/**
 * One layer's properties (01 §6.1): what the layers panel shows and what the Compositor obeys. Immutable: a
 * [LayerStack] replaces the value when a property changes. Its pixels are the stack's [TiledLayer] of the same id
 * ([LayerStack.pixels]).
 *
 * The constructor checks every value (a programming error throws); the stack's setters check first and answer
 * [LayerResult.Refused] instead, so input read from a file never throws.
 *
 * @property opacity 0 to 1, applied when compositing (01 §6.4).
 * @property locked a locked layer takes no edits; [LayerKind.Photo] and [LayerKind.LineArt] are always locked.
 */
@Immutable
data class Layer(
    val id: LayerId,
    val kind: LayerKind,
    val name: String,
    val visible: Boolean,
    val opacity: Float,
    val locked: Boolean,
) {
    init {
        require(id.value > 0) { "a layer id is positive" }
        require(isValidName(name)) { "a layer name has at most $MAX_NAME_LENGTH characters and no control character" }
        require(isValidOpacity(opacity)) { "a layer opacity is between 0 and 1" }
        require(locked || kind == LayerKind.User) { "photo and line-art layers are always locked" }
    }

    companion object {
        /** The longest layer name, in UTF-16 units. */
        const val MAX_NAME_LENGTH: Int = 64

        /** At most [MAX_NAME_LENGTH] characters and no control character (an empty name is allowed). */
        fun isValidName(name: String): Boolean = name.length <= MAX_NAME_LENGTH && name.none(Char::isISOControl)

        /** A finite value from 0 to 1. */
        fun isValidOpacity(opacity: Float): Boolean = opacity.isFinite() && opacity in 0f..1f
    }
}

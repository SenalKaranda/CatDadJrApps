package studio.catdad.jr.core.canvas.document

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import studio.catdad.jr.core.canvas.memory.CanvasMemoryBudget
import studio.catdad.jr.core.canvas.tiles.TilePool

/**
 * One picture (01 §6.1, §6.3, §6.4): a fixed 4:3 [size] chosen at creation with its orientation, the procedural
 * [paper] and the [layers] (bottom → top). The document is never resampled: a rotation or resize only changes the view
 * ([studio.catdad.jr.core.canvas.view.ViewTransform]).
 *
 * - **Creation** checks the memory budget: [create] with an orientation always gives the tier's size; [create] with a
 *   size refuses one larger than the tier's long side ([DocumentRefusal.LargerThanTier]). The layer stack enforces the
 *   tier's user-layer cap.
 * - **Tiles** come from the [TilePool] given at creation, which the caller owns (one per editor session): [close] gives
 *   every tile back to it; trimming or dropping the pool is the caller's.
 * - **Compose:** [paper] and the layer list are snapshot state, and so is each layer's pixel revision: a Compositor
 *   reading them in its draw phase redraws on any change.
 * - **Thread:** main thread only, like its pool (docs/build/README.md §3.9).
 */
@Stable
class CanvasDocument private constructor(
    val size: CanvasSize,
    paper: PaperSpec,
    val pool: TilePool,
    maxUserLayers: Int,
) {
    private val confinement = pool.confinement.also { it.check() }

    private val paperState = mutableStateOf(paper)

    /** The layers, bottom → top. */
    val layers: LayerStack = LayerStack(size, pool, maxUserLayers)

    /** The paper under every layer (snapshot state; data only until WP-S10b). */
    var paper: PaperSpec
        get() = paperState.value
        set(value) {
            confinement.check()
            paperState.value = value
        }

    val width: Int get() = size.width

    val height: Int get() = size.height

    val orientation: CanvasOrientation get() = size.orientation

    /** True after [close]. */
    var isClosed: Boolean = false
        private set

    /** Gives every layer's tiles back to the pool; the document is empty afterwards. Idempotent. */
    fun close() {
        confinement.check()
        if (isClosed) return
        isClosed = true
        layers.close()
    }

    companion object {
        /**
         * A new, empty document in [orientation] at the size of [budget]'s tier (2048 × 1536 / 1536 × 2048, or
         * 1600 × 1200 / 1200 × 1600 on the low tier), with no layer yet. Create it on the main thread, the pool's.
         */
        fun create(
            orientation: CanvasOrientation,
            budget: CanvasMemoryBudget,
            pool: TilePool,
            paper: PaperSpec = PaperSpec(),
        ): CanvasDocument = CanvasDocument(budget.canvasSize(orientation), paper, pool, budget.maxUserLayers)

        /**
         * A new, empty document of [size] (a coloring page, a photo, a document being opened), or
         * [DocumentRefusal.LargerThanTier] when its long side is larger than [budget] allows (01 §6.3).
         */
        fun create(
            size: CanvasSize,
            budget: CanvasMemoryBudget,
            pool: TilePool,
            paper: PaperSpec = PaperSpec(),
        ): DocumentResult =
            if (!budget.allows(size)) {
                DocumentResult.Refused(DocumentRefusal.LargerThanTier)
            } else {
                DocumentResult.Created(CanvasDocument(size, paper, pool, budget.maxUserLayers))
            }
    }
}

/** What [CanvasDocument.create] with a size answered. */
sealed interface DocumentResult {
    /** The new [document]. */
    class Created(val document: CanvasDocument) : DocumentResult

    /** No document, because of [reason]. */
    data class Refused(val reason: DocumentRefusal) : DocumentResult
}

/** Why a document was refused. */
enum class DocumentRefusal {
    /** Its long side is larger than the memory tier allows (01 §6.3). */
    LargerThanTier,
}

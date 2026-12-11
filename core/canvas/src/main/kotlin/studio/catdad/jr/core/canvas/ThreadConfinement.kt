package studio.catdad.jr.core.canvas

/**
 * The threading rule of this module (docs/build/README.md §3.9): a [document][studio.catdad.jr.core.canvas.document.CanvasDocument],
 * its layers, their tiles and the [tile pool][studio.catdad.jr.core.canvas.tiles.TilePool] belong to the thread that
 * created them, the main thread in an app, and every call is made on that thread. The Compositor draws them there; a
 * background job (a fill, an encode) works on its own buffers and hands its result back to that thread.
 *
 * Tile bitmaps are drawn by the UI thread and uploaded by the render thread while the UI thread waits (HWUI's sync), so
 * pixels written on another thread could be uploaded half-written. A call on another thread is therefore a programming
 * error and fails at once, before it touches anything. The message names the rule, never content.
 */
internal class ThreadConfinement {

    private val owner: Thread = Thread.currentThread()

    /** Fails unless the caller runs on the owner thread. */
    fun check() {
        if (Thread.currentThread() !== owner) throw IllegalStateException(WRONG_THREAD)
    }

    /** True when [other] belongs to the same thread as this one. */
    fun sameOwnerAs(other: ThreadConfinement): Boolean = owner === other.owner

    private companion object {
        const val WRONG_THREAD: String =
            "a :core:canvas document, layer or tile pool was used on a thread other than the one that created it " +
                "(docs/build/README.md §3.9: main thread only)"
    }
}

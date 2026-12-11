package studio.catdad.jr.core.app

import android.os.Looper
import android.view.InputEvent
import android.view.KeyEvent
import android.view.View
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/**
 * A window's real key path for the JVM tests (`ViewRootImpl`'s input stages: the views and the window's callback, then
 * the listeners for unhandled keys, then the fallback handler). Under Robolectric the fallback handler does nothing, so
 * "not consumed" is exactly "it went on to the fallback handler", which on a device starts the dialer, a search or a
 * voice search.
 */
internal object KeyPipeline {

    /** Sends [event] through the window whose root view is [root], the way the platform does: was it **consumed**? */
    fun consumes(root: View, event: KeyEvent): Boolean {
        val viewRoot = ReflectionHelpers.callInstanceMethod<Any>(root, "getViewRootImpl")
        val queued = ReflectionHelpers.callInstanceMethod<Any>(
            viewRoot,
            "enqueueInputEvent",
            ReflectionHelpers.ClassParameter.from(InputEvent::class.java, event),
            ReflectionHelpers.ClassParameter.from(Class.forName("android.view.InputEventReceiver"), null),
            ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, 0),
            // Processed at once, on this thread.
            ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true),
        )
        val flags = ReflectionHelpers.getField<Int>(queued, "mFlags")
        fun flag(name: String): Boolean = flags and ReflectionHelpers.getStaticField<Int>(queued.javaClass, name) != 0
        val consumed = flag("FLAG_FINISHED_HANDLED")
        // Not consumed means it passed every stage, the fallback handler's too, to the end of the line; a key that a
        // stage dropped on the way (a window without the focus) would be neither.
        assertTrue("the window dealt with the key: $event", consumed || (flag("FLAG_RESYNTHESIZED") && !flag("FLAG_FINISHED")))
        return consumed
    }

    /** The platform's own focus report to a window (`ViewRootImpl.windowFocusChanged`), handled on the main thread. */
    fun reportFocus(root: View, hasFocus: Boolean) {
        val viewRoot = ReflectionHelpers.callInstanceMethod<Any>(root, "getViewRootImpl")
        ReflectionHelpers.callInstanceMethod<Any?>(
            viewRoot,
            "windowFocusChanged",
            ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, hasFocus),
        )
        shadowOf(Looper.getMainLooper()).idle()
    }
}

package studio.catdad.jr.core.parental.testing

import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWindowManagerGlobal
import org.robolectric.util.reflector.Direct
import org.robolectric.util.reflector.ForType
import org.robolectric.util.reflector.Reflector.reflector

/**
 * The window watch's hook: every window of the process is added and changed through `WindowManagerGlobal.addView` and
 * `updateViewLayout` (a dialog's, a popup's, a sheet's, the activity's own; Robolectric runs the platform's code), so
 * each call is checked there, before the window manager gets it ([WindowWatch.saw]), then passed on unchanged.
 *
 * `robolectric.properties` installs it for every test of this module, in place of Robolectric's own shadow of the
 * class, which it extends: Robolectric looks up what this class does not implement in that shadow.
 */
@Implements(className = WindowWatch.GLOBAL, isInAndroidSdk = false)
class WindowWatchShadow : ShadowWindowManagerGlobal() {

    @RealObject
    private lateinit var global: Any

    @Implementation
    fun addView(view: View, params: ViewGroup.LayoutParams, display: Display?, parentWindow: Window?, userId: Int) {
        WindowWatch.saw("added", view, params)
        reflector(Global::class.java, global).addView(view, params, display, parentWindow, userId)
    }

    @Implementation
    fun updateViewLayout(view: View, params: ViewGroup.LayoutParams) {
        WindowWatch.saw("changed", view, params)
        reflector(Global::class.java, global).updateViewLayout(view, params)
    }

    /** The platform's own code of the two methods. */
    @ForType(className = WindowWatch.GLOBAL)
    interface Global {
        @Direct
        fun addView(view: View, params: ViewGroup.LayoutParams, display: Display?, parentWindow: Window?, userId: Int)

        @Direct
        fun updateViewLayout(view: View, params: ViewGroup.LayoutParams)
    }
}

/**
 * Windows without FLAG_SECURE while parent UI shows, seen the moment they are added or changed (WP-C02 re-review): the
 * fixture's walk at each sync point cannot see a window that opens and closes between two of them, or a flag that is
 * cleared and set again in one frame. What it records fails the test at its next step, or at the latest when the
 * fixture closes ([ParentalUiFixture.assertWindowsSecure], [assertParentWindowsSecure]).
 */
internal object WindowWatch {
    const val GLOBAL = "android.view.WindowManagerGlobal"

    private val seen = ArrayList<String>()

    /** The hook calls this for every window it is about to add or change. */
    fun saw(what: String, view: View, params: ViewGroup.LayoutParams) {
        val flags = (params as? WindowManager.LayoutParams)?.flags ?: 0
        if (flags and WindowManager.LayoutParams.FLAG_SECURE != 0) return
        // The window itself is not checked: a new window has no content yet, a changed one is checked with the rest.
        if (windowViews().none { it.showsParentUi() }) return
        val title = (params as? WindowManager.LayoutParams)?.title
        synchronized(seen) { seen += "$what without FLAG_SECURE: ${view.javaClass.simpleName}($title)" }
    }

    /** What was recorded since [start]. */
    fun recorded(): List<String> = synchronized(seen) { seen.toList() }

    /** Forgets earlier tests' records; fails unless the hook is installed (the watch's positive control). */
    fun start() {
        synchronized(seen) { seen.clear() }
        val global = Class.forName(GLOBAL).getMethod("getInstance").invoke(null)
        check(Shadow.extract<Any>(global) is WindowWatchShadow) {
            "the window watch is not installed: robolectric.properties must list WindowWatchShadow"
        }
    }
}

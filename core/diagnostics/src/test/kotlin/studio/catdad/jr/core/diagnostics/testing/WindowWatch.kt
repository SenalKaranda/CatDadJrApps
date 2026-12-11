package studio.catdad.jr.core.diagnostics.testing

import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import android.view.inspector.WindowInspector
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWindowManagerGlobal
import org.robolectric.util.reflector.Direct
import org.robolectric.util.reflector.ForType
import org.robolectric.util.reflector.Reflector.reflector
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsTestTags

/**
 * The window watch's hook (as in :core:parental): every window of the process is added and changed through
 * `WindowManagerGlobal.addView` and `updateViewLayout`, so each call is checked there ([WindowWatch.saw]) before it is
 * passed on unchanged. `robolectric.properties` installs it for every test of this module.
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
 * Windows without FLAG_SECURE while the diagnostics viewer shows, seen the moment they are added or changed (the
 * fixture's checks at each sync point cannot see a window that opens and closes in between).
 */
internal object WindowWatch {
    const val GLOBAL = "android.view.WindowManagerGlobal"

    private val seen = ArrayList<String>()

    fun saw(what: String, view: View, params: ViewGroup.LayoutParams) {
        val flags = (params as? WindowManager.LayoutParams)?.flags ?: 0
        if (flags and WindowManager.LayoutParams.FLAG_SECURE != 0) return
        if (windowViews().none { it.showsParentUi() }) return
        val title = (params as? WindowManager.LayoutParams)?.title
        synchronized(seen) { seen += "$what without FLAG_SECURE: ${view.javaClass.simpleName}($title)" }
    }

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

/** The root views of every window of the process (the activity's, dialogs', popups'). */
internal fun windowViews(): List<View> = WindowInspector.getGlobalWindowViews()

internal fun View.hasSecureFlag(): Boolean =
    ((layoutParams as? WindowManager.LayoutParams)?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE != 0

/** The windows without FLAG_SECURE (described) while the viewer shows in any window; null when all have it. */
internal fun insecureParentWindows(): String? {
    val windows = windowViews()
    if (windows.none { it.showsParentUi() }) return null
    val insecure = windows.filter { !it.hasSecureFlag() }
    return if (insecure.isEmpty()) null else insecure.joinToString { "${it.javaClass.simpleName}(${(it.layoutParams as? WindowManager.LayoutParams)?.title})" }
}

/** Fails if a window lacks FLAG_SECURE while the viewer shows, now or at any moment since [WindowWatch.start]. */
internal fun assertParentWindowsSecure() {
    insecureParentWindows()?.let { throw AssertionError("a window without FLAG_SECURE while the viewer shows: $it") }
    val recorded = WindowWatch.recorded()
    if (recorded.isNotEmpty()) throw AssertionError("a window was $recorded while the viewer showed")
}

/** Whether a Compose root under this view shows the diagnostics viewer. */
internal fun View.showsParentUi(): Boolean {
    if (this is ViewRootForTest) {
        val stack = ArrayDeque<SemanticsNode>()
        stack.addLast(semanticsOwner.unmergedRootSemanticsNode)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (node.config.getOrNull(SemanticsProperties.TestTag) == DiagnosticsTestTags.SCREEN) return true
            node.children.forEach(stack::addLast)
        }
    }
    if (this is ViewGroup) for (i in 0 until childCount) if (getChildAt(i).showsParentUi()) return true
    return false
}

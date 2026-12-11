package studio.catdad.jr.core.testing

import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.IdlingResource
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowWindowManagerGlobal
import org.robolectric.util.reflector.Direct
import org.robolectric.util.reflector.ForType
import org.robolectric.util.reflector.Reflector.reflector

/**
 * The window watch's hook, shared by every module that shows parent UI outside `:core:parental` (WP-C08; the same
 * hook as `:core:parental`'s and `:core:diagnostics`' own copies, docs/build/README.md §3.5 "Tests"): every window of
 * the process is added and changed through `WindowManagerGlobal.addView` and `updateViewLayout` (a dialog's, a
 * popup's, a sheet's, the activity's own; Robolectric runs the platform's code), so each call is checked there, before
 * the window manager gets it ([SecureWindowWatch.saw]), then passed on unchanged.
 *
 * A module installs it for all of its tests with `src/test/resources/<its package path>/robolectric.properties`:
 * `shadows=studio.catdad.jr.core.testing.WindowWatchShadow`. It replaces Robolectric's own shadow of the class, which
 * it extends: Robolectric looks up what this class does not implement in that shadow. [SecureWindowWatch.assertSecure]
 * fails when it is not installed.
 */
@Implements(className = SecureWindowWatch.GLOBAL, isInAndroidSdk = false)
class WindowWatchShadow : ShadowWindowManagerGlobal() {

    @RealObject
    private lateinit var global: Any

    @Implementation
    fun addView(view: View, params: ViewGroup.LayoutParams, display: Display?, parentWindow: Window?, userId: Int) {
        SecureWindowWatch.saw("added", view, params)
        reflector(Global::class.java, global).addView(view, params, display, parentWindow, userId)
    }

    @Implementation
    fun updateViewLayout(view: View, params: ViewGroup.LayoutParams) {
        SecureWindowWatch.saw("changed", view, params)
        reflector(Global::class.java, global).updateViewLayout(view, params)
    }

    /** The platform's own code of the two methods. */
    @ForType(className = SecureWindowWatch.GLOBAL)
    interface Global {
        @Direct
        fun addView(view: View, params: ViewGroup.LayoutParams, display: Display?, parentWindow: Window?, userId: Int)

        @Direct
        fun updateViewLayout(view: View, params: ViewGroup.LayoutParams)
    }
}

/**
 * FLAG_SECURE on every window while parent UI shows (00-shared-platform §6.1, §9.4), for Robolectric UI tests:
 * - **the window walk** ([insecureParentWindows]): while any window shows a node tagged with one of the parent-UI
 *   tags given to [start], every window of the process (`WindowInspector.getGlobalWindowViews()`: the activity's, each
 *   dialog's and popup's) must have FLAG_SECURE; [watch] runs the walk at every sync point of a compose rule;
 * - **the window watch** ([WindowWatchShadow]): each window is checked the moment it is added or changed, so one that
 *   opens and closes between two sync points, or a flag cleared and set again within a frame, is recorded too.
 *
 * [assertSecure] fails on either. Call it after every step of a test and when the test ends.
 */
object SecureWindowWatch {
    const val GLOBAL: String = "android.view.WindowManagerGlobal"

    private val seen = ArrayList<String>()

    @Volatile
    private var tags: Set<String> = emptySet()

    /** What the walk saw at a sync point: the first insecure window while parent UI showed, if any. */
    @Volatile
    private var walked: String? = null

    /**
     * Whether the hook ever ran in this JVM: every window goes through it, the test activity's own included, so it
     * has run by the time a test asserts anything, unless `robolectric.properties` does not install it.
     */
    @Volatile
    private var hookRan = false

    /**
     * Starts watching for a test: forgets earlier records and takes the test tags that mark parent UI (a PIN screen,
     * the parent area, the diagnostics viewer, …).
     */
    fun start(parentUiTags: Set<String>) {
        require(parentUiTags.isNotEmpty()) { "no parent-UI tag: nothing would be watched" }
        synchronized(seen) { seen.clear() }
        walked = null
        tags = parentUiTags
    }

    /** Runs the walk at every point where [compose] waits for the UI (every click, wait and assertion syncs). */
    fun watch(compose: ComposeTestRule) {
        compose.registerIdlingResource(
            object : IdlingResource {
                override val isIdleNow: Boolean
                    get() {
                        if (walked == null) walked = insecureParentWindows()
                        return true
                    }
            },
        )
    }

    /** The hook calls this for every window it is about to add or change. */
    internal fun saw(what: String, view: View, params: ViewGroup.LayoutParams) {
        hookRan = true
        if (tags.isEmpty()) return
        val flags = (params as? WindowManager.LayoutParams)?.flags ?: 0
        if (flags and WindowManager.LayoutParams.FLAG_SECURE != 0) return
        // The window itself is not checked: a new window has no content yet, a changed one is checked with the rest.
        if (windowViews().none { it.showsParentUi() }) return
        val title = (params as? WindowManager.LayoutParams)?.title
        synchronized(seen) { seen += "$what without FLAG_SECURE: ${view.javaClass.simpleName}($title)" }
    }

    /** What the hook recorded since [start]. */
    fun recorded(): List<String> = synchronized(seen) { seen.toList() }

    /**
     * Fails when a window lacks FLAG_SECURE while parent UI shows: now, at any sync point since [start] ([watch]), or
     * (the hook) at any moment in between. Fails too when the hook is not installed (the watch's positive control): no
     * window was ever seen by it, although a test that asserts this has shown at least its activity's window.
     */
    fun assertSecure() {
        check(tags.isNotEmpty()) { "SecureWindowWatch.start(parentUiTags) was not called" }
        check(hookRan) {
            "the window watch is not installed: robolectric.properties must list ${WindowWatchShadow::class.java.name}"
        }
        val insecure = walked ?: insecureParentWindows()
        if (insecure != null) throw AssertionError("a window without FLAG_SECURE while parent UI shows: $insecure")
        val recorded = recorded()
        if (recorded.isNotEmpty()) throw AssertionError("a window was $recorded while parent UI showed")
    }

    /** True when any window of the process shows parent UI right now. */
    fun parentUiShows(): Boolean = windowViews().any { it.showsAny(tags) }

    /**
     * True when any window of the process shows a node with one of [testTags] right now. Reads the semantics owners
     * directly, so it may be called from an idling resource (the test API would sync, and so wait for itself).
     */
    fun anyShown(testTags: Set<String>): Boolean = windowViews().any { it.showsAny(testTags) }

    /** The root views of every window of the process (the activity's, dialogs', popups'). */
    fun windowViews(): List<View> = WindowInspector.getGlobalWindowViews()

    fun View.hasSecureFlag(): Boolean =
        ((layoutParams as? WindowManager.LayoutParams)?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE != 0

    /**
     * The windows without FLAG_SECURE (described), when parent UI shows in any window; null when all have it or no
     * parent UI shows. Reads the views and the semantics owners directly (never the test API, which would sync).
     */
    fun insecureParentWindows(): String? {
        val windows = windowViews()
        if (windows.none { it.showsParentUi() }) return null
        val insecure = windows.filter { !it.hasSecureFlag() }
        if (insecure.isEmpty()) return null
        return insecure.joinToString { "${it.javaClass.simpleName}(${(it.layoutParams as? WindowManager.LayoutParams)?.title})" }
    }

    /** Whether a Compose root under this view shows a node tagged as parent UI. */
    private fun View.showsParentUi(): Boolean = showsAny(tags)

    /** Whether a Compose root under this view shows a node with one of [parentTags]. */
    private fun View.showsAny(parentTags: Set<String>): Boolean {
        if (this is ViewRootForTest) {
            val stack = ArrayDeque<SemanticsNode>()
            stack.addLast(semanticsOwner.unmergedRootSemanticsNode)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                val tag = node.config.getOrNull(SemanticsProperties.TestTag)
                if (tag != null && tag in parentTags) return true
                node.children.forEach(stack::addLast)
            }
        }
        if (this is ViewGroup) for (i in 0 until childCount) if (getChildAt(i).showsAny(parentTags)) return true
        return false
    }
}

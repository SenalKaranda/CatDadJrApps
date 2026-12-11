package studio.catdad.jr.core.app

import android.os.Bundle
import android.view.KeyEvent
import android.view.SearchEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.lifecycle.lifecycleScope
import studio.catdad.jr.core.parental.ui.secureUntilFirstLayout
import studio.catdad.jr.core.parentarea.ParentAreaConfig

/**
 * The base of every CatDad Jr app's single activity (00-shared-platform §2.1, §4; docs/build/README.md §3.4 "Beyond the
 * text field"). It
 * - makes sure the process's composition root exists, first thing ([CatDadJrApp.install]: diagnostics before all else);
 * - draws edge to edge (the screens keep clear of the system bars and cutouts themselves);
 * - switches autofill off for the whole window (`IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS` on the root view): no
 *   autofill service is offered a field of a child's app;
 * - consumes the hardware keys that lead out of the app when nothing handles them (**Call, Camera, Search, Assist and
 *   the headset and media keys**), in this window and in every dialog the app opens: left alone, the window's fallback
 *   handler would start the dialer, a search or a voice search ([ExitKeys]);
 * - adds the sounds and the share cache to its lifecycle (clips are released when the app stops; exports older than
 *   ten minutes go at every start).
 *
 * An app's activity gives its [appSpec] and calls [setShellContent] in `onCreate`:
 *
 * ```
 * class MainActivity : CatDadJrActivity() {
 *     override fun appSpec() = AppSpec("SketchPad", SketchFeatures.registry)
 *     override fun onCreate(savedInstanceState: Bundle?) {
 *         super.onCreate(savedInstanceState)
 *         setShellContent(parentArea) { openParentArea -> SketchHome(app, openParentArea) }
 *     }
 * }
 * ```
 */
abstract class CatDadJrActivity : ComponentActivity() {

    /** The process's composition root; set in [onCreate], before `super.onCreate`. */
    lateinit var app: CatDadJrApp
        private set

    /** Asked once per process, when the composition root is made. */
    protected abstract fun appSpec(): AppSpec

    override fun onCreate(savedInstanceState: Bundle?) {
        app = CatDadJrApp.install(applicationContext, spec = ::appSpec)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Parent UI may be the first thing this window shows (the first run, a prompt that came back with a new
        // activity): the window is secure before it reaches the window manager, and its first composition decides.
        secureUntilFirstLayout(window)
        // This window, and from it every window beside it. A window of the kit also asks for the guard itself, where
        // it is made (GuardWindowKeys): one that comes back with a new activity moves no focus of this window.
        ExitKeys.guard(window.decorView)
        lifecycle.addObserver(app.sounds)
        lifecycle.addObserver(app.shareCache.lifecycleObserver(lifecycleScope))
    }

    /** The shell's UI ([CatDadJrRoot]): the first run, the parent area or [kid], whichever is due. */
    fun setShellContent(config: ParentAreaConfig, kid: @Composable (openParentArea: () -> Unit) -> Unit) {
        setContent { CatDadJrRoot(app, config, kid = kid) }
    }

    /**
     * The exit keys ([ExitKeys.KEY_CODES]) end here, pressed, held or released: no view of the app handles them, and the
     * window's fallback handler, which would start the dialer, a search or a voice search, only gets what the activity
     * did not take. (`onKeyDown` / `onKeyUp` and not `dispatchKeyEvent`: androidx restricts overriding that one.)
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean =
        if (ExitKeys.isExitKey(keyCode)) true else super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean =
        if (ExitKeys.isExitKey(keyCode)) true else super.onKeyUp(keyCode, event)

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent?): Boolean =
        if (ExitKeys.isExitKey(keyCode)) true else super.onKeyLongPress(keyCode, event)

    /** No system search from this app (the Search key, a keyboard's search shortcut). */
    override fun onSearchRequested(searchEvent: SearchEvent?): Boolean = false

    override fun onSearchRequested(): Boolean = false
}

/**
 * The exit-key guard, under the name the shell has always had for it. It lives in `:core:designsystem`
 * ([studio.catdad.jr.core.designsystem.window.ExitKeys]) so that the kit's own dialogs, sheets and popups can guard
 * their windows where they make them.
 */
typealias ExitKeys = studio.catdad.jr.core.designsystem.window.ExitKeys

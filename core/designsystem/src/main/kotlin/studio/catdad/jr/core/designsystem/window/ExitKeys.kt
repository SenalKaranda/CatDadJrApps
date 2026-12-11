package studio.catdad.jr.core.designsystem.window

import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.inspector.WindowInspector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import java.util.Collections
import java.util.WeakHashMap

/**
 * The hardware keys that would take a child out of the app when nothing handles them (docs/build/README.md §3.4). The
 * window's fallback handler (`PhoneFallbackEventHandler`, read from the SDK 37 framework) acts on exactly these, besides
 * the volume keys:
 * - **Call**: the dialer (released), a voice command (held);
 * - **Camera**: held, the `CAMERA_BUTTON` broadcast, which a camera app answers;
 * - **Search**: held, the system's search;
 * - **the headset button and the media keys**: handed to the system's media session service. Held, the headset button
 *   and Play/Pause are its *voice keys*: they start a voice search (`RecognizerIntent.ACTION_WEB_SEARCH`). The others
 *   (Play, Pause, Stop, Next, Previous, Rewind, Fast forward, Record, Audio track) go to whichever other app played
 *   media last. A CatDad Jr app plays no media and holds no media session, so none of them is ever meant for it.
 *
 * **Assist** and **Voice assist** are taken too, where the system lets an app see them. The volume keys are left
 * alone: they change the volume and lead nowhere.
 *
 * The activity takes them in `onKeyDown` / `onKeyUp` / `onKeyLongPress`. A dialog is another window with its own key
 * path, which does not pass the activity: there a listener for unhandled keys on the window's root view takes them,
 * which the platform asks before the fallback handler.
 *
 * How a dialog's window gets the guard, in three layers:
 * 1. **Where it is made.** Every window-creating component of the kit calls [GuardWindowKeys] from its content
 *    (`KidDialog`, the text menu's popup, `:core:parental`'s `SecureDialog`, `SecureBottomSheet` and `SecurePopup`), so
 *    its window is guarded with its first composition, whatever happens to the focus. This is the layer that holds
 *    when a dialog comes back with a new activity (a rotation while the PIN prompt shows, a dialog restored from saved
 *    state): the system then gives the focus straight to the dialog, and the activity's window never gains or loses it.
 * 2. **The layout of a guarded window.** Each guarded window guards every window on screen whenever its view tree is
 *    laid out ([guardAllWindows]): a window opened by other code is found with the next layout pass.
 * 3. **The focus.** Keys go to the window that has the focus, and a window usually gets it by taking it from the one
 *    that had it: every guarded window watches its own focus and guards every window on screen when it changes.
 *
 * A window that cannot take the focus (a plain popup) leaves the keys with the one below.
 *
 * Out of reach: keys the system handles before any app sees them (Home, Recents, the power button; on most devices
 * the assistant gesture and a headset's own assistant button). Only screen pinning contains those, which the parent
 * help explains.
 */
object ExitKeys {
    /** Held, these start a voice search from the media session service: the headset button and Play/Pause. */
    val VOICE_KEY_CODES: Set<Int> = setOf(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

    /** Every key the fallback handler hands to the media session service (the voice keys among them). */
    val MEDIA_KEY_CODES: Set<Int> = VOICE_KEY_CODES + setOf(
        KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_MEDIA_PAUSE,
        KeyEvent.KEYCODE_MEDIA_STOP,
        KeyEvent.KEYCODE_MEDIA_NEXT,
        KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        KeyEvent.KEYCODE_MEDIA_REWIND,
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
        KeyEvent.KEYCODE_MEDIA_RECORD,
        KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK,
    )

    val KEY_CODES: Set<Int> = MEDIA_KEY_CODES + setOf(
        KeyEvent.KEYCODE_CALL,
        KeyEvent.KEYCODE_CAMERA,
        KeyEvent.KEYCODE_SEARCH,
        KeyEvent.KEYCODE_ASSIST,
        KeyEvent.KEYCODE_VOICE_ASSIST,
    )

    fun isExitKey(keyCode: Int): Boolean = keyCode in KEY_CODES

    /** Consumes the exit keys nothing in a window handled. One instance: adding it twice to a view is one listener. */
    val unhandledKeyListener: View.OnUnhandledKeyEventListener =
        View.OnUnhandledKeyEventListener { _, event -> isExitKey(event.keyCode) }

    private val guarded: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    /** One instance for every window: when a guarded window gains or loses the focus, another may have appeared. */
    private val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { guardAllWindows() }

    /** One instance for every window: a window opened while a guarded one is on screen is found with its next layout. */
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { guardAllWindows() }

    /**
     * Guards the window whose root view is [root]: no autofill for anything in it, no exit key gets past it, and the
     * windows that appear beside it (at its next layout, or by taking the focus from it) are guarded in turn. Main
     * thread.
     */
    fun guard(root: View) {
        root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (guarded.add(root)) {
            root.addOnUnhandledKeyEventListener(unhandledKeyListener)
            root.addOnAttachStateChangeListener(attachListener)
        }
        watch(root)
    }

    /**
     * A root view outlives its window: a platform `Dialog` that is dismissed and shown again keeps its decor view and
     * gets a new window, with a new `ViewTreeObserver` that knows none of the listeners. So they are put on again
     * every time the root is attached.
     */
    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = watch(v)

        override fun onViewDetachedFromWindow(v: View) = Unit
    }

    /** The focus and layout listeners on [root]'s current tree observer, once each. */
    private fun watch(root: View) {
        val observer = root.viewTreeObserver
        if (!observer.isAlive) return
        observer.removeOnWindowFocusChangeListener(focusListener)
        observer.addOnWindowFocusChangeListener(focusListener)
        observer.removeOnGlobalLayoutListener(layoutListener)
        observer.addOnGlobalLayoutListener(layoutListener)
    }

    /** Guards every window of the process that is on screen now (the activity's, each dialog's and popup's). Main thread. */
    fun guardAllWindows() {
        for (root in WindowInspector.getGlobalWindowViews()) guard(root)
    }

    /** Whether [root] has been guarded. */
    fun isGuarded(root: View): Boolean = root in guarded
}

/**
 * Guards the window this is composed in against the exit keys ([ExitKeys.guard]), from its first composition on. Every
 * component that opens a window calls it **inside that window's content** (inside the `Dialog { }`, `Popup { }` or
 * sheet), where [LocalView] is a view of the new window: the kit's own components do; an app that opens a window with
 * anything else must too. It does not wait for the window's focus (see [ExitKeys]).
 */
@Composable
fun GuardWindowKeys() {
    val view = LocalView.current
    DisposableEffect(view) {
        ExitKeys.guard(view.rootView)
        // Composed before the view is in its window: its root is the window's only once it is attached.
        val onAttach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = ExitKeys.guard(v.rootView)

            override fun onViewDetachedFromWindow(v: View) = Unit
        }
        view.addOnAttachStateChangeListener(onAttach)
        onDispose { view.removeOnAttachStateChangeListener(onAttach) }
    }
}

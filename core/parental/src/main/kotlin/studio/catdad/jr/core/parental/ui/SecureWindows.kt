package studio.catdad.jr.core.parental.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import studio.catdad.jr.core.designsystem.window.GuardWindowKeys

/*
 * FLAG_SECURE for every PIN and parent window (00-shared-platform §6.1, §9.4). FLAG_SECURE is per window: a Dialog, a
 * ModalBottomSheet and a Popup each get their own, so each must ask for it. These wrappers are the only way
 * :core:parental (and the parent area, WP-C08) opens a window: they set SecureFlagPolicy.SecureOn on the window and keep
 * FLAG_SECURE on the activity's window while they are shown. Tests fail the build if a raw window (a Compose Dialog,
 * Popup, ModalBottomSheet, menu, tooltip or AlertDialog; a platform Dialog, PopupWindow, PopupMenu or Toast; a view
 * added to the WindowManager) appears anywhere else in this module's compiled classes, and every UI test checks, after
 * each step, that every window of the process has FLAG_SECURE while a parent or PIN screen shows.
 *
 * Kid windows (KidDialog) are not secure on purpose: FLAG_SECURE is for parent and PIN screens only.
 */

/**
 * A dialog for PIN or parent UI: its window has FLAG_SECURE ([SecureFlagPolicy.SecureOn]), and so has the activity's
 * window while it is shown. [fullScreen] drops the platform's dialog width so the content can fill the window. Touches
 * and keys inside count as activity for the parent session. The kit's haptics carry over into the window (a window
 * would otherwise bring the platform's own, which ignore `common.haptics`).
 */
@Composable
fun SecureDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = false,
    fullScreen: Boolean = false,
    content: @Composable () -> Unit,
) {
    SecureActivityWindow()
    val onActivity = LocalParentUserActivity.current
    val haptics = LocalHapticFeedback.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
            securePolicy = SecureFlagPolicy.SecureOn,
            usePlatformDefaultWidth = !fullScreen,
        ),
    ) {
        GuardWindowKeys()
        CompositionLocalProvider(LocalHapticFeedback provides haptics) {
            Box(modifier.reportUserActivity(onActivity)) { content() }
        }
    }
}

/**
 * A modal bottom sheet for parent UI: its window has FLAG_SECURE, and so has the activity's window while it is shown.
 * (Material's sheet is still experimental; the opt-in stays inside this module.)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecureBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    SecureActivityWindow()
    val onActivity = LocalParentUserActivity.current
    val haptics = LocalHapticFeedback.current
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier.reportUserActivity(onActivity),
        properties = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        GuardWindowKeys()
        CompositionLocalProvider(LocalHapticFeedback provides haptics) { content() }
    }
}

/** A popup (a menu, a tooltip) for parent UI: its window has FLAG_SECURE, and so has the activity's window. */
@Composable
fun SecurePopup(
    onDismissRequest: (() -> Unit)? = null,
    alignment: Alignment = Alignment.TopStart,
    offset: IntOffset = IntOffset.Zero,
    focusable: Boolean = false,
    content: @Composable () -> Unit,
) {
    SecureActivityWindow()
    val onActivity = LocalParentUserActivity.current
    val haptics = LocalHapticFeedback.current
    Popup(
        alignment = alignment,
        offset = offset,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = focusable, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        GuardWindowKeys()
        CompositionLocalProvider(LocalHapticFeedback provides haptics) {
            Box(Modifier.reportUserActivity(onActivity)) { content() }
        }
    }
}

/**
 * FLAG_SECURE on the activity's window while this is composed: the parent area and every PIN screen put it around
 * themselves (screenshots, screen recording, the recents thumbnail and content capture then see nothing). Counted, so
 * nested parent UI works; the flag is cleared when the last one leaves, unless the window had it before.
 */
@Composable
fun SecureActivityWindow() {
    val window = rememberActivity()?.window
    DisposableEffect(window) {
        if (window != null) SecureWindowFlag.acquire(window)
        onDispose { if (window != null) SecureWindowFlag.release(window) }
    }
}

/**
 * FLAG_SECURE on a new activity's [window] from `onCreate` until its first traversal has run. A window reaches the
 * window manager before its content is composed, so parent UI that is due at once (the first run, a PIN prompt or the
 * parent area that came back with a new activity, a second instance beside one that shows parent UI) would otherwise
 * sit in a window that was added without the flag. The first composition runs in that traversal and takes its own
 * hold ([SecureActivityWindow]) if it shows parent UI; if it shows none, the flag goes again right after, one
 * main-thread message later, like every release. Call it in `onCreate`, before the content is set.
 */
fun secureUntilFirstLayout(window: Window) {
    SecureWindowFlag.acquire(window)
    // Posted before the view is attached: it runs after the first traversal (the view's run queue).
    window.decorView.post { SecureWindowFlag.release(window) }
}

/**
 * The counted FLAG_SECURE holds per window. While a window is held, anything that clears its FLAG_SECURE (other code
 * calling `clearFlags` or `setAttributes`) gets it put back at once: [SecureFlagGuard] sits in the window's callback,
 * which `Window.setFlags` / `setAttributes` notify synchronously, before the change reaches the window manager. When
 * the last hold goes, the flag is cleared one main-thread message later: parent UI that replaces parent UI (the next
 * flow, the parent area after a prompt) takes its hold in the same frame, after the old one is let go, and the window
 * must not reach the window manager without the flag in between (WP-C02 re-review: the window watch saw it). Main
 * thread only, like every window call.
 */
internal object SecureWindowFlag {

    /** One window's holds. The guard is held weakly: the window keeps it (as its callback), and nothing here keeps the window. */
    private class Hold(val wasSecure: Boolean, guard: SecureFlagGuard?) {
        var count = 0
        private val guard = guard?.let { WeakReference(it) }

        fun uninstallGuard() {
            guard?.get()?.uninstall()
        }
    }

    private val holds = WeakHashMap<Window, Hold>()

    private val mainThread by lazy { Handler(Looper.getMainLooper()) }

    fun acquire(window: Window) {
        val hold = holds.getOrPut(window) {
            Hold(wasSecure = window.attributes.flags and FLAG_SECURE != 0, guard = SecureFlagGuard.install(window))
        }
        hold.count++
        window.addFlags(FLAG_SECURE)
    }

    fun release(window: Window) {
        val hold = holds[window]?.takeIf { it.count > 0 } ?: return
        hold.count--
        if (hold.count > 0) return
        mainThread.post {
            if (hold.count == 0 && holds[window] === hold) {
                holds.remove(window)
                hold.uninstallGuard()
                if (!hold.wasSecure) window.clearFlags(FLAG_SECURE)
            }
        }
    }
}

/**
 * Wraps a window's callback while FLAG_SECURE is held: an attribute change without the flag is not passed on; the flag
 * is added back instead, which notifies the callback again with it set. When released it takes itself out again, or,
 * if other code has wrapped the callback since, stays as a plain pass-through. Every other call goes to the wrapped
 * callback, the interface's Java default methods too (Kotlin's `by` does not forward those; in SDK 37 they are
 * [onPointerCaptureChanged] and [onProvideKeyboardShortcuts]).
 */
private class SecureFlagGuard private constructor(
    private val window: Window,
    private val base: Window.Callback,
) : Window.Callback by base {

    private var active = true

    override fun onWindowAttributesChanged(attrs: WindowManager.LayoutParams) {
        if (active && attrs.flags and FLAG_SECURE == 0) {
            window.addFlags(FLAG_SECURE)
            return
        }
        base.onWindowAttributesChanged(attrs)
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        base.onPointerCaptureChanged(hasCapture)
    }

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, deviceId: Int) {
        base.onProvideKeyboardShortcuts(data, menu, deviceId)
    }

    fun uninstall() {
        active = false
        if (window.callback === this) window.callback = base
    }

    companion object {
        fun install(window: Window): SecureFlagGuard? {
            val base = window.callback ?: return null
            return SecureFlagGuard(window, base).also { window.callback = it }
        }
    }
}

private const val FLAG_SECURE = WindowManager.LayoutParams.FLAG_SECURE

/** The parent session's "user did something", for windows of the parent area (null outside it). */
internal val LocalParentUserActivity: ProvidableCompositionLocal<(() -> Unit)?> = staticCompositionLocalOf { null }

/** Reports every pointer event (seen first, never consumed) and every key to [onActivity]. */
internal fun Modifier.reportUserActivity(onActivity: (() -> Unit)?): Modifier {
    if (onActivity == null) return this
    return this
        .pointerInput(onActivity) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial)
                    onActivity()
                }
            }
        }
        .onPreviewKeyEvent {
            onActivity()
            false
        }
}

/** The activity this composition runs in, if any. */
@Composable
internal fun rememberActivity(): Activity? {
    val local = LocalActivity.current
    val context = LocalContext.current
    return local ?: remember(context) { context.findActivity() }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Runs [onStop] when the activity stops for real: not for a configuration change (rotation, resize). */
@Composable
internal fun OnActivityStop(onStop: () -> Unit) {
    val activity = rememberActivity()
    val currentOnStop by rememberUpdatedState(onStop)
    DisposableEffect(activity) {
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && activity?.isChangingConfigurations != true) currentOnStop()
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
}

/** True while the activity is being recreated for a configuration change: in-progress flows keep their state then. */
internal fun Activity?.isRecreating(): Boolean = this?.isChangingConfigurations == true

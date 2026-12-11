package studio.catdad.jr.core.app

import android.app.Activity
import android.app.Dialog
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/**
 * The hardware keys that would start the dialer, a search or the assistant when nothing handles them
 * (docs/build/README.md §3.4 "Beyond the text field"), and the guard every window of the app gets.
 */
@RunWith(RobolectricTestRunner::class)
class ExitKeysTest {

    private fun key(code: Int, action: Int = KeyEvent.ACTION_DOWN) = KeyEvent(action, code)

    @Test
    fun callCameraSearchAndAssistAreExitKeys() {
        for (code in listOf(
            KeyEvent.KEYCODE_CALL, KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_VOICE_ASSIST,
        )) {
            assertTrue("$code", ExitKeys.isExitKey(code))
        }
    }

    @Test
    fun theVoiceKeysAreExitKeys() {
        // Held, the headset button (79) and Play/Pause (85) start a voice search from the media session service.
        assertEquals(79, KeyEvent.KEYCODE_HEADSETHOOK)
        assertEquals(85, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        assertEquals(setOf(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE), ExitKeys.VOICE_KEY_CODES)
        for (code in ExitKeys.VOICE_KEY_CODES) assertTrue("$code", ExitKeys.isExitKey(code))
    }

    @Test
    fun everyMediaKeyTheFallbackHandlerPassesOnIsAnExitKey() {
        // PhoneFallbackEventHandler.onKeyDown / onKeyUp of the SDK 37 framework: these go to the media session service.
        val passedOn = setOf(
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_RECORD, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK,
        )
        assertEquals(passedOn, ExitKeys.MEDIA_KEY_CODES)
        for (code in passedOn) assertTrue("$code", ExitKeys.isExitKey(code))
        // Every key the platform calls a media session key is among them.
        for (code in 0..KeyEvent.getMaxKeyCode()) {
            if (KeyEvent.isMediaSessionKey(code)) assertTrue("$code", ExitKeys.isExitKey(code))
        }
        assertEquals(16, ExitKeys.KEY_CODES.size)
    }

    @Test
    fun keysTheAppNeedsAreLeftAlone() {
        for (code in listOf(
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_DEL,
        )) {
            assertFalse("$code", ExitKeys.isExitKey(code))
            assertFalse(ExitKeys.unhandledKeyListener.onUnhandledKeyEvent(null, key(code)))
        }
    }

    @Test
    fun theListenerConsumesAnExitKeyPressedAndReleased() {
        for (code in ExitKeys.KEY_CODES) {
            assertTrue(ExitKeys.unhandledKeyListener.onUnhandledKeyEvent(null, key(code, KeyEvent.ACTION_DOWN)))
            assertTrue(ExitKeys.unhandledKeyListener.onUnhandledKeyEvent(null, key(code, KeyEvent.ACTION_UP)))
        }
    }

    /** What the platform does when a window on top takes the focus from [root]'s window. */
    private fun focusLeaves(root: View) {
        ReflectionHelpers.callInstanceMethod<Any?>(
            root.viewTreeObserver,
            "dispatchOnWindowFocusChange",
            ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false),
        )
    }

    @Test
    fun theWindowThatTakesTheFocusFromAGuardedOneIsGuardedInTurn() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val activityRoot = activity.window.decorView
        ExitKeys.guard(activityRoot)

        val first = Dialog(activity).apply { setContentView(FrameLayout(activity)) }
        first.show()
        val firstRoot = first.window!!.decorView
        assertFalse("nothing told the guard yet", ExitKeys.isGuarded(firstRoot))
        focusLeaves(activityRoot)
        assertTrue(ExitKeys.isGuarded(firstRoot))
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, firstRoot.importantForAutofill)

        // A dialog on top of the dialog takes the focus from the dialog: the activity's window is not asked.
        val second = Dialog(activity).apply { setContentView(FrameLayout(activity)) }
        second.show()
        val secondRoot = second.window!!.decorView
        assertFalse(ExitKeys.isGuarded(secondRoot))
        focusLeaves(firstRoot)
        assertTrue(ExitKeys.isGuarded(secondRoot))
        second.dismiss()
        first.dismiss()
    }

    private fun consumes(dialog: Dialog, event: KeyEvent): Boolean = KeyPipeline.consumes(dialog.window!!.decorView, event)

    private fun reportFocus(root: View, hasFocus: Boolean) = KeyPipeline.reportFocus(root, hasFocus)

    /** A dialog on screen that has taken the focus from [activity]'s window, as the platform reports it. */
    private fun shownDialog(activity: Activity): Dialog {
        val dialog = Dialog(activity).apply { setContentView(FrameLayout(activity)) }
        dialog.show()
        shadowOf(Looper.getMainLooper()).idle()
        reportFocus(activity.window.decorView, hasFocus = false)
        reportFocus(dialog.window!!.decorView, hasFocus = true)
        return dialog
    }

    @Test
    fun aGuardedDialogConsumesEveryExitKeyPressedAndReleased() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        ExitKeys.guard(activity.window.decorView)
        val dialog = shownDialog(activity)
        assertTrue("the dialog took the focus from a guarded window", ExitKeys.isGuarded(dialog.window!!.decorView))
        val named = listOf(
            KeyEvent.KEYCODE_CALL, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_SEARCH,
        )
        for (code in named + ExitKeys.KEY_CODES) {
            assertTrue("$code down", consumes(dialog, key(code, KeyEvent.ACTION_DOWN)))
            assertTrue("$code up", consumes(dialog, key(code, KeyEvent.ACTION_UP)))
        }
        // A key that is no exit key still passes.
        assertFalse(consumes(dialog, key(KeyEvent.KEYCODE_A, KeyEvent.ACTION_DOWN)))
        assertFalse(consumes(dialog, key(KeyEvent.KEYCODE_A, KeyEvent.ACTION_UP)))
        dialog.dismiss()
    }

    @Test
    fun anUnguardedDialogLetsTheExitKeysThrough() {
        // The control of the test above: without the guard, Call and the voice keys go on to the fallback handler.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val dialog = shownDialog(activity)
        assertFalse(ExitKeys.isGuarded(dialog.window!!.decorView))
        for (code in listOf(KeyEvent.KEYCODE_CALL, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
            assertFalse("$code down", consumes(dialog, key(code, KeyEvent.ACTION_DOWN)))
            assertFalse("$code up", consumes(dialog, key(code, KeyEvent.ACTION_UP)))
        }
        dialog.dismiss()
    }

    @Test
    fun aWindowThatOpensBesideAGuardedOneIsGuardedWithTheNextLayoutWhateverTheFocusDoes() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        ExitKeys.guard(activity.window.decorView)
        val dialog = Dialog(activity).apply { setContentView(FrameLayout(activity)) }
        dialog.show()
        // No focus report at all: the activity's window is laid out again, that is all.
        activity.window.decorView.requestLayout()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(ExitKeys.isGuarded(dialog.window!!.decorView))
        dialog.dismiss()
    }

    @Test
    fun aDialogThatIsDismissedAndShownAgainWatchesItsNewWindow() {
        // A platform Dialog keeps its decor view over dismiss() and show(); the window, and with it the tree observer
        // that held the guard's listeners, is new. Only this dialog is guarded here: nothing else can find the second.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val first = Dialog(activity).apply { setContentView(FrameLayout(activity)) }
        first.show()
        shadowOf(Looper.getMainLooper()).idle()
        val root = first.window!!.decorView
        assertTrue("guarded while it is on screen: the listeners go to this window's tree observer", root.isAttachedToWindow)
        ExitKeys.guard(root)
        first.dismiss()
        shadowOf(Looper.getMainLooper()).idle()
        first.show()
        shadowOf(Looper.getMainLooper()).idle()
        assertSame("the same root view in a new window", root, first.window!!.decorView)
        val second = Dialog(activity).apply { setContentView(FrameLayout(activity)) }
        second.show()
        assertFalse("nothing has found the second dialog yet", ExitKeys.isGuarded(second.window!!.decorView))
        // A layout of the first dialog's new window, and of that window alone.
        root.viewTreeObserver.dispatchOnGlobalLayout()
        assertTrue("found from the first dialog's new window", ExitKeys.isGuarded(second.window!!.decorView))
        second.dismiss()
        first.dismiss()
    }

    @Test
    fun aGuardedWindowHasNoAutofillAndIsGuardedOnce() {
        val root = FrameLayout(RuntimeEnvironment.getApplication())
        assertFalse(ExitKeys.isGuarded(root))
        ExitKeys.guard(root)
        assertTrue(ExitKeys.isGuarded(root))
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, root.importantForAutofill)
        // Something else switched autofill back on: the next guard switches it off again.
        root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
        ExitKeys.guard(root)
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, root.importantForAutofill)
    }
}

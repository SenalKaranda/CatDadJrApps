package studio.catdad.jr.core.parental.session

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The parent session (00-shared-platform §6.5): it ends on the app going to the background, the screen turning off,
 * two minutes without a touch, or Done, and calls the hook exactly once (WP-C08 wires it to `applyPendingChanges()`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ParentSessionTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val owner = object : LifecycleOwner {
        override val lifecycle: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
    }
    private val activity = object : LifecycleOwner {
        override val lifecycle: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
    }
    private val ended = ArrayList<SessionEndReason>()

    /** A session of a process in the foreground, with one resumed activity that shows parent UI. */
    private fun TestScope.session(): ParentSession {
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        activity.lifecycle.currentState = Lifecycle.State.RESUMED
        return ParentSession(
            appContext = app,
            processLifecycle = owner.lifecycle,
            elapsedRealtime = { testScheduler.currentTime },
            mainScope = CoroutineScope(StandardTestDispatcher(testScheduler)),
            onEnded = { ended += it },
        ).also { it.attachActivity(activity.lifecycle) }
    }

    private fun screenOffReceivers() = shadowOf(app).registeredReceivers.filter { it.intentFilter.hasAction(Intent.ACTION_SCREEN_OFF) }

    @Test
    fun `done ends it once and calls the hook once`() = runTest {
        val session = session()
        assertFalse(session.isActive.value)
        session.start()
        assertTrue(session.isActive.value)
        session.end(SessionEndReason.Done)
        session.end(SessionEndReason.Done)
        session.end(SessionEndReason.Background)
        assertFalse(session.isActive.value)
        assertEquals(listOf(SessionEndReason.Done), ended)
        assertTrue("the receiver is gone with the session", screenOffReceivers().isEmpty())
        assertEquals(0, owner.lifecycle.observerCount)
    }

    @Test
    fun `the app going to the background ends it`() = runTest {
        val session = session()
        session.start()
        owner.lifecycle.currentState = Lifecycle.State.CREATED // the process lifecycle's ON_STOP
        assertFalse(session.isActive.value)
        assertEquals(listOf(SessionEndReason.Background), ended)
    }

    @Test
    fun `the screen turning off ends it, through a receiver that is not exported`() = runTest {
        val session = session()
        assertTrue(screenOffReceivers().isEmpty())
        session.start()
        val receivers = screenOffReceivers()
        assertEquals(1, receivers.size)
        assertEquals(Context.RECEIVER_NOT_EXPORTED, receivers.single().flags and Context.RECEIVER_NOT_EXPORTED)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(session.isActive.value)
        assertEquals(listOf(SessionEndReason.ScreenOff), ended)
        assertTrue(screenOffReceivers().isEmpty())
    }

    @Test
    fun `two minutes without a touch end it, and every touch starts the two minutes again`() = runTest {
        val session = session()
        session.start()
        advanceTimeBy(90_000)
        runCurrent()
        assertTrue(session.isActive.value)
        session.onUserActivity()
        advanceTimeBy(119_000)
        runCurrent()
        assertTrue(session.isActive.value)
        advanceTimeBy(1_001)
        runCurrent()
        assertFalse(session.isActive.value)
        assertEquals(listOf(SessionEndReason.Inactivity), ended)
    }

    @Test
    fun `starting a running session only counts as activity`() = runTest {
        val session = session()
        session.start()
        advanceTimeBy(100_000)
        session.start()
        assertEquals(1, screenOffReceivers().size)
        advanceTimeBy(100_000)
        runCurrent()
        assertTrue(session.isActive.value)
        session.end(SessionEndReason.Done)
        // A new session after the end works the same way.
        session.start()
        assertTrue(session.isActive.value)
        assertEquals(1, screenOffReceivers().size)
        session.end(SessionEndReason.Done)
        assertEquals(listOf(SessionEndReason.Done, SessionEndReason.Done), ended)
    }

    /** WP-C02 review L3: a PIN approved as the app goes to the background must not start a session. */
    @Test
    fun `a session starts only while the app and an activity showing parent UI are in the foreground`() = runTest {
        val session = session()
        owner.lifecycle.currentState = Lifecycle.State.CREATED // the process stopped
        assertFalse(session.start())
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        activity.lifecycle.currentState = Lifecycle.State.CREATED // the activity stopped
        assertFalse(session.start())
        session.detachActivity(activity.lifecycle)
        activity.lifecycle.currentState = Lifecycle.State.STARTED
        assertFalse("no activity showing parent UI", session.start())
        assertFalse(session.isActive.value)
        assertTrue(screenOffReceivers().isEmpty())
        assertEquals(0, owner.lifecycle.observerCount)
        session.attachActivity(activity.lifecycle)
        assertTrue(session.start())
        assertTrue(session.isActive.value)
        session.end(SessionEndReason.Done)
        assertEquals(listOf(SessionEndReason.Done), ended)
    }

    /** WP-C02 review L1: outside code can read a session and end it, never start it or keep it alive. */
    @Test
    fun `only this module can start a session or keep it alive`() {
        val public = ParentSession::class.java.methods.filter { java.lang.reflect.Modifier.isPublic(it.modifiers) }.map { it.name }
        for (name in listOf("start", "onUserActivity", "attachActivity", "detachActivity")) {
            assertFalse(name, name in public)
        }
        assertTrue("end" in public && "isActive" in public.map { it.removePrefix("get").replaceFirstChar(Char::lowercaseChar) })
    }

    @Test
    fun `touches without a session do nothing`() = runTest {
        val session = session()
        session.onUserActivity()
        advanceTimeBy(300_000)
        runCurrent()
        assertFalse(session.isActive.value)
        assertTrue(ended.isEmpty())
        assertEquals(ParentSession.INACTIVITY_TIMEOUT_MILLIS, 120_000L)
    }
}

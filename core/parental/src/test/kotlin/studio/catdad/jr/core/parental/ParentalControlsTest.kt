package studio.catdad.jr.core.parental

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parental.store.PinCheck
import studio.catdad.jr.core.parental.testing.CODE
import studio.catdad.jr.core.parental.testing.FakeClock
import studio.catdad.jr.core.parental.testing.FakePepper
import studio.catdad.jr.core.parental.testing.TEST_ITERATIONS
import studio.catdad.jr.core.parental.testing.pin
import java.io.File

/** The parent button's way in (00-shared-platform §6.1, §6.2, §6.5) and the session hook. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ParentalControlsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val owner = object : LifecycleOwner {
        override val lifecycle: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
    }

    /** The activity that shows the PIN prompt (`ParentGateHost` attaches it). */
    private val activity = object : LifecycleOwner {
        override val lifecycle: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
    }
    private val ended = ArrayList<SessionEndReason>()

    private suspend fun TestScope.withControls(file: File = File(folder.root, "parental.pb"), block: suspend (ParentalControls) -> Unit) {
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        activity.lifecycle.currentState = Lifecycle.State.RESUMED
        val job = Job()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controls = ParentalControls.create(
            context = RuntimeEnvironment.getApplication(),
            scope = CoroutineScope(job),
            ioDispatcher = dispatcher,
            computeDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            processLifecycle = owner.lifecycle,
            pepper = FakePepper(),
            clock = FakeClock(),
            iterations = TEST_ITERATIONS,
            file = file,
            onSessionEnded = { ended += it },
        )
        controls.session.attachActivity(activity.lifecycle)
        try {
            block(controls)
        } finally {
            controls.session.end(SessionEndReason.Done)
            job.cancelAndJoin()
        }
    }

    @Test
    fun `no PIN leads to the first-run setup`() = runTest {
        withControls { controls ->
            assertEquals(ParentAreaEntry.NeedsSetup, controls.openParentArea())
            assertFalse(controls.session.isActive.value)
        }
    }

    @Test
    fun `the right PIN enters the parent area and starts a session, whose end calls the hook`() = runTest {
        withControls { controls ->
            controls.store.status.first { it != PinStatus.Loading }
            controls.store.setUp(pin("2580"), CODE.toCharArray())
            controls.gate.attachHost()
            val entry = async { controls.openParentArea() }
            val request = controls.gate.pending.first { it != null }!!
            assertEquals(GateReason.OpenParentArea, request.reason)
            val grant = (controls.store.checkPin(pin("2580")) as PinCheck.Correct).grant
            assertTrue(controls.gate.approve(request, grant))
            assertEquals(ParentAreaEntry.Entered, entry.await())
            assertTrue(controls.session.isActive.value)
            controls.session.end(SessionEndReason.Done)
            assertEquals(listOf(SessionEndReason.Done), ended)
        }
    }

    @Test
    fun `a cancelled prompt stays in the kid UI`() = runTest {
        withControls { controls ->
            controls.store.status.first { it != PinStatus.Loading }
            controls.store.setUp(pin("2580"), CODE.toCharArray())
            controls.gate.attachHost()
            val entry = async { controls.openParentArea() }
            controls.gate.deny(controls.gate.pending.first { it != null }!!)
            assertEquals(ParentAreaEntry.Denied, entry.await())
            assertFalse(controls.session.isActive.value)
        }
    }

    @Test
    fun `a store that cannot be read stays in the kid UI`() = runTest {
        val directory = File(folder.root, "unreadable").apply { mkdirs() }
        withControls(file = directory) { controls ->
            val entry = async { controls.openParentArea() }
            advanceTimeBy(10_001)
            assertEquals(ParentAreaEntry.Unavailable, entry.await())
            assertFalse(controls.session.isActive.value)
        }
    }

    @Test
    fun `the share gate is one object, an import gate is new every time, settings start on the safe side`() = runTest {
        withControls { controls ->
            assertTrue(controls.shareGate === controls.shareGate)
            assertFalse(controls.newImportGate() === controls.newImportGate())
            assertEquals(ParentalSettings.Defaults, controls.settings.value)
            assertEquals(LockoutStatus(0, 0), controls.lockoutStatus())
            assertEquals("nothing to set without a PIN", SettingChange.Unavailable, controls.setAskPinForShare(false))
        }
    }

    /** Signs in through the prompt as `ParentGateHost` would: the right PIN for the pending request. */
    private suspend fun TestScope.signIn(controls: ParentalControls): ParentAreaEntry {
        controls.gate.attachHost()
        val entry = async { controls.openParentArea() }
        val request = controls.gate.pending.first { it != null }!!
        val grant = (controls.store.checkPin(pin("2580")) as PinCheck.Correct).grant
        assertTrue(controls.gate.approve(request, grant))
        return entry.await()
    }

    /** WP-C02 review L1: every setting changes only inside a parent session, with a typed answer. */
    @Test
    fun `settings change only inside a parent session`() = runTest {
        withControls { controls ->
            controls.store.status.first { it != PinStatus.Loading }
            controls.store.setUp(pin("2580"), CODE.toCharArray())
            assertEquals(SettingChange.NoSession, controls.setAskPinForShare(false))
            assertEquals(SettingChange.NoSession, controls.setReadPinKeysAloud(true))
            assertEquals(ParentalSettings.Defaults, controls.settings.value)

            assertEquals(ParentAreaEntry.Entered, signIn(controls))
            assertEquals(SettingChange.Saved, controls.setAskPinForShare(false))
            assertEquals(SettingChange.Saved, controls.setReadPinKeysAloud(true))
            assertFalse(controls.settings.value.askPinForShare)
            assertTrue(controls.settings.value.readPinKeysAloud)

            controls.session.end(SessionEndReason.Done)
            assertEquals(SettingChange.NoSession, controls.setAskPinForShare(true))
            assertEquals(SettingChange.NoSession, controls.setReadPinKeysAloud(false))
            assertFalse(controls.settings.value.askPinForShare)
            assertTrue(controls.settings.value.readPinKeysAloud)
        }
    }

    /** Before a PIN exists, "Read PIN keys aloud" is the first-run screen's choice: no session needed (nothing to protect). */
    @Test
    fun `read PIN keys aloud can be chosen before the PIN exists`() = runTest {
        withControls { controls ->
            controls.store.status.first { it != PinStatus.Loading }
            assertEquals(SettingChange.Saved, controls.setReadPinKeysAloud(true))
            assertTrue(controls.settings.value.readPinKeysAloud)
            assertEquals(SettingChange.Unavailable, controls.setAskPinForShare(false))
        }
    }

    /**
     * WP-C02 review L3: the PIN is approved, then the app goes to the background before the parent area opens. No
     * session may start (it would run unseen until the screen turns off).
     */
    @Test
    fun `a PIN approved as the app goes to the background starts no session`() = runTest {
        withControls { controls ->
            controls.store.status.first { it != PinStatus.Loading }
            controls.store.setUp(pin("2580"), CODE.toCharArray())
            controls.gate.attachHost()
            val entry = async { controls.openParentArea() }
            val request = controls.gate.pending.first { it != null }!!
            val grant = (controls.store.checkPin(pin("2580")) as PinCheck.Correct).grant
            assertTrue(controls.gate.approve(request, grant))
            owner.lifecycle.currentState = Lifecycle.State.CREATED // ProcessLifecycleOwner's ON_STOP
            activity.lifecycle.currentState = Lifecycle.State.CREATED
            assertEquals(ParentAreaEntry.Denied, entry.await())
            assertFalse(controls.session.isActive.value)
            assertTrue(ended.isEmpty())
        }
    }

    /** The same race with only the activity stopped (the process lifecycle lags ~700 ms behind it). */
    @Test
    fun `a PIN approved as the activity stops starts no session`() = runTest {
        withControls { controls ->
            controls.store.status.first { it != PinStatus.Loading }
            controls.store.setUp(pin("2580"), CODE.toCharArray())
            controls.gate.attachHost()
            val entry = async { controls.openParentArea() }
            val request = controls.gate.pending.first { it != null }!!
            val grant = (controls.store.checkPin(pin("2580")) as PinCheck.Correct).grant
            assertTrue(controls.gate.approve(request, grant))
            activity.lifecycle.currentState = Lifecycle.State.CREATED
            assertEquals(ParentAreaEntry.Denied, entry.await())
            assertFalse(controls.session.isActive.value)
        }
    }
}
